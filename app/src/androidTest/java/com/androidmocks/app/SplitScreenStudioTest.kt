package com.androidmocks.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import androidx.annotation.RequiresApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.androidmocks.model.StudioComposition
import com.androidmocks.model.StudioDevice
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Separate gate: actual platform adjacent launch, not an orientation or wm-size simulation. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 32)
@RequiresApi(32)
class SplitScreenStudioTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun companions(): List<SplitScreenCompanionActivity> {
        // Lifecycle monitor access is main-thread-only.
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        return listOf(Stage.CREATED, Stage.STARTED, Stage.RESUMED, Stage.PAUSED, Stage.STOPPED)
            .flatMap { monitor.getActivitiesInStage(it) }
            .filterIsInstance<SplitScreenCompanionActivity>().distinct()
            .filterNot { it.isFinishing || it.isDestroyed }
    }

    private fun await(description: String, predicate: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 20_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (predicate()) return
            SystemClock.sleep(100)
        }
        throw AssertionError(description)
    }

    /** Require real Field Notes pixels, not just a valid Surface or submit counter. */
    private fun requireVisibleFrame(scenario: ActivityScenario<MainActivity>) {
        await("Split-screen viewport did not produce visible Field Notes pixels") {
            val done = CountDownLatch(1)
            val valid = AtomicBoolean(false)
            scenario.onActivity { activity ->
                val viewport = activity.studioViewport
                if (viewport == null || !viewport.holder.surface.isValid ||
                    viewport.submittedFrameCount == 0L || viewport.screenPreparationPending ||
                    viewport.screenPreparationFailed || !viewport.demoScreenActive) {
                    done.countDown()
                } else {
                    val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
                    PixelCopy.request(viewport, bitmap, { result ->
                        try {
                            if (result == PixelCopy.SUCCESS) {
                                val pixels = IntArray(256 * 256)
                                bitmap.getPixels(pixels, 0, 256, 0, 0, 256, 256)
                                var paper = 0
                                var forest = 0
                                for (pixel in pixels) {
                                    val r = Color.red(pixel); val g = Color.green(pixel); val b = Color.blue(pixel)
                                    if (r > 145 && g > 140 && b > 115 && r >= g && g >= b && r-b < 65) paper++
                                    if (g > 45 && g > 1.22*r && g > 1.06*b) forest++
                                }
                                valid.set(paper > 120 && forest > 80)
                            }
                        } finally { bitmap.recycle(); done.countDown() }
                    }, Handler(Looper.getMainLooper()))
                }
            }
            assertTrue("PixelCopy callback did not retire", done.await(3, TimeUnit.SECONDS))
            valid.get()
        }
    }

    @Test fun actualAdjacentTaskRetainsProjectAndVisibleFrame() {
        val context = instrumentation.targetContext
        val intent = Intent(context, MainActivity::class.java)
            .putExtra("studio_test_project", "test-" + UUID.randomUUID())
        val folder = File(context.cacheDir, "split-screen-evidence").apply { mkdirs() }
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            try {
                requireVisibleFrame(scenario)
                lateinit var expected: ProjectDocument
                lateinit var fullBounds: Rect
                var fullViewport = 0 to 0
                scenario.onActivity { activity ->
                    assertFalse("Expected fullscreen starting state", activity.isInMultiWindowMode)
                    activity.selectDevice(StudioDevice.TABLET)
                    activity.selectComposition(StudioComposition.HERO)
                    expected = requireNotNull(activity.activeDocument)
                    fullBounds = Rect(activity.windowManager.currentWindowMetrics.bounds)
                    fullViewport = requireNotNull(activity.studioViewport).let { it.width to it.height }
                }
                ProjectStore.get(context).flush(expected.projectId).get(15, TimeUnit.SECONDS).getOrThrow()
                requireVisibleFrame(scenario)
                scenario.onActivity { activity ->
                    activity.startActivity(Intent(activity, SplitScreenCompanionActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT))
                }
                lateinit var splitBounds: Rect
                lateinit var adjacentBounds: Rect
                await("Adjacent launch did not enter actual nonoverlapping multi-window mode") {
                    var ready = false
                    scenario.onActivity { activity ->
                        val companion = companions().singleOrNull()
                        if (activity.isInMultiWindowMode && companion?.isInMultiWindowMode == true) {
                            val editor = Rect(activity.windowManager.currentWindowMetrics.bounds)
                            val other = Rect(companion.windowManager.currentWindowMetrics.bounds)
                            if (!editor.isEmpty && !other.isEmpty && !Rect.intersects(editor, other) &&
                                fullBounds.contains(editor) && fullBounds.contains(other) && editor != fullBounds) {
                                splitBounds = editor
                                adjacentBounds = other
                                ready = activity.activeDocument == expected
                            }
                        }
                    }
                    ready
                }
                requireVisibleFrame(scenario)
                var splitViewport = 0 to 0
                scenario.onActivity { activity ->
                    assertTrue(activity.isInMultiWindowMode)
                    assertEquals(expected, activity.activeDocument)
                    val viewport = requireNotNull(activity.studioViewport)
                    assertEquals(expected.scene.studioRig, viewport.displayedStudioRig)
                    assertEquals(1, viewport.engineOpenCount)
                    splitViewport = viewport.width to viewport.height
                    assertNotEquals("Viewport must respond to the real window resize", fullViewport, splitViewport)
                }
                val screenshot = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
                try {
                    File(folder, "split-screen.png").outputStream().use {
                        assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                } finally { screenshot.recycle() }
                instrumentation.runOnMainSync { companions().forEach { it.finishAndRemoveTask() } }
                await("Editor failed to return to fullscreen with the same project") {
                    var ready = false
                    scenario.onActivity { activity ->
                        ready = !activity.isInMultiWindowMode && activity.activeDocument == expected &&
                            activity.windowManager.currentWindowMetrics.bounds == fullBounds
                    }
                    ready
                }
                requireVisibleFrame(scenario)
                fun rect(value: Rect) = JSONArray().put(value.left).put(value.top).put(value.right).put(value.bottom)
                fun dimensions(value: Pair<Int, Int>) = JSONArray().put(value.first).put(value.second)
                File(folder, "split-screen.json").writeText(JSONObject()
                    .put("multi_window", true).put("full", rect(fullBounds))
                    .put("editor", rect(splitBounds)).put("companion", rect(adjacentBounds))
                    .put("full_viewport", dimensions(fullViewport)).put("split_viewport", dimensions(splitViewport))
                    .put("restored", true).toString(2))
            } finally {
                instrumentation.runOnMainSync { companions().forEach { it.finishAndRemoveTask() } }
            }
        }
    }
}
