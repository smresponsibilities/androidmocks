package com.androidmocks.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.graphics.createBitmap
import com.androidmocks.model.StillPixels
import com.androidmocks.model.StillSize
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer

internal enum class StillFormat(val extension: String, val mimeType: String) {
    PNG("png","image/png"), JPEG("jpg","image/jpeg")
}

/** CPU conversion, compression and provider writes run off the native owner thread. */
internal object StillPng {
    fun encode(size: StillSize, rgba: ByteBuffer, format: StillFormat = StillFormat.PNG): ByteArray {
        val bitmap = createBitmap(size.width,size.height,Bitmap.Config.ARGB_8888)
        try {
            val row = IntArray(size.width)
            var visible = false
            for (y in 0 until size.height) {
                StillPixels.rowToStraightArgb(rgba,size,y,row)
                if (format == StillFormat.JPEG) {
                    // JPEG must come from an opaque scene capture, never a hidden black matte.
                    require(row.all { it ushr 24 == 255 }) { "JPEG requires an opaque background" }
                }
                if (row.any { it ushr 24 != 0 }) visible = true
                bitmap.setPixels(row,0,size.width,0,y,size.width,1)
            }
            check(visible) { "No visible rendered pixels" }
            return ByteArrayOutputStream().use {
                val codec = if (format == StillFormat.PNG) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                val quality = if (format == StillFormat.PNG) 100 else 95
                check(bitmap.compress(codec,quality,it))
                it.toByteArray()
            }
        } finally { bitmap.recycle() }
    }

    fun writeDocument(context: Context, uri: Uri, bytes: ByteArray) {
        require(uri.scheme == "content")
        val resolver = context.contentResolver
        try {
            requireNotNull(resolver.openOutputStream(uri,"w")).use { it.write(bytes) }
        } catch (failure: IOException) {
            // Best effort: not every DocumentsProvider supports deletion.
            runCatching { resolver.delete(uri,null,null) }
            throw failure
        } catch (failure: RuntimeException) {
            runCatching { resolver.delete(uri,null,null) }
            throw failure
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    fun writeGallery(context: Context, name: String, bytes: ByteArray, format: StillFormat = StillFormat.PNG) {
        require(name.endsWith(".${format.extension}",ignoreCase=true))
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME,name)
            put(MediaStore.Images.Media.MIME_TYPE,format.mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/AndroidMocks")
            put(MediaStore.Images.Media.IS_PENDING,1)
        }
        val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values))
        try {
            requireNotNull(resolver.openOutputStream(uri,"w")).use { it.write(bytes) }
            check(resolver.update(uri,ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING,0)
            },null,null) == 1)
        } catch (failure: IOException) {
            runCatching { resolver.delete(uri,null,null) }
            throw failure
        } catch (failure: RuntimeException) {
            runCatching { resolver.delete(uri,null,null) }
            throw failure
        }
    }
}
