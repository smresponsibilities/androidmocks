package com.androidmocks.app

import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import java.io.FileNotFoundException

/** The manifest grants temporary reads only; metadata follows the same expiry as the actual file. */
class StillShareProvider : FileProvider() {
    private fun available(uri: Uri): StillShareFile? {
        val parts=uri.pathSegments
        if (uri.scheme!="content" || uri.encodedQuery!=null || uri.encodedFragment!=null || parts.size!=2 ||
            parts[0]!="image" || !StillShareCache.isSharedFile(parts[1])) {
            throw SecurityException("Only complete still exports may be read")
        }
        val cache=requireNotNull(context).cacheDir
        return StillShareCache(cache).lookup(parts[1],System.currentTimeMillis())
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode!="r") throw SecurityException("Still exports are read-only")
        if (available(uri)==null) throw FileNotFoundException("Sharing copy expired or was removed")
        return super.openFile(uri,mode) ?: throw FileNotFoundException("Sharing copy could not be opened")
    }

    override fun getType(uri: Uri): String? = available(uri)?.format?.mimeType

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val cols=(projection ?: DEFAULT_COLUMNS).filter { it in DEFAULT_COLUMNS }.toTypedArray()
        val cursor=MatrixCursor(cols,1)
        val shared=available(uri)
        if (shared!=null && cols.isNotEmpty()) cursor.addRow(cols.map { field ->
            when (field) {
                OpenableColumns.DISPLAY_NAME -> shared.file.name
                OpenableColumns.SIZE -> shared.bytes
                else -> error("Unhandled still metadata field")
            }
        })
        return cursor
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw SecurityException("Export copies cannot be deleted through the provider")

    private companion object {
        val DEFAULT_COLUMNS=arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE)
    }
}
