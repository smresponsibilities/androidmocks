package com.androidmocks.app

import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** The manifest grants temporary reads only; even a same-UID caller cannot write through this provider. */
class StillShareProvider : FileProvider() {
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val parts = uri.pathSegments
        if (mode != "r" || parts.size != 2 || parts[0] != "image" || !StillShareCache.isSharedFile(parts[1])) {
            throw SecurityException("Only complete still exports may be read")
        }
        val cache = requireNotNull(context).cacheDir
        val file = File(File(cache, StillShareCache.READY_DIR), parts[1])
        if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) ||
            !StillShareCache.isFresh(file.lastModified(), System.currentTimeMillis())) {
            throw FileNotFoundException("Sharing copy expired or was removed")
        }
        return super.openFile(uri, mode) ?: throw FileNotFoundException("Sharing copy could not be opened")
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw SecurityException("Export copies cannot be deleted through the provider")
}
