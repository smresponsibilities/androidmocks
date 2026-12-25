package com.androidmocks.app

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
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
