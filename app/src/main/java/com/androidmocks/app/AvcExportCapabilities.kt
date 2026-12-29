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
    fun candidates(output: VideoOutput): List<AvcCandidate> {
        val size=output.size
        val format=format(output)
        val result=mutableListOf<AvcCandidate>()
        for(info in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
            if(!info.isEncoder || !info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC,true) }) continue
            val caps=try { info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC) }
                catch (_: IllegalArgumentException) { continue }
            val video=caps.videoCapabilities ?: continue
            if(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface !in caps.colorFormats ||
                size.width%video.widthAlignment!=0 || size.height%video.heightAlignment!=0 ||
                !video.areSizeAndRateSupported(size.width,size.height,30.0) ||
                !video.bitrateRange.contains(output.bitRate) || !caps.isFormatSupported(format)) continue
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
