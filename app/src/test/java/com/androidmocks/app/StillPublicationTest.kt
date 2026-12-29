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

    @Test fun filesCloseFailureMustNotDeleteTheCompleteImage() = inFolder { file ->
        val result=StillPublication.saveDocument(payload,open={
            val disk=file.outputStream()
            StillDocumentOpen.Empty(object: java.io.FilterOutputStream(disk) {
                override fun write(data:ByteArray,offset:Int,size:Int)=out.write(data,offset,size)
                override fun close() {
                    disk.close()
                    throw IOException("Provider acknowledged no close despite durable bytes")
                }
            })
        },read={file.inputStream()})
        assertTrue("Provider retained the entire output before reporting the write failure",file.exists())
        assertArrayEquals(payload,file.readBytes())
        assertEquals(StillPublication.Result.VERIFIED,result)
    }

    @Test fun existingOrUnavailableDocumentIsNotReadOrWritten() = inFolder { file ->
        file.writeBytes(payload)
        for (preflight in listOf(StillDocumentOpen.Existing,StillDocumentOpen.Unsupported,null)) {
            val outcome=StillPublication.saveDocument(byteArrayOf(72),open={
                preflight ?: throw SecurityException("provider denied opening the document")
            },read={error("A destination that never opened must not be read")})
            assertEquals(if(preflight==StillDocumentOpen.Existing) StillPublication.Result.DOCUMENT_EXISTING
                else StillPublication.Result.DOCUMENT_UNSUPPORTED,outcome)
            assertArrayEquals(payload,file.readBytes())
        }
    }

    @Test fun partialDocumentAndNoAcknowledgementRemainDistinctAndAreNotDeleted() = inFolder { file ->
        repeat(3) { failure ->
            var opens=0
            var reads=0
            val result=StillPublication.saveDocument(payload,open={
                opens++
                val output=file.outputStream()
                StillDocumentOpen.Empty(object:java.io.FilterOutputStream(output) {
                    override fun write(bytes:ByteArray,offset:Int,count:Int) {
                        out.write(bytes,offset,minOf(count,113))
                        throw IOException("Simulated partial Files write")
                    }
                })
            },read={
                reads++
                when(failure) {
                    0 -> file.inputStream()
                    1 -> null
                    else -> throw SecurityException("provider denied readback")
                }
            })
            assertEquals(if(failure==0) StillPublication.Result.DOCUMENT_INCOMPLETE
                else StillPublication.Result.DOCUMENT_WRITE_UNCONFIRMED,result)
            assertEquals(1,opens)
            assertEquals(1,reads)
            assertArrayEquals(payload.copyOf(113),file.readBytes())
        }
    }

    @Test fun failedReadbackAfterInterruptedWriteNeverPollsProvider() = inFolder { file ->
        val result=try {
            StillPublication.saveDocument(payload,open={
                StillDocumentOpen.Empty(object:java.io.FilterOutputStream(file.outputStream()) {
                    override fun write(data:ByteArray,offset:Int,size:Int) {
                        out.write(data,offset,1)
                        Thread.currentThread().interrupt()
                    }
                })
            },read={error("Cancelled thread must not reopen the Files provider")})
        } finally { Thread.interrupted() }
        assertEquals(StillPublication.Result.DOCUMENT_WRITE_UNCONFIRMED,result)
        assertArrayEquals(payload.copyOf(1),file.readBytes())
    }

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
        )) { events+="visible"; true }
        assertEquals(StillPublication.Result.VERIFIED,result)
        assertArrayEquals(payload,file.readBytes())
        assertEquals(listOf("write","write-close","read","read-close","publish","visible","read","read-close"),events)
    }

    @Test fun filesCanRetainACleanClosedWriteWithNoReadbackButGalleryCannotPublishIt() = inFolder { file ->
        for(throws in listOf(true,false)) {
            val unreadable:()->InputStream?={if(throws) throw SecurityException("Read not granted") else null}
            val files=StillPublication.saveDocument(payload,
                open={StillDocumentOpen.Empty(file.outputStream())},read=unreadable)
            assertEquals(StillPublication.Result.WRITTEN_UNVERIFIED,files)
            assertArrayEquals(payload,file.readBytes())

            val gallery=StillPublication.saveGallery(payload,StillOutputTarget(
                write={file.outputStream()},
                read=unreadable,
                publish={error("Gallery cannot publish without an exact readback")},
                discard={file.delete()},
            )) { error("No publish attempted") }
            assertEquals(StillPublication.Result.FAILED,gallery)
            assertFalse(file.exists())
        }
    }

    @Test fun pendingGalleryCancellationWaitsForBlockedWriterAndRetryPublishesOnlyFreshBytes() = inFolder { file ->
        val entered=java.util.concurrent.CountDownLatch(1)
        val release=java.util.concurrent.CountDownLatch(1)
        val worker=java.util.concurrent.Executors.newSingleThreadExecutor()
        val attempt=PendingGalleryWrite()
        val updates=java.util.concurrent.atomic.AtomicInteger()
        try {
            val result=worker.submit<StillPublication.Result> {
                StillPublication.saveGallery(payload,StillOutputTarget(
                    write={object:java.io.FilterOutputStream(file.outputStream()) {
                        override fun write(bytes:ByteArray,off:Int,len:Int) {
                            out.write(bytes,off,minOf(113,len))
                            entered.countDown()
                            check(release.await(10,java.util.concurrent.TimeUnit.SECONDS))
                        }
                    }},
                    read={error("Cancelled output must not reopen for publication")},
                    publish={updates.incrementAndGet(); true},
                    discard={file.delete()},
                ),attempt){error("Cancelled output must not become visible")}
            }
            assertTrue(entered.await(10,java.util.concurrent.TimeUnit.SECONDS))
            assertTrue(attempt.cancel())
            assertFalse(attempt.cancel())
            assertFalse("A blocked writer has not yet proved rollback",result.isDone)
            assertArrayEquals(payload.copyOf(113),file.readBytes())
            release.countDown()
            assertEquals(StillPublication.Result.CANCELLED,result.get(10,java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(0,updates.get())
            assertFalse(file.exists())
            val retry=StillPublication.saveGallery(payload,StillOutputTarget(
                write={file.outputStream()},read={file.inputStream()},
                publish={updates.incrementAndGet(); true},discard={error("A verified retry stays visible")},
            )) { true }
            assertEquals(StillPublication.Result.VERIFIED,retry)
            assertArrayEquals(payload,file.readBytes())
            assertEquals(1,updates.get())
        } finally {
            release.countDown()
            worker.shutdownNow()
        }
    }

    @Test fun aCancellationRequestCannotUndoClaimedGalleryVisibilityEvenWhenTheReplyIsLost() = inFolder { pending ->
        val visible=File(pending.parentFile,"visible-before-lost-reply.png")
        val attempt=PendingGalleryWrite()
        val result=StillPublication.saveGallery(payload,StillOutputTarget(
            write={pending.outputStream()},
            read={(if(visible.exists()) visible else pending).inputStream()},
            publish={
                assertTrue(attempt.publicationClaimed)
                assertFalse(attempt.cancel())
                assertTrue(pending.renameTo(visible))
                throw IOException("Provider changed visibility before its reply was lost")
            },
            discard={error("No rollback is permitted after the visibility claim")},
        ),attempt) { visible.exists() }
        assertEquals(StillPublication.Result.VERIFIED,result)
        assertArrayEquals(payload,visible.readBytes())
    }

    @Test fun cancelledGalleryWithUnconfirmedRollbackDoesNotClaimThatNothingWasSaved() = inFolder { file ->
        val attempt=PendingGalleryWrite()
        val result=StillPublication.saveGallery(payload,StillOutputTarget(
            write={file.outputStream()},
            read={object:java.io.FilterInputStream(file.inputStream()) {
                override fun close() {
                    super.close()
                    assertTrue(attempt.cancel())
                }
            }},
            publish={error("Cancelled pending bytes must never become visible")},
            discard={false},
        ),attempt) { error("Visibility was never requested") }
        assertEquals(StillPublication.Result.CLEANUP_UNCONFIRMED,result)
        assertArrayEquals(payload,file.readBytes())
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

    @Test fun acknowledgedCommitIsNotSuccessWhenVisibilityOrPublishedBytesCannotBeProven() = inFolder { file ->
        for (fault in listOf("still-pending","rewritten","read-denied")) {
            var publications=0
            var reads=0
            var discards=0
            val changed=payload.copyOf().apply { this[lastIndex]=0 }
            val result=StillPublication.saveGallery(payload,StillOutputTarget(
                write={file.outputStream()},
                read={
                    reads++
                    if(reads==2 && fault=="read-denied") null else file.inputStream()
                },
                publish={
                    publications++
                    if(fault=="rewritten") file.writeBytes(changed)
                    true
                },
                discard={discards++; file.delete()},
            )) { fault!="still-pending" }
            assertEquals(fault,StillPublication.Result.GALLERY_PUBLISH_UNCONFIRMED,result)
            assertEquals(fault,1,publications)
            assertEquals(fault,0,discards)
            assertEquals(fault,if(fault=="still-pending") 1 else 2,reads)
            assertArrayEquals(if(fault=="rewritten") changed else payload,file.readBytes())
        }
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
            val result=StillPublication.saveDocument(payload,
                open={StillDocumentOpen.Empty(file.outputStream())},
                read={object:ByteArrayInputStream(wrong) { override fun close() { throw IOException("close failed after mismatch") } }},
            )
            assertEquals(StillPublication.Result.DOCUMENT_INCOMPLETE,result)
            assertArrayEquals(payload,file.readBytes())
        }
    }

    @Test fun disallowedCleanupBeforeGalleryPublishHasItsOwnReceipt() = inFolder { file ->
        var cleanupTries=0
        val target=StillOutputTarget(
            write={val raw=file.outputStream(); object:OutputStream() {
                override fun write(b:Int) = raw.write(b)
                override fun write(b:ByteArray,off:Int,len:Int) = raw.write(b,off,len)
                override fun close() { raw.close(); throw IOException("provider close failed") }
            }},
            read={error("Gallery must not publish after failed writer close")},
            publish={error("No publish attempted")},
            discard={cleanupTries++; false},
        )
        val result=StillPublication.saveGallery(payload,target) { error("No publish attempted") }
        assertEquals(StillPublication.Result.CLEANUP_UNCONFIRMED,result)
        assertEquals(1,cleanupTries)
        assertTrue(file.exists())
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
