package com.androidmocks.app

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.*
import org.junit.Test

class PublishedStillBytesTest {
    @Test fun snapshotMatchesTheWholePublishedImageOnOneShortReadingStream() {
        val original=ByteArray(140_000) { (it xor (it ushr 7)).toByte() }
        var opens=0
        var closes=0
        val returned=PublishedStillBytes(original).readExact {
            opens++
            object:ByteArrayInputStream(original) {
                override fun read(b:ByteArray,off:Int,len:Int)=super.read(b,off,minOf(1137,len))
                override fun close() { closes++ }
            }
        }
        assertArrayEquals(original,returned)
        assertEquals(1,opens)
        assertEquals(1,closes)
        assertNotSame(original,returned)
    }

    @Test fun declinesSameLengthReplacementTruncationAppendedBytesAndUnavailableProvider() {
        val original=byteArrayOf(2,9,4)
        val proof=PublishedStillBytes(original)
        listOf(byteArrayOf(2,8,4),byteArrayOf(2,9),byteArrayOf(2,9,4,6)).forEach {
            assertNull(proof.readExact { it.inputStream() })
        }
        assertNull(proof.readExact { null })
        assertNull(proof.readExact { throw SecurityException("read was revoked") })
        assertNull(proof.readExact { object:InputStream() {
            override fun read()=-1
            override fun read(b:ByteArray,off:Int,len:Int)=0
        } })
        assertNull(proof.readExact { object:ByteArrayInputStream(original) {
            override fun close() { throw IOException("unconfirmed read") }
        } })
    }

    @Test fun receiptDoesNotFollowMutatedCallerBytesOrAcceptUnboundedInput() {
        val original=byteArrayOf(8,5)
        val proof=PublishedStillBytes(original)
        original[1]=2
        assertNull(proof.readExact { original.inputStream() })
        assertArrayEquals(byteArrayOf(8,5),proof.readExact { byteArrayOf(8,5).inputStream() })
        assertThrows(IllegalArgumentException::class.java) { PublishedStillBytes(byteArrayOf()) }
    }
}
