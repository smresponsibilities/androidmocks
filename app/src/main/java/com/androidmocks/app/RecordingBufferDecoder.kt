package com.androidmocks.app

import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import com.androidmocks.model.RecordingSamples
import java.io.IOException
import java.io.InterruptedIOException

/** Decode exact indexed samples without a Surface, renderer, or encoder. */
internal object RecordingBufferDecoder {
    private const val PREVIEW_EDGE = 2048
    private const val MAX_PIXELS = 4_194_304L

    private const val LOOP_EDGE = 384

    fun preview(extractor: MediaExtractor,track: Int,targetUs: Long,current: ()->Boolean): Bitmap =
        decode(extractor,track,listOf(targetUs),PREVIEW_EDGE,current).single()

    /** One decoder, no per-frame re-seek; maximum retained RGB pixels are
     * 48 * 384 * 384. A partial/canceled loop is never returned. */
    fun loop(extractor: MediaExtractor,track: Int,targets: List<Long>,current: ()->Boolean): List<Bitmap> {
        require(targets.size in 2..RecordingSamples.MAX_LOOP_FRAMES)
        return decode(extractor,track,targets,LOOP_EDGE,current)
    }

    private fun decode(extractor: MediaExtractor,track: Int,targets: List<Long>,edge: Int,
        current: ()->Boolean): List<Bitmap> {
        if (!current()) throw InterruptedIOException()
        require(targets.zipWithNext().all { (a,b) -> a<b })
        val targetUs = targets.first()
        val format = extractor.getTrackFormat(track)
        val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
        val rotation = value(format,MediaFormat.KEY_ROTATION)
        if (rotation !in setOf(0,90,180,270)) throw IOException("Unsupported recording rotation")
        // Let this converter apply the original display rotation exactly once.
        format.setInteger(MediaFormat.KEY_ROTATION,0)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        val codec = MediaCodec.createDecoderByType(mime)
        val frames = mutableMapOf<Long,Bitmap>()
        var complete = false
        try {
            extractor.selectTrack(track)
            // Decode from the original sync sample for short clips. Later samples use
            // Android's seek facility, but never decode from a future sync boundary.
            if (targetUs>5_000_000L) {
                extractor.seekTo(targetUs,MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                if (extractor.sampleTime !in 0..targetUs ||
                    extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC == 0) {
                    throw IOException("No preceding sync sample for selected frame")
                }
            }
            codec.configure(format,null,null,0)
            codec.start()
            receive(codec,extractor,format,targets.toSet(),rotation,edge,frames,current)
            if (!current()) throw InterruptedIOException()
            return targets.map(frames::getValue).also { complete = true }
        } finally {
            try { codec.release() }
            finally { if (!complete) frames.values.forEach(Bitmap::recycle) }
        }
    }

    private fun receive(codec: MediaCodec,extractor: MediaExtractor,inputFormat: MediaFormat,
        targets: Set<Long>,rotation: Int,edge: Int,frames: MutableMap<Long,Bitmap>,current: ()->Boolean) {
        val limit = SystemClock.elapsedRealtime()+12_000
        val info = MediaCodec.BufferInfo()
        var queued = 0
        var inputEnded = false
        while (current() && SystemClock.elapsedRealtime()<limit) {
            if (!inputEnded) {
                val slot = codec.dequeueInputBuffer(5_000)
                if (slot>=0) {
                    val time = extractor.sampleTime
                    if (time<0) {
                        codec.queueInputBuffer(slot,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputEnded = true
                    } else {
                        if (++queued>RecordingSamples.MAX_SAMPLES ||
                            extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0) {
                            throw IOException("Recording decode exceeded the sample limit")
                        }
                        val input = requireNotNull(codec.getInputBuffer(slot))
                        input.clear()
                        val bytes = extractor.readSampleData(input,0)
                        if (bytes !in 1..input.capacity()) throw IOException("Invalid compressed recording sample")
                        codec.queueInputBuffer(slot,0,bytes,time,0)
                        extractor.advance()
                    }
                }
            }
            val slot = codec.dequeueOutputBuffer(info,5_000)
            if (slot<0) continue
            try {
                val time = info.presentationTimeUs
                if (info.size>0 && time in targets && time !in frames &&
                    info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    if (!current()) throw InterruptedIOException()
                    val image = codec.getOutputImage(slot) ?: throw IOException("Decoder did not provide a frame image")
                    frames[time] = image.use { pixels(it,codec.getOutputFormat(slot),inputFormat,rotation,edge,current) }
                    if (frames.size == targets.size) return
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            } finally { codec.releaseOutputBuffer(slot,false) }
        }
        if (!current()) throw InterruptedIOException()
        throw IOException("A decoded frame was missing for the selected source timestamps")
    }

    private fun pixels(image: Image,output: MediaFormat,source: MediaFormat,rotation: Int,
        edge: Int,current: ()->Boolean): Bitmap {
        val planes = image.planes
        val crop = image.cropRect
        if (image.format!=ImageFormat.YUV_420_888 || planes.size!=3 ||
            crop.left<0 || crop.top<0 || crop.right>image.width || crop.bottom>image.height ||
            crop.width() !in 1..4096 || crop.height() !in 1..4096 || crop.width().toLong()*crop.height()>MAX_PIXELS) {
            throw IOException("Unsupported decoded image layout")
        }
        val transfer = value(output,MediaFormat.KEY_COLOR_TRANSFER,value(source,MediaFormat.KEY_COLOR_TRANSFER))
        if (transfer==MediaFormat.COLOR_TRANSFER_ST2084 || transfer==MediaFormat.COLOR_TRANSFER_HLG) {
            throw IOException("HDR recording previews are not supported")
        }
        val standard = value(output,MediaFormat.KEY_COLOR_STANDARD,value(source,MediaFormat.KEY_COLOR_STANDARD))
        if (standard==MediaFormat.COLOR_STANDARD_BT2020) throw IOException("Wide-gamut recording previews are not supported")
        val range = value(output,MediaFormat.KEY_COLOR_RANGE,value(source,MediaFormat.KEY_COLOR_RANGE))
        val matrix = Matrix.forSignal(standard==MediaFormat.COLOR_STANDARD_BT709,range==MediaFormat.COLOR_RANGE_FULL)
        val yPlane = Plane(planes[0])
        val cbPlane = Plane(planes[1])
        val crPlane = Plane(planes[2])
        val sideways = rotation==90 || rotation==270
        val dw = if(sideways) crop.height() else crop.width()
        val dh = if(sideways) crop.width() else crop.height()
        val scale = minOf(1.0,edge.toDouble()/maxOf(dw,dh))
        val outW = (dw*scale).toInt().coerceAtLeast(1)
        val outH = (dh*scale).toInt().coerceAtLeast(1)
        val argb = IntArray(outW*outH)
        for (y in 0 until outH) {
            if (!current()) throw InterruptedIOException()
            val dy = y*dh/outH
            for (x in 0 until outW) {
                val dx = x*dw/outW
                val sx = crop.left+when(rotation) {
                    90 -> dy
                    180 -> crop.width()-1-dx
                    270 -> crop.width()-1-dy
                    else -> dx
                }
                val sy = crop.top+when(rotation) {
                    90 -> crop.height()-1-dx
                    180 -> crop.height()-1-dy
                    270 -> dx
                    else -> dy
                }
                argb[y*outW+x] = matrix.rgb(yPlane.read(sx,sy),cbPlane.read(sx/2,sy/2),crPlane.read(sx/2,sy/2))
            }
        }
        return Bitmap.createBitmap(argb,outW,outH,Bitmap.Config.ARGB_8888)
    }

    private class Plane(plane: Image.Plane) {
        private val buffer = plane.buffer
        private val start = buffer.position()
        private val row = plane.rowStride
        private val pixel = plane.pixelStride
        init { require(row in 1..65536 && pixel in 1..8) }
        fun read(x: Int,y: Int): Int = buffer.get(start+y*row+x*pixel).toInt() and 255
    }

    private data class Matrix(val offset: Int,val yScale: Double,val rCr: Double,
        val gCb: Double,val gCr: Double,val bCb: Double) {
        fun rgb(y: Int,cb: Int,cr: Int): Int {
            val luma = (y-offset)*yScale
            val u = cb-128
            val v = cr-128
            fun pack(v: Double) = (v+.5).toInt().coerceIn(0,255)
            return (255 shl 24) or (pack(luma+rCr*v) shl 16) or
                (pack(luma-gCb*u-gCr*v) shl 8) or pack(luma+bCb*u)
        }
        companion object {
            fun forSignal(bt709: Boolean,full: Boolean) = when {
                bt709 && full -> Matrix(0,1.0,1.5748,.1873,.4681,1.8556)
                bt709 -> Matrix(16,1.1644,1.7927,.2132,.5329,2.1124)
                full -> Matrix(0,1.0,1.402,.3441,.7141,1.772)
                else -> Matrix(16,1.1644,1.596,.3918,.813,2.0172)
            }
        }
    }

    private fun value(format: MediaFormat,key: String,default: Int=0): Int =
        if (format.containsKey(key)) format.getInteger(key) else default
}
