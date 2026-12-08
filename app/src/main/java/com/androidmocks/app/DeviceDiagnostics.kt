package com.androidmocks.app

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import com.androidmocks.model.StillSize
import com.androidmocks.model.MotionKeyframe
import com.androidmocks.model.MotionTimeline
import com.androidmocks.model.Scene
import com.androidmocks.model.StudioDevice
import com.androidmocks.model.VideoExportPlan
import com.androidmocks.model.VideoOutput
import com.androidmocks.model.VideoQuality
import com.androidmocks.model.VideoFraming
import androidx.annotation.RequiresApi
import java.nio.ByteBuffer
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.StatFs
import android.system.Os
import android.system.OsConstants
import java.io.File

/** Local, read-only snapshot. Never includes raw FD targets, project names,
 * account identifiers, media, hardware serials or network requests.
 * A snapshot is not proof of native rendering, encoder execution or leak absence.
 */
internal object DeviceDiagnostics {
    data class Snapshot(
        val sdk: Int,
        val pageBytes: Long?,
        val fdCount: Int?,
        val nativeHeapBytes: Long?,
        val availableBytes: Long?,
        val thermalStatus: Int?,
        val advertisedAvcProfiles: Int?,
        val totalAvcProfiles: Int
    )

    private inline fun <T> measure(block: () -> T): T? =
        try { block() } catch (_: Exception) { null }

    data class PngSelfCheck(val verified: Int, val total: Int)

    /** Exercise the production still pixel conversion and PNG codec using only
     * tiny generated buffers. No user project, storage, GPU or Gallery access.
     * This is not the native render/batch publication test.
     */
    fun checkSyntheticPngs(): PngSelfCheck {
        val size = StillSize(64, 32)
        var verified = 0
        repeat(10) { index ->
            val red = 32 + index * 20
            val rgba = ByteBuffer.allocate(size.byteCount)
            repeat(size.height) {
                repeat(size.width) { x ->
                    if (x < size.width / 2) {
                        rgba.put(0).put(0).put(0).put(0)
                    } else {
                        rgba.put(red.toByte()).put(90).put(40).put(255.toByte())
                    }
                }
            }
            rgba.flip()
            val encoded = StillPng.encode(size, rgba)
            val image = requireNotNull(BitmapFactory.decodeByteArray(encoded, 0, encoded.size))
            try {
                check(image.width == size.width && image.height == size.height)
                check(Color.alpha(image.getPixel(8, 16)) == 0)
                check(image.getPixel(48, 16) == Color.rgb(red, 90, 40))
                verified++
            } finally { image.recycle() }
        }
        return PngSelfCheck(verified, 10)
    }

    data class VideoSelfCheck(val frames: Long, val bytes: Long)

    /** Private synthetic render/encode; no Gallery writes or editor changes. */
    @RequiresApi(29)
    fun checkSyntheticVideo(context: Context, cancelled: () -> Boolean): VideoSelfCheck {
        val device = StudioDevice.PHONE
        val motion = MotionTimeline(listOf(
            MotionKeyframe(device.homeRig(), transitionUs = 200_000),
            MotionKeyframe(device.homeRig().orbit(20.0, 0.0), holdUs = 100_000)
        ))
        val plan = VideoExportPlan(Scene(device = device, motion = motion),
            VideoOutput(VideoQuality.HD, VideoFraming.PORTRAIT))
        return RouteAVideoEncoder.encode(context, plan, null, cancelled = cancelled).use { stage ->
            check(stage.report.frameCount == plan.frameCount)
            check(stage.report.identity == VerifiedVideoBytes.identify(stage.file, cancelled))
            VideoSelfCheck(stage.report.frameCount, stage.report.bytes)
        }
    }

    /** Call off the UI thread; codec enumeration can query platform services. */
    fun collect(context: Context): Snapshot {
        val outputs = VideoProfileAvailability.outputs
        return Snapshot(
            sdk = Build.VERSION.SDK_INT,
            pageBytes = measure { Os.sysconf(OsConstants._SC_PAGESIZE).takeIf { it > 0 } },
            fdCount = measure { File("/proc/self/fd").list()?.size },
            nativeHeapBytes = measure { Debug.getNativeHeapAllocatedSize().takeIf { it >= 0 } },
            availableBytes = measure { StatFs(context.filesDir.absolutePath).availableBytes },
            thermalStatus = if (Build.VERSION.SDK_INT >= 29) measure {
                context.getSystemService(PowerManager::class.java)?.currentThermalStatus
            } else null,
            advertisedAvcProfiles = measure {
                outputs.count { AvcExportCapabilities.candidates(it).isNotEmpty() }
            },
            totalAvcProfiles = outputs.size
        )
    }
}
