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
        val result=StillPublication.saveGallery(payload,StillOutputTarget(
            write={ events+="write"; object: OutputStream() {
                override fun write(b: Int) { error("Expected bounded array writes") }
                override fun write(b: ByteArray,off: Int,len: Int) {
                    file.appendBytes(b.copyOfRange(off,off+len/2))
                }
            }},
            read={ events+="read"; file.inputStream() },
            publish={ events+="publish"; true },
            discard={ events+="discard"; file.delete() },
        )) { error("Unverified bytes must never reach publication confirmation") }
        assertEquals(StillPublication.Result.FAILED,result)
        assertFalse(file.exists())
        assertEquals(listOf("write","read","discard"),events)
    }

    @Test fun verifiedGalleryPublishesOnlyAfterWriterAndReadbackBothClose() = inFolder { file ->
        val events=mutableListOf<String>()
        val result=StillPublication.saveGallery(payload,StillOutputTarget(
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
        )) { error("An acknowledged commit needs no recovery probe") }
        assertEquals(StillPublication.Result.VERIFIED,result)
        assertArrayEquals(payload,file.readBytes())
        assertEquals(listOf("write","write-close","read","read-close","publish"),events)
    }

    @Test fun filesCanRetainACleanClosedWriteWithNoReadbackButGalleryCannotPublishIt() = inFolder { file ->
        for (allowUnchecked in listOf(true,false)) for (throws in listOf(true,false)) {
            var published=false
            var discarded=false
            val target=StillOutputTarget(
                write={file.outputStream()},
                read={if(throws) throw SecurityException("read not granted") else null},
                publish={published=true; true},
                discard={discarded=true; file.delete()},
            )
            val result=if(allowUnchecked) StillPublication.saveDocument(payload,target)
                else StillPublication.saveGallery(payload,target) { error("No publish attempted") }
            assertEquals(if(allowUnchecked) StillPublication.Result.WRITTEN_UNVERIFIED else StillPublication.Result.FAILED,result)
            assertEquals(allowUnchecked,published)
            assertEquals(!allowUnchecked,discarded)
            if(allowUnchecked) assertArrayEquals(payload,file.readBytes()) else assertFalse(file.exists())
        }
    }

    @Test fun lostGalleryCommitReplyMustNotDeleteTheAlreadyPublishedFile() = inFolder { pending ->
        val public=File(pending.parentFile,"published.png")
        val events=mutableListOf<String>()
        val result=StillPublication.saveGallery(payload,StillOutputTarget(
            write={pending.outputStream()},
            read={events+="read"; (if(public.exists()) public else pending).inputStream()},
            publish={
                events+="update"
                assertTrue(pending.renameTo(public))
                throw IOException("Simulated provider reply lost after visibility commit")
            },
            discard={events+="delete"; public.delete()},
        )) { events+="visible"; public.exists() }
        assertEquals(StillPublication.Result.VERIFIED,result)
        assertEquals(listOf("read","update","visible","read"),events)
        assertArrayEquals(payload,public.readBytes())
    }

    @Test fun lostCommitWithoutExactVisibleReadbackIsReportedWithoutDeletionOrRetry() = inFolder { file ->
        for (after in listOf("not-visible","probe-denied","changed","read-denied","interrupted")) {
            var updates=0
            var reads=0
            val result=try {
                StillPublication.saveGallery(payload,StillOutputTarget(
                    write={file.outputStream()},
                    read={
                        reads++
                        if(reads==2 && after=="read-denied") throw IOException("provider rejected reopening")
                        file.inputStream()
                    },
                    publish={
                        updates++
                        if(after=="changed") file.appendBytes(byteArrayOf(1))
                        if(after=="interrupted") Thread.currentThread().interrupt()
                        false
                    },
                    discard={error("The MediaStore row is no longer guaranteed pending")},
                )) {
                    if(after=="probe-denied") throw SecurityException("provider rejected query")
                    after=="changed" || after=="read-denied"
                }
            } finally { Thread.interrupted() }
            assertEquals(after,StillPublication.Result.GALLERY_PUBLISH_UNCONFIRMED,result)
            assertEquals(1,updates)
            assertEquals(if(after=="changed" || after=="read-denied") 2 else 1,reads)
            assertTrue(file.exists())
        }
    }

    @Test fun changedShortOrTrailingBytesAreNeverMarkedUncheckedEvenIfClosingStreamFails() = inFolder { file ->
        val different=payload.copyOf().apply { this[98_533]=(this[98_533]+1).toByte() }
        for (wrong in listOf(payload.copyOf(payload.size-1), payload+byteArrayOf(1), different)) {
            val result=StillPublication.saveDocument(payload,StillOutputTarget(
                write={file.outputStream()},
                read={object: ByteArrayInputStream(wrong) { override fun close() { throw IOException("close failed after mismatch") } }},
                publish={fail("A known difference cannot publish"); false},
                discard={file.delete()},
            ))
            assertEquals(StillPublication.Result.FAILED,result)
            assertFalse(file.exists())
        }
    }

    @Test fun disallowedCleanupBeforeAGalleryPublishOrAfterAFilesFailureHasItsOwnReceipt() = inFolder { file ->
        for (failOnClose in listOf(true,false)) {
            var cleanupTries=0
            var reads=0
            val target=StillOutputTarget(
                write={val raw=file.outputStream(); object:OutputStream() {
                    override fun write(b: Int) = raw.write(b)
                    override fun write(b: ByteArray,off: Int,len: Int) = raw.write(b,off,len)
                    override fun close() { raw.close(); if(failOnClose) throw IOException("provider close failed") }
                }},
                read={reads++; file.inputStream()},
                publish={false},
                discard={cleanupTries++; false},
            )
            val result=if(failOnClose) StillPublication.saveGallery(payload,target) { error("No publish attempted") }
                else StillPublication.saveDocument(payload,target)
            assertEquals(StillPublication.Result.CLEANUP_UNCONFIRMED,result)
            assertEquals(1,cleanupTries)
            assertEquals(if(failOnClose) 0 else 1,reads)
            assertTrue(file.exists())
        }
    }

    @Test fun stalledReadIsUnverifiableWithoutAReadLoop() = inFolder { file ->
        var reads=0
        val result=StillPublication.saveGallery(payload,StillOutputTarget(
            write={file.outputStream()},
            read={object: InputStream() {
                override fun read(): Int = 0
                override fun read(b: ByteArray,off: Int,len: Int): Int { reads++; return 0 }
            }},
            publish={fail("No readback on a required target"); false},
            discard={file.delete()},
        )) { error("No publish attempted") }
        assertEquals(1,reads)
        assertEquals(StillPublication.Result.FAILED,result)
        assertFalse(file.exists())
    }

    private fun inFolder(test: (File)->Unit) {
        val dir=Files.createTempDirectory("still-publication-test").toFile()
        try { test(File(dir,"output")) } finally { dir.deleteRecursively() }
    }
}
