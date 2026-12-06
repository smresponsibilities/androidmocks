package com.androidmocks.app

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import com.androidmocks.model.Scene
import com.androidmocks.model.VideoExportPlan
import com.androidmocks.model.VideoJobState
import com.androidmocks.model.VideoOutput
import com.androidmocks.model.VideoStage
import java.io.InterruptedIOException
import java.util.UUID
import java.util.concurrent.Executors

/** Activity-retained controller. Worker captures only application context,
 * immutable scene and read-only prepared pixels, never a View or Activity.
 */
internal class VideoExportRetainer {
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var gate: VideoCommitGate? = null
    private var disposed = false
    var busy by mutableStateOf(false)
        private set
    var state by mutableStateOf<VideoJobState?>(null)
        private set
    var cancelling by mutableStateOf(false)
        private set
    var message by mutableIntStateOf(0)
        private set

    @RequiresApi(Build.VERSION_CODES.Q)
    fun start(context: Context, scene: Scene, output: VideoOutput, pixels: ScreenPixels?) {
        check(Looper.myLooper() == Looper.getMainLooper())
        check(!disposed && !busy)
        val app = context.applicationContext
        val job = VideoCommitGate()
        gate = job
        busy = true
        cancelling = false
        message = 0
        state = VideoJobState.create(output.rate.frameCount(requireNotNull(scene.motion).durationUs))
        worker.execute {
            var current = stateFor(scene,output)
            var resultMessage = R.string.video_failed
            var published = false
            var cleanupWarning = false
            fun update(value: VideoJobState) {
                current = value
                handler.post { if (gate === job) state = value }
            }
            try {
                val snapshot = pixels?.let { FrozenVideoScreen.freeze(it.width,it.height,it.rgba) }
                val plan = VideoExportPlan(scene,output,snapshot?.sha256)
                val staged = RouteAVideoEncoder.encode(app,plan,snapshot,
                    cancelled = job::isCancelled, progress = ::update)
                var stageFailure: Throwable? = null
                try {
                    if (!job.beginPublication()) throw InterruptedIOException("Video export cancelled")
                    update(staged.state.publish())
                    GalleryVideoPublication.publish(app.contentResolver,staged.file,staged.report.identity,
                        "AndroidMocks-${UUID.randomUUID()}.mp4")
                    published = true
                    update(current.published())
                    resultMessage = R.string.video_saved
                } catch (failure: Throwable) {
                    stageFailure = failure
                    throw failure
                } finally {
                    try { staged.close() } catch (cleanup: Exception) {
                        if (!published) {
                            val original = stageFailure
                            if (original == null) throw cleanup
                            if (original !== cleanup) original.addSuppressed(cleanup)
                        } else {
                            cleanupWarning = true
                            android.util.Log.e("VideoExport","Published; private stage cleanup failed",cleanup)
                        }
                    }
                }
            } catch (failure: Exception) {
                if (failure is NativeCleanupFailure || failure is VideoNativeOwnershipFailure) throw failure
                if (!published) {
                    val cleanCancel = job.isCancelled() && current.canCancel &&
                        failure is InterruptedIOException && failure.suppressed.isEmpty()
                    update(if (cleanCancel) current.cancel() else current.fail())
                    resultMessage = if (cleanCancel) R.string.video_cancelled else R.string.video_failed
                    if (!cleanCancel) android.util.Log.e("VideoExport","Video export failed",failure)
                }
            } finally {
                job.finish()
                val finalMessage = if (cleanupWarning) R.string.video_saved_cleanup else resultMessage
                handler.post {
                    if (gate === job) {
                        message = finalMessage
                        busy = false
                        cancelling = false
                        gate = null
                    }
                }
            }
        }
    }

    private fun stateFor(scene: Scene, output: VideoOutput) =
        VideoJobState.create(output.rate.frameCount(requireNotNull(scene.motion).durationUs))

    fun cancel() {
        if (gate?.cancel() == true) cancelling = true
    }

    fun dismissResult() { if (!busy) message = 0 }

    fun dispose() {
        disposed = true
        cancel()
        // Let owned resources retire; no shutdownNow race with native rendering.
        worker.shutdown()
    }
}
