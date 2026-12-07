package com.androidmocks.app

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Verify real provider semantics on isolated synthetic rows only. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion=29)
class PendingGalleryRowsTest {
    @Test fun conditionalDeletePreservesPublishedImage() {
        val resolver=InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val collection=MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val pending=MediaStore.MediaColumns.IS_PENDING
        val created=mutableListOf<Uri>()
        fun create():Uri {
            val uri=requireNotNull(resolver.insert(collection,ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME,"AndroidMocks-test-${UUID.randomUUID()}.png")
                put(MediaStore.MediaColumns.MIME_TYPE,"image/png")
                put(MediaStore.MediaColumns.RELATIVE_PATH,"Pictures/AndroidMocks")
                put(pending,1)
            }))
            created.add(uri)
            val bitmap=Bitmap.createBitmap(16,16,Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.GREEN)
                requireNotNull(resolver.openOutputStream(uri,"w")).use {
                    assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
                }
            } finally { bitmap.recycle() }
            return uri
        }
        var primary:Throwable?=null
        try {
            val published=create()
            assertEquals(1,PendingGalleryRows.pendingState(resolver,published))
            assertEquals(1,resolver.update(published,ContentValues().apply { put(pending,0) },null,null))
            val before=requireNotNull(resolver.openInputStream(published)).use { it.readBytes() }
            // API36 permission enforcement may throw when the conditional
            // predicate matches zero rows. Either rejection or zero is safe,
            // but the real row and its exact bytes must still exist afterwards.
            try {
                assertEquals(0,PendingGalleryRows.deleteMatchingPending(resolver,published))
            } catch (_: SecurityException) {
                // No unconditional fallback.
            }
            assertEquals(0,PendingGalleryRows.deleteIfPending(resolver,published))
            resolver.query(published,arrayOf(pending),null,null,null).use { cursor ->
                assertTrue(requireNotNull(cursor).moveToFirst())
                assertEquals(0,cursor!!.getInt(0))
            }
            assertArrayEquals(before,requireNotNull(resolver.openInputStream(published)).use { it.readBytes() })
            val orphan=create()
            assertEquals(1,PendingGalleryRows.pendingState(resolver,orphan))
            assertEquals(1,PendingGalleryRows.deleteIfPending(resolver,orphan))
            created.remove(orphan)
            assertNull(PendingGalleryRows.pendingState(resolver,orphan))
            assertEquals(0,PendingGalleryRows.deleteIfPending(resolver,orphan))
        } catch(failure:Throwable) {
            primary=failure
            throw failure
        } finally {
            // Only test-created rows; don't delete an already removed item.
            // Preserve the original assertion if test cleanup also fails.
            for(uri in created) {
                try {
                    if(PendingGalleryRows.pendingState(resolver,uri)!=null)
                        assertEquals(1,resolver.delete(uri,null,null))
                } catch(cleanup:Throwable) {
                    val original=primary
                    if(original==null) throw cleanup
                    if(original!==cleanup) original.addSuppressed(cleanup)
                }
            }
        }
    }
}
