package com.androidmocks.app

import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import androidx.core.content.FileProvider
import java.io.FileNotFoundException

/** The manifest grants temporary reads only; metadata follows the same expiry as the actual file. */
class StillShareProvider : FileProvider() {
    private fun available(uri: Uri): StillShareCandidate? {
        val owner=requireNotNull(context)
        val parts=uri.pathSegments
        if (uri.scheme!="content" || uri.authority!="${owner.packageName}.still-shares" || uri.encodedQuery!=null || uri.encodedFragment!=null || parts.size!=2 ||
            parts[0]!="image" || !StillShareCache.isSharedFile(parts[1])) {
            throw SecurityException("Only complete still exports may be read")
        }
        return StillShareCache(owner.cacheDir).metadata(parts[1],System.currentTimeMillis())
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode!="r") throw SecurityException("Still exports are read-only")
        val candidate=available(uri) ?: throw FileNotFoundException("Sharing copy expired or was removed")
        val descriptor=super.openFile(uri,mode) ?: throw FileNotFoundException("Sharing copy could not be opened")
        var accepted=false
        try {
            // A POSIX dup shares the original file offset. Verify the same open
            // file that is returned, then rewind it; a later path replacement
            // cannot swap the bytes after this verification.
            val duplicate=ParcelFileDescriptor.dup(descriptor.fileDescriptor)
            if (!ParcelFileDescriptor.AutoCloseInputStream(duplicate).use(candidate.seal::confirms) ||
                Os.lseek(descriptor.fileDescriptor,0L,OsConstants.SEEK_SET)!=0L ||
                !StillShareCache.isFresh(candidate.seal.writtenAt,System.currentTimeMillis())) {
                throw FileNotFoundException("Sharing copy failed verification")
            }
            accepted=true
            return descriptor
        } catch (_: Exception) {
            throw FileNotFoundException("Sharing copy failed verification")
        } finally {
            if (!accepted) runCatching { descriptor.close() }
        }
    }

    override fun getType(uri: Uri): String? = available(uri)?.data?.format?.mimeType

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val cols=(projection ?: DEFAULT_COLUMNS).filter { it in DEFAULT_COLUMNS }.toTypedArray()
        val cursor=MatrixCursor(cols,1)
        val shared=available(uri)?.data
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
