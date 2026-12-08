package com.androidmocks.app

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.androidmocks.model.Scene
import com.androidmocks.model.StillCrop
import com.google.android.filament.Filament
import com.google.android.filament.gltfio.Gltfio
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Immutable original viewport geometry, independent of a later window resize. */
internal data class BatchCaptureSpec(val scene: Scene, val crop: StillCrop) {
    val rig = scene.studioRig ?: scene.device.homeRig()
    val exportRig = crop.exportRig(rig)
}

/** Retained by the Activity, but the job owns only application context, immutable
 * inputs and one worker-confined offscreen engine. No View or Activity retained.
 * Temporary picker grants are in-process only; process death is not resumable.
 */
internal class BatchExportRetainer {
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var gate: BatchCommitGate? = null
    private var disposed = false
    var busy by mutableStateOf(false)
        private set
    var completed by mutableIntStateOf(0)
        private set
    var total by mutableIntStateOf(0)
        private set
    var cancelling by mutableStateOf(false)
        private set
    var message by mutableIntStateOf(0)
    var stem: String? = null
        private set

    @RequiresApi(29)
    fun start(context: Context, uris: List<Uri>, options: MainActivity.BatchOptions,
              fit: ScreenFit, spec: BatchCaptureSpec,
              afterCommit: (Int, BatchCommitGate) -> Unit) {
        check(Looper.myLooper() == Looper.getMainLooper())
        check(!disposed && !busy)
        require(uris.size in 1..10 && uris.all { it.scheme == "content" })
        val inputs = uris.toList()
        val app = context.applicationContext
        val job = BatchCommitGate(inputs.size)
        val prefix = "AndroidMocks-Batch-${UUID.randomUUID()}"
        gate = job
        stem = prefix
        completed = 0
        total = inputs.size
        cancelling = false
        message = 0
        busy = true
        worker.execute {
            var session: RenderSession? = null
            var fatal = false
            var failed = false
            try {
                if (!job.isCancelled()) {
                    val scene = spec.scene
                    val model = app.assets.open(scene.device.assetName).use { it.readBytes() }
                    val probe = app.assets.open("studio-reflections.amibl").use { it.readBytes() }
                    Filament.init()
                    Gltfio.init()
                    val render = RenderSession.open(ByteBuffer.wrap(model), probe).also { session = it }
                    render.studioDevice = scene.device
                    render.background(scene.background, scene.customBackgroundRgb)
                    render.lighting(scene.lighting, scene.lightAim)
                    render.contactShadows(scene.contactShadows, scene.shadowPlacement)
                    render.resize(spec.crop.previewWidth, spec.crop.previewHeight)
                    render.focus(scene.focus, scene.focusDistanceMeters)
                    render.finish(scene.finish)
                    render.glare(scene.glare)
                    val store = ProjectStore.get(app)
                    val size = spec.crop.output
                    val transparent = options.play == null && options.format.allowsTransparency(options.transparent)
                    for ((index, uri) in inputs.withIndex()) {
                        if (job.isCancelled()) break
                        val screen = store.importPhoto(uri).get().use { imported ->
                            val bitmap = imported.takeBitmap()
                            try { screenPixels(bitmap, scene.device, fit) } finally { bitmap.recycle() }
                        }
                        if (job.isCancelled()) break
                        render.setScreen(screen)
                        val done = CountDownLatch(1)
                        var pixels: ByteBuffer? = null
                        render.captureStill(spec.rig, spec.crop.previewWidth, spec.crop.previewHeight,
                            size, transparent, spec.exportRig) { buffer ->
                            pixels = buffer
                            done.countDown()
                        }
                        check(done.await(15, TimeUnit.SECONDS)) { "Batch readback callback timed out" }
                        if (job.isCancelled()) break
                        val bytes = StillPng.encode(size, requireNotNull(pixels), options.format,
                            requireOpaque = options.play != null)
                        if (!job.beginPublication(index)) break
                        try {
                            StillPng.writeGallery(app, "$prefix-${index + 1}.${options.format.extension}", bytes, options.format)
                        } catch (failure: Throwable) {
                            job.failPublication(index)
                            throw failure
                        }
                        val count = job.completePublication(index)
                        handler.post { if (gate === job) completed = count }
                        // Test-only observer on this worker; production uses a no-op.
                        // No new item is admitted until the observer returns.
                        afterCommit(count, job)
                    }
                }
            } catch (failure: Exception) {
                if (failure is NativeCleanupFailure) {
                    fatal = true
                    throw failure
                }
                failed = true
                Log.e("BatchExport", "Batch export failed", failure)
            } catch (failure: Error) {
                fatal = true
                throw failure
            } finally {
                if (!fatal) {
                    // A native teardown failure must escape, never report success.
                    session?.close()
                    val count = job.finish()
                    val result = when {
                        failed -> R.string.batch_still_failed
                        count == inputs.size -> R.string.batch_still_complete
                        job.isCancelled() -> R.string.batch_still_cancelled
                        else -> R.string.batch_still_failed
                    }
                    handler.post {
                        if (gate === job) {
                            completed = count
                            message = result
                            busy = false
                            cancelling = false
                            gate = null
                        }
                    }
                }
            }
        }
    }

    fun cancel() {
        if (gate?.cancel() == true) cancelling = true
    }

    fun dispose() {
        disposed = true
        cancel()
        // Never interrupt a native owner or cancel a Future that owns a media pin.
        worker.shutdown()
    }
}
