package com.androidmocks.app

import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.GLES20
import android.os.Process
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.filament.Engine
import com.google.android.filament.Filament
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Explicitly selected diagnostic methods in separate target processes; never run in production. */
@RunWith(AndroidJUnit4::class)
class EnginePipeDiscriminationTest {
    private val pipeKeys = listOf("pipe_goldfish", "pipe_goldfish_dprctd", "pipe_qemu")
    private val taskKeys = listOf("filament_driver", "shader_compiler", "hwui", "binder", "probe_worker", "other", "vanished")

    private fun taskCategory(name: String): String = when {
        name in setOf("FilamentDriver", "FilamentDriverT", "FEngine::loop") -> "filament_driver"
        name in setOf("ShaderCompiler", "ShaderCompilerS") -> "shader_compiler"
        name in setOf("RenderThread", "hwuiTask0", "hwuiTask1") -> "hwui"
        name.startsWith("Binder:") || name.startsWith("HwBinder:") -> "binder"
        name == "EglProbeWorker" -> "probe_worker"
        else -> "other"
    }

    private fun snapshot(file: File, cycle: Int, phase: String, started: Long): Int {
        val pipes = pipeKeys.associateWith { 0 }.toMutableMap()
        var total = 0
        var aggregate = 0
        for (fd in requireNotNull(File("/proc/self/fd").list())) {
            val target = try { Os.readlink("/proc/self/fd/$fd") }
            catch (e: ErrnoException) { if (e.errno == OsConstants.ENOENT) continue else throw e }
            total++
            if (target.startsWith("/dev/") && classifyDeviceTarget(target) == "emulator_pipe") {
                aggregate++
                val key = checkNotNull(classifyEmulatorPipeTarget(target))
                pipes[key] = pipes.getValue(key) + 1
            }
        }
        check(pipes.values.sum() == aggregate)
        val tasks = taskKeys.associateWith { 0 }.toMutableMap()
        val names = requireNotNull(File("/proc/self/task").list())
        for (tid in names) {
            val key = try { taskCategory(File("/proc/self/task/$tid/comm").readText().trim()) }
            catch (_: FileNotFoundException) { "vanished" }
            tasks[key] = tasks.getValue(key) + 1
        }
        check(tasks.values.sum() == names.size)
        val values = listOf(cycle, phase, Process.myPid(), SystemClock.elapsedRealtime() - started,
            total, aggregate) + pipeKeys.map { pipes.getValue(it) } +
            listOf(names.size) + taskKeys.map { tasks.getValue(it) }
        file.appendText(values.joinToString(",") + "\n")
        return total
    }

    private fun eglCheck(ok: Boolean, operation: String) {
        check(ok) { "$operation failed, EGL error 0x${EGL14.eglGetError().toString(16)}" }
    }

    /** Owns only this thread's EGL initialization reference, context and pbuffer. */
    private fun eglCycle(release: Boolean) {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        eglCheck(display != EGL14.EGL_NO_DISPLAY, "eglGetDisplay")
        val version = IntArray(2)
        eglCheck(EGL14.eglInitialize(display, version, 0, version, 1), "eglInitialize")
        eglCheck(EGL14.eglBindAPI(EGL14.EGL_OPENGL_ES_API), "eglBindAPI")
        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
        val count = IntArray(1)
        val attributes = intArrayOf(EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_NONE)
        eglCheck(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] == 1,
            "eglChooseConfig")
        val config = checkNotNull(configs[0])
        val context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        eglCheck(context != EGL14.EGL_NO_CONTEXT, "eglCreateContext")
        val surface = EGL14.eglCreatePbufferSurface(display, config,
            intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        eglCheck(surface != EGL14.EGL_NO_SURFACE, "eglCreatePbufferSurface")
        eglCheck(EGL14.eglMakeCurrent(display, surface, surface, context), "eglMakeCurrent")
        GLES20.glFinish()
        check(GLES20.glGetError() == GLES20.GL_NO_ERROR)
        eglCheck(EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE,
            EGL14.EGL_NO_CONTEXT), "eglMakeCurrent(unbind)")
        eglCheck(EGL14.eglDestroySurface(display, surface), "eglDestroySurface")
        eglCheck(EGL14.eglDestroyContext(display, context), "eglDestroyContext")
        eglCheck(EGL14.eglTerminate(display), "eglTerminate")
        if (release) eglCheck(EGL14.eglReleaseThread(), "eglReleaseThread")
        // A failed operation fails this isolated process's test; no blind cleanup cascade.
    }

    private fun engineCycle() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val engine = Engine.create(Engine.Backend.OPENGL)
            val lifetime = NativeSessionLifetime()
            lifetime.register(NativeSessionLifetime.Slot.ENGINE) { engine.destroy() }
            lifetime.register(NativeSessionLifetime.Slot.SYNCHRONIZE) { engine.flushAndWait() }
            lifetime.ready()
            lifetime.close()
            check(lifetime.state == NativeSessionLifetime.State.CLOSED)
        }
    }

    private fun joinedCycle(release: Boolean) {
        val task = FutureTask<Unit> { eglCycle(release) }
        val thread = Thread(task, "EglProbeWorker")
        thread.start()
        thread.join(8_000)
        check(!thread.isAlive) { "EGL worker did not exit" }
        task.get(1, TimeUnit.SECONDS)
    }

    private fun runProbe(mode: String, cycles: Int) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory = File(instrumentation.targetContext.cacheDir, "pipe-discrimination")
        check(!directory.exists() || directory.deleteRecursively())
        check(directory.mkdirs())
        val file = File(directory, "samples.csv")
        file.writeText("cycle,phase,pid,elapsed_ms,total_fd,emulator_pipe,pipe_goldfish,pipe_goldfish_dprctd,pipe_qemu,task_count,filament_driver,shader_compiler,hwui,binder,probe_worker,other,vanished\n")
        if (mode.startsWith("engine")) instrumentation.runOnMainSync { Filament.init() }
        val started = SystemClock.elapsedRealtime()
        val baseline = snapshot(file, 0, "baseline", started)
        val queue = LinkedBlockingQueue<FutureTask<Unit>>()
        // Reused thread remains alive across checkpoints, then exits before the tail.
        val sentinel = FutureTask<Unit> {}
        val worker = if (mode == "egl_reused") Thread({
            while (true) {
                val task = queue.take()
                if (task === sentinel) break
                task.run()
            }
        }, "EglProbeWorker").also { it.start() } else null
        try {
            for (cycle in 1..cycles) {
                check(SystemClock.elapsedRealtime() - started < 60_000) { "Probe time budget exhausted" }
                when (mode) {
                    "engine", "engine_plateau" -> engineCycle()
                    "egl_reused" -> {
                        val task = FutureTask<Unit> { eglCycle(false) }
                        queue.put(task)
                        task.get(8, TimeUnit.SECONDS)
                    }
                    "egl_joined" -> joinedCycle(false)
                    "egl_release" -> joinedCycle(true)
                    else -> error("Unknown probe mode")
                }
                instrumentation.waitForIdleSync()
                SystemClock.sleep(500)
                val total = snapshot(file, cycle, "cycle", started)
                check(total <= baseline + 40) { "Probe FD safety ceiling exceeded" }
                check(SystemClock.elapsedRealtime() - started < 60_000) { "Probe time budget exhausted" }
            }
        } finally {
            if (worker != null) {
                queue.put(sentinel)
                worker.join(8_000)
                check(!worker.isAlive) { "Reused EGL worker did not exit" }
            }
        }
        val tailStart = SystemClock.elapsedRealtime()
        SystemClock.sleep(5_000)
        val tailTotal = snapshot(file, cycles + 1, "tail", started)
        check(tailTotal <= baseline + 40)
        check(SystemClock.elapsedRealtime() - tailStart >= 5_000)
        File(directory, "completed.txt").writeText("$mode,${Process.myPid()},$cycles\n")
    }

    @Test fun engine() = runProbe("engine", 6)
    @Test fun eglReused() = runProbe("egl_reused", 10)
    @Test fun eglJoined() = runProbe("egl_joined", 10)
    @Test fun eglRelease() = runProbe("egl_release", 10)
    @Test fun enginePlateau() = runProbe("engine_plateau", 25)
}
