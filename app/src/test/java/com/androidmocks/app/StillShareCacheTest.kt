package com.androidmocks.app

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StillShareCacheTest {
    @get:Rule val temp = TemporaryFolder()
    private val now = 1_750_000_001_000L

    @Test fun evictedShareCannotOpenChooserEvenWhileItsTicketAgeIsCurrent() {
        val staged=StillShareCache(temp.root).stage(StillFormat.PNG,byteArrayOf(1,2,3),now)
        val prepared=PreparedStillShare(staged,StillFormat.PNG,now) {}
        assertTrue(prepared.availableAt(now))
        assertTrue(staged.delete())
        assertTrue(prepared.availableAt(now)) // age alone is not evidence
        assertFalse(prepared.readyForChooser(now))
    }

    @Test fun shareMetadataAndChooserAcceptOnlyLiveBoundedPrivateFiles() {
        val store=StillShareCache(temp.root)
        val png=store.stage(StillFormat.PNG,byteArrayOf(1,2,3),now)
        val jpeg=store.stage(StillFormat.JPEG,byteArrayOf(4,5),now)
        val prepared=PreparedStillShare(png,StillFormat.PNG,now,3L) {}
        assertTrue(prepared.readyForChooser(now))
        assertEquals(StillShareFile(png,StillFormat.PNG,3L),store.lookup(png.name,now))
        assertEquals(StillShareFile(jpeg,StillFormat.JPEG,2L),store.lookup(jpeg.name,now))
        assertNull(store.lookup(png.name,now-1))
        assertNull(store.lookup(png.name,now+StillShareCache.TTL_MS))
        assertNull(store.lookup("../"+png.name,now))
        RandomAccessFile(png,"rw").use { it.setLength(2L) }
        assertTrue(png.setLastModified(now))
        assertFalse(prepared.readyForChooser(now))
        RandomAccessFile(jpeg,"rw").use { it.setLength(StillShareCache.MAX_FILE_BYTES.toLong()+1L) }
        assertTrue(jpeg.setLastModified(now))
        assertNull(store.lookup(jpeg.name,now))
    }

    @Test fun equallySizedChangedStillMustNotBecomeAnEligibleShare() {
        val store=StillShareCache(temp.root)
        val still=store.stage(StillFormat.PNG,byteArrayOf(2,3,5,7),now)
        assertNotNull(store.lookup(still.name,now))
        still.writeBytes(byteArrayOf(9,3,5,7))
        assertTrue(still.setLastModified(now))
        assertNull("Format, size and TTL alone cannot prove which image would be shared",store.lookup(still.name,now))
    }

    @Test fun malformedMissingOrMisboundReceiptsCannotAuthorizeAnyPayload() {
        val store=StillShareCache(temp.root)
        val first=store.stage(StillFormat.PNG,byteArrayOf(33,43,53,63),now)
        val second=store.stage(StillFormat.PNG,byteArrayOf(44,54,64,74),now)
        val seals=File(temp.root,StillShareCache.SEALS_DIR)
        val receipt=File(seals,first.name+".seal")
        val original=receipt.readBytes()
        assertTrue(receipt.delete())
        assertNull(store.metadata(first.name,now))
        assertNull(store.lookup(first.name,now))
        receipt.writeBytes(ByteArray(129) { 'a'.code.toByte() })
        assertNull(store.metadata(first.name,now))
        receipt.writeBytes(File(seals,second.name+".seal").readBytes())
        assertNull("Another same-sized receipt cannot prove this image",store.lookup(first.name,now))
        receipt.writeBytes(original)
        assertNotNull(store.lookup(first.name,now))
        assertNotNull(store.lookup(second.name,now))
        store.discard(first)
        assertFalse(receipt.exists())
        assertTrue(second.exists())
        store.prune(now+StillShareCache.TTL_MS)
        assertTrue(seals.listFiles()!!.isEmpty())
    }

    @Test fun nonRegularOrEmptyFilesDoNotLookShareable() {
        val store=StillShareCache(temp.root)
        val file=store.stage(StillFormat.PNG,byteArrayOf(1,2,3),now)
        val request=PreparedStillShare(file,StillFormat.PNG,now,3L) {}
        file.writeBytes(byteArrayOf())
        assertTrue(file.setLastModified(now))
        assertNull(store.lookup(file.name,now))
        assertFalse(request.readyForChooser(now))
        assertTrue(file.delete()); assertTrue(file.mkdir()); assertTrue(file.setLastModified(now))
        assertNull(store.lookup(file.name,now))
        assertFalse(request.readyForChooser(now))
    }

    @Test fun onlyCompletedImagesArePublishedWithFormatAndUniqueNames() {
        val store = StillShareCache(temp.root)
        val png = store.stage(StillFormat.PNG, byteArrayOf(1,2,3), now)
        val jpeg = store.stage(StillFormat.JPEG, byteArrayOf(4,5), now)
        val second = store.stage(StillFormat.PNG, byteArrayOf(6), now)
        assertEquals(StillShareCache.READY_DIR, png.parentFile?.name)
        assertEquals("png", png.extension)
        assertEquals("jpg", jpeg.extension)
        assertNotEquals(png.name, second.name)
        assertTrue(listOf(png,jpeg,second).all { StillShareCache.isSharedFile(it.name) })
        assertArrayEquals(byteArrayOf(1,2,3), png.readBytes())
        assertArrayEquals(byteArrayOf(4,5), jpeg.readBytes())
        assertTrue(File(temp.root, StillShareCache.STAGING_DIR).listFiles()!!.isEmpty())
    }

    @Test fun rejectsEmptyPayloadAndDoesNotExposePartFiles() {
        val store = StillShareCache(temp.root)
        assertThrows(IllegalArgumentException::class.java) { store.stage(StillFormat.PNG, byteArrayOf(), now) }
        assertFalse(File(temp.root, StillShareCache.READY_DIR).exists())
        val staging = File(temp.root, StillShareCache.STAGING_DIR).apply { assertTrue(mkdir()) }
        val orphan = File(staging, "write-crash.part").apply {
            writeText("partial")
            assertTrue(setLastModified(now))
        }
        store.prune(now + StillShareCache.TTL_MS)
        assertFalse(orphan.exists())
        assertFalse(File(temp.root, StillShareCache.READY_DIR).exists())
    }

    @Test fun expirationAndClockRollbackDoNotTouchUnrelatedFiles() {
        val store = StillShareCache(temp.root)
        val old = store.stage(StillFormat.PNG, byteArrayOf(1), now)
        val newer = store.stage(StillFormat.JPEG, byteArrayOf(2), now+1_000)
        val unrelated = File(temp.root, "project-blob").apply { writeText("preserve") }
        store.discard(unrelated)
        store.prune(now + StillShareCache.TTL_MS)
        assertFalse(old.exists())
        assertTrue(newer.isFile)
        assertEquals("preserve", unrelated.readText())
        store.prune(now-1) // clock rolled backwards
        assertFalse(newer.exists())
        assertTrue(unrelated.isFile)
    }

    @Test fun fullCacheDoesNotRevokeAnExistingRecipientsCopy() {
        val store = StillShareCache(temp.root)
        val current = List(StillShareCache.MAX_FILES) {
            store.stage(StillFormat.PNG, byteArrayOf(it.toByte()), now)
        }
        assertThrows(IOException::class.java) { store.stage(StillFormat.PNG, byteArrayOf(99), now) }
        current.forEachIndexed { index,file -> assertArrayEquals(byteArrayOf(index.toByte()),file.readBytes()) }
        val new = store.stage(StillFormat.PNG, byteArrayOf(99), now + StillShareCache.TTL_MS)
        assertTrue(current.none(File::exists))
        assertArrayEquals(byteArrayOf(99), new.readBytes())
    }

    @Test fun quotaAlsoBoundsTotalBytesAndDiscardOnlyTakesOwnedFiles() {
        val store = StillShareCache(temp.root)
        val large = store.stage(StillFormat.PNG, byteArrayOf(1), now)
        RandomAccessFile(large,"rw").use { it.setLength(StillShareCache.MAX_TOTAL_BYTES-1) }
        assertTrue(large.setLastModified(now))
        assertThrows(IOException::class.java) { store.stage(StillFormat.PNG, byteArrayOf(2,3), now) }
        assertEquals(StillShareCache.MAX_TOTAL_BYTES-1,large.length())
        val foreign = File(temp.root,"AndroidMocks-" + "a".repeat(32) + ".png").apply { writeText("unrelated") }
        store.discard(foreign)
        assertEquals("unrelated", foreign.readText())
        store.discard(large)
        assertFalse(large.exists())
    }
}
