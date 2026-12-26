package com.androidmocks.app

import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import com.androidmocks.model.RecordingSamples
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.RandomAccessFile

/** One bounded, anonymous private source file. The recorder thread owns it. */
internal class RecordingFrameSource private constructor(
    private val file: RandomAccessFile,val samples: RecordingSamples,private val track: Int,
): AutoCloseable {
    @Synchronized fun preview(index: Int,current: ()->Boolean={true}): Bitmap =
        withExtractor { RecordingBufferDecoder.preview(it,track,samples.decoderTimeAt(index),current) }

    @Synchronized fun previewLoop(start: Int,endExclusive: Int,current: ()->Boolean={true}): List<Bitmap> {
        val loop = samples.loop(start,endExclusive)
        require(loop.canPreview)
        return withExtractor {
            RecordingBufferDecoder.loop(it,track,loop.indices.map(samples::decoderTimeAt),current)
        }
    }

    private fun <T> withExtractor(block: (MediaExtractor)->T): T {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.fd,0,file.length())
            return block(extractor)
        } finally { extractor.release() }
    }

    @Synchronized override fun close() = file.close()

    companion object {
        const val MAX_SOURCE_BYTES = PreparedRecording.MAX_BYTES
        private const val MAX_PIXELS = 4_194_304L

        private fun validDimensions(w: Int,h: Int) =
            w in 1..4096 && h in 1..4096 && w.toLong()*h<=MAX_PIXELS

        fun open(cache: File,current: ()->Boolean,source: ()->InputStream): RecordingFrameSource =
            PreparedRecording.stage(cache,current,source).use { open(it,current) }

        /** Transfer the local descriptor exactly once; never access a provider on the decoder lane. */
        fun open(prepared: PreparedRecording,current: ()->Boolean): RecordingFrameSource {
            if (!current()) throw InterruptedIOException()
            val handle=prepared.take()
            var attached=false
            try {
                val (track,samples)=scan(handle,current)
                if (!current()) throw InterruptedIOException()
                return RecordingFrameSource(handle,samples,track).also { attached=true }
            } finally {
                if (!attached) runCatching { handle.close() }
            }
        }

        private fun scan(file: RandomAccessFile,current: ()->Boolean): Pair<Int,RecordingSamples> {
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(file.fd,0,file.length())
                val trackCount = extractor.trackCount
                if (trackCount !in 1..8) throw IOException("Recording track count exceeds limits")
                val tracks = (0 until trackCount).filter {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/")==true
                }
                val track = tracks.singleOrNull() ?: throw IOException("Expected one video track")
                val format = extractor.getTrackFormat(track)
                if (format.getString(MediaFormat.KEY_MIME) !in setOf("video/avc","video/hevc") ||
                    format.getLong(MediaFormat.KEY_DURATION) !in 1..RecordingSamples.MAX_US ||
                    !validDimensions(format.getInteger(MediaFormat.KEY_WIDTH),format.getInteger(MediaFormat.KEY_HEIGHT))) {
                    throw IOException("Unsupported recording format, duration, or dimensions")
                }
                extractor.selectTrack(track)
                val times = ArrayList<Long>()
                while (current()) {
                    val time = extractor.sampleTime
                    if (time < 0) break
                    if (times.size == RecordingSamples.MAX_SAMPLES || time > RecordingSamples.MAX_DECODER_US ||
                        extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0) {
                        throw IOException("Recording samples exceed limits or are encrypted")
                    }
                    times.add(time)
                    if (!extractor.advance()) break
                }
                if (!current()) throw InterruptedIOException()
                return track to RecordingSamples(times,format.getLong(MediaFormat.KEY_DURATION))
            } finally {
                extractor.release()
            }
        }
    }
}
