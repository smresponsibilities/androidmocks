package com.androidmocks.app

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException

class PreparedRecordingTest {
    @get:Rule val directory=TemporaryFolder()
    private val bytes=byteArrayOf(0,0,0,12,102,116,121,112,105,115,111,109,4,8,12)

    @Test fun stageIsAnonymousAndTransfersExactlyOneReadableDescriptor() {
        var opened=false
        val prepared=PreparedRecording.stage(directory.root,{true}) {
            opened=true
            assertTrue(directory.root.listFiles()!!.isEmpty())
            bytes.inputStream()
        }
        assertTrue(opened)
        assertTrue(directory.root.listFiles()!!.isEmpty())
        prepared.take().use { descriptor ->
            prepared.close()
            val copy=ByteArray(bytes.size)
            descriptor.readFully(copy)
            assertArrayEquals(bytes,copy)
            assertThrows(IllegalStateException::class.java) { prepared.take() }
        }
    }

    @Test fun detachedExternalReadCannotReturnOrLeaveAStagedRecording() {
        var active=true
        var closed=false
        assertThrows(InterruptedIOException::class.java) {
            PreparedRecording.stage(directory.root,{active}) {
                object : ByteArrayInputStream(bytes) {
                    override fun read(b: ByteArray,off: Int,len: Int): Int {
                        active=false
                        return super.read(b,off,len)
                    }
                    override fun close() { closed=true; super.close() }
                }
            }
        }
        assertTrue(closed)
        assertTrue(directory.root.listFiles()!!.isEmpty())
        PreparedRecording.stage(directory.root,{true}) { bytes.inputStream() }.close()
    }

    @Test fun malformedZeroReadAndCancelledBeforeOpenRemainPrivate() {
        assertThrows(IOException::class.java) {
            PreparedRecording.stage(directory.root,{true}) { ByteArray(15).inputStream() }
        }
        assertThrows(IOException::class.java) {
            PreparedRecording.stage(directory.root,{true}) {
                object : InputStream() {
                    override fun read()=0
                    override fun read(b: ByteArray,off: Int,len: Int)=0
                }
            }
        }
        assertThrows(InterruptedIOException::class.java) {
            PreparedRecording.stage(directory.root,{false}) { throw AssertionError("Cancelled source was opened") }
        }
        assertTrue(directory.root.listFiles()!!.isEmpty())
    }
}
