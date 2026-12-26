package com.androidmocks.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Tests the Android platform hand-off without a viewport, Filament or an external account. */
@RunWith(AndroidJUnit4::class)
class StillShareProviderTest {
    @Suppress("DEPRECATION")
    @Test fun bothStillFormatsUseOnePrivateReadOnlyUri() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val shares=(context.applicationContext as StudioApplication).stillShares
        val authority="${context.packageName}.still-shares"
        val provider=requireNotNull(context.packageManager.resolveContentProvider(authority,0))
        assertFalse(provider.exported)
        assertTrue(provider.grantUriPermissions)
        assertEquals(StillShareProvider::class.java.name,provider.name)

        for (format in StillFormat.entries) {
            val bitmap=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888)
            val bytes=try {
                bitmap.eraseColor(Color.rgb(10,60,90))
                ByteArrayOutputStream().use { output ->
                    val codec=if(format==StillFormat.PNG) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                    assertTrue(bitmap.compress(codec,95,output))
                    output.toByteArray()
                }
            } finally { bitmap.recycle() }
            val prepared=shares.prepare(format,bytes)
            try {
                val chooser=StillShares.chooser(context,prepared)
                assertEquals(Intent.ACTION_CHOOSER,chooser.action)
                val send=requireNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
                assertEquals(Intent.ACTION_SEND,send.action)
                assertEquals(format.mimeType,send.type)
                val uri=requireNotNull(send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
                assertEquals("content",uri.scheme)
                assertEquals(authority,uri.authority)
                for (intent in listOf(send,chooser)) {
                    assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION,intent.flags)
                    assertEquals(1,intent.clipData?.itemCount)
                    assertEquals(uri,intent.clipData?.getItemAt(0)?.uri)
                }
                val resolver=context.contentResolver
                assertEquals(format.mimeType,resolver.getType(uri))
                requireNotNull(resolver.query(uri,null,null,null,null)).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(prepared.file.name,cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)))
                    assertEquals(bytes.size.toLong(),cursor.getLong(cursor.getColumnIndexOrThrow(OpenableColumns.SIZE)))
                    assertFalse(cursor.moveToNext())
                }
                assertArrayEquals(bytes,requireNotNull(resolver.openInputStream(uri)).use { it.readBytes() })
                assertThrows(SecurityException::class.java) { resolver.openFileDescriptor(uri,"rw")?.close() }
                assertThrows(SecurityException::class.java) { resolver.delete(uri,null,null) }
                assertArrayEquals(bytes,requireNotNull(resolver.openInputStream(uri)).use { it.readBytes() })
                val modified=prepared.file.lastModified()
                val changed=bytes.copyOf().apply { this[lastIndex]=(this[lastIndex].toInt() xor 2).toByte() }
                prepared.file.writeBytes(changed)
                assertTrue(prepared.file.setLastModified(modified))
                assertThrows(java.io.FileNotFoundException::class.java) { resolver.openInputStream(uri)?.close() }
                prepared.file.writeBytes(bytes)
                assertTrue(prepared.file.setLastModified(modified))
                // After checking the duplicate, the returned descriptor still starts at byte zero.
                assertArrayEquals(bytes,requireNotNull(resolver.openInputStream(uri)).use { it.readBytes() })
                val receipt=File(context.cacheDir,StillShareCache.SEALS_DIR+"/"+prepared.file.name+".seal")
                assertTrue(receipt.isFile)
                assertThrows(IllegalArgumentException::class.java) {
                    FileProvider.getUriForFile(context,authority,receipt)
                }
                assertTrue(prepared.file.setLastModified(System.currentTimeMillis()-StillShareCache.TTL_MS-1_000))
                assertThrows(java.io.FileNotFoundException::class.java) { resolver.openInputStream(uri)?.close() }
                requireNotNull(resolver.query(uri,null,null,null,null)).use { assertFalse(it.moveToFirst()) }
                requireNotNull(resolver.acquireUnstableContentProviderClient(uri)).use { assertNull(it.getType(uri)) }
                assertThrows(IllegalStateException::class.java) { StillShares.chooser(context,prepared) }
            } finally { prepared.discard() }
        }

        val outOfScope=File.createTempFile("unshared-screen-", ".png",context.cacheDir)
        try {
            assertThrows(IllegalArgumentException::class.java) {
                FileProvider.getUriForFile(context,authority,outOfScope)
            }
        } finally { outOfScope.delete() }
    }
}
