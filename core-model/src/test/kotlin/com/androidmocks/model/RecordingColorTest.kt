package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class RecordingColorTest {
    @Test fun limitedBlackWhiteAndNeutral() {
        val c=RecordingColor.Converter(RecordingColor.Range.LIMITED)
        assertEquals(0xff000000.toInt(),c.argb(16,128,128))
        assertEquals(0xffffffff.toInt(),c.argb(235,128,128))
        val mid=c.argb(126,128,128)
        val red=mid ushr 16 and 255
        assertEquals(red,mid ushr 8 and 255)
        assertEquals(red,mid and 255)
        assertTrue(red in 135..145)
    }

    @Test fun fullRangeAndClamp() {
        val c=RecordingColor.Converter(RecordingColor.Range.FULL)
        assertEquals(0xff000000.toInt(),c.argb(0,128,128))
        assertEquals(0xffffffff.toInt(),c.argb(255,128,128))
        val limited=RecordingColor.Converter(RecordingColor.Range.LIMITED)
        assertEquals(0xff000000.toInt(),limited.argb(0,128,128))
        assertEquals(0xffffffff.toInt(),limited.argb(255,128,128))
        assertTrue(runCatching { c.argb(256,128,128) }.isFailure)
    }

    @Test fun bt709ColorBars() {
        val c=RecordingColor.Converter(RecordingColor.Range.LIMITED)
        val bars=listOf(Triple(63,102,240) to 0xffff0000.toInt(),
            Triple(173,42,26) to 0xff00ff00.toInt(),
            Triple(32,240,118) to 0xff0000ff.toInt())
        for((yuv,expected) in bars) {
            val actual=c.argb(yuv.first,yuv.second,yuv.third)
            for(shift in listOf(0,8,16))
                assertTrue(kotlin.math.abs((actual ushr shift and 255)-(expected ushr shift and 255))<=5)
        }
    }

    @Test fun bt601MatricesAndRangesPreserveNeutralAndDistinguishPrimaries() {
        for(standard in RecordingColor.Standard.entries) for(range in RecordingColor.Range.entries) {
            val c=RecordingColor.Converter(range,standard)
            val black=if(range==RecordingColor.Range.LIMITED) 16 else 0
            val white=if(range==RecordingColor.Range.LIMITED) 235 else 255
            assertEquals(0xff000000.toInt(),c.argb(black,128,128))
            assertEquals(0xffffffff.toInt(),c.argb(white,128,128))
            val grey=c.argb(128,128,128)
            assertEquals(grey ushr 16 and 255,grey ushr 8 and 255)
            assertEquals(grey ushr 8 and 255,grey and 255)
        }
        val sample=Triple(81,90,240)
        val results=RecordingColor.Standard.entries.map {
            RecordingColor.Converter(RecordingColor.Range.LIMITED,it).argb(sample.first,sample.second,sample.third)
        }
        assertEquals(3,results.distinct().size)
        for(value in results) assertTrue((value ushr 16 and 255)>200)
    }

    @Test fun clockwiseRotationOfAsymmetricGrid() {
        val expected=mapOf(0 to listOf(0,1,2,3,4,5),
            90 to listOf(3,0,4,1,5,2),
            180 to listOf(5,4,3,2,1,0),
            270 to listOf(2,5,1,4,0,3))
        for((angle,order) in expected) {
            val o=RecordingOrientation(3,2,angle)
            assertEquals(if(angle%180==0) 3 else 2,o.width)
            assertEquals(order,(0 until o.height).flatMap { y ->
                (0 until o.width).map { x -> o.codedIndex(x,y) }
            })
        }
    }

    @Test fun rejectsInvalidRotationAndCoordinates() {
        assertTrue(runCatching { RecordingOrientation(3,2,45) }.isFailure)
        val o=RecordingOrientation(3,2,90)
        assertTrue(runCatching { o.codedIndex(2,0) }.isFailure)
        assertTrue(runCatching { o.codedIndex(0,-1) }.isFailure)
    }
}
