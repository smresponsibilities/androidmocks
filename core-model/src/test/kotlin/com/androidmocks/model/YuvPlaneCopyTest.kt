package com.androidmocks.model

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class YuvPlaneCopyTest {
    @Test fun paddedRowsAndOffsetCrop() {
        val b=ByteBuffer.wrap(ByteArray(80){it.toByte()}).apply {position(3);limit(60)}
        assertArrayEquals(byteArrayOf(16,17,18,28,29,30),YuvPlaneCopy.copy(b,12,1,1,1,3,2))
        assertEquals(3,b.position());assertEquals(60,b.limit())
    }
    @Test fun interleavedChromaAndTruncatedLastRow() {
        val b=ByteBuffer.wrap(ByteArray(40){it.toByte()}).apply {position(1);limit(20)}
        assertArrayEquals(byteArrayOf(11,13,19),byteArrayOf(
            YuvPlaneCopy.copy(b,8,2,1,1,2,1)[0],
            YuvPlaneCopy.copy(b,8,2,1,1,2,1)[1],
            YuvPlaneCopy.copy(b,8,2,1,2,1,1)[0]))
        assertThrows(IllegalArgumentException::class.java){YuvPlaneCopy.copy(b,8,2,1,1,2,2)}
        assertThrows(IllegalArgumentException::class.java){YuvPlaneCopy.copy(b,8,2,3,0,2,1)}
    }
}
