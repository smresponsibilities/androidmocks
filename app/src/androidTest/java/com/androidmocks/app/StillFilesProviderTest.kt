package com.androidmocks.app

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.UUID


/** Real Android Downloads/FD proof on a synthetic asset and an actual pipe. */
@RunWith(AndroidJUnit4::class)
class StillFilesProviderTest {
    @Test fun emptyDownloadAcceptsExactPngButExistingBytesAndPipeArePreserved() {
        if(Build.VERSION.SDK_INT<29) throw AssertionError("Scoped Downloads test requires API 29+")
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val resolver=context.contentResolver
        val item=checkNotNull(resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME,"androidmocks-files-test-${UUID.randomUUID()}.png")
                put(MediaStore.Downloads.MIME_TYPE,"image/png")
                put(MediaStore.Downloads.RELATIVE_PATH,"Download/AndroidMocksTest")
                put(MediaStore.Downloads.IS_PENDING,1)
            }))
        val original=filesFixturePng(Color.CYAN)
        val replacement=filesFixturePng(Color.MAGENTA)
        fun requireExactBytes(uri:Uri) = checkNotNull(resolver.openInputStream(uri)).use { stream ->
            assertArrayEquals(original,ByteArray(original.size) {
                stream.read().also { value -> assertTrue(value>=0) }.toByte()
            })
            assertEquals(-1,stream.read())
        }
        try {
            assertEquals(StillPublication.Result.VERIFIED,StillPng.writeDocument(context,item,original))
            requireExactBytes(item)
            assertEquals(1,resolver.update(item,ContentValues().apply { put(MediaStore.Downloads.IS_PENDING,0) },null,null))
            assertEquals(StillPublication.Result.DOCUMENT_EXISTING,StillPng.writeDocument(context,item,replacement))
            requireExactBytes(item)
            val ends=ParcelFileDescriptor.createReliablePipe()
            ends[0].use { read ->
                ends[1].use { write ->
                    assertEquals(-1L,write.statSize)
                    assertEquals(StillDocumentOpen.Unsupported,StillPng.openEmptyDocument { write })
                    assertEquals(-1,ParcelFileDescriptor.AutoCloseInputStream(read).use { it.read() })
                }
            }
        } finally {
            assertEquals(1,resolver.delete(item,null,null))
        }
    }

}

internal fun filesFixturePng(color:Int):ByteArray {
    val bitmap=Bitmap.createBitmap(16,12,Bitmap.Config.ARGB_8888)
    return try {
        bitmap.eraseColor(color)
        ByteArrayOutputStream().use {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
            it.toByteArray()
        }
    } finally { bitmap.recycle() }
}
