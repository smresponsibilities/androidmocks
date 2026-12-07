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
        try {
            val published=create()
            assertEquals(1,resolver.update(published,ContentValues().apply { put(pending,0) },null,null))
            val before=requireNotNull(resolver.openInputStream(published)).use { it.readBytes() }
            // API36 permission enforcement may throw when the conditional
            // predicate matches zero rows. Either rejection or zero is safe,
            // but the real row and its exact bytes must still exist afterwards.
            try {
                assertEquals(0,resolver.delete(published,"$pending = ?",arrayOf("1")))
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
            assertEquals(1,PendingGalleryRows.deleteIfPending(resolver,orphan))
            resolver.query(orphan,arrayOf(pending),null,null,null).use { cursor ->
                assertFalse(requireNotNull(cursor).moveToFirst())
            }
            assertEquals(0,PendingGalleryRows.deleteIfPending(resolver,orphan))
        } finally {
            // Only test-created rows, including the deliberately published test image.
            for(uri in created) resolver.delete(uri,null,null)
        }
    }
}
