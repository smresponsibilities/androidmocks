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
import androidx.core.graphics.get
import java.nio.ByteBuffer
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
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

    /** Lightweight snapshot on the diagnostic worker, not a capability rescan. */
    @RequiresApi(29)
    fun resourceSample(context: Context, startMs: Long): DiagnosticResourceSample =
        DiagnosticResourceSample(
            elapsedMs = SystemClock.elapsedRealtime() - startMs,
            pssKiB = measure { Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss.takeIf { it >= 0 } },
            nativeHeapBytes = measure { Debug.getNativeHeapAllocatedSize().takeIf { it >= 0 } },
            fdClasses = measure { collectFdClasses() },
            thermalStatus = measure { context.getSystemService(PowerManager::class.java)?.currentThermalStatus }
        )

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
                check(Color.alpha(image[8, 16]) == 0)
                check(image[48, 16] == Color.rgb(red, 90, 40))
                verified++
            } finally { image.recycle() }
        }
        return PngSelfCheck(verified, 10)
    }

    data class VideoSelfCheck(
        val frames: Long, val bytes: Long, val encodeMillis: Long,
        val sampledPeakPssKiB: Int, val samples: Int,
        val fdBefore: Int?, val fdAfter: Int?,
        val thermalBefore: Int?, val thermalAfter: Int?,
        val acceleration: CodecAcceleration, val galleryVerified: Boolean,
        val resources: String, val publishCleanupMillis: Long
    ) {
        val millisPerFrame: Double get() = encodeMillis.toDouble() / frames
        fun report(): String = "frames=$frames, bytes=$bytes, encode_and_verify_ms=$encodeMillis, " +
            "ms_per_frame=$millisPerFrame, sampled_peak_pss_KiB=$sampledPeakPssKiB, samples=$samples, " +
            "fd_before=$fdBefore, fd_after=$fdAfter, thermal_before=$thermalBefore, " +
            "thermal_after=$thermalAfter, acceleration=${acceleration.name}, gallery_verified=$galleryVerified, publish_cleanup_ms=$publishCleanupMillis, $resources"
    }

    /** Production route with a synthetic scene. Hardware mode is explicitly
     * 1080p30 for 3s. The short variant keeps CI affordable. Both verify and
     * remove the exact temporary Gallery item; never inspect other media.
     */
    @RequiresApi(29)
    fun checkSyntheticVideo(context: Context, cancelled: () -> Boolean,
                            full: Boolean = false): VideoSelfCheck {
        val device = StudioDevice.PHONE
        val motion = MotionTimeline(listOf(
            MotionKeyframe(device.homeRig(), transitionUs = if (full) 2_000_000L else 200_000L),
            MotionKeyframe(device.homeRig().orbit(20.0, 0.0), holdUs = if (full) 1_000_000L else 100_000L)
        ))
        val plan = VideoExportPlan(Scene(device = device, motion = motion),
            VideoOutput(if (full) VideoQuality.FULL_HD else VideoQuality.HD, VideoFraming.PORTRAIT))
        check(plan.frameCount == if (full) 90L else 9L)
        val trace = DiagnosticResourceTrace()
        val traceStart = SystemClock.elapsedRealtime()
        val before = resourceSample(context,traceStart)
        trace.record(before)
        var peak = before.pssKiB ?: 0
        var samples = if(before.pssKiB != null) 1 else 0
        var lastSample = SystemClock.elapsedRealtime()
        var latest = before
        // The encoder invokes progress on its producer/owner thread. No timer,
        // background sampler, extra renderer or codec capability enumeration.
        fun sample(force: Boolean = false) {
            val now = SystemClock.elapsedRealtime()
            if (force || now - lastSample >= 250) {
                val observation = resourceSample(context,traceStart)
                trace.record(observation)
                latest = observation
                observation.pssKiB?.let { peak = maxOf(peak,it); samples++ }
                lastSample = SystemClock.elapsedRealtime()
            }
        }
        val start = SystemClock.elapsedRealtime()
        var elapsed: Long
        var frames: Long
        var bytes: Long
        var acceleration: CodecAcceleration
        var publishCleanupMillis: Long
        RouteAVideoEncoder.encode(context, plan, null, cancelled = cancelled,
            progress = { sample() }).use { stage ->
            check(stage.report.frameCount == plan.frameCount)
            check(stage.report.identity == VerifiedVideoBytes.identify(stage.file, cancelled))
            elapsed = SystemClock.elapsedRealtime() - start
            frames = stage.report.frameCount
            bytes = stage.report.bytes
            acceleration = stage.codec.acceleration
            sample(true)
            if (cancelled()) throw java.io.InterruptedIOException("Diagnostic cancelled")
            val publishStart = SystemClock.elapsedRealtime()
            val uri = GalleryVideoPublication.publish(context, stage.file, stage.report.identity,
                "AndroidMocks-diagnostic-${java.util.UUID.randomUUID()}.mp4", cancelled)
            // Production publication reads back and verifies exact bytes before
            // committing. Only remove the precise URI returned by this operation.
            try {
                check(PendingGalleryRows.pendingState(context.contentResolver, uri) == 0)
            } finally {
                check(context.contentResolver.delete(uri, null, null) == 1) {
                    "Diagnostic video was published but could not be removed"
                }
            }
            check(PendingGalleryRows.pendingState(context.contentResolver, uri) == null)
            publishCleanupMillis = SystemClock.elapsedRealtime() - publishStart
        }
        sample(true) // Includes closed stage and retired native encoder.
        return VideoSelfCheck(frames, bytes, elapsed, peak, samples,
            before.fdClasses?.values?.sum(), latest.fdClasses?.values?.sum(),
            before.thermalStatus, latest.thermalStatus, acceleration, true,
            trace.report(), publishCleanupMillis)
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
