package com.androidmocks.app

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import com.androidmocks.model.VideoOutput
import com.androidmocks.model.VideoQuality

/** Advertised support only. Actual configure, render, drain and decode must still succeed.
 * Do not convert unknown acceleration status to "hardware".
 */
internal enum class CodecAcceleration { HARDWARE, SOFTWARE, UNKNOWN }
internal data class AvcCandidate(val name: String,val acceleration: CodecAcceleration)

/** Only advertised support: no configure or runtime success guarantee.
 * Preserve each exact output option; never substitute another profile.
 */
internal object VideoProfileAvailability {
    val outputs: List<VideoOutput> get() =
        VideoQuality.entries.flatMap { quality ->
            com.androidmocks.model.VideoFraming.entries.map { framing -> VideoOutput(quality,framing) }
        }

    fun advertised(admits: (VideoOutput) -> Boolean): Set<VideoOutput> =
        outputs.filter(admits).toSet()
}

internal object AvcExportCapabilities {
    fun format(output: VideoOutput): MediaFormat {
        val size=output.size
        return MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC,size.width,size.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE,output.bitRate)
            setInteger(MediaFormat.KEY_FRAME_RATE,30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1)
            setInteger(MediaFormat.KEY_PROFILE,MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
            setInteger(MediaFormat.KEY_LEVEL,if(output.quality==VideoQuality.HD)
                MediaCodecInfo.CodecProfileLevel.AVCLevel31 else MediaCodecInfo.CodecProfileLevel.AVCLevel4)
            if(Build.VERSION.SDK_INT>=29) setInteger(MediaFormat.KEY_MAX_B_FRAMES,0)
        }
    }
    fun candidates(output: VideoOutput, report: ((String) -> Unit)? = null): List<AvcCandidate> {
        val size=output.size
        val format=format(output)
        val result=mutableListOf<AvcCandidate>()
        for(info in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
            if(!info.isEncoder || !info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC,true) }) continue
            val caps=try { info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC) }
                catch (_: IllegalArgumentException) { continue }
            val video=caps.videoCapabilities ?: continue
            // Keep the same ordered predicates. Report the first rejecting predicate
            // and advertised ranges, without probing unsupported native configurations.
            val rejected = when {
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface !in caps.colorFormats -> "no-surface-input"
                size.width%video.widthAlignment!=0 || size.height%video.heightAlignment!=0 -> "alignment"
                !video.areSizeAndRateSupported(size.width,size.height,30.0) -> "size-rate"
                !video.bitrateRange.contains(output.bitRate) -> "bitrate"
                !caps.isFormatSupported(format) -> "format-profile-level"
                else -> null
            }
            report?.invoke("codec=${info.name} size=${size.width}x${size.height} " +
                "bitrate=${output.bitRate} first_rejection=${rejected ?: "none"} " +
                "widths=${video.supportedWidths} heights=${video.supportedHeights} " +
                "alignment=${video.widthAlignment}x${video.heightAlignment} " +
                "bitrates=${video.bitrateRange} rates=${video.supportedFrameRates} " +
                "profile_levels=${caps.profileLevels.joinToString { "${it.profile}:${it.level}" }} " +
                "format=$format")
            if(rejected!=null) continue
            val acceleration=if(Build.VERSION.SDK_INT>=29) when {
                info.isHardwareAccelerated -> CodecAcceleration.HARDWARE
                info.isSoftwareOnly -> CodecAcceleration.SOFTWARE
                else -> CodecAcceleration.UNKNOWN
            } else CodecAcceleration.UNKNOWN
            result.add(AvcCandidate(info.name,acceleration))
        }
        // Stable vendor preference within each class; no automatic resolution or codec substitution.
        return result.sortedBy { when(it.acceleration) {
            CodecAcceleration.HARDWARE -> 0
            CodecAcceleration.UNKNOWN -> 1
            CodecAcceleration.SOFTWARE -> 2
        } }
    }
}
