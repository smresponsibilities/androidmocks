package com.androidmocks.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.SystemClock
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import com.androidmocks.model.*
import com.google.android.filament.Filament
import com.google.android.filament.gltfio.Gltfio
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Separate worker-owned engine. Same production readback/PNG/journal path;
 * never access editor media or mutate a project. Exactly one item in flight.
 */
@RequiresApi(29)
internal object HardwareStillDiagnostics {
    data class Report(val transparent: Boolean, val playRgb: Boolean,
        val batchVerified: Int, val elapsedMs: Long, val resources: String, val timings: String) {
        fun report() = "transparent=$transparent, play_rgb24=$playRgb, batch=$batchVerified, elapsed_ms=$elapsedMs, $resources, $timings"
    }

    fun run(context: Context, cancelled: () -> Boolean, batchCount: Int = 10): Report {
        require(batchCount in 1..10)
        fun active() {
            if (cancelled()) throw InterruptedIOException("Still diagnostic cancelled")
        }
        active()
        val start = SystemClock.elapsedRealtime()
        val resources = DiagnosticResourceTrace()
        val timings = DiagnosticStillTiming()
        fun sample() { resources.record(DeviceDiagnostics.resourceSample(context,start)) }
        sample()
        val device = StudioDevice.PHONE
        val rig = device.bound(device.homeRig().dolly(.72))
        Filament.init()
        Gltfio.init()
        val model = context.assets.open(device.assetName).use { it.readBytes() }
        val probe = context.assets.open("studio-reflections.amibl").use { it.readBytes() }
        val session = RenderSession.open(ByteBuffer.wrap(model), probe)
        var unsafe = false
        try {
            session.studioDevice = device
            session.background(StudioBackground.CHARCOAL)
            session.lighting(StudioLighting.NEUTRAL)
            session.contactShadows(false)
            session.focus(StudioFocus.OFF)
            session.finish(StudioFinish.TITANIUM)
            session.glare(StudioGlare.OFF)
            fun capture(color: Int, size: StillSize, transparent: Boolean, rgb24: Boolean) {
                active()
                val source = createBitmap(320, 640, Bitmap.Config.ARGB_8888)
                try {
                    source.eraseColor(color)
                    session.setScreen(screenPixels(source, device, ScreenFit.COVER))
                } finally { source.recycle() }
                session.resize(size.width, size.height)
                val done = CountDownLatch(1)
                var pixels: ByteBuffer? = null
                val readbackStart = SystemClock.elapsedRealtimeNanos()
                session.captureStill(rig, size.width, size.height, size, transparent, rig) {
                    pixels = it
                    done.countDown()
                }
                check(done.await(15, TimeUnit.SECONDS)) { "Diagnostic readback callback timed out" }
                val readbackEnd = SystemClock.elapsedRealtimeNanos()
                active()
                val encodeStart = SystemClock.elapsedRealtimeNanos()
                val png = StillPng.encode(size, requireNotNull(pixels), requireOpaque = rgb24)
                val encodeEnd = SystemClock.elapsedRealtimeNanos()
                val image = requireNotNull(BitmapFactory.decodeByteArray(png, 0, png.size))
                try {
                    check(image.width == size.width && image.height == size.height)
                    val center = image[size.width / 2, size.height / 2]
                    check(Color.alpha(center) == 255)
                    if (color == Color.RED) check(Color.red(center) > Color.green(center) + 60)
                    else check(Color.green(center) > Color.red(center) + 60)
                    if (transparent) {
                        check(Color.alpha(image[0, 0]) == 0)
                        check(Color.alpha(image[size.width - 1, size.height - 1]) == 0)
                    } else {
                        val row = IntArray(size.width)
                        repeat(size.height) { y ->
                            image.getPixels(row, 0, size.width, 0, y, size.width, 1)
                            check(row.all { Color.alpha(it) == 255 })
                        }
                    }
                } finally { image.recycle() }
                val verifyEnd = SystemClock.elapsedRealtimeNanos()
                active()
                val publishStart = SystemClock.elapsedRealtimeNanos()
                val resolver = context.contentResolver
                val uri = GalleryPublicationJournal.publish(context,
                    "AndroidMocks-diagnostic-${UUID.randomUUID()}.png", "image/png") { pending ->
                    requireNotNull(resolver.openOutputStream(pending, "w")).use { it.write(png) }
                    val actual = requireNotNull(resolver.openInputStream(pending)).use { stream ->
                        // Compare bounded exact bytes, reject unexpected extra data.
                        val bytes = ByteArray(png.size)
                        var offset = 0
                        while (offset < bytes.size) {
                            val count = stream.read(bytes, offset, bytes.size - offset)
                            check(count > 0)
                            offset += count
                        }
                        check(stream.read() == -1)
                        bytes
                    }
                    check(actual.contentEquals(png))
                    active()
                    check(resolver.update(pending, ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }, null, null) == 1)
                    pending
                }
                try { check(PendingGalleryRows.pendingState(resolver, uri) == 0) }
                finally { check(resolver.delete(uri, null, null) == 1) { "Diagnostic PNG cleanup failed" } }
                check(PendingGalleryRows.pendingState(resolver, uri) == null)
                val publishEnd = SystemClock.elapsedRealtimeNanos()
                timings.record(readbackEnd-readbackStart, encodeEnd-encodeStart,
                    verifyEnd-encodeEnd, publishEnd-publishStart)
                sample()
            }
            capture(Color.RED, StillSize(640, 640), true, false)
            capture(Color.GREEN, StillSize(1080, 1920), false, true)
            repeat(batchCount) { index ->
                capture(if (index % 2 == 0) Color.RED else Color.GREEN, StillSize(640, 640), false, false)
            }
        } catch (failure: Throwable) {
            unsafe = failure is NativeCleanupFailure || (failure is Error && failure !is AssertionError)
            throw failure
        } finally {
            if (!unsafe) session.close()
        }
        sample() // Only after the native session has fully retired.
        return Report(true, true, batchCount, SystemClock.elapsedRealtime() - start, resources.report(), timings.report())
    }
}
