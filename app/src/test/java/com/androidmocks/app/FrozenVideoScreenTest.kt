package com.androidmocks.app

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.security.MessageDigest

class FrozenVideoScreenTest {
    @Test fun sourcePositionAndMutationDoNotAffectSnapshot() {
        val source = ByteBuffer.allocateDirect(8).apply {
            put(byteArrayOf(99, 98, 1, 2, 3, 4, 97, 96))
            position(2)
            limit(6)
        }
        val frozen = FrozenVideoScreen.freeze(1, 1, source)
        assertEquals(2, source.position())
        assertEquals(6, source.limit())
        source.put(2, 42)
        val upload = frozen.uploadBuffer()
        assertTrue(upload.isDirect)
        val bytes = ByteArray(4).also { upload.get(it) }
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), bytes)
        assertEquals(MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 255) }, frozen.sha256)
    }

    @Test fun eachUploadOwnsIndependentStorage() {
        val frozen = FrozenVideoScreen.freeze(1, 1, ByteBuffer.wrap(byteArrayOf(1,2,3,4)))
        val first = frozen.uploadBuffer()
        first.put(0, 99)
        val second = frozen.uploadBuffer()
        assertEquals(1, second.get(0).toInt())
        assertEquals(0, second.position())
        assertEquals(4, second.remaining())
    }

    @Test fun rejectsInvalidDimensionsAndLength() {
        for ((w,h) in listOf(0 to 1, 1 to 0, 2049 to 1, 1 to Int.MAX_VALUE, 2 to 1)) {
            assertTrue(runCatching { FrozenVideoScreen.freeze(w,h,ByteBuffer.allocate(4)) }.isFailure)
        }
        assertTrue(runCatching { FrozenVideoScreen.freeze(1,1,ByteBuffer.allocate(5)) }.isFailure)
    }
}
