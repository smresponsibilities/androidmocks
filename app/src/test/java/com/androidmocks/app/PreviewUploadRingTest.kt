package com.androidmocks.app

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class PreviewUploadRingTest {
    @Test fun twoLeasesCannotBeOverwrittenUntilExactCompletion() {
        val ring = PreviewUploadRing()
        val source = ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4))
        val first = requireNotNull(ring.acquire(source))
        val second = requireNotNull(ring.acquire(ByteBuffer.wrap(byteArrayOf(5, 6, 7, 8))))
        assertEquals(0, source.position())
        assertTrue(first.bytes.isDirect)
        assertNotSame(first.bytes, second.bytes)
        assertNull(ring.acquire(source))
        assertEquals(1.toByte(), first.bytes.get(0))
        ring.release(second)
        val third = requireNotNull(ring.acquire(source))
        assertSame(second.bytes, third.bytes)
        assertEquals(1.toByte(), first.bytes.get(0))
        assertThrows(IllegalStateException::class.java) { ring.release(second) }
        ring.release(first)
        ring.release(third)
        assertNotNull(ring.acquire(ByteBuffer.wrap(byteArrayOf(9))))
    }
}
