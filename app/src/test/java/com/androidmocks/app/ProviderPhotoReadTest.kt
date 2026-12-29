package com.androidmocks.app

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class ProviderPhotoReadTest {
    @Test fun localReadReceivesExactBytesWithoutAnExposedTempName() = inCache { cache ->
        val pending=ProviderPhotoRead<ByteArray>()
        val input=ByteArray(65_539) { (it % 255).toByte() }
        val value=withProviderPhoto(cache,pending,70_000,false,{ input.inputStream() }) { local ->
            assertTrue(cache.listFiles().isNullOrEmpty())
            pending.beginPromotion()
            local.readBytes()
        }
        assertArrayEquals(input,value)
        assertFalse(pending.cancel(true))
        pending.complete(value)
        assertArrayEquals(input,pending.get())
        assertTrue(cache.listFiles().isNullOrEmpty())
    }

    @Test fun exactLengthAndByteLimitNeverHandOffOversizedOrShortBody() = inCache { cache ->
        for (size in listOf(0,3,5)) {
            assertThrows(ProjectStorage.OriginalMediaMismatch::class.java) {
                withProviderPhoto(cache,ProviderPhotoRead<Unit>(),4,true,{ ByteArray(size).inputStream() }) {
                    error("Incorrect original length may not reach local storage")
                }
            }
        }
        assertThrows(IOException::class.java) {
            withProviderPhoto(cache,ProviderPhotoRead<Unit>(),4,false,{ ByteArray(5).inputStream() }) {
                error("Exceeded input limit may not reach local storage")
            }
        }
        assertTrue(cache.listFiles().isNullOrEmpty())
    }

    @Test fun cancellationAtPromotionDoesNotPublishOrRepairVerifiedBytes() = inCache { cache ->
        val storage=ProjectStorage(File(cache,"store"),object:ProjectStorage.Codec<Unit> {
            override fun id(value:Unit)="unused"
            override fun revision(value:Unit)=0L
            override fun media(value:Unit)=emptySet<String>()
            override fun encode(value:Unit)=byteArrayOf()
            override fun decode(bytes:ByteArray)=Unit
        })
        val original=byteArrayOf(17,91,42)
        val hash=storage.ingest(original.inputStream(),4){}.use { it.hash }
        val blob=checkNotNull(storage.resolve(hash))
        assertTrue(blob.delete())
        val pending=ProviderPhotoRead<Unit>()
        assertThrows(CancellationException::class.java) {
            storage.restoreOriginal(original.inputStream(),hash,3,pending::beginPromotion) {
                assertTrue(pending.cancel(false))
            }
        }
        assertFalse(blob.exists())
        assertThrows(CancellationException::class.java) { pending.get() }
        assertTrue(File(cache,"store/media/.staging").listFiles().isNullOrEmpty())
    }

    private fun inCache(test:(File)->Unit) {
        val cache=Files.createTempDirectory("provider-photo-test").toFile()
        try { test(cache) } finally { cache.deleteRecursively() }
    }
}
