package com.androidmocks.app

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class StillPublicationTest {
    private val payload=ByteArray(142_127) { i->(i*31+23).toByte() }

    @Test fun silentProviderShortWriteIsNotPublishedAndThePartialFileIsRemoved() = inFolder { file ->
        val events=mutableListOf<String>()
        val result=StillPublication.save(payload,StillOutputTarget(
            write={ events+="write"; object: OutputStream() {
                override fun write(b: Int) { error("Expected bounded array writes") }
                override fun write(b: ByteArray,off: Int,len: Int) {
                    file.appendBytes(b.copyOfRange(off,off+len/2))
                }
            }},
            read={ events+="read"; file.inputStream() },
            publish={ events+="publish"; true },
            discard={ events+="discard"; file.delete() },
        ),allowUnchecked=false)
        assertEquals(StillPublication.Result.FAILED,result)
        assertFalse(file.exists())
        assertEquals(listOf("write","read","discard"),events)
    }

    @Test fun verifiedGalleryPublishesOnlyAfterWriterAndReadbackBothClose() = inFolder { file ->
        val events=mutableListOf<String>()
        val result=StillPublication.save(payload,StillOutputTarget(
            write={ events+="write"; val raw=file.outputStream(); object: OutputStream() {
                override fun write(b: Int) = raw.write(b)
                override fun write(b: ByteArray,off: Int,len: Int) {
                    assertTrue(len in 1..64*1024)
                    raw.write(b,off,len)
                }
                override fun close() { raw.close(); events+="write-close" }
            } },
            read={ events+="read"; val raw=file.inputStream(); object: InputStream() {
                override fun read(): Int = raw.read()
                override fun read(b: ByteArray,off: Int,len: Int): Int = raw.read(b,off,minOf(113,len))
                override fun close() { raw.close(); events+="read-close" }
            } },
            publish={ events+="publish"; true },
            discard={ error("No rollback after a verified write") },
        ),allowUnchecked=false)
        assertEquals(StillPublication.Result.VERIFIED,result)
        assertArrayEquals(payload,file.readBytes())
        assertEquals(listOf("write","write-close","read","read-close","publish"),events)
    }

    @Test fun filesCanRetainACleanClosedWriteWithNoReadbackButGalleryCannotPublishIt() = inFolder { file ->
        for (allowUnchecked in listOf(true,false)) for (throws in listOf(true,false)) {
            var published=false
            var discarded=false
            val result=StillPublication.save(payload,StillOutputTarget(
                write={file.outputStream()},
                read={if(throws) throw SecurityException("read not granted") else null},
                publish={published=true; true},
                discard={discarded=true; file.delete()},
            ),allowUnchecked)
            assertEquals(if(allowUnchecked) StillPublication.Result.WRITTEN_UNVERIFIED else StillPublication.Result.FAILED,result)
            assertEquals(allowUnchecked,published)
            assertEquals(!allowUnchecked,discarded)
            if(allowUnchecked) assertArrayEquals(payload,file.readBytes()) else assertFalse(file.exists())
        }
    }

    @Test fun changedShortOrTrailingBytesAreNeverMarkedUncheckedEvenIfClosingStreamFails() = inFolder { file ->
        val different=payload.copyOf().apply { this[98_533]=(this[98_533]+1).toByte() }
        for (wrong in listOf(payload.copyOf(payload.size-1), payload+byteArrayOf(1), different)) {
            val result=StillPublication.save(payload,StillOutputTarget(
                write={file.outputStream()},
                read={object: ByteArrayInputStream(wrong) { override fun close() { throw IOException("close failed after mismatch") } }},
                publish={fail("A known difference cannot publish"); false},
                discard={file.delete()},
            ),allowUnchecked=true)
            assertEquals(StillPublication.Result.FAILED,result)
            assertFalse(file.exists())
        }
    }

    @Test fun disallowedCleanupAfterFailedWriteOrPublishHasItsOwnReceipt() = inFolder { file ->
        for (failOnClose in listOf(true,false)) {
            var cleanupTries=0
            var reads=0
            val result=StillPublication.save(payload,StillOutputTarget(
                write={val raw=file.outputStream(); object:OutputStream() {
                    override fun write(b: Int) = raw.write(b)
                    override fun write(b: ByteArray,off: Int,len: Int) = raw.write(b,off,len)
                    override fun close() { raw.close(); if(failOnClose) throw IOException("provider close failed") }
                }},
                read={reads++; file.inputStream()},
                publish={false},
                discard={cleanupTries++; false},
            ),allowUnchecked=false)
            assertEquals(StillPublication.Result.CLEANUP_UNCONFIRMED,result)
            assertEquals(1,cleanupTries)
            assertEquals(if(failOnClose) 0 else 1,reads)
            assertTrue(file.exists())
        }
    }

    @Test fun stalledReadIsUnverifiableWithoutAReadLoop() = inFolder { file ->
        var reads=0
        val result=StillPublication.save(payload,StillOutputTarget(
            write={file.outputStream()},
            read={object: InputStream() {
                override fun read(): Int = 0
                override fun read(b: ByteArray,off: Int,len: Int): Int { reads++; return 0 }
            }},
            publish={fail("No readback on a required target"); false},
            discard={file.delete()},
        ),allowUnchecked=false)
        assertEquals(1,reads)
        assertEquals(StillPublication.Result.FAILED,result)
        assertFalse(file.exists())
    }

    private fun inFolder(test: (File)->Unit) {
        val dir=Files.createTempDirectory("still-publication-test").toFile()
        try { test(File(dir,"output")) } finally { dir.deleteRecursively() }
    }
}
