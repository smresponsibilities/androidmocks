package com.androidmocks.app

import android.content.Context
import android.app.ActivityManager
import android.media.MediaCodecList
import android.media.MediaFormat
import android.system.ErrnoException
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
        val totalAvcProfiles: Int,
        val model: String,
        val abis: List<String>,
        val ramClassMiB: Int?,
        val pssKiB: Int?,
        val fdClasses: Map<String, Int>?,
        val avcProfiles: Map<String, String>?,
        val hevcDecoder: Boolean?
    ) {
        fun report(): String = buildString {
            fun field(name: String, value: Any?) {
                append(name).append(": ").append(value ?: "unavailable").append('\n')
            }
            field("Model", model)
            field("Android API", sdk)
            field("ABIs", abis.joinToString(", "))
            field("Runtime page bytes", pageBytes)
            field("RAM class MiB", ramClassMiB)
            field("Renderer configured", "Filament OpenGL; driver strings not measured")
            field("Open FDs (approximate)", fdCount)
            field("FD classes", fdClasses?.entries?.joinToString(", ") { "${it.key}=${it.value}" })
            field("Native heap bytes", nativeHeapBytes)
            field("PSS KiB", pssKiB)
            field("Available app-volume bytes", availableBytes)
            field("Thermal status code", thermalStatus)
            field("Advertised AVC profiles", advertisedAvcProfiles?.let { "$it / $totalAvcProfiles" })
            avcProfiles?.forEach { (key, value) -> field("AVC $key", value) }
            field("Advertised HEVC decoder", hevcDecoder)
            append("Capability enumeration is not an executed codec test. No paths, URIs, serial numbers or media included.")
        }
    }

    private fun safeLabel(value: String): String =
        value.filter { it.isLetterOrDigit() || it in " ._()-+" }.take(96)

    internal fun fdClass(target: String): String = when {
        target == "anon_inode:[sync_file]" || target == "anon_inode:sync_file" -> "sync_file"
        target.startsWith("anon_inode:") -> "other_anon_inode"
        target.startsWith("socket:") -> "socket"
        target.startsWith("pipe:") -> "pipe"
        target.startsWith("/memfd:") || target.startsWith("memfd:") -> "memfd"
        target.startsWith("/dev/") -> "device"
        target.startsWith("/") -> "file"
        else -> "other"
    }

    private fun collectFdClasses(): Map<String, Int> {
        val groups = sortedMapOf<String, Int>()
        val names = requireNotNull(File("/proc/self/fd").list())
        for (name in names) {
            val category = try { fdClass(Os.readlink("/proc/self/fd/$name")) }
            catch (failure: ErrnoException) {
                if (failure.errno == OsConstants.ENOENT) "vanished" else throw failure
            }
            groups[category] = (groups[category] ?: 0) + 1
        }
        return groups
    }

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
        val classes = measure { collectFdClasses() }
        val profiles = measure {
            outputs.associate { output ->
                val candidates = AvcExportCapabilities.candidates(output)
                val accelerations = candidates.groupingBy { it.acceleration.name }.eachCount().toSortedMap()
                "${output.quality.name}/${output.framing.name}" to
                    if (accelerations.isEmpty()) "not advertised" else
                        accelerations.entries.joinToString(", ") { "${it.key}=${it.value}" }
            }
        }
        return Snapshot(
            sdk = Build.VERSION.SDK_INT,
            pageBytes = measure { Os.sysconf(OsConstants._SC_PAGESIZE).takeIf { it > 0 } },
            fdCount = classes?.values?.sum(),
            nativeHeapBytes = measure { Debug.getNativeHeapAllocatedSize().takeIf { it >= 0 } },
            availableBytes = measure { StatFs(context.filesDir.absolutePath).availableBytes },
            thermalStatus = if (Build.VERSION.SDK_INT >= 29) measure {
                context.getSystemService(PowerManager::class.java)?.currentThermalStatus
            } else null,
            advertisedAvcProfiles = profiles?.values?.count { it != "not advertised" },
            totalAvcProfiles = outputs.size,
            model = safeLabel(Build.MODEL),
            abis = Build.SUPPORTED_ABIS.map(::safeLabel),
            ramClassMiB = measure { context.getSystemService(ActivityManager::class.java)?.memoryClass },
            pssKiB = measure { Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss },
            fdClasses = classes,
            avcProfiles = profiles,
            hevcDecoder = measure {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
                    !info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, true) }
                }
            }
        )
    }
}
