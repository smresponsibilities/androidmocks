package com.androidmocks.app

import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import com.androidmocks.model.RecordingTimeline
import java.io.File
import java.io.InterruptedIOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** Worker-only metadata admission on an exclusively owned private file.
 * Does not certify decoding, color conversion, rotation, frame identity or
 * container edit-list semantics. No provider URI or native handle is retained.
 */
internal object RecordingImport {
    const val MAX_BYTES = 200L*1024*1024
    private const val MAX_EDGE = 4096
    private const val MAX_PIXELS = 8_388_608L
    data class Inspection(
        val trackIndex: Int,
        val width: Int,
        val height: Int,
        val rotation: Int,
        val colorTransfer: Int?,
        val timeline: RecordingTimeline,
        val mime: String,
    )

    fun inspect(file: File, cancelled: () -> Boolean = { false }): Inspection {
        require(Files.isRegularFile(file.toPath(),NOFOLLOW_LINKS))
        require(file.length() in 1..MAX_BYTES)
        active(cancelled)
        val extractor=MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            require(extractor.trackCount in 1..16)
            val tracks=(0 until extractor.trackCount).filter {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/")==true
            }
            require(tracks.size==1) { "Exactly one video track required" }
            val track=tracks.single()
            val format=extractor.getTrackFormat(track)
            val mime=validateSdrFormat(format)
            val width=format.getInteger(MediaFormat.KEY_WIDTH)
            val height=format.getInteger(MediaFormat.KEY_HEIGHT)
            require(width in 1..MAX_EDGE && height in 1..MAX_EDGE && width.toLong()*height<=MAX_PIXELS)
            val rotation=if(format.containsKey(MediaFormat.KEY_ROTATION))
                format.getInteger(MediaFormat.KEY_ROTATION) else 0
            require(rotation in setOf(0,90,180,270))
            val transfer=if(format.containsKey(MediaFormat.KEY_COLOR_TRANSFER))
                format.getInteger(MediaFormat.KEY_COLOR_TRANSFER) else null
            val duration=format.getLong(MediaFormat.KEY_DURATION)
            require(duration in 1..RecordingTimeline.MAX_DURATION_US)
            extractor.selectTrack(track)
            val times=LongArray(RecordingTimeline.MAX_SAMPLES)
            var count=0
            while(extractor.sampleTrackIndex>=0) {
                active(cancelled)
                check(extractor.sampleTrackIndex==track)
                require(count<times.size) { "Recording exceeds sample limit" }
                val flags=extractor.sampleFlags
                require(flags and (MediaExtractor.SAMPLE_FLAG_ENCRYPTED or
                    MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME)==0)
                if(count==0) require(flags and MediaExtractor.SAMPLE_FLAG_SYNC!=0) {
                    "First sample must be independently decodable"
                }
                times[count++]=extractor.sampleTime
                extractor.advance()
            }
            active(cancelled)
            val timeline=RecordingTimeline.fromSamples(times.copyOf(count),duration)
            return Inspection(track,width,height,rotation,transfer,timeline,mime)
        } finally { extractor.release() }
    }

    /** Strict 8-bit SDR admission. HEVC Main10 and HDR profiles are never
     * accepted merely because their transfer metadata is absent or mislabeled. */
    internal fun validateSdrFormat(format:MediaFormat):String {
        val mime=requireNotNull(format.getString(MediaFormat.KEY_MIME))
        require(mime==MediaFormat.MIMETYPE_VIDEO_AVC || mime==MediaFormat.MIMETYPE_VIDEO_HEVC) {
            "Only AVC and 8-bit SDR HEVC recordings are supported"
        }
        validateProfile(mime, format, requireHevcProfile = true)
        validateSdrColor(format)
        return mime
    }

    /** Decoder formats normally describe raw video, not the compressed input.
     * A missing output profile is not proof of 8-bit; the track must already
     * have passed admission and the actual Image must be YUV_420_888. */
    internal fun validateDecodedSdrFormat(sourceMime: String, format: MediaFormat) {
        require(sourceMime==MediaFormat.MIMETYPE_VIDEO_AVC ||
            sourceMime==MediaFormat.MIMETYPE_VIDEO_HEVC)
        validateProfile(sourceMime, format, requireHevcProfile = false)
        validateSdrColor(format)
    }

    private fun validateProfile(mime: String, format: MediaFormat, requireHevcProfile: Boolean) {
        val profile=if(format.containsKey(MediaFormat.KEY_PROFILE)) format.getInteger(MediaFormat.KEY_PROFILE) else null
        if(!requireHevcProfile && profile==null) return
        if(mime==MediaFormat.MIMETYPE_VIDEO_HEVC) {
            require(profile==MediaCodecInfo.CodecProfileLevel.HEVCProfileMain) {
                "HEVC requires a verified 8-bit Main profile"
            }
        } else if(profile!=null) {
            val standard=profile in setOf(MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline,
                MediaCodecInfo.CodecProfileLevel.AVCProfileMain,MediaCodecInfo.CodecProfileLevel.AVCProfileExtended,
                MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
            val constrained=Build.VERSION.SDK_INT>=27 &&
                (profile==MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedBaseline ||
                 profile==MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedHigh)
            require(standard || constrained) { "Unsupported AVC profile" }
        }
    }

    private fun validateSdrColor(format: MediaFormat) {
        val transfer=if(format.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) format.getInteger(MediaFormat.KEY_COLOR_TRANSFER) else null
        require(transfer==null || transfer==0 || transfer==MediaFormat.COLOR_TRANSFER_SDR_VIDEO) { "Non-SDR transfer unsupported" }
        require(!format.containsKey(MediaFormat.KEY_HDR_STATIC_INFO) &&
            !(Build.VERSION.SDK_INT>=29 && format.containsKey(MediaFormat.KEY_HDR10_PLUS_INFO))) {
            "HDR recordings are unsupported"
        }
        require(!format.containsKey(MediaFormat.KEY_COLOR_STANDARD) ||
            format.getInteger(MediaFormat.KEY_COLOR_STANDARD)!=MediaFormat.COLOR_STANDARD_BT2020) {
            "BT.2020 recordings are unsupported"
        }
    }

    private fun active(cancelled: () -> Boolean) {
        if(cancelled() || Thread.currentThread().isInterrupted)
            throw InterruptedIOException("Recording inspection cancelled")
    }
}
