package com.androidmocks.app

import android.graphics.ImageFormat
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import androidx.annotation.RequiresApi
import com.androidmocks.model.RecordingDecodeOrder
import java.io.InterruptedIOException

/** Tight, owned YUV420 planes. No codec Image, ByteBuffer or native reference
 * escapes. Color conversion and display rotation are deliberately separate.
 */
internal class RecordingYuvFrame private constructor(
    val ptsUs: Long, val width: Int, val height: Int, val rotation: Int,
    val colorStandard: Int?, val colorRange: Int?, val colorTransfer: Int?,
    private val y: ByteArray, private val u: ByteArray, private val v: ByteArray,
) {
    fun luma(x: Int,yPos: Int): Int = sample(y,width,height,x,yPos)
    fun chromaU(x: Int,yPos: Int): Int = sample(u,width/2,height/2,x,yPos)
    fun chromaV(x: Int,yPos: Int): Int = sample(v,width/2,height/2,x,yPos)

    private fun sample(plane: ByteArray,w: Int,h: Int,x: Int,y: Int): Int {
        require(x in 0 until w && y in 0 until h)
        return plane[y*w+x].toInt() and 255
    }

    companion object {
        fun copy(image: Image, ptsUs: Long, info: RecordingImport.Inspection,
                 format: MediaFormat): RecordingYuvFrame {
            require(image.format == ImageFormat.YUV_420_888 && image.planes.size == 3)
            val crop=image.cropRect
            require(crop.left>=0 && crop.top>=0 && crop.right<=image.width && crop.bottom<=image.height)
            val w=crop.width()
            val h=crop.height()
            require(w==info.width && h==info.height && w>0 && h>0)
            require(listOf(crop.left,crop.top,w,h).all { it%2==0 }) {
                "Odd YUV crop unsupported"
            }
            fun field(key: String): Int? =
                if(format.containsKey(key)) format.getInteger(key) else null
            val standard=field(MediaFormat.KEY_COLOR_STANDARD)
            val range=field(MediaFormat.KEY_COLOR_RANGE)
            val transfer=field(MediaFormat.KEY_COLOR_TRANSFER)
            require(transfer==null || transfer==0 || transfer==MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            require(standard!=MediaFormat.COLOR_STANDARD_BT2020 &&
                !format.containsKey(MediaFormat.KEY_HDR_STATIC_INFO))
            fun copyPlane(index: Int,scale: Int): ByteArray {
                val plane=image.planes[index]
                val buf=plane.buffer.duplicate()
                val row=plane.rowStride
                val pixel=plane.pixelStride
                require(row>0 && pixel>0)
                val pw=w/scale
                val ph=h/scale
                require((crop.left/scale+pw-1L)*pixel<row) {
                    "YUV row stride cannot contain visible crop"
                }
                val first=buf.position().toLong()+(crop.top/scale).toLong()*row+
                    (crop.left/scale).toLong()*pixel
                val last=first+(ph-1L)*row+(pw-1L)*pixel
                require(last>=first && first>=buf.position() && last<buf.limit()) {
                    "YUV plane exceeds accessible bounds"
                }
                val bytes=ByteArray(Math.multiplyExact(pw,ph))
                for (r in 0 until ph) for (c in 0 until pw)
                    bytes[r*pw+c]=buf.get((first+r.toLong()*row+c.toLong()*pixel).toInt())
                return bytes
            }
            return RecordingYuvFrame(ptsUs,w,h,info.rotation,standard,range,transfer,
                copyPlane(0,1),copyPlane(1,2),copyPlane(2,2))
        }
    }
}

/** Synchronous owner-thread byte-buffer decoder for the initial API29+ subset.
 * Caller holds PinnedRecording through the entire call. Consume each owned
 * frame synchronously; do not accumulate frames. No Surface/GL sharing.
 */
@RequiresApi(29)
internal object RecordingDecoder {
    private const val POLL_US=10_000L
    private const val STALL_MS=30_000L

    fun decode(source: ProjectStore.PinnedRecording, cancelled: () -> Boolean = { false },
               consume: (RecordingYuvFrame) -> Unit) {
        active(cancelled)
        val extractor=MediaExtractor()
        var codec: MediaCodec?=null
        var started=false
        var unsafe=false
        var primary: Throwable?=null
        try {
            val info=source.inspection
            extractor.setDataSource(source.file.absolutePath)
            val format=extractor.getTrackFormat(info.trackIndex)
            require(format.getString(MediaFormat.KEY_MIME)==MediaFormat.MIMETYPE_VIDEO_AVC)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            // Decode coded pixels; apply display rotation exactly once later.
            format.setInteger(MediaFormat.KEY_ROTATION,0)
            extractor.selectTrack(info.trackIndex)
            val decoder=MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec=decoder
            decoder.configure(format,null,null,0)
            decoder.start()
            started=true
            val order=RecordingDecodeOrder(info.timeline)
            val bufferInfo=MediaCodec.BufferInfo()
            var inputEnded=false
            var outputEnded=false
            var queued=0
            var progress=SystemClock.elapsedRealtime()
            while(!outputEnded) {
                active(cancelled)
                check(SystemClock.elapsedRealtime()-progress < STALL_MS) { "Recording decoder stalled" }
                if(!inputEnded) {
                    val inputIndex=decoder.dequeueInputBuffer(POLL_US)
                    if(inputIndex>=0) {
                        val input=checkNotNull(decoder.getInputBuffer(inputIndex))
                        input.clear()
                        if(extractor.sampleTrackIndex<0) {
                            check(queued==info.timeline.sampleCount)
                            decoder.queueInputBuffer(inputIndex,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded=true
                        } else {
                            check(extractor.sampleTrackIndex==info.trackIndex)
                            check(queued<info.timeline.sampleCount)
                            val size=extractor.sampleSize
                            require(size in 1..input.remaining().toLong())
                            val read=extractor.readSampleData(input,0)
                            check(read.toLong()==size)
                            val flags=extractor.sampleFlags
                            require(flags and (MediaExtractor.SAMPLE_FLAG_ENCRYPTED or
                                MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME)==0)
                            decoder.queueInputBuffer(inputIndex,0,read,extractor.sampleTime,0)
                            queued++
                            extractor.advance()
                        }
                        progress=SystemClock.elapsedRealtime()
                    }
                }
                when(val output=decoder.dequeueOutputBuffer(bufferInfo,POLL_US)) {
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                    MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit
                    else -> {
                        check(output>=0) { "Unexpected decoder output status $output" }
                        // Never retain a codec-owned Image while running the renderer.
                        var frame: RecordingYuvFrame?=null
                        var frameFailure: Exception?=null
                        try {
                            val config=bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG!=0
                            if(bufferInfo.size>0 && !config) {
                                order.accept(bufferInfo.presentationTimeUs)
                                val image=checkNotNull(decoder.getOutputImage(output))
                                try {
                                    frame=RecordingYuvFrame.copy(image,bufferInfo.presentationTimeUs,
                                        info,decoder.getOutputFormat(output))
                                } catch(failure: Error) {
                                    unsafe=true
                                    throw failure
                                } catch(failure: VideoNativeOwnershipFailure) {
                                    unsafe=true
                                    throw failure
                                } catch(failure: Exception) {
                                    frameFailure=failure
                                    throw failure
                                } finally {
                                    if(!unsafe) retire("decoded image",frameFailure) { image.close() }
                                }
                            }
                        } catch(failure: Error) {
                            unsafe=true
                            throw failure
                        } catch(failure: VideoNativeOwnershipFailure) {
                            unsafe=true
                            throw failure
                        } catch(failure: Exception) {
                            frameFailure=failure
                            throw failure
                        } finally {
                            if(!unsafe) retire("decoder output buffer",frameFailure) {
                                decoder.releaseOutputBuffer(output,false)
                            }
                        }
                        outputEnded=bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0
                        active(cancelled)
                        frame?.let(consume)
                        // Time spent in synchronous rendering is not a decoder stall.
                        progress=SystemClock.elapsedRealtime()
                    }
                }
            }
            check(inputEnded)
            order.finish()
            active(cancelled)
        } catch(failure: Throwable) {
            primary=failure
            if(failure is Error || failure is VideoNativeOwnershipFailure || failure is NativeCleanupFailure) unsafe=true
            throw failure
        } finally {
            if(!unsafe) {
                codec?.let { decoder ->
                    if(started) retire("recording codec stop",primary) { decoder.stop() }
                    retire("recording codec release",primary) { decoder.release() }
                }
                retire("recording extractor",primary) { extractor.release() }
            }
        }
    }

    private fun active(cancelled: () -> Boolean) {
        if(cancelled() || Thread.currentThread().isInterrupted)
            throw InterruptedIOException("Recording decode cancelled")
    }

    private inline fun retire(slot: String,primary: Throwable?, action: () -> Unit) {
        try { action() } catch(failure: Throwable) {
            val fatal=VideoNativeOwnershipFailure("Uncertain retirement: $slot",failure)
            primary?.let { if(it!==failure) fatal.addSuppressed(it) }
            throw fatal
        }
    }
}
