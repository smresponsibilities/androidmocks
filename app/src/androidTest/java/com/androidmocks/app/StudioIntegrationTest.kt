package com.androidmocks.app

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.androidmocks.model.StudioDevice
import com.androidmocks.model.withStudioRig
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class StudioIntegrationTest {
    @Test fun staticImageContainersRejectAnimationAndTruncation() {
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        // Original generated 16x24 solid-color images, encoded with Pillow.
        // The animation fixtures contain two real differently colored frames.
        val static=listOf(
            "iVBORw0KGgoAAAANSUhEUgAAABAAAAAYCAIAAAB8wupbAAAAGklEQVR4nGP8z0AaYCJR/aiGUQ2jGkY1kAgABYwBL9c9L2YAAAAASUVORK5CYII=",
            "UklGRkgAAABXRUJQVlA4IDwAAAAwAwCdASoQABgAPm0skUWkIqGYBABABsSgC7LoB+AACEUAAP7wm0P/kFywuuRr/8gP+QH/ID/+PgIkAAA=",
            "UklGRhwAAABXRUJQVlA4TA8AAAAvD8AFAAcQ/Y/+ByKi/wEA"
        )
        val animated=listOf(
            "iVBORw0KGgoAAAANSUhEUgAAABAAAAAYCAIAAAB8wupbAAAACGFjVEwAAAACAAAAAPONk3AAAAAaZmNUTAAAAAAAAAAQAAAAGAAAAAAAAAAAAAEACgAArM8DogAAABpJREFUeJxj/M9AGmAiUf2ohlENoxpGNZAIAAWMAS/XPS9mAAAAGmZjVEwAAAABAAAAEAAAABgAAAAAAAAAAAABAAoAADe86XYAAAAhZmRBVAAAAAJ4nGNkYPjPQApgIkn1qIZRDaMaRjWQrAEAA44BL46+D/IAAAAASUVORK5CYII=",
            "UklGRtYAAABXRUJQVlA4WAoAAAACAAAADwAAFwAAQU5JTQYAAAAAAAAAAABBTk1GVAAAAAAAAAAAAA8AABcAAGQAAAJWUDggPAAAADADAJ0BKhAAGAA+bSySRaQioZgEAEAGxKALsugH4AAIRQAA/vCbQ/+QXLC65Gv/yA/5Af8gP/496kAAAEFOTUZOAAAAAAAAAAAADwAAFwAAZAAAAFZQOCA2AAAAlAIAnQEqEAAYAD5tLJJFgwCAAADYlADsAAmKpXAA/vkd2//+QH/+QH/+QH/8gP/+IXeyAwAA"
        )
        val file=java.io.File.createTempFile("media-corpus-", ".tmp",context.cacheDir)
        try {
            for(encoded in static) {
                val bytes=android.util.Base64.decode(encoded,android.util.Base64.DEFAULT)
                file.writeBytes(bytes)
                val bitmap=PhotoImport.decode(file)
                try {
                    assertEquals(16,bitmap.width)
                    assertEquals(24,bitmap.height)
                    val center=bitmap.getPixel(8,12)
                    assertTrue(Color.red(center)>200 && Color.green(center)<40 && Color.blue(center)<40)
                    assertEquals(255,Color.alpha(center))
                } finally { bitmap.recycle() }
                file.writeBytes(bytes.copyOf(bytes.size-1))
                assertThrows(IllegalArgumentException::class.java) { PhotoImport.decode(file).recycle() }
            }
            for(encoded in animated) {
                file.writeBytes(android.util.Base64.decode(encoded,android.util.Base64.DEFAULT))
                assertThrows(IllegalArgumentException::class.java) { PhotoImport.decode(file).recycle() }
            }
        } finally { file.delete() }
    }

    @Test fun jpegExifAllEightOrientationsPreserveQuadrantIdentity() {
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val file=java.io.File.createTempFile("exif-corpus-", ".jpg",context.cacheDir)
        val original=androidx.core.graphics.createBitmap(96,64)
        val colors=listOf(Color.RED,Color.GREEN,Color.BLUE,Color.YELLOW)
        val expected=listOf("RGBY","GRYB","YBGR","BYRG","RBGY","BRYG","YGBR","GYRB")
        try {
            for(y in 0 until original.height) for(x in 0 until original.width) {
                original.setPixel(x,y,colors[(y/32)*2+x/48])
            }
            for(orientation in 1..8) {
                file.outputStream().use { assertTrue(original.compress(Bitmap.CompressFormat.JPEG,100,it)) }
                androidx.exifinterface.media.ExifInterface(file.path).apply {
                    setAttribute(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,orientation.toString())
                    saveAttributes()
                }
                val bitmap=PhotoImport.decode(file)
                try {
                    assertEquals(if(orientation>=5)64 else 96,bitmap.width)
                    assertEquals(if(orientation>=5)96 else 64,bitmap.height)
                    val actual=StringBuilder()
                    for(y in listOf(1,3)) for(x in listOf(1,3)) {
                        val pixel=bitmap.getPixel(bitmap.width*x/4,bitmap.height*y/4)
                        fun distance(c:Int):Int = kotlin.math.abs(Color.red(c)-Color.red(pixel))+
                            kotlin.math.abs(Color.green(c)-Color.green(pixel))+
                            kotlin.math.abs(Color.blue(c)-Color.blue(pixel))
                        val index=colors.indices.minByOrNull {distance(colors[it])}!!
                        assertTrue("JPEG orientation $orientation: wrong quadrant color",distance(colors[index])<45)
                        assertEquals(255,Color.alpha(pixel))
                        actual.append("RGBY"[index])
                    }
                    assertEquals("EXIF orientation $orientation",expected[orientation-1],actual.toString())
                } finally { bitmap.recycle() }
            }
        } finally { original.recycle();file.delete() }
    }

    @Test fun displayP3PngConvertsToOpaqueSrgb() {
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        // Original 16x16 PNG, Display P3 chromaticities + D65 + sRGB transfer,
        // ICC generated with LittleCMS. Independent LCMS sRGB reference below.
        val encoded="iVBORw0KGgoAAAANSUhEUgAAABAAAAAQCAIAAACQkWg2AAABcmlDQ1BJQ0MgUHJvZmlsZQAAeJx1kDtIA0EQhr88xKAREVNYWFyhYpGAqKCCgsYiIiIxKvhqkstLyMXjLkGsbSwFWxtFsBMtxSKWKQVBG9FeLETBRmSdSwIJYnbZnY9/5x9mB9xzOd2wvdNg5AtWLBLW1tY3tNZX/PgIMIEW121zJhpdoOn6esDlxPuQU6t53r+rPZmydXD5hEd10yoITwov7BZMhw+EA3o2nhQ+Fg5a0qBw2dETVX5yOFPld4etldgsuL3CWqaBEw2sZy1DuE+4z8gV9Vo/zk/8qfzqssQeOb3EiBBGI0GRbXIUCEnMN/EMVTyL7IhDl9tkD0vyM2TFGRS1iE1KYlr0lOwce87M/87STo8MV6v7w9DyrNRnP7Qewc+hUt8nSv2cgkf+fpuv+/dfYKqklLqpa4Pj0NUO5eu6Nl+CqzFouzbjVrwieeS402n4OIeOdei+k/fN6pxq71wEYOkNZh/h8gwGJL9z6xfPemlleZpFTAAAAC1JREFUeJxj3JIXwIANzHHTwCrOhFUUDxjVQAxgmfMtBauEwZkz1LFhVAMxAAA+4wZcniLIEAAAAABJRU5ErkJggg=="
        val file=java.io.File.createTempFile("p3-corpus-", ".png",context.cacheDir)
        try {
            file.writeBytes(android.util.Base64.decode(encoded,android.util.Base64.DEFAULT))
            val bitmap=PhotoImport.decode(file)
            try {
                assertEquals(16,bitmap.width);assertEquals(16,bitmap.height)
                assertEquals(Bitmap.Config.ARGB_8888,bitmap.config)
                assertTrue(requireNotNull(bitmap.colorSpace).isSrgb)
                val expected=listOf(Color.rgb(191,106,73),Color.rgb(0,183,114),
                    Color.rgb(75,101,186),Color.rgb(128,128,128))
                var index=0
                for(y in listOf(4,12)) for(x in listOf(4,12)) {
                    val pixel=bitmap.getPixel(x,y)
                    val reference=expected[index++]
                    assertEquals(255,Color.alpha(pixel))
                    // Different decoder/ICC implementations may round slightly differently.
                    assertTrue("P3 red channel",kotlin.math.abs(Color.red(pixel)-Color.red(reference))<=10)
                    assertTrue("P3 green channel",kotlin.math.abs(Color.green(pixel)-Color.green(reference))<=10)
                    assertTrue("P3 blue channel",kotlin.math.abs(Color.blue(pixel)-Color.blue(reference))<=10)
                }
            } finally { bitmap.recycle() }
        } finally { file.delete() }
    }

    @Test fun pngSourcePixelBudgetRejectsBeforeDecoderAndBoundsAcceptedImage() {
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val file=java.io.File.createTempFile("pixel-budget-", ".png",context.cacheDir)
        // Complete, valid 1-bit grayscale PNG. Stream compressed zero scanlines:
        // no huge Bitmap allocation is needed to generate the adversarial input.
        fun writePng(width:Int,height:Int) {
            val compressed=java.io.ByteArrayOutputStream()
            java.util.zip.DeflaterOutputStream(compressed).use { out ->
                val row=ByteArray((width+7)/8+1)
                repeat(height) { out.write(row) }
            }
            val header=java.io.ByteArrayOutputStream()
            java.io.DataOutputStream(header).use { out ->
                out.writeInt(width);out.writeInt(height)
                out.write(byteArrayOf(1,0,0,0,0))
            }
            java.io.DataOutputStream(file.outputStream()).use { out ->
                out.writeLong(0x89504e470d0a1a0aUL.toLong())
                fun chunk(type:String,data:ByteArray) {
                    val tag=type.toByteArray(Charsets.US_ASCII)
                    val crc=java.util.zip.CRC32().apply { update(tag);update(data) }
                    out.writeInt(data.size);out.write(tag);out.write(data);out.writeInt(crc.value.toInt())
                }
                chunk("IHDR",header.toByteArray())
                chunk("IDAT",compressed.toByteArray())
                chunk("IEND",byteArrayOf())
            }
        }
        try {
            writePng(10001,10000)
            assertTrue(file.length()<100_000L)
            val failure=assertThrows(IllegalArgumentException::class.java) { PhotoImport.decode(file).recycle() }
            assertEquals("Image dimensions exceed source pixel budget",failure.message)
            writePng(3000,100)
            val accepted=PhotoImport.decode(file)
            try {
                assertTrue(accepted.width in 1..2048 && accepted.height in 1..2048)
                assertTrue(kotlin.math.abs(accepted.width.toDouble()/accepted.height-30.0)<1.0)
                assertEquals(Color.BLACK,accepted.getPixel(accepted.width/2,accepted.height/2))
            } finally { accepted.recycle() }
        } finally { file.delete() }
    }

    private fun launchProject(): ActivityScenario<MainActivity> {
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val intent=android.content.Intent(context,MainActivity::class.java)
            .putExtra("studio_test_project","test-"+java.util.UUID.randomUUID().toString())
        return ActivityScenario.launch(intent)
    }

    private fun frame(scenario: ActivityScenario<MainActivity>, after: Long): Long {
        val end = SystemClock.elapsedRealtime() + 15000
        while (SystemClock.elapsedRealtime() < end) {
            val latch = CountDownLatch(1)
            val valid = AtomicBoolean(false)
            var count = 0L
            scenario.onActivity { activity ->
                val view = activity.studioViewport
                if (view == null || view.screenPreparationPending || view.screenPreparationFailed ||
                    !view.holder.surface.isValid || view.submittedFrameCount <= after) {
                    latch.countDown()
                } else {
                    count = view.submittedFrameCount
                    val demo=view.demoScreenActive
                    val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
                    PixelCopy.request(view, bitmap, { code ->
                        try {
                            if (code == PixelCopy.SUCCESS) {
                                val groups = IntArray(4)
                                var paper=0;var forest=0
                                val pixels = IntArray(256*256)
                                bitmap.getPixels(pixels,0,256,0,0,256,256)
                                for (p in pixels) {
                                    val r=Color.red(p); val g=Color.green(p); val b=Color.blue(p)
                                    if(r>145 && g>140 && b>115 && r>=g && g>=b && r-b<65) paper++
                                    if(g>45 && g>1.22*r && g>1.06*b) forest++
                                    when {
                                        r>60 && 100*r>135*g && 100*r>135*b -> groups[0]++
                                        g>60 && 100*g>135*r && 100*g>135*b -> groups[1]++
                                        b>60 && 100*b>135*r && 100*b>135*g -> groups[2]++
                                        minOf(r,g)>80 && 100*minOf(r,g)>145*b && 100*maxOf(r,g)<145*minOf(r,g) -> groups[3]++
                                    }
                                }
                                valid.set(if(demo) paper>120 && forest>80 else groups.all { it > 30 })
                            }
                        } finally { bitmap.recycle(); latch.countDown() }
                    }, Handler(Looper.getMainLooper()))
                }
            }
            assertTrue(latch.await(3, TimeUnit.SECONDS))
            if (valid.get()) return count
            SystemClock.sleep(100)
        }
        throw AssertionError("Studio device did not render")
    }

    @Test fun fiveAdaptiveConfigurationCyclesPreserveProjectAndVisibleCanvas() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        launchProject().use { scenario ->
            frame(scenario, 0)
            lateinit var expected: ProjectDocument
            scenario.onActivity { activity ->
                activity.selectDevice(StudioDevice.TABLET)
                activity.selectComposition(com.androidmocks.model.StudioComposition.HERO)
                expected = requireNotNull(activity.activeDocument)
            }
            ProjectStore.get(context).flush(expected.projectId).get(15, TimeUnit.SECONDS).getOrThrow()
            frame(scenario, 0)
            val trace = StringBuilder()
            val dimensions = mutableSetOf<Pair<Int, Int>>()
            repeat(5) { index ->
                val landscape = index % 2 == 0
                val target = if (landscape) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                val orientation = if (landscape) android.content.res.Configuration.ORIENTATION_LANDSCAPE
                    else android.content.res.Configuration.ORIENTATION_PORTRAIT
                scenario.onActivity { it.requestedOrientation = target }
                val deadline = SystemClock.elapsedRealtime() + 20_000
                var ready = false
                while (!ready && SystemClock.elapsedRealtime() < deadline) {
                    scenario.onActivity { activity ->
                        val viewport = activity.studioViewport
                        ready = activity.resources.configuration.orientation == orientation &&
                            activity.activeDocument == expected && viewport != null &&
                            viewport.holder.surface.isValid && viewport.width > 0 && viewport.height > 0 &&
                            viewport.submittedFrameCount > 0 && !viewport.screenPreparationPending
                    }
                    if (!ready) SystemClock.sleep(100)
                }
                assertTrue("Resize $index did not restore the original project and native surface", ready)
                val submitted = frame(scenario, 0)
                scenario.onActivity { activity ->
                    val viewport = requireNotNull(activity.studioViewport)
                    assertEquals(expected, activity.activeDocument)
                    assertEquals(expected.scene.studioRig, viewport.displayedStudioRig)
                    assertEquals(1, viewport.engineOpenCount)
                    dimensions.add(viewport.width to viewport.height)
                    trace.append("cycle=$index,orientation=$orientation,viewport=${viewport.width}x${viewport.height},frame=$submitted\n")
                }
            }
            assertTrue("Configuration never resized the viewport", dimensions.size >= 2)
            val folder = java.io.File(context.cacheDir, "studio-visual").apply { mkdirs() }
            java.io.File(folder, "adaptive-configuration-cycles.txt").writeText(trace.toString())
        }
    }

    @Test fun livePreviewReusesNativeTextureAndRetiresUploadLeases() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        launchProject().use { scenario ->
            frame(scenario, 0)
            val bitmap = Bitmap.createBitmap(240, 480, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bitmap)
            val paint = android.graphics.Paint()
            for ((index, color) in listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW).withIndex()) {
                paint.color = color
                val x = (index % 2) * 120f
                val y = (index / 2) * 240f
                canvas.drawRect(x, y, x + 120f, y + 240f, paint)
            }
            val pixels = try { screenPixels(bitmap, StudioDevice.PHONE, ScreenFit.COVER) }
                finally { bitmap.recycle() }
            var original: ProjectDocument? = null
            scenario.onActivity {
                original = it.activeDocument
                requireNotNull(it.studioViewport).showRecordingPreview(pixels)
            }
            lateinit var initial: PreviewUploadStats
            scenario.onActivity { initial = requireNotNull(it.studioViewport?.previewUploadStats()) }
            val sync = mutableListOf<Long>()
            repeat(5) {
                scenario.onActivity {
                    val view = requireNotNull(it.studioViewport)
                    val t = SystemClock.elapsedRealtimeNanos()
                    view.showRecordingPreview(pixels)
                    sync.add(SystemClock.elapsedRealtimeNanos() - t)
                }
            }
            lateinit var baseline: PreviewUploadStats
            scenario.onActivity { baseline = requireNotNull(it.studioViewport?.previewUploadStats()) }
            assertEquals(5L, baseline.replacements - initial.replacements)
            val heapBefore = android.os.Debug.getNativeHeapAllocatedSize()
            val async = mutableListOf<Long>()
            val deadline = SystemClock.elapsedRealtime() + 20_000
            var attempts = 0
            while (async.size < 10 && SystemClock.elapsedRealtime() < deadline) {
                scenario.onActivity {
                    val view = requireNotNull(it.studioViewport)
                    val t = SystemClock.elapsedRealtimeNanos()
                    val accepted = view.showLiveRecordingPreview(pixels)
                    val elapsed = SystemClock.elapsedRealtimeNanos() - t
                    attempts++
                    if (accepted) async.add(elapsed)
                }
                SystemClock.sleep(50)
            }
            assertEquals("Accepted asynchronous uploads", 10, async.size)
            val retireDeadline = SystemClock.elapsedRealtime() + 10_000
            var retired = false
            while (!retired && SystemClock.elapsedRealtime() < retireDeadline) {
                scenario.onActivity {
                    val stats = requireNotNull(it.studioViewport?.previewUploadStats())
                    retired = stats.pending == 0 && stats.completions - baseline.completions == 10L
                }
                if (!retired) SystemClock.sleep(50)
            }
            assertTrue("Native descriptor callbacks did not retire ten leases", retired)
            lateinit var after: PreviewUploadStats
            scenario.onActivity {
                val view = requireNotNull(it.studioViewport)
                after = requireNotNull(view.previewUploadStats())
                assertEquals(1, view.engineOpenCount)
                assertEquals(original, it.activeDocument)
                view.clearRecordingPreview()
            }
            assertEquals("Live preview replaced a matching texture", baseline.replacements, after.replacements)
            assertTrue(after.allocations - baseline.allocations in 1L..2L)
            frame(scenario, 0)
            fun percentile(values: List<Long>, p: Double): Long =
                values.sorted()[(kotlin.math.ceil(values.size * p).toInt() - 1).coerceIn(0, values.lastIndex)]
            val heapAfter = android.os.Debug.getNativeHeapAllocatedSize()
            val evidence = java.io.File(context.cacheDir, "studio-visual").apply { mkdirs() }
            java.io.File(evidence, "preview-upload-metrics.txt").writeText(
                "scope=owner-thread submit latency; not end-to-end frame latency\n" +
                "sync_samples=${sync.size},sync_median_ns=${percentile(sync, .5)},sync_p95_ns=${percentile(sync, .95)}\n" +
                "async_samples=${async.size},async_median_ns=${percentile(async, .5)},async_p95_ns=${percentile(async, .95)}\n" +
                "attempts=$attempts,completed=10,allocations=${after.allocations-baseline.allocations}\n" +
                "native_heap_before=$heapBefore,native_heap_after=$heapAfter\n"
            )
        }
    }

    @Test fun boundedPhotoDecodeFitAndLiveReplacement() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val selfCheck = DeviceDiagnostics.checkSyntheticPngs()
        assertEquals(DeviceDiagnostics.PngSelfCheck(10, 10), selfCheck)
        val diagnostics = DeviceDiagnostics.collect(context)
        assertEquals(diagnostics.fdCount, diagnostics.fdClasses?.values?.sum())
        assertTrue(requireNotNull(diagnostics.ramClassMiB) > 0)
        assertTrue(requireNotNull(diagnostics.pssKiB) > 0)
        assertTrue(diagnostics.abis.isNotEmpty())
        diagnostics.avcProfiles?.let { assertEquals(diagnostics.totalAvcProfiles, it.size) }
        assertEquals("file", DeviceDiagnostics.fdClass("/data/private/project.json"))
        assertEquals("memfd", DeviceDiagnostics.fdClass("/memfd:private"))
        assertFalse(diagnostics.report().contains("/data/"))
        assertFalse(diagnostics.report().contains("content://"))
        assertEquals(android.os.Build.VERSION.SDK_INT, diagnostics.sdk)
        assertTrue("Runtime memory page size unavailable", (diagnostics.pageBytes ?: 0L) > 0L)
        assertTrue("FD snapshot unavailable", (diagnostics.fdCount ?: 0) > 0)
        assertTrue("Native heap snapshot unavailable", (diagnostics.nativeHeapBytes ?: -1L) >= 0L)
        assertTrue("App storage snapshot unavailable", (diagnostics.availableBytes ?: -1L) >= 0L)
        assertTrue(diagnostics.totalAvcProfiles > 0)
        diagnostics.advertisedAvcProfiles?.let { assertTrue(it in 0..diagnostics.totalAvcProfiles) }
        // Actual 24-bit PNG, not merely an opaque RGBA pixel buffer.
        val sample=java.nio.ByteBuffer.allocate(4*4*4)
        repeat(16) { sample.put(30);sample.put(90);sample.put(120);sample.put((-1).toByte()) }
        sample.flip()
        val rgb=StillPng.encode(com.androidmocks.model.StillSize(4,4),sample,requireOpaque=true)
        assertEquals(8,rgb[24].toInt())
        assertEquals(2,rgb[25].toInt())
        val jsonRoot=java.io.File(context.cacheDir,"project-json-"+java.util.UUID.randomUUID())
        try { checkProjectJson(jsonRoot) } finally { jsonRoot.deleteRecursively() }
        val file = java.io.File.createTempFile("synthetic-photo-", ".png", context.cacheDir)
        val original = Bitmap.createBitmap(240,480,Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(original)
        val paint = android.graphics.Paint()
        for ((index,color) in listOf(Color.RED,Color.GREEN,Color.BLUE,Color.YELLOW).withIndex()) {
            paint.color = color
            val x = (index%2)*120f
            val y = (index/2)*240f
            canvas.drawRect(x,y,x+120f,y+240f,paint)
        }
        try {
            file.outputStream().use { assertTrue(original.compress(Bitmap.CompressFormat.PNG,100,it)) }
            val decoded = PhotoImport.decode(file)
            try {
                assertEquals(240,decoded.width)
                assertEquals(480,decoded.height)
                val fitted = screenPixels(decoded,StudioDevice.PHONE,ScreenFit.COVER)
                assertEquals(1536,fitted.height)
                assertEquals(fitted.width*fitted.height*4,fitted.rgba.remaining())
                fun rgb(x:Int,y:Int):Int {
                    val offset=(y*fitted.width+x)*4
                    assertEquals(255,fitted.rgba.get(offset+3).toInt() and 255)
                    return Color.rgb(fitted.rgba.get(offset).toInt() and 255,
                        fitted.rgba.get(offset+1).toInt() and 255,fitted.rgba.get(offset+2).toInt() and 255)
                }
                assertEquals(Color.RED,rgb(fitted.width/4,fitted.height/4))
                assertEquals(Color.GREEN,rgb(fitted.width*3/4,fitted.height/4))
                assertEquals(Color.BLUE,rgb(fitted.width/4,fitted.height*3/4))
                assertEquals(Color.YELLOW,rgb(fitted.width*3/4,fitted.height*3/4))
                launchProject().use { scenario ->
                    var count = frame(scenario,0)
                    scenario.onActivity {
                        requireNotNull(it.studioViewport).showPhoto(requireNotNull(decoded.copy(Bitmap.Config.ARGB_8888,false)),ScreenFit.COVER)
                    }
                    count = frame(scenario,count)
                    // Import the actual synthetic PNG through the durable store, not a fake media reference.
                    val store=ProjectStore.get(context)
                    val imported=store.importPhotoStream { file.inputStream() }.get(15,TimeUnit.SECONDS)
                    lateinit var saved: ProjectDocument
                    scenario.onActivity { activity ->
                        activity.changeFit(ScreenFit.COVER)
                        activity.acceptImported(imported)
                        assertEquals(setOf(0xff0000,0x00ff00,0x0000ff,0xffff00),imported.palette.toSet())
                        activity.selectPaletteBackground(0xff0000)
                        assertEquals(0xff0000,activity.activeDocument?.scene?.customBackgroundRgb)
                        activity.undo()
                        assertNull(activity.activeDocument?.scene?.customBackgroundRgb)
                        activity.redo()
                        saved=requireNotNull(activity.activeDocument)
                        assertEquals(0xff0000,saved.scene.customBackgroundRgb)
                        assertEquals("COVER",saved.screenFit)
                    }
                    store.flush(saved.projectId).get(15,TimeUnit.SECONDS).getOrThrow()
                    scenario.recreate()
                    count=frame(scenario,0)
                    scenario.onActivity { assertEquals(saved,it.activeDocument) }
                    val restored=store.decodePhoto(requireNotNull(saved.screenMedia)).get(15,TimeUnit.SECONDS)
                    try {
                        assertEquals(decoded.width,restored.width)
                        assertEquals(decoded.height,restored.height)
                        assertEquals(Color.RED,restored.getPixel(60,120))
                        assertEquals(Color.GREEN,restored.getPixel(180,120))
                        assertEquals(Color.BLUE,restored.getPixel(60,360))
                        assertEquals(Color.YELLOW,restored.getPixel(180,360))
                    } finally { restored.recycle() }
                    scenario.onActivity { it.selectDevice(StudioDevice.TABLET) }
                    count = frame(scenario,count)
                    scenario.onActivity {
                        val viewport = requireNotNull(it.studioViewport)
                        assertEquals(1,viewport.modelReplacementCount)
                        viewport.changeScreenFit(ScreenFit.CONTAIN)
                        viewport.changeScreenFit(ScreenFit.COVER)
                        viewport.showPhoto(null,ScreenFit.CONTAIN)
                    }
                    frame(scenario,count)
                    scenario.onActivity {
                        val viewport = requireNotNull(it.studioViewport)
                        assertEquals(1,viewport.engineOpenCount)
                        assertEquals(1,viewport.modelReplacementCount)
                        assertFalse(viewport.screenPreparationPending)
                    }
                }
            } finally { decoded.recycle() }
            assertThrows(IllegalArgumentException::class.java) {
                PhotoImport.stage(java.io.ByteArrayInputStream(ByteArray(9)),file,8)
            }
            assertThrows(IllegalArgumentException::class.java) {
                PhotoImport.decode(file)
            }
        } finally { original.recycle(); file.delete() }
    }


    // Isolate the CPU conversion and Android PNG codec from GPU edge sampling.
    private fun verifyPngAlphaRamp() {
        val size = com.androidmocks.model.StillSize(256,2)
        val rgba = java.nio.ByteBuffer.allocate(size.byteCount)
        for (y in 0 until size.height) for (x in 0 until size.width) {
            val a = if (y == 0) x else 255-x
            rgba.put(a.toByte()); rgba.put((a/2).toByte()); rgba.put(0); rgba.put(a.toByte())
        }
        rgba.flip()
        val png = StillPng.encode(size,rgba)
        val decoded = requireNotNull(android.graphics.BitmapFactory.decodeByteArray(png,0,png.size))
        try {
            assertEquals(size.width,decoded.width)
            assertEquals(size.height,decoded.height)
            for (y in 0 until size.height) for (x in 0 until size.width) {
                val a = if (y == 0) x else 255-x
                val color = decoded.getPixel(x,y)
                assertEquals("PNG alpha ($x,$y)",a,Color.alpha(color))
                assertEquals("PNG premultiplied red ($x,$y)",a,(Color.red(color)*a+127)/255)
                assertTrue("PNG premultiplied green ($x,$y)",
                    kotlin.math.abs((Color.green(color)*a+127)/255-a/2)<=1)
                assertEquals("PNG blue ($x,$y)",0,Color.blue(color))
                if (a==0) assertEquals("PNG clear pixel",0,color)
            }
        } finally { decoded.recycle() }
    }


    private fun verifyOpaqueJpegCodec() {
        val size = com.androidmocks.model.StillSize(64,32)
        val rgba = java.nio.ByteBuffer.allocate(size.byteCount)
        for (y in 0 until size.height) for (x in 0 until size.width) {
            rgba.put(if (x < 32) 220.toByte() else 30.toByte())
            rgba.put(if (y < 16) 200.toByte() else 40.toByte())
            rgba.put(70.toByte()); rgba.put(255.toByte())
        }
        rgba.flip()
        val jpeg = StillPng.encode(size,rgba,StillFormat.JPEG)
        assertTrue(jpeg.size>4)
        assertEquals(255,jpeg[0].toInt() and 255)
        assertEquals(216,jpeg[1].toInt() and 255)
        assertEquals(255,jpeg[jpeg.lastIndex-1].toInt() and 255)
        assertEquals(217,jpeg.last().toInt() and 255)
        val image = requireNotNull(android.graphics.BitmapFactory.decodeByteArray(jpeg,0,jpeg.size))
        try {
            assertEquals(size.width,image.width); assertEquals(size.height,image.height)
            for (x in listOf(8,56)) for (y in listOf(4,28)) {
                val pixel = image.getPixel(x,y)
                assertEquals(255,Color.alpha(pixel))
                assertTrue(kotlin.math.abs(Color.red(pixel)-(if(x<32)220 else 30))<=12)
                assertTrue(kotlin.math.abs(Color.green(pixel)-(if(y<16)200 else 40))<=12)
                assertTrue(kotlin.math.abs(Color.blue(pixel)-70)<=12)
            }
        } finally { image.recycle() }
        // A single nonopaque pixel must fail rather than silently flatten.
        rgba.put(3,254.toByte())
        assertThrows(IllegalArgumentException::class.java) { StillPng.encode(size,rgba,StillFormat.JPEG) }
        assertEquals("image/jpeg",StillFormat.JPEG.mimeType)
        assertEquals("jpg",StillFormat.JPEG.extension)
    }

    @Test fun transparentStillHasAlphaAndPreservesViewport() {
        verifyOpaqueJpegCodec()
        verifyPngAlphaRamp()
        launchProject().use { scenario ->
            val before = frame(scenario,0)
            val latch = CountDownLatch(1)
            val output = java.util.concurrent.atomic.AtomicReference<Pair<com.androidmocks.model.StillSize,ByteArray>>()
            scenario.onActivity { activity ->
                val viewport = requireNotNull(activity.studioViewport)
                assertTrue(viewport.captureStill(true,256) { size, rgba ->
                    try { output.set(size to StillPng.encode(size,rgba)) }
                    finally { latch.countDown() }
                })
            }
            assertTrue("Offscreen readback timed out",latch.await(20,TimeUnit.SECONDS))
            val (size,bytes) = requireNotNull(output.get())
            assertEquals(256,maxOf(size.width,size.height))
            val bitmap = requireNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size))
            try {
                assertEquals(size.width,bitmap.width)
                assertEquals(size.height,bitmap.height)
                val pixels = IntArray(size.width*size.height)
                bitmap.getPixels(pixels,0,size.width,0,0,size.width,size.height)
                assertTrue("Transparent background",pixels.count { Color.alpha(it) == 0 } > pixels.size/10)
                assertTrue("Opaque geometry",pixels.count { Color.alpha(it) == 255 } > 30)
                for (x in listOf(2,bitmap.width-3)) for (y in listOf(2,bitmap.height-3)) {
                    assertEquals("Clear corner ($x,$y)",0,Color.alpha(bitmap.getPixel(x,y)))
                }
            } finally { bitmap.recycle() }
            fun alphaBounds(data:ByteArray): DoubleArray {
                val image=requireNotNull(android.graphics.BitmapFactory.decodeByteArray(data,0,data.size))
                try {
                    val pixels=IntArray(image.width*image.height)
                    image.getPixels(pixels,0,image.width,0,0,image.width,image.height)
                    var x0=image.width;var y0=image.height;var x1=0;var y1=0
                    for(y in 0 until image.height) for(x in 0 until image.width) if(Color.alpha(pixels[y*image.width+x])>128) {
                        x0=minOf(x0,x);y0=minOf(y0,y);x1=maxOf(x1,x+1);y1=maxOf(y1,y+1)
                    }
                    assertTrue(x1>x0 && y1>y0)
                    return doubleArrayOf(x0.toDouble()/image.width,y0.toDouble()/image.height,x1.toDouble()/image.width,y1.toDouble()/image.height)
                } finally { image.recycle() }
            }
            val baselineBounds=alphaBounds(bytes)
            frame(scenario,before)
            lateinit var viewport: FixtureViewport
            var w=0;var h=0
            scenario.onActivity { viewport=requireNotNull(it.studioViewport); w=viewport.width;h=viewport.height }
            for(aspect in listOf(com.androidmocks.model.StillAspect.STORY,com.androidmocks.model.StillAspect.CLASSIC,
                com.androidmocks.model.StillAspect.SQUARE,com.androidmocks.model.StillAspect.LANDSCAPE)) {
                val exact=requireNotNull(aspect.size(256))
                val done=CountDownLatch(1)
                val result=java.util.concurrent.atomic.AtomicReference<ByteArray>()
                scenario.onActivity {
                    assertSame(viewport,it.studioViewport)
                    assertTrue("Capture $aspect",viewport.captureStill(true,256,exact) { actual,rgba ->
                        try { assertEquals(exact,actual); result.set(StillPng.encode(actual,rgba)) }
                        finally { done.countDown() }
                    })
                }
                assertTrue("Readback $aspect",done.await(20,TimeUnit.SECONDS))
                val data=requireNotNull(result.get())
                val image=requireNotNull(android.graphics.BitmapFactory.decodeByteArray(data,0,data.size))
                try {
                    assertEquals(exact.width,image.width);assertEquals(exact.height,image.height)
                    val pixels=IntArray(image.width*image.height)
                    image.getPixels(pixels,0,image.width,0,0,image.width,image.height)
                    assertTrue("Visible device $aspect",pixels.count{Color.alpha(it)>128}>30)
                    assertTrue("Clear background $aspect",pixels.count{Color.alpha(it)==0}>30)
                } finally { image.recycle() }
                val baseCrop=com.androidmocks.model.StillCrop.fit(w,h,size)
                val targetCrop=com.androidmocks.model.StillCrop.fit(w,h,exact)
                val expected=doubleArrayOf(
                    (baseCrop.left+baselineBounds[0]*baseCrop.width-targetCrop.left)/targetCrop.width,
                    (baseCrop.top+baselineBounds[1]*baseCrop.height-targetCrop.top)/targetCrop.height,
                    (baseCrop.left+baselineBounds[2]*baseCrop.width-targetCrop.left)/targetCrop.width,
                    (baseCrop.top+baselineBounds[3]*baseCrop.height-targetCrop.top)/targetCrop.height)
                val actual=alphaBounds(data)
                for(i in 0..3) assertEquals("Crop alpha edge $aspect/$i",expected[i].coerceIn(0.0,1.0),actual[i],.04)
                scenario.onActivity { assertSame(viewport,it.studioViewport);assertEquals(w,viewport.width);assertEquals(h,viewport.height) }
            }
            scenario.onActivity { assertEquals(1,requireNotNull(it.studioViewport).engineOpenCount) }
        }
    }

    @Test fun gradientExportHasColorVariationAndTransparentModeExcludesIt() {
        launchProject().use { scenario ->
            val before = frame(scenario,0)
            scenario.onActivity { it.selectBackground(com.androidmocks.model.StudioBackground.GRADIENT_AMBER) }
            frame(scenario,before)
            fun capture(transparent: Boolean): Bitmap {
                val latch = CountDownLatch(1)
                val output = java.util.concurrent.atomic.AtomicReference<ByteArray>()
                scenario.onActivity { activity ->
                    assertTrue(requireNotNull(activity.studioViewport).captureStill(transparent,256) { size,rgba ->
                        try { output.set(StillPng.encode(size,rgba)) }
                        finally { latch.countDown() }
                    })
                }
                assertTrue(latch.await(20,TimeUnit.SECONDS))
                val bytes = requireNotNull(output.get())
                return requireNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size))
            }
            val opaque = capture(false)
            try {
                // Sample away from the device silhouette; the new radial sweep
                // brightens the middle relative to BOTH ends, not just the bottom.
                for(x in listOf(opaque.width/5,opaque.width*4/5)) {
                    val top = opaque.getPixel(x,2)
                    val middle = opaque.getPixel(x,opaque.height/2)
                    val bottom = opaque.getPixel(x,opaque.height-3)
                    for(pixel in listOf(top,middle,bottom)) assertEquals(255,Color.alpha(pixel))
                    assertTrue("Radial gradient should brighten toward center",
                        Color.red(middle)>maxOf(Color.red(top),Color.red(bottom))+15)
                }
            } finally { opaque.recycle() }
            val clear = capture(true)
            try {
                for(x in listOf(2,clear.width-3)) for(y in listOf(2,clear.height-3))
                    assertEquals("Transparent corner",0,Color.alpha(clear.getPixel(x,y)))
            } finally { clear.recycle() }
            scenario.onActivity { assertEquals(1,requireNotNull(it.studioViewport).engineOpenCount) }
        }
    }

    @Test fun contactShadowsKeepScreenAndTransparentExportAcrossDeviceReplacement() {
        launchProject().use { scenario ->
            var count = frame(scenario,0)
            scenario.onActivity {
                assertTrue(requireNotNull(it.activeDocument).scene.contactShadows)
                it.setContactShadows(false)
            }
            count = frame(scenario,count)
            scenario.onActivity { it.setContactShadows(true) }
            count = frame(scenario,count)
            scenario.onActivity { it.selectDevice(StudioDevice.TABLET) }
            count = frame(scenario,count)
            val latch = CountDownLatch(1)
            val result = java.util.concurrent.atomic.AtomicReference<ByteArray>()
            scenario.onActivity { activity ->
                assertTrue(requireNotNull(activity.studioViewport).captureStill(true,256) { size,rgba ->
                    try { result.set(StillPng.encode(size,rgba)) }
                    finally { latch.countDown() }
                })
            }
            assertTrue("Shadow-enabled PNG readback timed out",latch.await(20,TimeUnit.SECONDS))
            val bytes = requireNotNull(result.get())
            val bitmap = requireNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size))
            try {
                assertEquals(0,Color.alpha(bitmap.getPixel(2,2)))
                val pixels = IntArray(bitmap.width*bitmap.height)
                bitmap.getPixels(pixels,0,bitmap.width,0,0,bitmap.width,bitmap.height)
                assertTrue(pixels.count { Color.alpha(it) == 255 } > 30)
            } finally { bitmap.recycle() }
            count = frame(scenario,count)
            scenario.onActivity { it.setContactShadows(false) }
            count = frame(scenario,count)
            scenario.onActivity { it.undo() }
            frame(scenario,count)
            scenario.onActivity { assertEquals(1,requireNotNull(it.studioViewport).engineOpenCount) }
        }
    }

    @Test fun timelineScrubUsesDisplayedPoseAndDoesNotPolluteUndo() {
        launchProject().use { scenario ->
            var count = frame(scenario,0)
            val home = StudioDevice.PHONE.homeRig()
            val hero = com.androidmocks.model.StudioComposition.HERO.rig(StudioDevice.PHONE)
            scenario.onActivity {
                assertEquals(StudioDevice.PHONE.bound(home.orbit(18.0,-6.0).dolly(.66)),requireNotNull(it.studioViewport).displayedStudioRig)
                it.selectComposition(com.androidmocks.model.StudioComposition.FRONT)
                it.addMotionPose()
                it.selectComposition(com.androidmocks.model.StudioComposition.HERO)
                it.addMotionPose()
                it.scrubMotion(0)
                assertEquals(home,requireNotNull(it.studioViewport).displayedStudioRig)
            }
            count = frame(scenario,count)
            scenario.onActivity {
                it.scrubMotion(2_000_000)
                assertEquals(hero,requireNotNull(it.studioViewport).displayedStudioRig)
                it.undo()
                it.scrubMotion(0)
                assertEquals(home,requireNotNull(it.studioViewport).displayedStudioRig)
                it.exitMotionPreview()
                assertEquals(hero,requireNotNull(it.studioViewport).displayedStudioRig)
                assertEquals(1,requireNotNull(it.studioViewport).engineOpenCount)
            }
            frame(scenario,count)
        }
    }

    @Test fun opticalFocusKeepsTransparentReadbackAndRetainedEngine() {
        launchProject().use { scenario ->
            val before = frame(scenario,0)
            scenario.onActivity {
                it.selectComposition(com.androidmocks.model.StudioComposition.HERO)
                it.selectFocus(com.androidmocks.model.StudioFocus.PORTRAIT)
            }
            fun capture(transparent: Boolean, format: StillFormat = StillFormat.PNG): Bitmap {
                val latch = CountDownLatch(1)
                val result = java.util.concurrent.atomic.AtomicReference<ByteArray>()
                scenario.onActivity { activity ->
                    assertTrue(requireNotNull(activity.studioViewport).captureStill(transparent,256) { size,rgba ->
                        try { result.set(StillPng.encode(size,rgba,format)) }
                        finally { latch.countDown() }
                    })
                }
                assertTrue("Optical $format readback timed out",latch.await(20,TimeUnit.SECONDS))
                val bytes=requireNotNull(result.get())
                if(format==StillFormat.JPEG) {
                    assertTrue(bytes.size>4)
                    assertEquals(255,bytes[0].toInt() and 255)
                    assertEquals(216,bytes[1].toInt() and 255)
                    val folder=java.io.File(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,"studio-visual").apply { mkdirs() }
                    java.io.File(folder,"phone-opaque-focus.jpg").writeBytes(bytes)
                }
                return requireNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size))
            }
            val sharp=capture(true)
            try {
                for(x in listOf(2,sharp.width-3)) for(y in listOf(2,sharp.height-3))
                    assertEquals("Transparent corner",0,Color.alpha(sharp.getPixel(x,y)))
                val pixels=IntArray(sharp.width*sharp.height)
                sharp.getPixels(pixels,0,sharp.width,0,0,sharp.width,sharp.height)
                assertTrue(pixels.count { Color.alpha(it)>128 } > 30)
            } finally { sharp.recycle() }
            val opaque=capture(false)
            val opaqueWidth=opaque.width
            val opaqueHeight=opaque.height
            try {
                for(x in listOf(2,opaque.width-3)) for(y in listOf(2,opaque.height-3))
                    assertEquals("Opaque corner",255,Color.alpha(opaque.getPixel(x,y)))
                val pixels=IntArray(opaque.width*opaque.height)
                opaque.getPixels(pixels,0,opaque.width,0,0,opaque.width,opaque.height)
                assertTrue("Opaque output must contain visible variation",pixels.toSet().size>30)
            } finally { opaque.recycle() }
            val jpeg=capture(false,StillFormat.JPEG)
            try {
                assertEquals(opaqueWidth,jpeg.width)
                assertEquals(opaqueHeight,jpeg.height)
                val pixels=IntArray(jpeg.width*jpeg.height)
                jpeg.getPixels(pixels,0,jpeg.width,0,0,jpeg.width,jpeg.height)
                assertTrue("JPEG must be opaque",pixels.all { Color.alpha(it)==255 })
                assertTrue("JPEG must retain visible geometry",pixels.toSet().size>30)
            } finally { jpeg.recycle() }
            scenario.onActivity {
                it.selectFocus(com.androidmocks.model.StudioFocus.OFF)
                it.resetCamera()
            }
            frame(scenario,before)
            scenario.onActivity { assertEquals(1,requireNotNull(it.studioViewport).engineOpenCount) }
        }
    }

    /** Execute the virtual-node action exposed to an accessibility service.
     * UiAutomation exercises the provider, not the TalkBack application. */
    private fun performStudioSemanticAction(labelId:Int,
        action:(android.view.accessibility.AccessibilityNodeInfo)->Boolean) {
        val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val automation=instrumentation.uiAutomation
        val label=instrumentation.targetContext.getString(labelId)
        val packageName=instrumentation.targetContext.packageName
        val minimum=(48*instrumentation.targetContext.resources.displayMetrics.density).toInt()-1
        val service=requireNotNull(automation.serviceInfo)
        val previousFlags=service.flags
        service.flags=previousFlags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        automation.serviceInfo=service
        try {
            val deadline=SystemClock.elapsedRealtime()+5_000L
            while(SystemClock.elapsedRealtime()<deadline) {
                instrumentation.waitForIdleSync()
                val root=automation.rootInActiveWindow?.takeIf {it.packageName?.toString()==packageName}
                    ?: automation.windows.sortedByDescending {it.isActive || it.isFocused}
                        .asSequence().mapNotNull {it.root}.firstOrNull {it.packageName?.toString()==packageName}
                val queue=java.util.ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>()
                root?.let(queue::add)
                var visited=0
                while(queue.isNotEmpty() && visited++<512) {
                    val node=queue.removeFirst()
                    if(node.contentDescription?.toString()==label && node.isEnabled) {
                        val bounds=android.graphics.Rect()
                        node.getBoundsInScreen(bounds)
                        if(node.isVisibleToUser && bounds.width()>=minimum && bounds.height()>=minimum) {
                            assertTrue("Accessibility action rejected: $label",action(node))
                            instrumentation.waitForIdleSync()
                            return
                        }
                        node.performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
                    }
                    for(index in 0 until node.childCount) node.getChild(index)?.let(queue::add)
                }
                SystemClock.sleep(100)
            }
            throw AssertionError("Accessible control unavailable: $label")
        } finally {
            service.flags=previousFlags
            automation.serviceInfo=service
        }
    }

    /** Inject a real single-pointer drag into an accessible visible control. */
    private fun dragStudioControl(labelId:Int,fromX:Float,toX:Float,fromY:Float=.5f,toY:Float=.5f) {
        val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val automation=instrumentation.uiAutomation
        val label=instrumentation.targetContext.getString(labelId)
        val packageName=instrumentation.targetContext.packageName
        val minimum=(48*instrumentation.targetContext.resources.displayMetrics.density).toInt()-1
        val service=requireNotNull(automation.serviceInfo)
        val previousFlags=service.flags
        service.flags=previousFlags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        automation.serviceInfo=service
        val seen=linkedSetOf<String>()
        var bounds:android.graphics.Rect?=null
        try {
            val deadline=SystemClock.elapsedRealtime()+3_000L
            while(bounds==null && SystemClock.elapsedRealtime()<deadline) {
                instrumentation.waitForIdleSync()
                val active=automation.rootInActiveWindow
                val root=active?.takeIf { it.packageName?.toString()==packageName }
                    ?: automation.windows.sortedByDescending { it.isActive || it.isFocused }
                        .asSequence().mapNotNull { it.root }
                        .firstOrNull { it.packageName?.toString()==packageName }
                val queue=java.util.ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>()
                root?.let(queue::add)
                var visited=0
                while(queue.isNotEmpty() && visited++<512) {
                    val node=queue.removeFirst()
                    if(node.contentDescription?.toString()==label) {
                        val candidate=android.graphics.Rect()
                        node.getBoundsInScreen(candidate)
                        seen.add("$label visible=${node.isVisibleToUser} enabled=${node.isEnabled} bounds=$candidate")
                        if(node.isVisibleToUser && node.isEnabled &&
                            candidate.width()>=minimum && candidate.height()>=minimum) {
                            bounds=candidate
                            break
                        }
                        // A compact inspector may scroll its lower pad, but the
                        // actual injection still requires a fully visible touch surface.
                        if(node.isEnabled) node.performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
                    }
                    for(index in 0 until node.childCount) node.getChild(index)?.let(queue::add)
                }
                if(bounds==null) SystemClock.sleep(100)
            }
        } finally {
            service.flags=previousFlags
            automation.serviceInfo=service
        }
        val area=requireNotNull(bounds) { "Drag control unavailable: $label; required=$minimum px; nodes=$seen" }
        val down=SystemClock.uptimeMillis()
        fun send(action:Int,fraction:Float) {
            val x=area.left+area.width()*(fromX+(toX-fromX)*fraction)
            val y=area.top+area.height()*(fromY+(toY-fromY)*fraction)
            val event=android.view.MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0)
            try {
                event.source=android.view.InputDevice.SOURCE_TOUCHSCREEN
                instrumentation.sendPointerSync(event)
            } finally { event.recycle() }
        }
        send(android.view.MotionEvent.ACTION_DOWN,0f)
        try {
            for(step in 1..12) {
                SystemClock.sleep(20)
                send(android.view.MotionEvent.ACTION_MOVE,step/12f)
            }
        } finally { send(android.view.MotionEvent.ACTION_UP,1f) }
        instrumentation.waitForIdleSync()
    }

    private fun captureStudioEvidence(name: String) {
        val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        SystemClock.sleep(400)
        val bitmap=requireNotNull(instrumentation.uiAutomation.takeScreenshot()) { "Studio screenshot unavailable" }
        try {
            val folder=java.io.File(instrumentation.targetContext.cacheDir,"studio-visual").apply { mkdirs() }
            java.io.File(folder,name).outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
            }
        } finally { bitmap.recycle() }
    }

    /** PixelCopy proves a producer frame, not that SurfaceFlinger has presented it
     * in the rotated window. Retain the first compositor screenshot, then require
     * two consecutive visible marker frames inside the actual viewport bounds.
     */
    private fun captureLandscapeEvidence(scenario: ActivityScenario<MainActivity>) {
        val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val folder=java.io.File(instrumentation.targetContext.cacheDir,"studio-visual").apply { mkdirs() }
        val start=SystemClock.elapsedRealtime()
        val deadline=start+8_000L
        var attempt=0
        var consecutive=0
        val trace=java.io.File(folder,"landscape-presentation.txt")
        while(SystemClock.elapsedRealtime()<deadline) {
            instrumentation.waitForIdleSync()
            val bounds=studioBounds(scenario)
            val bitmap=instrumentation.uiAutomation.takeScreenshot()
            attempt++
            if(bitmap==null) {
                trace.appendText("elapsed=${SystemClock.elapsedRealtime()-start} attempt=$attempt screenshot=null\n")
                consecutive=0
                SystemClock.sleep(150)
                continue
            }
            try {
                fun save(name: String) {
                    java.io.File(folder,name).outputStream().use {
                        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
                    }
                }
                if(!java.io.File(folder,"landscape-first.png").exists()) save("landscape-first.png")
                val x=bounds[0]; val y=bounds[1]; val width=bounds[2]; val height=bounds[3]
                var paper=0;var forest=0
                val inside=bitmap.width>bitmap.height && x>=0 && y>=0 && width>0 && height>0 &&
                    x.toLong()+width<=bitmap.width && y.toLong()+height<=bitmap.height
                if(inside) {
                    val sample=Bitmap.createBitmap(bitmap,x,y,width,height)
                    try {
                        val scaled=Bitmap.createScaledBitmap(sample,256,256,false)
                        try {
                            val pixels=IntArray(256*256)
                            scaled.getPixels(pixels,0,256,0,0,256,256)
                            for(p in pixels) {
                                val r=Color.red(p); val g=Color.green(p); val b=Color.blue(p)
                                if(r>145 && g>140 && b>115 && r>=g && g>=b && r-b<65) paper++
                                if(g>45 && g>1.22*r && g>1.06*b) forest++
                            }
                        } finally { if(scaled!==sample) scaled.recycle() }
                    } finally { if(sample!==bitmap) sample.recycle() }
                }
                val visible=inside && paper>120 && forest>80
                consecutive=if(visible) consecutive+1 else 0
                trace.appendText("elapsed=${SystemClock.elapsedRealtime()-start} attempt=$attempt bounds=$bounds paper=$paper forest=$forest consecutive=$consecutive\n")
                if(consecutive>=2) {
                    save("tablet-landscape.png")
                    return
                }
                if(!visible && !java.io.File(folder,"landscape-first-invalid.png").exists())
                    save("landscape-first-invalid.png")
            } finally { bitmap.recycle() }
            SystemClock.sleep(150)
        }
        throw AssertionError("Landscape compositor did not present two visible Field Notes frames within 8s: ${trace.readText()}")
    }

    private data class FramingBounds(val left:Int,val top:Int,val right:Int,val bottom:Int,val width:Int,val height:Int) {
        val subjectHeight: Int get() = bottom-top+1
        fun hasMargin(): Boolean = left>0 && top>0 && right<width-1 && bottom<height-1
    }

    private fun captureTurntable(scenario: ActivityScenario<MainActivity>, name: String, transparent: Boolean = true): FramingBounds {
        val output=java.util.concurrent.atomic.AtomicReference<ByteArray>()
        val latch=CountDownLatch(1)
        scenario.onActivity { activity ->
            assertTrue(requireNotNull(activity.studioViewport).captureStill(transparent,768) { size,rgba ->
                try { output.set(StillPng.encode(size,rgba)) }
                finally { latch.countDown() }
            })
        }
        assertTrue("Turntable readback timed out",latch.await(20,TimeUnit.SECONDS))
        val bytes=requireNotNull(output.get())
        val image=requireNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size))
        val bounds = try {
            val pixels=IntArray(image.width*image.height)
            image.getPixels(pixels,0,image.width,0,0,image.width,image.height)
            assertTrue(pixels.count { Color.alpha(it)==255 }>100)
            if (transparent) assertTrue(pixels.count { Color.alpha(it)==0 }>100)
            else assertTrue("Opaque radial rear render",pixels.all { Color.alpha(it)==255 })
            assertTrue(pixels.toSet().size>30)
            var left=image.width;var top=image.height;var right=-1;var bottom=-1
            for(index in pixels.indices) if(Color.alpha(pixels[index])>=240) {
                val x=index%image.width;val y=index/image.width
                left=minOf(left,x);top=minOf(top,y);right=maxOf(right,x);bottom=maxOf(bottom,y)
            }
            FramingBounds(left,top,right,bottom,image.width,image.height)
        } finally { image.recycle() }
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        java.io.File(java.io.File(context.cacheDir,"studio-visual").apply { mkdirs() },name).writeBytes(bytes)
        return bounds
    }

    /** Same engine, materials, screen, output dimensions and alpha; only camera differs.
     * This measures framing improvement, not photorealism or PoseKit parity. */
    private fun captureMatchedDefaultFraming(scenario: ActivityScenario<MainActivity>) {
        lateinit var scene:com.androidmocks.model.Scene
        scenario.onActivity {
            scene=requireNotNull(it.activeDocument).scene
            val old=StudioDevice.PHONE.bound(StudioDevice.PHONE.homeRig().orbit(22.0,-8.0).dolly(.76))
            requireNotNull(it.studioViewport).showStudioScene(scene.withStudioRig(old).copy(contactShadows=false))
        }
        val old:FramingBounds
        val updated:FramingBounds
        try {
            old=captureTurntable(scenario,"default-framing-before.png")
            scenario.onActivity { requireNotNull(it.studioViewport).showStudioScene(scene.copy(contactShadows=false)) }
            updated=captureTurntable(scenario,"default-framing-after.png")
        } finally {
            scenario.onActivity { requireNotNull(it.studioViewport).showStudioScene(scene) }
        }
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        java.io.File(java.io.File(context.cacheDir,"studio-visual").apply { mkdirs() },"default-framing-metrics.txt").writeText(
            "old=$old\nupdated=$updated\nheight_ratio=${updated.subjectHeight.toDouble()/old.subjectHeight}\n")
        assertEquals(old.width to old.height,updated.width to updated.height)
        assertTrue("Updated device silhouette is clipped: $updated",updated.hasMargin())
        assertTrue("New default must enlarge subject by at least 7%: $old -> $updated",
            updated.subjectHeight >= old.subjectHeight * 1.07)
    }

    /** Real accessibility actions against Compose virtual nodes, not direct calls to editor state.
     * Android's provider text-search shortcut need not enumerate all virtual descendants.
     * Walk the current application window explicitly, keeping touch size and action assertions.
     */
    private fun clickStudioText(labelId: Int, performClick: Boolean=true, required: Boolean=true): Boolean {
        val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val automation=instrumentation.uiAutomation
        val label=instrumentation.targetContext.getString(labelId)
        val packageName=instrumentation.targetContext.packageName
        val service=requireNotNull(automation.serviceInfo)
        val previousFlags=service.flags
        service.flags=previousFlags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        automation.serviceInfo=service
        val seen=linkedSetOf<String>()
        try {
            val deadline=SystemClock.elapsedRealtime()+(if(required) 8_000L else 2_000L)
            while(SystemClock.elapsedRealtime()<deadline) {
                val active=automation.rootInActiveWindow
                val root=active?.takeIf { it.packageName?.toString()==packageName }
                    ?: automation.windows.sortedByDescending { it.isActive || it.isFocused }
                        .asSequence().mapNotNull { it.root }
                        .firstOrNull { it.packageName?.toString()==packageName }
                val queue=java.util.ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>()
                root?.let(queue::add)
                var visited=0
                while(queue.isNotEmpty() && visited++<512) {
                    val node=queue.removeFirst()
                    val name=node.text?.toString()
                    val description=node.contentDescription?.toString()
                    if(seen.size<40 && (name!=null || description!=null)) {
                        seen.add("${name ?: ""}/${description ?: ""} visible=${node.isVisibleToUser} clickable=${node.isClickable}")
                    }
                    if(name==label || description==label) {
                        var item:android.view.accessibility.AccessibilityNodeInfo?=node
                        repeat(4) {
                            val candidate=item ?: return@repeat
                            if(candidate.isClickable && candidate.isEnabled && candidate.isVisibleToUser) {
                                val bounds=android.graphics.Rect()
                                candidate.getBoundsInScreen(bounds)
                                val density=instrumentation.targetContext.resources.displayMetrics.density
                                // Modal and scroll transitions can expose only a few pixels
                                // of an otherwise valid target. Never click or pass a clipped
                                // target: re-query after requesting that it be fully visible.
                                val minimum=(48*density).toInt()-1
                                if(bounds.height()<minimum || bounds.width()<minimum) {
                                    if(seen.size<40) seen.add("$label clipped: ${bounds.width()}x${bounds.height()} px; required $minimum")
                                    if(performClick) candidate.performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
                                    return@repeat
                                }
                                assertTrue("$label touch target: ${bounds.width()}x${bounds.height()} px",bounds.height()>=minimum && bounds.width()>=minimum)
                                if(!performClick) return true
                                if(candidate.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)) {
                                    instrumentation.waitForIdleSync()
                                    return true
                                }
                            } else if(performClick) candidate.performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
                            item=candidate.parent
                        }
                    }
                    for(index in 0 until node.childCount) node.getChild(index)?.let(queue::add)
                }
                SystemClock.sleep(100)
            }
            if(!required) return false
            throw AssertionError("Accessible editor action unavailable: $label; nodes=$seen")
        } finally {
            service.flags=previousFlags
            automation.serviceInfo=service
        }
    }

    /** Observe the real Back transition through interactive windows, not only the
     * active accessibility root (API 26 loses that root after the dialog closes).
     * Require a focused editor and no sheet across visible application windows.
     */
    private fun dismissStudioExport(scenario: ActivityScenario<MainActivity>, attempt: String) {
        val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val automation=instrumentation.uiAutomation
        val sheetLabel=instrumentation.targetContext.getString(R.string.still_aspect)
        val poseLabel=instrumentation.targetContext.getString(R.string.studio_camera)
        val packageName=instrumentation.targetContext.packageName
        val service=requireNotNull(automation.serviceInfo)
        val previousFlags=service.flags
        val trace=StringBuilder()
        service.flags=previousFlags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        automation.serviceInfo=service
        try {
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            val started=SystemClock.elapsedRealtime()
            val deadline=started+8_000L
            var stableSince=0L
            while(SystemClock.elapsedRealtime()<deadline) {
                instrumentation.waitForIdleSync()
                val active=automation.rootInActiveWindow
                val windows=automation.windows
                val roots=linkedMapOf<Int,Pair<android.view.accessibility.AccessibilityNodeInfo,Boolean>>()
                for(window in windows) {
                    val root=window.root ?: continue
                    if(root.packageName?.toString()==packageName)
                        roots[root.windowId]=root to (window.isActive || window.isFocused)
                }
                if(active!=null && active.packageName?.toString()==packageName && !roots.containsKey(active.windowId))
                    roots[active.windowId]=active to true
                var sheet=false
                var pose=false
                var complete=true
                for((root,foreground) in roots.values) {
                    val queue=java.util.ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>()
                    queue.add(root)
                    var visited=0
                    while(queue.isNotEmpty() && visited++<512) {
                        val node=queue.removeFirst()
                        val text=node.text?.toString()
                        val desc=node.contentDescription?.toString()
                        if(text==sheetLabel || desc==sheetLabel) sheet=true
                        if(foreground && (text==poseLabel || desc==poseLabel) && node.isVisibleToUser) pose=true
                        for(index in 0 until node.childCount) node.getChild(index)?.let(queue::add)
                    }
                    if(queue.isNotEmpty()) complete=false
                }
                var activityFocused=false
                scenario.onActivity { activity -> activityFocused=activity.hasWindowFocus() && !activity.isFinishing && !activity.isDestroyed }
                val now=SystemClock.elapsedRealtime()
                trace.appendLine("elapsed=${now-started} active=${active?.packageName}/${active?.windowId} windows=${windows.map { "${it.id}:${it.isActive}:${it.isFocused}" }} roots=${roots.keys} sheet=$sheet pose=$pose complete=$complete focus=$activityFocused")
                if(pose && !sheet && complete && activityFocused) {
                    if(stableSince==0L) stableSince=now
                    if(now-stableSince>=250L) return
                } else stableSince=0L
                SystemClock.sleep(100)
            }
            runCatching {
                val folder=java.io.File(instrumentation.targetContext.cacheDir,"studio-visual").apply { mkdirs() }
                java.io.File(folder,"dismiss-$attempt.txt").writeText(trace.toString())
                captureStudioEvidence("dismiss-$attempt.png")
            }.onFailure { android.util.Log.w("StudioIntegrationTest","Dismissal evidence unavailable",it) }
            throw AssertionError("Export sheet did not finish dismissing to the editor: $attempt\n$trace")
        } finally {
            service.flags=previousFlags
            automation.serviceInfo=service
        }
    }

    private fun studioBounds(scenario:ActivityScenario<MainActivity>): List<Int> {
        var result=emptyList<Int>()
        scenario.onActivity { activity ->
            val view=requireNotNull(activity.studioViewport)
            val location=IntArray(2);view.getLocationOnScreen(location)
            result=listOf(location[0],location[1],view.width,view.height)
        }
        return result
    }

    @Test fun launchSwitchZoomUndoWithoutRecreatingEngine() {
        launchProject().use { scenario ->
            var count = frame(scenario,0)
            val arguments=androidx.test.platform.app.InstrumentationRegistry.getArguments()
            if(arguments.getString("studio_font200")=="true") scenario.onActivity {
                assertTrue("Expected 200% font scale",it.resources.configuration.fontScale>=1.99f)
            }
            val font200=arguments.getString("studio_font200")=="true"
            if(font200) {
                // Initial large-text controls must be available without scrolling or opening a picker.
                clickStudioText(R.string.photo_import,performClick=false)
                clickStudioText(R.string.studio_actions,performClick=false)
                clickStudioText(R.string.studio_export,performClick=false)
            }
            scenario.onActivity { assertTrue("Consumer launch must use Field Notes",requireNotNull(it.studioViewport).demoScreenActive) }
            captureStudioEvidence("phone-editor.png")
            if(!font200) {
                captureMatchedDefaultFraming(scenario)
                count=frame(scenario,count)
            }
            val initialBounds=studioBounds(scenario)
            clickStudioText(R.string.studio_camera)
            assertEquals("Tab must not resize canvas",initialBounds,studioBounds(scenario))
            captureStudioEvidence("phone-pose-rulers.png")
            if(!font200) {
                fun checkDrag(label:Int,fromX:Float,toX:Float,fromY:Float=.5f,toY:Float=.5f) {
                    lateinit var before:com.androidmocks.model.Scene
                    scenario.onActivity { before=requireNotNull(it.activeDocument).scene }
                    dragStudioControl(label,fromX,toX,fromY,toY)
                    scenario.onActivity {
                        assertNotEquals("Drag must edit scene",before,requireNotNull(it.activeDocument).scene)
                        it.undo()
                        assertEquals("Exactly one undo restores the drag",before,requireNotNull(it.activeDocument).scene)
                    }
                    assertEquals(initialBounds,studioBounds(scenario))
                }
                checkDrag(R.string.pose_yaw,.2f,.8f)
                checkDrag(R.string.studio_pan_pad,.2f,.8f,.45f,.55f)
                // Test the actual accessibility provider's progress and custom
                // actions independently from the pointer gesture path.
                fun checkSemanticEdit(label:Int,action:(android.view.accessibility.AccessibilityNodeInfo)->Boolean) {
                    lateinit var before:com.androidmocks.model.Scene
                    scenario.onActivity {before=requireNotNull(it.activeDocument).scene}
                    performStudioSemanticAction(label,action)
                    scenario.onActivity {
                        assertNotEquals("Semantic action must edit scene",before,requireNotNull(it.activeDocument).scene)
                        it.undo()
                        assertEquals("Semantic edit is one undo step",before,requireNotNull(it.activeDocument).scene)
                    }
                    assertEquals(initialBounds,studioBounds(scenario))
                }
                checkSemanticEdit(R.string.pose_yaw) {node ->
                    val range=requireNotNull(node.rangeInfo)
                    val requested=if(range.current<0f)30f else -30f
                    val id=android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id
                    assertTrue(node.actionList.any {it.id==id})
                    node.performAction(id,android.os.Bundle().apply {
                        putFloat(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE,requested)
                    })
                }
                val panLeft=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                    .targetContext.getString(R.string.studio_pan_left)
                checkSemanticEdit(R.string.studio_pan_pad) {node ->
                    val action=requireNotNull(node.actionList.firstOrNull {it.label?.toString()==panLeft})
                    node.performAction(action.id)
                }
                count=frame(scenario,count)
                clickStudioText(R.string.studio_lighting)
                assertEquals("Light tab must not resize canvas",initialBounds,studioBounds(scenario))
                captureStudioEvidence("phone-light-aim.png")
                checkDrag(R.string.studio_light_aim,.2f,.8f,.45f,.55f)
                scenario.onActivity {
                    val prior=requireNotNull(it.activeDocument).scene
                    it.selectShadowPlacement(com.androidmocks.model.ShadowPlacement.BEHIND)
                    assertEquals(com.androidmocks.model.ShadowPlacement.BEHIND,it.activeDocument?.scene?.shadowPlacement)
                    it.undo();assertEquals(prior,it.activeDocument?.scene)
                    it.setFocusDistance(.4);assertEquals(.4,requireNotNull(it.activeDocument?.scene?.focusDistanceMeters),0.0)
                    it.setFocusDistance(null);assertNull(it.activeDocument?.scene?.focusDistanceMeters)
                    it.undo();assertEquals(.4,requireNotNull(it.activeDocument?.scene?.focusDistanceMeters),0.0)
                    it.undo();assertEquals(prior,it.activeDocument?.scene)
                }
                count=frame(scenario,count)
                if(android.os.Build.VERSION.SDK_INT>=29) {
                    // The actual safe-area width can select the compact toolbar even at normal font scale.
                    // Exercise the real Actions menu when present, otherwise the direct mode button.
                    val compact=clickStudioText(R.string.studio_actions,required=false)
                    clickStudioText(R.string.studio_mode_video)
                    assertEquals("Video mode must not resize canvas",initialBounds,studioBounds(scenario))
                    captureStudioEvidence("phone-video-mode.png")
                    if(compact) clickStudioText(R.string.studio_actions)
                    clickStudioText(R.string.studio_mode_photo)
                    assertEquals("Photo mode must not resize canvas",initialBounds,studioBounds(scenario))
                }
            }
            if(font200) {
                // The compact aspect action now opens its own menu, not Export.
                clickStudioText(R.string.studio_actions)
                clickStudioText(R.string.still_match)
                clickStudioText(R.string.ratio_square)
                assertEquals("Compact aspect menu must not resize canvas",initialBounds,studioBounds(scenario))
                clickStudioText(R.string.studio_export)
            } else clickStudioText(R.string.studio_export)
            clickStudioText(R.string.still_save,performClick=false)
            if(android.os.Build.VERSION.SDK_INT>=29) clickStudioText(R.string.still_gallery,performClick=false)
            if(!font200) captureStudioEvidence("phone-export-menu.png")
            clickStudioText(R.string.ratio_square)
            dismissStudioExport(scenario,"square")
            assertEquals("Aspect must not resize canvas",initialBounds,studioBounds(scenario))
            captureStudioEvidence("crop-square.png")
            clickStudioText(R.string.studio_export)
            clickStudioText(R.string.still_match)
            dismissStudioExport(scenario,"match")
            clickStudioText(R.string.studio_device)
            assertEquals("Returning to device must not resize canvas",initialBounds,studioBounds(scenario))
            scenario.onActivity {
                it.selectComposition(com.androidmocks.model.StudioComposition.FRONT)
                assertEquals(StudioDevice.PHONE.homeRig(),requireNotNull(it.studioViewport).displayedStudioRig)
            }
            count=frame(scenario,count)
            captureTurntable(scenario,"phone-front.png")
            scenario.onActivity { it.selectComposition(com.androidmocks.model.StudioComposition.HERO) }
            count=frame(scenario,count)
            captureTurntable(scenario,"phone-hero.png")
            scenario.onActivity { it.selectGlare(com.androidmocks.model.StudioGlare.SUBTLE) }
            captureTurntable(scenario,"phone-glare-subtle.png")
            scenario.onActivity { it.selectGlare(com.androidmocks.model.StudioGlare.CRISP) }
            captureTurntable(scenario,"phone-glare-crisp.png")
            scenario.onActivity {
                assertEquals(com.androidmocks.model.StudioGlare.CRISP,it.activeDocument?.scene?.glare)
                it.undo()
                assertEquals(com.androidmocks.model.StudioGlare.SUBTLE,it.activeDocument?.scene?.glare)
                it.redo()
                assertEquals(com.androidmocks.model.StudioGlare.CRISP,it.activeDocument?.scene?.glare)
                it.selectGlare(com.androidmocks.model.StudioGlare.OFF)
            }
            scenario.onActivity {
                val scene=com.androidmocks.model.Scene()
                requireNotNull(it.studioViewport).showStudioScene(scene.copy(studioRig=StudioDevice.PHONE.homeRig().orbit(180.0,0.0)))
            }
            captureTurntable(scenario,"phone-rear.png")
            scenario.onActivity {
                val scene=com.androidmocks.model.Scene(lighting=com.androidmocks.model.StudioLighting.REAR)
                requireNotNull(it.studioViewport).showStudioScene(scene.copy(studioRig=StudioDevice.PHONE.homeRig().orbit(180.0,0.0)))
            }
            captureTurntable(scenario,"phone-rear-studio.png")
            scenario.onActivity {
                val scene=com.androidmocks.model.Scene(lighting=com.androidmocks.model.StudioLighting.REAR)
                val rig=StudioDevice.PHONE.bound(StudioDevice.PHONE.homeRig().orbit(160.0,-8.0).dolly(.82))
                requireNotNull(it.studioViewport).showStudioScene(scene.copy(studioRig=rig))
            }
            captureTurntable(scenario,"phone-rear-oblique.png")
            scenario.onActivity { it.resetCamera() }
            count=frame(scenario,count)
            lateinit var viewport: FixtureViewport
            scenario.onActivity { viewport = requireNotNull(it.studioViewport) }
            var replacements=0
            scenario.onActivity { replacements=viewport.modelReplacementCount }
            for(finish in com.androidmocks.model.StudioFinish.entries.drop(1)) {
                scenario.onActivity { it.selectFinish(finish) }
                count=frame(scenario,count)
                scenario.onActivity {
                    assertEquals(finish,it.activeDocument?.scene?.finish)
                    assertSame(viewport,it.studioViewport)
                    assertEquals(replacements,viewport.modelReplacementCount)
                    assertEquals(1,viewport.engineOpenCount)
                }
            }
            scenario.onActivity { it.selectFinish(com.androidmocks.model.StudioFinish.TITANIUM) }
            count=frame(scenario,count)
            for (device in listOf(StudioDevice.TABLET, StudioDevice.SLAB, StudioDevice.PHONE)) {
                scenario.onActivity { it.selectDevice(device) }
                count = frame(scenario,count)
                scenario.onActivity {
                    assertSame(viewport,it.studioViewport)
                    assertEquals(1,viewport.engineOpenCount)
                }
                if (device==StudioDevice.TABLET) captureStudioEvidence("tablet-editor.png")
                // Matched opaque radial backdrop, rear light and oblique pose for all archetypes.
                scenario.onActivity {
                    val original = requireNotNull(it.activeDocument).scene
                    val rig = device.bound(device.homeRig().orbit(160.0,-8.0).dolly(.82))
                    requireNotNull(it.studioViewport).showStudioScene(original.copy(
                        lighting=com.androidmocks.model.StudioLighting.REAR,
                        background=com.androidmocks.model.StudioBackground.GRADIENT_SLATE,
                        customBackgroundRgb=null,studioRig=rig))
                }
                captureTurntable(scenario,"${device.name.lowercase()}-rear-opaque.png",transparent=false)
                scenario.onActivity {
                    requireNotNull(it.studioViewport).showStudioScene(requireNotNull(it.activeDocument).scene)
                }
                count=frame(scenario,count)
            }
            scenario.onActivity { it.zoom(0.85) }
            count = frame(scenario,count)
            scenario.onActivity { it.undo() }
            count = frame(scenario,count)
            scenario.onActivity { it.redo() }
            frame(scenario,count)
            scenario.onActivity { assertEquals(1,viewport.engineOpenCount) }
            scenario.onActivity { it.selectDevice(StudioDevice.TABLET) }
            scenario.onActivity { it.requestedOrientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            val deadline=SystemClock.elapsedRealtime()+20_000L
            var landscape=false
            while(!landscape && SystemClock.elapsedRealtime()<deadline) {
                runCatching { scenario.onActivity { activity ->
                    landscape=activity.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE &&
                        activity.resources.configuration.screenWidthDp>=600 && activity.studioViewport?.holder?.surface?.isValid==true
                } }
                if(!landscape) SystemClock.sleep(150)
            }
            assertTrue("Adaptive landscape inspector unavailable",landscape)
            frame(scenario,0)
            captureLandscapeEvidence(scenario)
        }
    }
}
