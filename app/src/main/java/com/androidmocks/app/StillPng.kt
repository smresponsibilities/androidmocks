package com.androidmocks.app

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.graphics.createBitmap
import com.androidmocks.model.StillPixels
import com.androidmocks.model.StillSize
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer

/** CPU conversion, compression and provider writes run off the native owner thread. */
internal object StillPng {
    fun encode(size: StillSize, rgba: ByteBuffer, format: StillFormat = StillFormat.PNG,
        requireOpaque:Boolean=false): ByteArray {
        val bitmap = createBitmap(size.width,size.height,Bitmap.Config.ARGB_8888)
        try {
            val row = IntArray(size.width)
            var visible = false
            for (y in 0 until size.height) {
                StillPixels.rowToStraightArgb(rgba,size,y,row)
                if (format == StillFormat.JPEG || requireOpaque) {
                    // JPEG must come from an opaque scene capture, never a hidden black matte.
                    require(row.all { it ushr 24 == 255 }) { "This export requires an opaque background" }
                }
                if (row.any { it ushr 24 != 0 }) visible = true
                bitmap.setPixels(row,0,size.width,0,y,size.width,1)
            }
            check(visible) { "No visible rendered pixels" }
            if(requireOpaque) bitmap.setHasAlpha(false)
            return ByteArrayOutputStream().use {
                val codec = if (format == StillFormat.PNG) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                val quality = if (format == StillFormat.PNG) 100 else 95
                check(bitmap.compress(codec,quality,it))
                it.toByteArray().also { bytes ->
                    if(requireOpaque) {
                        require(bytes.size<=8*1024*1024) { "Store asset exceeds 8 MB" }
                        if(format==StillFormat.PNG) {
                            require(bytes.size>33 && bytes[24].toInt()==8 && bytes[25].toInt()==2) {
                                "Store PNG must be 24-bit RGB"
                            }
                            val chunks=ByteBuffer.wrap(bytes).apply { position(8) }
                            while(chunks.remaining()>=12) {
                                val length=chunks.int
                                require(length>=0 && length<=chunks.remaining()-8)
                                val type=chunks.int
                                require(type!=0x74524e53) { "Store PNG must not contain transparency" }
                                chunks.position(chunks.position()+length+4)
                                if(type==0x49454e44) break
                            }
                        }
                    }
                }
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
        GalleryPublicationJournal.publish(context,name,format.mimeType) { uri ->
            requireNotNull(resolver.openOutputStream(uri,"w")).use { it.write(bytes) }
            check(resolver.update(uri,android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.IS_PENDING,0)
            },null,null) == 1)
        }
    }
}
