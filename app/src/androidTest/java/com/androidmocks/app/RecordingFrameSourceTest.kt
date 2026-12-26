package com.androidmocks.app

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.androidmocks.model.RecordingPreviewBudget
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.InterruptedIOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.UUID

/** Real MediaExtractor and video decode; no Activity, viewport, codec encoder or EGL. */
@RunWith(AndroidJUnit4::class)
class RecordingFrameSourceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun sandbox() = File(instrumentation.targetContext.cacheDir,"recording-test-"+UUID.randomUUID()).also {
        check(it.mkdir())
    }

    @Test fun actualVfrBFramesAndAnonymousFile() {
        val cache = sandbox()
        try {
            RecordingFrameSource.open(cache,{true}) { instrumentation.context.assets.open("recording-vfr.mp4") }.use { source ->
                assertTrue(cache.listFiles()!!.isEmpty())
                val times = listOf(0L,80_000L,440_000L,720_000L,1_040_000L)
                val decoderTimes = List(source.samples.count,source.samples::decoderTimeAt)
                val offset = decoderTimes.first()
                assertEquals(times,List(source.samples.count,source.samples::timeAt))
                assertEquals(times.map { it+offset },decoderTimes)
                android.util.Log.i("RecordingFrameTest","relativeUs=$times nativeUs=$decoderTimes")
                assertEquals(2,source.samples.indexAt(600_000))
                val channelMask = listOf(4,2,1,6,5)
                for (i in times.indices) {
                    val preview = source.preview(i)
                    try {
                        assertEquals(240,preview.width)
                        assertEquals(320,preview.height)
                        val pixel = preview.getPixel(120,160)
                        val mask = (if(Color.red(pixel)>180) 4 else 0) or (if(Color.green(pixel)>180) 2 else 0) or
                            (if(Color.blue(pixel)>180) 1 else 0)
                        assertEquals("Unexpected color marker at ${times[i]}us",channelMask[i],mask)
                    } finally { preview.recycle() }
                }
            }
            assertTrue(cache.listFiles()!!.isEmpty())
        } finally { cache.deleteRecursively() }
    }

    @Test fun singleDecoderReturnsOnlyExactTrimmedMarkersAndCancelsWithoutAPartialLoop() {
        val cache = sandbox()
        try {
            RecordingFrameSource.open(cache,{true}) { instrumentation.context.assets.open("recording-vfr.mp4") }.use { source ->
                val seen = source.previewLoop(1,4)
                try { assertEquals(listOf(2,1,6),seen.map(::mask)) }
                finally { seen.forEach(Bitmap::recycle) }
                var calls = 0
                assertThrows(InterruptedIOException::class.java) {
                    source.previewLoop(1,4) { ++calls < 120 }
                }
                // Retry on the same anonymous file after a partially decoded frame.
                val retry = source.previewLoop(2,5)
                try { assertEquals(listOf(1,6,5),retry.map(::mask)) }
                finally { retry.forEach(Bitmap::recycle) }
                assertTrue(cache.listFiles()!!.isEmpty())
            }
        } finally { cache.deleteRecursively() }
    }

    @Test fun controllerCancelsOldLoopAndCommitsOnlyExplicitlyInspectedFullSizeStill() {
        val parent = sandbox()
        val context = object: ContextWrapper(instrumentation.targetContext) {
            override fun getFilesDir() = parent
            override fun getCacheDir() = parent
        }
        val store = ProjectStore(context)
        val id = UUID.randomUUID().toString()
        val saved = CountDownLatch(1)
        var callback: Triple<String,Int,Int>? = null
        val controller = RecordingFrameController(context,store) { project,photo ->
            val bitmap = photo.takeBitmap()
            try { callback = Triple(project,bitmap.height,mask(bitmap)) }
            finally { bitmap.recycle(); store.release(photo); saved.countDown() }
        }
        fun onMain(run: ()->Unit) = instrumentation.runOnMainSync(run)
        fun waitFor(matches: (RecordingFrameController.Ui)->Boolean) {
            repeat(300) {
                var ready = false
                onMain { ready = controller.ui?.let(matches)==true }
                if (ready) return
                Thread.sleep(50)
            }
            fail("Recording picker controller did not reach expected state")
        }
        try {
            onMain { controller.openStream(id) { instrumentation.context.assets.open("recording-vfr.mp4") } }
            waitFor { !it.loading && it.preview!=null && it.selected==0 }
            onMain { controller.select(1) }
            waitFor { !it.loading && it.selected==1 }
            onMain { controller.setIn(); controller.select(4) }
            waitFor { !it.loading && it.selected==4 }
            onMain {
                controller.setOut()
                controller.playLoop()
                assertTrue(controller.ui!!.preparingLoop)
                controller.stopLoop()
                controller.playLoop()
            }
            waitFor { it.playing!=null }
            onMain {
                val loop = controller.ui!!.playing!!
                assertEquals(listOf(2,1,6),loop.frames.map(::mask))
                controller.useFrame() // During playback, this must never implicitly save a frame.
                assertEquals(1L,saved.count)
                controller.inspect(1+loop.range.offsetAt(360_000L))
            }
            waitFor { !it.loading && it.playing==null && it.selected==2 }
            onMain { assertEquals(1,mask(controller.ui!!.preview!!)); controller.useFrame() }
            assertTrue(saved.await(15,TimeUnit.SECONDS))
            assertEquals(Triple(id,320,1),callback)
        } finally {
            onMain { controller.dismiss() }
            try { store.collect().get(10,TimeUnit.SECONDS) }
            finally { parent.deleteRecursively() }
        }
    }

    @Test fun cancelledBlockedProviderDoesNotHoldDecoderOrReplaceNewRecording() {
        val root=sandbox()
        val context=object:ContextWrapper(instrumentation.targetContext) {
            override fun getFilesDir()=root
            override fun getCacheDir()=root
        }
        val entered=CountDownLatch(1)
        val unblock=CountDownLatch(1)
        val closed=CountDownLatch(1)
        val applied=CountDownLatch(1)
        var committed:Pair<String,Int>?=null
        val store=ProjectStore(context)
        val controller=RecordingFrameController(context,store) { id,photo ->
            val bitmap=photo.takeBitmap()
            try { committed=id to mask(bitmap) }
            finally { bitmap.recycle(); store.release(photo); applied.countDown() }
        }
        fun awaitPreview(index:Int,expectedColor:Int) {
            repeat(300) {
                var ready=false
                instrumentation.runOnMainSync {
                    val ui=controller.ui
                    ready=ui!=null && !ui.loading && !ui.unavailable && ui.selected==index &&
                        ui.preview?.let(::mask)==expectedColor
                }
                if (ready) return
                Thread.sleep(50)
            }
            fail("Replacement recording did not decode frame $index while its predecessor was blocked")
        }
        try {
            instrumentation.runOnMainSync {
                controller.openStream("cancelled-recording") {
                    object:InputStream() {
                        override fun read():Int = error("Expected chunk read")
                        override fun read(b:ByteArray,off:Int,len:Int):Int {
                            entered.countDown()
                            check(unblock.await(40,TimeUnit.SECONDS))
                            b[off]=7
                            return 1
                        }
                        override fun close() { closed.countDown() }
                    }
                }
            }
            assertTrue("Synthetic provider did not block",entered.await(10,TimeUnit.SECONDS))
            assertTrue("An open provider must not expose a named recording",root.listFiles()!!.isEmpty())
            instrumentation.runOnMainSync {
                controller.dismiss()
                assertNull(controller.ui)
                controller.openStream("replacement-recording") {
                    instrumentation.context.assets.open("recording-vfr.mp4")
                }
            }
            awaitPreview(0,4)
            instrumentation.runOnMainSync { controller.select(1) }
            awaitPreview(1,2)
            assertEquals("Old provider must still be blocked while real decoder delivers replacement",1L,closed.count)
            assertEquals("Review does not save",1L,applied.count)
            unblock.countDown()
            assertTrue("Late provider stream was not closed",closed.await(10,TimeUnit.SECONDS))
            awaitPreview(1,2)
            instrumentation.runOnMainSync { controller.useFrame() }
            assertTrue(applied.await(15,TimeUnit.SECONDS))
            assertEquals("replacement-recording" to 2,committed)
            assertFalse(root.listFiles()!!.any { it.name.startsWith("recording-frame-") })
        } finally {
            unblock.countDown()
            instrumentation.runOnMainSync { controller.dismiss() }
            try { store.collect().get(10,TimeUnit.SECONDS) } finally { root.deleteRecursively() }
        }
    }

    private fun mask(bitmap: Bitmap): Int = colorMask(bitmap.getPixel(bitmap.width/2,bitmap.height/2))

    private fun colorMask(pixel: Int): Int =
        (if(Color.red(pixel)>180) 4 else 0) or (if(Color.green(pixel)>180) 2 else 0) or
            (if(Color.blue(pixel)>180) 1 else 0)

    @Test fun seekLaterGopAndApplyTheContainerRotationExactlyOnce() {
        val cache = sandbox()
        try {
            RecordingFrameSource.open(cache,{true}) {
                instrumentation.context.assets.open("recording-late-rotated.mp4")
            }.use { source ->
                val samples = source.samples
                assertEquals(listOf(0L,120_000L,400_000L,2_760_000L,5_200_000L,5_280_000L,
                    5_640_000L,5_920_000L,6_240_000L),List(samples.count,samples::timeAt))
                assertTrue(samples.decoderTimeAt(5)>5_000_000L)
                val frames = source.previewLoop(5,8)
                try {
                    for((i,frame) in frames.withIndex()) {
                        assertEquals(240,frame.width)
                        assertEquals(160,frame.height)
                        assertEquals("Rotated marker at relative PTS ${samples.timeAt(5+i)}",listOf(3,7,0)[i],
                            colorMask(frame.getPixel(40,120)))
                    }
                } finally { frames.forEach(Bitmap::recycle) }
                assertTrue(cache.listFiles()!!.isEmpty())
            }
        } finally { cache.deleteRecursively() }
    }

    @Test fun fourSecondSixtyFpsLoopRetainsEveryFrameUnderTheFixedBudget() {
        val cache = sandbox()
        try {
            RecordingFrameSource.open(cache,{true}) {
                instrumentation.context.assets.open("recording-sixty-fps.mp4")
            }.use { source ->
                val range = source.samples.loop(0,240)
                assertEquals(240,source.samples.count)
                for(index in range.indices) {
                    val expected = (index*1_000_000L+30)/60
                    assertTrue(kotlin.math.abs(source.samples.timeAt(index)-expected)<=1)
                }
                val start = android.os.SystemClock.elapsedRealtime()
                val frames = source.previewLoop(0,240)
                try {
                    val size = RecordingPreviewBudget.size(144,256,240)
                    assertEquals(240,frames.size)
                    assertTrue(frames.all { it.width==size.width && it.height==size.height })
                    val allocated = frames.sumOf { it.allocationByteCount.toLong() }
                    assertTrue(allocated<=RecordingPreviewBudget.MAX_BYTES)
                    assertTrue(frames.filterIndexed { i,_-> i%30==0 }.map { frame->
                        listOf(frame.getPixel(frame.width/3,frame.height/3),frame.getPixel(frame.width/2,frame.height/2),
                            frame.getPixel(frame.width*2/3,frame.height*2/3))
                    }.distinct().size>2)
                    android.util.Log.i("RecordingFrameTest","denseFrames=${frames.size} bytes=$allocated elapsedMs=${android.os.SystemClock.elapsedRealtime()-start}")
                } finally { frames.forEach(Bitmap::recycle) }
            }
            assertTrue(cache.listFiles()!!.isEmpty())
        } finally { cache.deleteRecursively() }
    }

    @Test fun malformedAndCancelledReadLeaveNoNamedOriginal() {
        val cache = sandbox()
        try {
            assertTrue(runCatching {
                RecordingFrameSource.open(cache,{true}) { byteArrayOf(1,2,3).inputStream() }
            }.isFailure)
            var current = true
            var closed = false
            assertTrue(runCatching {
                RecordingFrameSource.open(cache,{current}) {
                    object: ByteArrayInputStream(ByteArray(64)) {
                        override fun read(b: ByteArray,off: Int,len: Int): Int {
                            current = false
                            return super.read(b,off,len)
                        }
                        override fun close() { closed = true; super.close() }
                    }
                }
            }.isFailure)
            assertTrue(closed)
            assertTrue(cache.listFiles()!!.isEmpty())
        } finally { cache.deleteRecursively() }
    }
}
