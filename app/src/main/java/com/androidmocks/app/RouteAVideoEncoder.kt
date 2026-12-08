package com.androidmocks.app

import android.content.Context
import android.media.MediaCodec
import android.os.SystemClock
import android.os.Build
import androidx.annotation.RequiresApi
import com.androidmocks.model.RecordingOutputSchedule
import android.view.Surface
import com.androidmocks.model.VideoExportPlan
import com.androidmocks.model.VideoJobState
import java.io.File
import java.io.InterruptedIOException
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Must escape the normal export-error handler: native ownership is uncertain. */
internal class VideoNativeOwnershipFailure(message: String, cause: Throwable? = null) :
    IllegalStateException(message, cause)

/** Exclusive private stage, returned only after all native resources have retired
 * and container/byte verification passed. The caller must close it after publication.
 * No Activity or codec/surface reference is retained.
 */
internal class StagedVideo internal constructor(
    private val directory: File,
    val file: File,
    val report: StagedAvcVerifier.Report,
    val codec: AvcCandidate,
    val state: VideoJobState,
) : AutoCloseable {
    override fun close() {
        check(!file.exists() || file.delete()) { "Cannot delete private staged video" }
        check(!directory.exists() || directory.delete()) { "Cannot delete private video directory" }
    }
}

/** Synchronous worker-only Route A. The renderer and input surface are exclusively
 * owned on this thread; the concurrent drain owns output buffers and muxer.
 * Cancellation is cooperative: neither the polling deadline nor Java interruption
 * promises to break a blocked vendor JNI call. No fallback or dropped-frame retry.
 */
internal object RouteAVideoEncoder {
    private const val DRAIN_TIMEOUT_MS = 1_800_000L
    private const val JOIN_TIMEOUT_MS = 60_000L

    fun encode(context: Context, plan: VideoExportPlan, screen: FrozenVideoScreen?,
               cancelled: () -> Boolean = { false },
               progress: (VideoJobState) -> Unit = {}): StagedVideo =
        encodeInternal(context,plan,screen,null,cancelled,progress)

    /** Per-export fault probe; production and test use the identical private staging path.
     * No shared test switch or codec replacement.
     */
    internal fun encodeWithMuxProbe(context: Context, plan: VideoExportPlan,
        beforeSampleWrite:(Long,Long)->Unit,
        beforeFinalize:()->Unit,
        progress:(VideoJobState)->Unit):StagedVideo =
        encodeInternal(context,plan,null,null,{false},progress,beforeSampleWrite,beforeFinalize)

    /** Caller retains the verified source lease until both decoder and encoder
     * have retired. On uncertain native ownership the caller must fail fatally,
     * not close a lease that could still protect active native file reads.
     */
    @RequiresApi(29)
    fun encodeRecording(context: Context, snapshot: RecordingExportPlan,
                        source: ProjectStore.PinnedRecording,
                        cancelled: () -> Boolean = { false },
                        beforeSampleWrite:(Long,Long)->Unit={_,_->},
                        progress: (VideoJobState) -> Unit = {}): StagedVideo {
        checkActive(cancelled)
        require(snapshot.media==source.media) { "Pinned recording differs from export snapshot" }
        val trim=source.inspection.timeline.trim(snapshot.media.trimStartUs,snapshot.media.trimEndUs)
        require(trim.durationUs==snapshot.video.durationUs)
        return encodeInternal(context,snapshot.video,null,RecordingInput(snapshot,source),
            cancelled,progress,beforeSampleWrite)
    }

    private data class RecordingInput(val snapshot: RecordingExportPlan,
        val source: ProjectStore.PinnedRecording)

    private fun encodeInternal(context: Context, plan: VideoExportPlan, screen: FrozenVideoScreen?,
                               recording: RecordingInput?, cancelled: () -> Boolean,
                               progress: (VideoJobState) -> Unit,
                               beforeSampleWrite:(Long,Long)->Unit={_,_->},
                               beforeFinalize:()->Unit={}): StagedVideo {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "Video export requires Android 10 or later"
        }
        checkActive(cancelled)
        require(plan.screenSha256 == screen?.sha256)
        require(recording==null || (screen==null && recording.snapshot.video==plan))
        val candidate = AvcExportCapabilities.candidates(plan.output).firstOrNull()
            ?: error("No advertised AVC encoder for requested output")
        var state = VideoJobState.create(plan.frameCount)
        progress(state)
        checkActive(cancelled)
        ExportStorageBudget.requireAvailable(
            android.os.StatFs(context.cacheDir.absolutePath).availableBytes,
            plan.estimatedPayloadBytes
        )
        val directory = Files.createTempDirectory(context.cacheDir.toPath(), "video-export-").toFile()
        val file = File(directory, "stage.mp4")
        var keepStage = false
        var ownershipUncertain = false
        var primary: Throwable? = null
        try {
            val codec = MediaCodec.createByCodecName(candidate.name)
            var started = false
            var surface: Surface? = null
            var renderer: VideoSceneRenderer? = null
            var nativeUnsafe = false
            val abortDrain = AtomicBoolean(false)
            val drainFailure=java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
            var drainWorker: java.util.concurrent.ExecutorService? = null
            var encodingFailure: Throwable? = null
            val size = plan.output.size
            try {
                codec.configure(AvcExportCapabilities.format(plan.output), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val input = codec.createInputSurface().also { surface = it }
                codec.start()
                started = true
                val worker = Executors.newSingleThreadExecutor().also { drainWorker = it }
                // Do not let user cancellation stop the consumer while the producer
                // may still be blocked on a full input queue. Abort after producer retirement.
                val drain = worker.submit<Long> {
                    try {
                        AvcMuxDrain.drain(codec, file, size.width, size.height,
                            plan.output.rate, plan.durationUs, 1L, DRAIN_TIMEOUT_MS,
                            cancelled = { abortDrain.get() },beforeSampleWrite=beforeSampleWrite,
                            beforeFinalize=beforeFinalize)
                    } catch(failure:Throwable) {
                        drainFailure.compareAndSet(null,failure)
                        throw failure
                    }
                }
                checkActive(cancelled)
                val render = VideoSceneRenderer.open(context, plan, screen, input).also { renderer = it }
                state = state.start()
                progress(state)
                val producerCancelled={cancelled() || drainFailure.get()!=null}
                fun activeProducer() {
                    drainFailure.get()?.let {throw it}
                    checkActive(cancelled)
                    if (drain.isDone) {
                        awaitDrainResult(drain) // Propagate early consumer failure instead of submitting again.
                        error("AVC drain ended before producer EOS")
                    }
                }
                fun submit(index: Long) {
                    activeProducer()
                    render.renderFrame(index)
                    state = state.submittedFrame(index)
                    progress(state)
                }
                if(recording==null) {
                    for(index in 0 until plan.frameCount) submit(index)
                } else {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                        throw IllegalStateException("Recording export requires Android 10 or later")
                    }
                    val media=recording.snapshot.media
                    val trim=recording.source.inspection.timeline.trim(media.trimStartUs,media.trimEndUs)
                    val schedule=RecordingOutputSchedule(trim,plan.output.rate)
                    RecordingDecoder.decode(recording.source,producerCancelled) { frame ->
                        activeProducer()
                        val indices=schedule.accept(frame.ptsUs)
                        if(!indices.isEmpty()) {
                            val pixels=RecordingScreenPixels.fit(frame,plan.scene.device,
                                ScreenFit.valueOf(recording.snapshot.screenFit),producerCancelled)
                            activeProducer()
                            // Existing replacement flushes uploads and retires the previous
                            // texture before return. Reuse it for repeated output samples.
                            render.replaceRecordingScreen(pixels)
                            for(index in indices) submit(index)
                        }
                    }
                    schedule.finish()
                    check(state.submitted==plan.frameCount)
                }
                // Clear ownership before close: never retry a failed native teardown.
                renderer = null
                try { render.close() } catch (failure: Throwable) {
                    nativeUnsafe = true
                    throw VideoNativeOwnershipFailure("Video renderer teardown uncertain", failure)
                }
                checkActive(cancelled)
                codec.signalEndOfInputStream()
                check(awaitDrainResult(drain) == plan.frameCount)
                checkActive(cancelled)
            } catch (failure: Throwable) {
                val actual=if(failure is InterruptedIOException) drainFailure.get() ?: failure else failure
                encodingFailure = actual
                if (actual is NativeCleanupFailure || actual is VideoNativeOwnershipFailure || actual is Error)
                    nativeUnsafe = true
                throw actual
            } finally {
                var cleanup: Throwable? = null
                // Stop the producer before asking the drain to abort.
                if (!nativeUnsafe) renderer?.let { render ->
                    renderer = null
                    try { render.close() } catch (failure: Throwable) {
                        nativeUnsafe = true
                        cleanup = VideoNativeOwnershipFailure("Video renderer teardown uncertain", failure)
                    }
                }
                abortDrain.set(true)
                drainWorker?.let { worker ->
                    worker.shutdownNow()
                    if (!awaitRetirement(worker)) {
                        nativeUnsafe = true
                        val failure = VideoNativeOwnershipFailure("AVC drain did not retire; codec must not be released")
                        cleanup?.let(failure::addSuppressed)
                        cleanup = failure
                    }
                }
                if (!nativeUnsafe) {
                    try {
                        if (started) codec.stop()
                        codec.release()
                        surface?.release()
                    } catch (failure: Throwable) {
                        nativeUnsafe = true
                        val uncertain = VideoNativeOwnershipFailure("AVC codec teardown uncertain", failure)
                        cleanup?.let(uncertain::addSuppressed)
                        cleanup = uncertain
                    }
                }
                ownershipUncertain = nativeUnsafe
                cleanup?.let { failure ->
                    encodingFailure?.let { if (it !== failure) failure.addSuppressed(it) }
                    throw failure
                }
            }
            state = state.encoded()
            progress(state)
            val report = StagedAvcVerifier.verify(file, size.width, size.height,
                plan.output.rate, plan.durationUs, cancelled)
            checkActive(cancelled)
            state = state.verified(report.frameCount)
            progress(state)
            checkActive(cancelled)
            val result = StagedVideo(directory, file, report, candidate, state)
            keepStage = true
            return result
        } catch (failure: Throwable) {
            primary = failure
            if (failure is NativeCleanupFailure || failure is VideoNativeOwnershipFailure || failure is Error)
                ownershipUncertain = true
            throw failure
        } finally {
            if (!keepStage && !ownershipUncertain) {
                try {
                    check(!file.exists() || file.delete()) { "Cannot delete failed video stage" }
                    check(directory.delete()) { "Cannot delete failed video directory" }
                } catch (cleanup: Throwable) {
                    val original = primary
                    if (original == null) throw cleanup
                    if (original !== cleanup) original.addSuppressed(cleanup)
                }
            }
            // On uncertain native ownership preserve stage and handles, fail fatally;
            // never race a still-running drain or attempt another native cleanup.
        }
    }

    private fun awaitDrainResult(drain: java.util.concurrent.Future<Long>): Long {
        try {
            return drain.get(JOIN_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (failure: java.util.concurrent.ExecutionException) {
            val cause = failure.cause ?: throw failure
            // A consumer Error must not be downgraded to an ordinary export failure.
            throw cause
        }
    }

    private fun checkActive(cancelled: () -> Boolean) {
        if (cancelled() || Thread.currentThread().isInterrupted)
            throw InterruptedIOException("Video export cancelled")
    }

    private fun awaitRetirement(worker: java.util.concurrent.ExecutorService): Boolean {
        val deadline = SystemClock.elapsedRealtime() + JOIN_TIMEOUT_MS
        var interrupted = false
        try {
            while (true) {
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (remaining <= 0) return worker.isTerminated
                try { return worker.awaitTermination(remaining, TimeUnit.MILLISECONDS) }
                catch (_: InterruptedException) { interrupted = true }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }
}
