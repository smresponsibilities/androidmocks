package com.androidmocks.app

import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.RequiresApi

/** Only for a specific MediaStore item URI obtained by this app's insertion.
 * No unconditional fallback and no query-then-delete race. Provider enforcement
 * of the selection must be verified on supported Android versions before using
 * this primitive for process-death journal recovery.
 */
@RequiresApi(Build.VERSION_CODES.Q)
internal object PendingGalleryRows {
    fun deleteIfPending(resolver: ContentResolver, uri: Uri): Int {
        require(uri.scheme=="content" && uri.authority==MediaStore.AUTHORITY)
        require(uri.lastPathSegment?.toLongOrNull()?.let { it>0 }==true)
        return resolver.delete(uri,"${MediaStore.MediaColumns.IS_PENDING} = ?",arrayOf("1"))
    }
}
