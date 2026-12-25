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
