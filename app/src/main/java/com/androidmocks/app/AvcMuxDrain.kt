package com.androidmocks.app

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import com.androidmocks.model.VideoRate
import com.androidmocks.model.VideoSampleOrder
import java.io.File
import java.io.InterruptedIOException

/**
 * One drain-worker owns the muxer and all codec output buffers.
 * The caller owns the started codec and its input surface, supplies frames
 * concurrently, and must join this worker before stopping/releasing the codec.
 * Output is a private, unpublished staging file. Never publish after failure.
 * The deadline bounds polling, not arbitrary blocked native calls.
 */
internal object AvcMuxDrain {
    fun drain(codec: MediaCodec, output: File, width: Int, height: Int,
              rate: VideoRate, durationUs: Long, originUs: Long, timeoutMs: Long,
              cancelled: () -> Boolean = { false },
              beforeSampleWrite:(Long,Long)->Unit={_,_->},
              beforeFinalize:()->Unit={},
              sampleWritten: (Long, Long) -> Unit = { _, _ -> }): Long {
        require(width > 0 && height > 0 && originUs > 0 && timeoutMs in 1..1_800_000L)
        val order = VideoSampleOrder(durationUs, rate, originUs)
        check(!output.exists()) { "Refusing to overwrite staged video" }
        val start = SystemClock.elapsedRealtime()
        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        var stopAttempted = false
        var primary: Throwable? = null
        try {
            val info = MediaCodec.BufferInfo()
            var track = -1
            while (true) {
                if (cancelled() || Thread.currentThread().isInterrupted)
                    throw InterruptedIOException("AVC drain cancelled")
                check(SystemClock.elapsedRealtime() - start < timeoutMs) { "AVC drain deadline exceeded" }
                val index = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    index == MediaCodec.INFO_TRY_AGAIN_LATER -> continue
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        check(!started) { "Unexpected second AVC format change" }
                        val format = codec.outputFormat
                        check(format.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_VIDEO_AVC)
                        check(format.getInteger(MediaFormat.KEY_WIDTH) == width &&
                            format.getInteger(MediaFormat.KEY_HEIGHT) == height) { "Codec changed output size" }
                        track = muxer.addTrack(format)
                        muxer.start()
                        started = true
                    }
                    index == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> continue
                    index >= 0 -> {
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        try {
                            check(info.size >= 0 && info.offset >= 0)
                            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                check(started)
                                check(info.flags and MediaCodec.BUFFER_FLAG_PARTIAL_FRAME == 0) {
                                    "Partial AVC access unit unsupported"
                                }
                                if (order.count == 0L) check(info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0) {
                                    "First access unit must be a key frame"
                                }
                                val frame = order.count
                                order.accept(info.presentationTimeUs)
                                val bytes = requireNotNull(codec.getOutputBuffer(index))
                                check(info.offset.toLong() + info.size <= bytes.capacity())
                                bytes.position(info.offset)
                                bytes.limit(info.offset + info.size)
                                val adjusted = MediaCodec.BufferInfo().apply {
                                    set(info.offset, info.size, info.presentationTimeUs - originUs, info.flags)
                                }
                                beforeSampleWrite(frame,info.presentationTimeUs)
                                muxer.writeSampleData(track, bytes, adjusted)
                                sampleWritten(frame, info.presentationTimeUs)
                            }
                        } finally {
                            codec.releaseOutputBuffer(index, false)
                        }
                        if (eos) break
                    }
                    else -> error("Unexpected codec output status: $index")
                }
            }
            order.finish()
            check(started)
            if (cancelled() || Thread.currentThread().isInterrupted)
                throw InterruptedIOException("AVC drain cancelled")
            // Failure here models a finalization-boundary write error. The
            // worker still retires its owned muxer; the private stage is discarded.
            beforeFinalize()
            stopAttempted = true
            muxer.stop()
            return order.count
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            // Only this worker touches the muxer. Never retry an uncertain stop.
            // Even on a failed job, release resources; the stage is not publishable.
            var cleanupFailure: Throwable? = null
            if (started && !stopAttempted) {
                try { muxer.stop() } catch (failure: Throwable) { cleanupFailure = failure }
            }
            try { muxer.release() } catch (failure: Throwable) {
                if (cleanupFailure == null) cleanupFailure = failure
                else if (cleanupFailure !== failure) cleanupFailure.addSuppressed(failure)
            }
            cleanupFailure?.let { failure ->
                val original = primary
                if (original == null) throw failure
                if (original !== failure) original.addSuppressed(failure)
            }
        }
    }
}
