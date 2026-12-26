package com.androidmocks.app

import android.content.ContentValues
import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID

/** One disposable app-owned MediaStore row; no reads of the owner's photo library. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion=29)
class GalleryStillCommitTest {
    @Test fun recoversAConfirmedVisibleImageWhenTheVisibilityReplyIsLost() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val resolver=context.contentResolver
        val bytes=ByteArrayOutputStream().use { out ->
            val bitmap=Bitmap.createBitmap(2,2,Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(0xffc44952.toInt())
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,out))
                out.toByteArray()
            } finally { bitmap.recycle() }
        }
        val item=checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME,"androidmocks-commit-test-${UUID.randomUUID()}.png")
            put(MediaStore.Images.Media.MIME_TYPE,"image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/AndroidMocks")
            put(MediaStore.Images.Media.IS_PENDING,1)
        }))
        try {
            assertFalse(StillPng.canConfirmGalleryVisibility(resolver,item))
            val receipt=StillPublication.saveGallery(bytes,StillOutputTarget(
                write={resolver.openOutputStream(item,"wt")},
                read={resolver.openInputStream(item)},
                publish={
                    assertEquals(1,resolver.update(item,ContentValues().apply {
                        put(MediaStore.Images.Media.IS_PENDING,0)
                    },null,null))
                    throw IOException("Injected failure after real MediaStore update")
                },
                discard={error("Must not delete the potentially visible item")},
            )) { StillPng.canConfirmGalleryVisibility(resolver,item) }
            assertEquals(StillPublication.Result.VERIFIED,receipt)
            assertTrue(StillPng.canConfirmGalleryVisibility(resolver,item))
            assertArrayEquals(bytes,checkNotNull(resolver.openInputStream(item)).use { it.readBytes() })
        } finally { resolver.delete(item,null,null) }
    }
}
