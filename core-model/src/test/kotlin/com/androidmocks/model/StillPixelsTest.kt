package com.androidmocks.model

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class StillPixelsTest {
    @Test fun dimensionsPreserveAspectAndBoundMemory() {
        assertEquals(StillSize(1080,1440), StillSize.fromViewport(300,400))
        assertEquals(StillSize(1440,1080), StillSize.fromViewport(400,300))
        assertEquals(StillSize(1,1440), StillSize.fromViewport(1,100000))
        assertThrows(IllegalArgumentException::class.java) { StillSize.fromViewport(0,100) }
        assertThrows(IllegalArgumentException::class.java) { StillSize(2049,1) }
    }
    @Test fun topDownRgbaAndPremultipliedAlpha() {
        val data = ByteBuffer.wrap(byteArrayOf(255.toByte(),0,0,255.toByte(),0,64,0,128.toByte(),
            0,0,255.toByte(),255.toByte(),127,127,127,0))
        val size = StillSize(2,2)
        val row = IntArray(2)
        StillPixels.rowToStraightArgb(data,size,0,row)
        assertArrayEquals(intArrayOf(0xffff0000.toInt(),0x80008000.toInt()),row)
        StillPixels.rowToStraightArgb(data,size,1,row)
        assertArrayEquals(intArrayOf(0xff0000ff.toInt(),0),row)
        assertThrows(IllegalArgumentException::class.java) { StillPixels.rowToStraightArgb(data,size,2,row) }
        assertThrows(IllegalArgumentException::class.java) {
            StillPixels.rowToStraightArgb(ByteBuffer.allocate(15),size,0,row)
        }
    }
}
