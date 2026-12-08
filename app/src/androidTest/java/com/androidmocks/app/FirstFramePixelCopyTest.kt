package com.androidmocks.app

import android.app.UiAutomation
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.filament.EntityManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/** Observes actual surface buffers, never equates submission or copy success with presentation. */
@RunWith(AndroidJUnit4::class)
class FirstFramePixelCopyTest {
    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
        }
    }

    private data class Observation(val code: Int, val valid: Boolean, val details: String, val span: Double = 0.0)
    private data class Buffer(val view: SurfaceView, val span: Double)

    private fun classify(bitmap: Bitmap): Observation {
        val groups = Array(4) { LongArray(3) }
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        for (i in pixels.indices) {
            val r = Color.red(pixels[i])
            val g = Color.green(pixels[i])
            val b = Color.blue(pixels[i])
            val low = minOf(r, g)
            val high = maxOf(r, g)
            val group = when {
                r > 60 && 100*r > 135*g && 100*r > 135*b -> 0
                g > 60 && 100*g > 135*r && 100*g > 135*b -> 1
                b > 60 && 100*b > 135*r && 100*b > 135*g -> 2
                low > 80 && 100*low > 145*b && 100*high < 145*low -> 3
                else -> -1
            }
            if (group >= 0) {
                groups[group][0]++
                groups[group][1] += (i % bitmap.width).toLong()
                groups[group][2] += (i / bitmap.width).toLong()
            }
        }
        val details = groups.joinToString(";") { it.joinToString(",") }
        val minimum = maxOf(30, pixels.size / 1000).toLong()
        if (groups.any { it[0] < minimum }) return Observation(PixelCopy.SUCCESS, false, details)
        val x = groups.map { it[1].toDouble() / it[0] }
        val y = groups.map { it[2].toDouble() / it[0] }
        val span = (x[1] - x[0] + x[3] - x[2] + y[2] - y[0] + y[3] - y[1]) / 4.0
        return Observation(PixelCopy.SUCCESS,
            x[0] < x[1] && x[2] < x[3] && y[0] < y[2] && y[1] < y[3], details, span)
    }

    private fun verifyBuffer(
        scenario: ActivityScenario<FixtureActivity>,
        generation: Int,
        expectedSpan: (Double) -> Boolean = { true },
    ): Buffer {
        val start = SystemClock.elapsedRealtime()
        val deadline = start + 15_000
        var attempt = 0
        var last = "no submitted frame"
        val main = Handler(Looper.getMainLooper())
        var previousView: SurfaceView? = null
        while (SystemClock.elapsedRealtime() < deadline && attempt < 30) {
            val result = AtomicReference<Observation?>()
            val completion = CountDownLatch(1)
            val copiedView = AtomicReference<SurfaceView?>()
            scenario.onActivity { activity ->
                val views = descendants(activity.window.decorView).toList()
                val viewport = views.filterIsInstance<SurfaceView>().single()
                val submitted = views.filterIsInstance<TextView>().any {
                    it.text.toString() == activity.getString(R.string.fixture_ready)
                }
                if (!submitted || !viewport.holder.surface.isValid ||
                    viewport.width <= 0 || viewport.height <= 0) {
                    completion.countDown()
                    return@onActivity
                }
                copiedView.set(viewport)
                val surface = viewport.holder.surface
                val scale = minOf(1.0, 512.0 / maxOf(viewport.width, viewport.height))
                val bitmap = Bitmap.createBitmap(
                    maxOf(1, (viewport.width * scale).roundToInt()),
                    maxOf(1, (viewport.height * scale).roundToInt()), Bitmap.Config.ARGB_8888)
                try {
                    PixelCopy.request(viewport, bitmap, { code ->
                        try {
                            val current = viewport.isAttachedToWindow &&
                                viewport.holder.surface === surface && surface.isValid
                            result.set(if (code == PixelCopy.SUCCESS && current) classify(bitmap)
                                else Observation(code, false, "current=$current"))
                        } finally {
                            bitmap.recycle()
                            completion.countDown()
                        }
                    }, main)
                } catch (failure: RuntimeException) {
                    bitmap.recycle()
                    throw failure
                }
            }
            assertTrue("PixelCopy callback timed out", completion.await(3, TimeUnit.SECONDS))
            val observation = result.get()
            if (observation != null) {
                attempt++
                val current = requireNotNull(copiedView.get())
                if (previousView != null) assertTrue("Surface replaced during observation", previousView === current)
                previousView = current
                last = "code=${observation.code} valid=${observation.valid} span=${observation.span} ${observation.details}"
                Log.i("AndroidMocksPixelCopy", "generation=$generation attempt=$attempt elapsedMs=${SystemClock.elapsedRealtime() - start} $last")
                if (observation.valid && expectedSpan(observation.span)) return Buffer(current, observation.span)
                assertTrue("Unrecoverable PixelCopy error: $last",
                    observation.code == PixelCopy.SUCCESS ||
                        observation.code == PixelCopy.ERROR_SOURCE_NO_DATA ||
                        observation.code == PixelCopy.ERROR_TIMEOUT)
            }
            SystemClock.sleep(150)
        }
        throw AssertionError("No correct fixture buffer within bounded observation: generation=$generation attempts=$attempt $last")
    }

    @Test fun correctSurfacePixelsBeforeAndAfterActivityRecreation() {
        ActivityScenario.launch(FixtureActivity::class.java).use { scenario ->
            val first = verifyBuffer(scenario, 1)
            scenario.recreate()
            val second = verifyBuffer(scenario, 2)
            assertNotSame("Recreated activity must have a different viewport", first.view, second.view)
        }
    }

    @Test fun retainsEngineAcrossThreeRealSurfaceReplacements() {
        ActivityScenario.launch(FixtureActivity::class.java).use { scenario ->
            val original = verifyBuffer(scenario, 1)
            var last = awaitIdle(scenario, 0)
            val viewport = original.view as FixtureViewport
            scenario.onActivity {
                assertEquals(1, viewport.engineOpenCount)
                assertEquals(1, viewport.surfaceAttachCount)
            }
            repeat(3) { cycle ->
                scenario.onActivity { viewport.visibility = View.GONE }
                val deadline = SystemClock.elapsedRealtime() + 15_000
                var detached = false
                while (!detached && SystemClock.elapsedRealtime() < deadline) {
                    scenario.onActivity {
                        detached = !viewport.surfaceBound && !viewport.holder.surface.isValid
                        if (detached) {
                            assertTrue(!viewport.redrawPending)
                            assertEquals(last, viewport.submittedFrameCount)
                        }
                    }
                    if (!detached) SystemClock.sleep(100)
                }
                assertTrue("Surface destruction not observed", detached)
                scenario.onActivity { viewport.visibility = View.VISIBLE }
                val next = verifyBuffer(scenario, cycle + 2) {
                    it in original.span * 0.95..original.span * 1.05
                }
                assertTrue(next.view === viewport)
                last = awaitIdle(scenario, last)
                scenario.onActivity {
                    assertEquals(1, viewport.engineOpenCount)
                    assertEquals(cycle + 2, viewport.surfaceAttachCount)
                    assertTrue(viewport.surfaceBound)
                }
            }
        }
    }

    // Explicitly called by a separate instrumentation class in a fresh process.
    internal fun retainedSurfaceStress() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val dir = File(instrumentation.targetContext.cacheDir, "retained-surface-stress")
        check(!dir.exists() || dir.deleteRecursively())
        check(dir.mkdirs())
        val csv = File(dir, "samples.csv")
        csv.writeText("cycle,phase,pid,elapsed_ms,fd,pipe,entities,native_heap_bytes,pss_kib,engine_opens,attachments,frames\n")
        val pid = Process.myPid()
        val start = SystemClock.elapsedRealtime()
        fun snapshot(cycle: Int, phase: String, opens: Int, attaches: Int, frames: Long): Int {
            check(Process.myPid() == pid)
            var fds = 0
            var pipes = 0
            for (fd in requireNotNull(File("/proc/self/fd").list())) {
                val target = try { Os.readlink("/proc/self/fd/$fd") }
                    catch (e: ErrnoException) { if (e.errno == OsConstants.ENOENT) continue else throw e }
                fds++
                if (target.startsWith("/dev/") && classifyDeviceTarget(target) == "emulator_pipe") pipes++
            }
            val info = Debug.MemoryInfo()
            Debug.getMemoryInfo(info)
            var entities = 0
            instrumentation.runOnMainSync {
                entities = EntityManager.get().entityCount
            }
            csv.appendText(listOf(cycle, phase, pid, SystemClock.elapsedRealtime() - start,
                fds, pipes, entities, Debug.getNativeHeapAllocatedSize(), info.totalPss,
                opens, attaches, frames).joinToString(",") + "\n")
            if (cycle % 10 == 0 || phase != "cycle") {
                val descriptor = instrumentation.uiAutomation.executeShellCommand("dumpsys meminfo -d $pid")
                val raw = ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.reader().readText() }
                check(raw.isNotBlank())
                File(dir, "meminfo-$phase-$cycle.txt").writeText(raw)
            }
            return fds
        }
        instrumentation.runOnMainSync { com.google.android.filament.Filament.init() }
        val before = snapshot(-1, "before", 0, 0, 0)
        var last = 0L
        ActivityScenario.launch(FixtureActivity::class.java).use { scenario ->
            val original = verifyBuffer(scenario, 1)
            last = awaitIdle(scenario, 0)
            val viewport = original.view as FixtureViewport
            var baselineEntities = 0
            scenario.onActivity {
                check(viewport.engineOpenCount == 1 && viewport.surfaceAttachCount == 1)
                baselineEntities = EntityManager.get().entityCount
            }
            val baseline = snapshot(0, "baseline", 1, 1, last)
            for (cycle in 1..100) {
                check(SystemClock.elapsedRealtime() - start < 300_000) { "Stress budget exceeded" }
                scenario.onActivity { viewport.visibility = View.GONE }
                val deadline = SystemClock.elapsedRealtime() + 15_000
                var detached = false
                while (!detached && SystemClock.elapsedRealtime() < deadline) {
                    scenario.onActivity {
                        detached = !viewport.surfaceBound && !viewport.holder.surface.isValid
                        if (detached) {
                            check(!viewport.redrawPending)
                            check(viewport.submittedFrameCount == last)
                        }
                    }
                    if (!detached) SystemClock.sleep(50)
                }
                check(detached) { "Surface destruction not observed at $cycle" }
                scenario.onActivity { viewport.visibility = View.VISIBLE }
                val next = verifyBuffer(scenario, cycle + 1) { it in original.span * 0.95..original.span * 1.05 }
                check(next.view === viewport)
                last = awaitIdle(scenario, last)
                scenario.onActivity {
                    check(viewport.engineOpenCount == 1 && viewport.surfaceAttachCount == cycle + 1)
                    check(viewport.surfaceBound && EntityManager.get().entityCount == baselineEntities)
                }
                check(snapshot(cycle, "cycle", 1, cycle + 1, last) <= baseline + 40) { "FD ceiling exceeded" }
            }
        }
        instrumentation.waitForIdleSync()
        SystemClock.sleep(5_000)
        check(snapshot(101, "tail", 1, 101, last) <= before + 40)
        File(dir, "completed.txt").writeText("$pid,100\n")
    }

    private fun awaitIdle(scenario: ActivityScenario<FixtureActivity>, after: Long): Long {
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (SystemClock.elapsedRealtime() < deadline) {
            var count = 0L
            var pending = true
            scenario.onActivity { activity ->
                val viewport = descendants(activity.window.decorView).filterIsInstance<FixtureViewport>().single()
                count = viewport.submittedFrameCount
                pending = viewport.redrawPending
            }
            if (!pending && count > after) {
                SystemClock.sleep(500)
                scenario.onActivity { activity ->
                    val viewport = descendants(activity.window.decorView).filterIsInstance<FixtureViewport>().single()
                    assertEquals("Idle viewport submitted more frames", count, viewport.submittedFrameCount)
                    assertTrue("Idle viewport retained pending callback", !viewport.redrawPending)
                }
                Log.i("AndroidMocksPixelCopy", "idle submittedFrames=$count previous=$after")
                return count
            }
            SystemClock.sleep(100)
        }
        throw AssertionError("Viewport did not reach idle after frame $after")
    }

    @Test fun staticViewportIdlesAndRedrawsForZoomAndReset() {
        ActivityScenario.launch(FixtureActivity::class.java).use { scenario ->
            val original = verifyBuffer(scenario, 1)
            val initial = awaitIdle(scenario, 0)
            scenario.onActivity { activity ->
                descendants(activity.window.decorView).filterIsInstance<FixtureViewport>().single().zoom(0.85)
            }
            val zoomed = awaitIdle(scenario, initial)
            val enlarged = verifyBuffer(scenario, 2) { it > original.span * 1.08 }
            assertTrue("Zoom replaced the viewport", enlarged.view === original.view)
            scenario.onActivity { activity ->
                descendants(activity.window.decorView).filterIsInstance<FixtureViewport>().single().reset()
            }
            awaitIdle(scenario, zoomed)
            val restored = verifyBuffer(scenario, 3) { it in original.span * 0.95..original.span * 1.05 }
            assertTrue("Reset replaced the viewport", restored.view === original.view)
        }
    }

    @Test fun gestureAndZoomSurviveActivityRecreation() {
        ActivityScenario.launch(FixtureActivity::class.java).use { scenario ->
            val original = verifyBuffer(scenario, 1)
            val initial = awaitIdle(scenario, 0)
            var saved = FixturePose.DEFAULT
            scenario.onActivity { activity ->
                val viewport = descendants(activity.window.decorView).filterIsInstance<FixtureViewport>().single()
                val downTime = SystemClock.uptimeMillis()
                fun send(action: Int, x: Float, y: Float) {
                    val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
                    try { assertTrue(viewport.onTouchEvent(event)) } finally { event.recycle() }
                }
                send(MotionEvent.ACTION_DOWN, 80f, 80f)
                send(MotionEvent.ACTION_MOVE, 90f, 85f)
                send(MotionEvent.ACTION_UP, 90f, 85f)
                viewport.zoom(0.85)
                saved = viewport.pose
                assertEquals(-0.08, saved.yaw, 1e-12)
                assertEquals(0.04, saved.pitch, 1e-12)
                assertEquals(0.255, saved.distance, 1e-12)
            }
            awaitIdle(scenario, initial)
            val changed = verifyBuffer(scenario, 2) { it > original.span * 1.08 }
            scenario.recreate()
            val restored = verifyBuffer(scenario, 3) { it in changed.span * 0.95..changed.span * 1.05 }
            assertNotSame(changed.view, restored.view)
            val recreated = awaitIdle(scenario, 0)
            scenario.onActivity { activity ->
                val viewport = descendants(activity.window.decorView).filterIsInstance<FixtureViewport>().single()
                assertEquals(saved, viewport.pose)
                viewport.reset()
                assertEquals(FixturePose.DEFAULT, viewport.pose)
            }
            awaitIdle(scenario, recreated)
            verifyBuffer(scenario, 4) { it in original.span * 0.95..original.span * 1.05 }
        }
    }

    /** Snapshot FD classes without retaining private paths or descriptor identities. */
    private val unknownDeviceAliases = mutableMapOf<String, Int>()

    private fun recordDescriptorClasses(directory: File, prefix: String, cycle: Int) {
        val names = requireNotNull(File("/proc/self/fd").list()).sorted()
        val groups = sortedMapOf<String, Int>()
        val devices = sortedMapOf<String, Int>()
        val unknownGroups = sortedMapOf<String, Int>()
        for (name in names) {
            val label = try {
                val target = Os.readlink("/proc/self/fd/$name")
                when {
                    target == "anon_inode:[sync_file]" || target == "anon_inode:sync_file" -> "sync_file"
                    target.startsWith("anon_inode:") -> "other_anon_inode"
                    target.startsWith("socket:") -> "socket"
                    target.startsWith("pipe:") -> "pipe"
                    target.startsWith("/dev/") -> {
                        val subtype = classifyDeviceTarget(target)
                        devices[subtype] = (devices[subtype] ?: 0) + 1
                        if (subtype == "other_device") {
                            // Process-local aliases only. Neither target strings nor stable hashes leave memory.
                            val id = unknownDeviceAliases.getOrPut(target) { unknownDeviceAliases.size + 1 }
                            val key = "group_$id"
                            unknownGroups[key] = (unknownGroups[key] ?: 0) + 1
                        }
                        "device"
                    }
                    target.startsWith("/memfd:") || target.startsWith("memfd:") -> "memfd"
                    target.startsWith("/") -> "file"
                    else -> "other"
                }
            } catch (failure: ErrnoException) {
                if (failure.errno == OsConstants.ENOENT) "vanished" else throw failure
            }
            groups[label] = (groups[label] ?: 0) + 1
        }
        fun histogram(values: Map<String, Int>) = values.entries.joinToString("\n", postfix = if (values.isEmpty()) "" else "\n") { (label, count) -> "$label,$count" }
        check(devices.values.sum() == (groups["device"] ?: 0))
        File(directory, "${prefix}fd-$cycle.txt").writeText(histogram(groups))
        File(directory, "${prefix}device-fd-$cycle.txt").writeText(histogram(devices))
        check(unknownGroups.values.sum() == (devices["other_device"] ?: 0))
        File(directory, "${prefix}unknown-fd-$cycle.txt").writeText(histogram(unknownGroups))
    }

    /** Separate, explicitly selected test; no modification to the original six-test pilot. */
    internal fun probeNativeStage(withSwapchain: Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val directory = File(context.cacheDir, "native-stage")
        check(!directory.exists() || directory.deleteRecursively())
        check(directory.mkdirs())
        val pid = Process.myPid()
        instrumentation.runOnMainSync { com.google.android.filament.Filament.init() }

        fun record(prefix: String, cycle: Int) {
            instrumentation.waitForIdleSync()
            SystemClock.sleep(500)
            check(Process.myPid() == pid)
            recordDescriptorClasses(directory, prefix, cycle)
            val descriptor = instrumentation.uiAutomation.executeShellCommand("dumpsys meminfo -d $pid")
            val raw = ParcelFileDescriptor.AutoCloseInputStream(descriptor).use {
                it.reader(Charsets.UTF_8).readText()
            }
            check(raw.isNotBlank())
            File(directory, "${prefix}meminfo-$cycle.txt").writeText(raw)
        }

        fun nativeCycle(surface: android.view.Surface?) {
            val engine = com.google.android.filament.Engine.create(com.google.android.filament.Engine.Backend.OPENGL)
            val lifetime = NativeSessionLifetime()
            lifetime.register(NativeSessionLifetime.Slot.ENGINE) { engine.destroy() }
            lifetime.register(NativeSessionLifetime.Slot.SYNCHRONIZE) { engine.flushAndWait() }
            try {
                if (surface != null) {
                    check(surface.isValid)
                    lifetime.acquire(NativeSessionLifetime.Slot.SWAP_CHAIN,
                        { engine.createSwapChain(surface) }, engine::destroySwapChain)
                }
                lifetime.ready()
            } catch (failure: RuntimeException) {
                try { lifetime.close() } catch (cleanup: NativeCleanupFailure) {
                    cleanup.addSuppressed(failure)
                    throw cleanup
                }
                throw failure
            }
            lifetime.close()
            check(lifetime.state == NativeSessionLifetime.State.CLOSED)
        }

        fun surfaceCycle(native: Boolean) {
            val intent = android.content.Intent(context, DiagnosticSurfaceActivity::class.java)
                .putExtra("native-stage-no-canvas", true)
            ActivityScenario.launch<DiagnosticSurfaceActivity>(intent).use { scenario ->
                val deadline = SystemClock.elapsedRealtime() + 15_000L
                var ready = false
                while (!ready && SystemClock.elapsedRealtime() < deadline) {
                    scenario.onActivity { activity ->
                        val view = activity.diagnosticSurface
                        ready = view.holder.surface.isValid && view.width > 0 && view.height > 0
                        check(!activity.framePosted)
                        if (ready && native) nativeCycle(view.holder.surface)
                    }
                    if (!ready) SystemClock.sleep(100)
                }
                check(ready) { "Stage control surface not ready" }
            }
        }

        for (cycle in 1..6) {
            if (withSwapchain) surfaceCycle(false)
            record("control-", cycle)
        }
        for (cycle in 1..6) {
            if (withSwapchain) surfaceCycle(true)
            else instrumentation.runOnMainSync { nativeCycle(null) }
            record("stage-", cycle)
        }
        File(directory, "completed.txt").writeText("${if (withSwapchain) "swapchain" else "engine"},$pid,6\n")
        unknownDeviceAliases.clear()
    }

    /** Short collection pilot only; the 100-cycle/50-cycle stress gates remain separate. */
    @Test fun collectSameProcessTeardownTelemetry() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory = File(instrumentation.targetContext.cacheDir, "fixture-telemetry")
        check(!directory.exists() || directory.deleteRecursively())
        check(directory.mkdirs())
        val pid = Process.myPid()
        fun recordMeminfo(path: File) {
            val descriptor = instrumentation.uiAutomation.executeShellCommand("dumpsys meminfo -d $pid")
            val raw = ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { stream ->
                stream.reader(Charsets.UTF_8).readText()
            }
            path.writeText(raw)
            assertTrue("Empty detailed memory report", raw.isNotBlank())
        }
        // Collector-only control: no renderer creation; same cadence, same shell pipe.
        for (cycle in 1..6) {
            instrumentation.waitForIdleSync()
            SystemClock.sleep(500)
            check(Process.myPid() == pid)
            recordDescriptorClasses(directory, "control-", cycle)
            recordMeminfo(File(directory, "control-meminfo-$cycle.txt"))
        }
        // Activity-only comparison: normal app window/Compose lifecycle, no Filament viewport.
        // Not an identical SurfaceView control; retain that limitation when interpreting differences.
        for (cycle in 1..6) {
            val intent = android.content.Intent(instrumentation.targetContext, MainActivity::class.java)
                .putExtra("fixture_diagnostics", true)
            ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                scenario.onActivity { activity ->
                    check(activity.window.decorView.isAttachedToWindow)
                    check(descendants(activity.window.decorView).none { it is FixtureViewport }) {
                        "Activity-only control must use debug foundation, not Studio"
                    }
                }
            }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(500)
            check(Process.myPid() == pid)
            recordDescriptorClasses(directory, "activity-", cycle)
            recordMeminfo(File(directory, "activity-meminfo-$cycle.txt"))
        }
        // Matched layout, actual SurfaceView and posted Canvas frame, without Filament.
        for (cycle in 1..6) {
            ActivityScenario.launch(DiagnosticSurfaceActivity::class.java).use { scenario ->
                val deadline = SystemClock.elapsedRealtime() + 15_000
                var valid = false
                while (!valid && SystemClock.elapsedRealtime() < deadline) {
                    val done = CountDownLatch(1)
                    val result = AtomicReference(false)
                    scenario.onActivity { activity ->
                        val view = activity.diagnosticSurface
                        if (!activity.framePosted || !view.holder.surface.isValid) {
                            done.countDown()
                            return@onActivity
                        }
                        val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
                        try {
                            PixelCopy.request(view, bitmap, { code ->
                                try {
                                    if (code == PixelCopy.SUCCESS && view.holder.surface.isValid) {
                                        val pixel = bitmap.getPixel(0, 0)
                                        result.set(kotlin.math.abs(Color.red(pixel) - 26) <= 8 &&
                                            kotlin.math.abs(Color.green(pixel) - 31) <= 8 &&
                                            kotlin.math.abs(Color.blue(pixel) - 41) <= 8)
                                    }
                                } finally {
                                    bitmap.recycle()
                                    done.countDown()
                                }
                            }, Handler(Looper.getMainLooper()))
                        } catch (failure: RuntimeException) {
                            bitmap.recycle()
                            throw failure
                        }
                    }
                    check(done.await(3, TimeUnit.SECONDS)) { "Surface control PixelCopy timeout" }
                    valid = result.get()
                    if (!valid) SystemClock.sleep(150)
                }
                check(valid) { "Surface-only control did not produce expected pixels" }
            }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(500)
            check(Process.myPid() == pid)
            recordDescriptorClasses(directory, "surface-", cycle)
            recordMeminfo(File(directory, "surface-meminfo-$cycle.txt"))
        }
        for (cycle in 1..6) {
            var activeEntities = -1
            ActivityScenario.launch(FixtureActivity::class.java).use { scenario ->
                verifyBuffer(scenario, cycle)
                awaitIdle(scenario, 0)
                scenario.onActivity {
                    activeEntities = EntityManager.get().entityCount
                }
            }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(500)
            var entities = -1
            instrumentation.runOnMainSync {
                entities = EntityManager.get().entityCount
            }
            val fds = requireNotNull(File("/proc/self/fd").list()) { "Own FD directory unavailable" }.size
            val nativeHeap = Debug.getNativeHeapAllocatedSize()
            check(Process.myPid() == pid)
            val metadata = "$cycle,$pid,$fds,$entities,$nativeHeap,$activeEntities"
            File(directory, "meta-$cycle.txt").writeText("$metadata\n")
            Log.i("AndroidMocksTelemetry", metadata)
            recordDescriptorClasses(directory, "", cycle)
            recordMeminfo(File(directory, "meminfo-$cycle.txt"))
        }
        // Observe delayed reclaim without forcing GC or creating another renderer.
        val tailStart = SystemClock.elapsedRealtime()
        for (seconds in listOf(5, 15, 30)) {
            val remaining = tailStart + seconds * 1000L - SystemClock.elapsedRealtime()
            if (remaining > 0) SystemClock.sleep(remaining)
            instrumentation.waitForIdleSync()
            check(Process.myPid() == pid)
            instrumentation.runOnMainSync { check(EntityManager.get().entityCount == 0) }
            recordDescriptorClasses(directory, "tail-", seconds)
            recordMeminfo(File(directory, "tail-meminfo-$seconds.txt"))
            File(directory, "tail-time-$seconds.txt").writeText(
                "$seconds,${SystemClock.elapsedRealtime() - tailStart},$pid\n")
        }
        unknownDeviceAliases.clear()
    }

    @Test fun multiPointerDispatchHandsOffWithoutJumpAndCancels() {
        ActivityScenario.launch(FixtureActivity::class.java).use { scenario ->
            val original = verifyBuffer(scenario, 1)
            val initial = awaitIdle(scenario, 0)
            scenario.onActivity { activity ->
                val viewport = descendants(activity.window.decorView).filterIsInstance<FixtureViewport>().single()
                val downTime = SystemClock.uptimeMillis()
                fun point(id: Int, x: Float, y: Float) = FixturePointer(id, x, y)
                fun send(action: Int, vararg pointers: FixturePointer) {
                    val properties = Array(pointers.size) { index ->
                        MotionEvent.PointerProperties().apply {
                            id = pointers[index].id
                            toolType = MotionEvent.TOOL_TYPE_FINGER
                        }
                    }
                    val coords = Array(pointers.size) { index ->
                        MotionEvent.PointerCoords().apply {
                            x = pointers[index].x
                            y = pointers[index].y
                            pressure = 1f
                            size = 1f
                        }
                    }
                    val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action,
                        pointers.size, properties, coords, 0, 0, 1f, 1f, 0, 0,
                        InputDevice.SOURCE_TOUCHSCREEN, 0)
                    try {
                        assertTrue("Viewport rejected action $action", viewport.dispatchTouchEvent(event))
                    } finally {
                        event.recycle()
                    }
                }
                val a = point(7, 70f, 70f)
                val b = point(19, 170f, 170f)
                val secondDown = MotionEvent.ACTION_POINTER_DOWN or
                    (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                send(MotionEvent.ACTION_DOWN, a)
                send(secondDown, a, b)
                send(MotionEvent.ACTION_MOVE, point(7, 80f, 70f), point(19, 200f, 180f))
                assertEquals(-0.08, viewport.pose.yaw, 1e-12)
                val beforeHandoff = viewport.pose
                // Index zero lifts; the surviving ID moves to index zero.
                val surviving = point(19, 200f, 180f)
                send(MotionEvent.ACTION_POINTER_UP, point(7, 80f, 70f), surviving)
                send(MotionEvent.ACTION_MOVE, surviving)
                assertEquals(beforeHandoff, viewport.pose)
                send(MotionEvent.ACTION_MOVE, point(19, 210f, 180f))
                assertEquals(-0.16, viewport.pose.yaw, 1e-12)
                assertEquals(0.0, viewport.pose.pitch, 1e-12)
                send(MotionEvent.ACTION_CANCEL, point(19, 210f, 180f))
                val cancelled = viewport.pose
                // Dispatch a late move explicitly to the handler after cancellation.
                val late = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_MOVE, 250f, 200f, 0)
                try { viewport.onTouchEvent(late) } finally { late.recycle() }
                assertEquals(cancelled, viewport.pose)
                // A fresh stream must rebase, not inherit the cancelled gesture.
                send(MotionEvent.ACTION_DOWN, point(3, 80f, 80f))
                send(MotionEvent.ACTION_MOVE, point(3, 70f, 80f))
                send(MotionEvent.ACTION_UP, point(3, 70f, 80f))
                assertEquals(-0.08, viewport.pose.yaw, 1e-12)
                viewport.zoom(0.85)
            }
            awaitIdle(scenario, initial)
            val changed = verifyBuffer(scenario, 2) { it > original.span * 1.08 }
            assertTrue(changed.view === original.view)
        }
    }

    private fun awaitOrientation(scenario: ActivityScenario<FixtureActivity>, orientation: Int) {
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (SystemClock.elapsedRealtime() < deadline) {
            var actual = Configuration.ORIENTATION_UNDEFINED
            scenario.onActivity { actual = it.resources.configuration.orientation }
            if (actual == orientation) return
            SystemClock.sleep(150)
        }
        throw AssertionError("Configuration did not reach orientation=$orientation")
    }

    /** Real display rotation, not merely ActivityScenario.recreate(). */
    @Test fun realDisplayRotationRestoresCameraAndPixels() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        try {
            assertTrue(automation.setRotation(UiAutomation.ROTATION_FREEZE_0))
            ActivityScenario.launch(FixtureActivity::class.java).use { scenario ->
                awaitOrientation(scenario, Configuration.ORIENTATION_PORTRAIT)
                verifyBuffer(scenario, 1)
                val initial = awaitIdle(scenario, 0)
                var saved = FixturePose.DEFAULT
                scenario.onActivity { activity ->
                    val viewport = descendants(activity.window.decorView).filterIsInstance<FixtureViewport>().single()
                    viewport.zoom(0.85)
                    saved = viewport.pose
                }
                awaitIdle(scenario, initial)
                val portrait = verifyBuffer(scenario, 2)
                assertTrue(automation.setRotation(UiAutomation.ROTATION_FREEZE_90))
                awaitOrientation(scenario, Configuration.ORIENTATION_LANDSCAPE)
                val landscape = verifyBuffer(scenario, 3)
                assertNotSame(portrait.view, landscape.view)
                awaitIdle(scenario, 0)
                scenario.onActivity { activity ->
                    assertEquals(saved, descendants(activity.window.decorView)
                        .filterIsInstance<FixtureViewport>().single().pose)
                }
                assertTrue(automation.setRotation(UiAutomation.ROTATION_FREEZE_0))
                awaitOrientation(scenario, Configuration.ORIENTATION_PORTRAIT)
                val returned = verifyBuffer(scenario, 4) { it in portrait.span * 0.95..portrait.span * 1.05 }
                assertNotSame(landscape.view, returned.view)
                awaitIdle(scenario, 0)
                scenario.onActivity { activity ->
                    assertEquals(saved, descendants(activity.window.decorView)
                        .filterIsInstance<FixtureViewport>().single().pose)
                }
            }
        } finally {
            assertTrue("Could not release test rotation lock", automation.setRotation(UiAutomation.ROTATION_UNFREEZE))
        }
    }
}
