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
        val initial=stateFor(scene,output)
        startJob(context,initial) { app,job,update ->
            val snapshot=pixels?.let { FrozenVideoScreen.freeze(it.width,it.height,it.rgba) }
            RouteAVideoEncoder.encode(app,VideoExportPlan(scene,output,snapshot?.sha256),snapshot,
                cancelled=job::isCancelled,progress=update)
        }
    }

    /** Ownership of imported transfers only when startJob accepts the worker. */
    @RequiresApi(Build.VERSION_CODES.Q)
    fun startRecording(context: Context,snapshot: RecordingExportPlan,
                       imported: ProjectStore.ImportedRecording) {
        require(imported.media.copy(trimStartUs=snapshot.media.trimStartUs,
            trimEndUs=snapshot.media.trimEndUs)==snapshot.media)
        startJob(context,VideoJobState.create(snapshot.video.frameCount)) { app,job,update ->
            var source: ProjectStore.PinnedRecording?=null
            var unsafe=false
            try {
                if(job.isCancelled()) throw InterruptedIOException("Recording export cancelled")
                source=try { ProjectStore.get(app).pinRecording(snapshot.media).get() }
                    catch(failure: java.util.concurrent.ExecutionException) { throw failure.cause ?: failure }
                RouteAVideoEncoder.encodeRecording(app,snapshot,source,
                    cancelled=job::isCancelled,progress=update)
            } catch(failure: Throwable) {
                unsafe=failure is Error || failure is NativeCleanupFailure || failure is VideoNativeOwnershipFailure
                throw failure
            } finally {
                // A fatal native failure must retain source leases until process exit.
                if(!unsafe) {
                    try { source?.close() } finally { imported.close() }
                }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun startJob(context: Context, initial: VideoJobState,
                         encode: (Context,VideoCommitGate,(VideoJobState)->Unit)->StagedVideo) {
        check(Looper.myLooper() == Looper.getMainLooper())
        check(!disposed && !busy)
        val app = context.applicationContext
        val job = VideoCommitGate()
        gate = job
        busy = true
        cancelling = false
        message = 0
        state = initial
        worker.execute {
            var current = initial
            var fatal=false
            var lastPost=0L
            var resultMessage = R.string.video_failed
            var published = false
            var cleanupWarning = false
            fun update(value: VideoJobState) {
                val now=android.os.SystemClock.elapsedRealtime()
                val stageChanged=current.stage!=value.stage
                current = value
                if(stageChanged || now-lastPost>=100 || value.submitted==value.totalFrames) {
                    lastPost=now
                    handler.post { if (gate === job) state = value }
                }
            }
            try {
                val staged = encode(app,job,::update)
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
                if (failure is NativeCleanupFailure || failure is VideoNativeOwnershipFailure) {
                    fatal=true
                    throw failure
                }
                if (!published) {
                    val cleanCancel = job.isCancelled() && current.canCancel &&
                        failure is InterruptedIOException && failure.suppressed.isEmpty()
                    update(if (cleanCancel) current.cancel() else current.fail())
                    resultMessage = if (cleanCancel) R.string.video_cancelled else R.string.video_failed
                    if (!cleanCancel) android.util.Log.e("VideoExport","Video export failed",failure)
                }
            } catch(failure: Error) {
                fatal=true
                throw failure
            } finally {
                if(!fatal) {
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
