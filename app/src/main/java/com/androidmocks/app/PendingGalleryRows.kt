package com.androidmocks.app

import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.RequiresApi

/** Only for a specific MediaStore item URI obtained by this app's insertion.
 * Query avoids unnecessary delete calls on published/missing items. The
 * conditional delete remains the only destructive operation, including if
 * publication races the query. Provider errors propagate, never imply cleanup.
 * Recovery must separately establish app ownership and serialize writers.
 */
@RequiresApi(Build.VERSION_CODES.Q)
internal object PendingGalleryRows {
    fun deleteIfPending(resolver: ContentResolver, uri: Uri): Int {
        require(uri.scheme=="content" && uri.authority==MediaStore.AUTHORITY)
        require(uri.lastPathSegment?.toLongOrNull()?.let { it>0 }==true)
        val pending=MediaStore.MediaColumns.IS_PENDING
        val stillPending=requireNotNull(resolver.query(uri,arrayOf(pending),null,null,null)) {
            "MediaStore query unavailable"
        }.use { cursor ->
            if(!cursor.moveToFirst()) false
            else {
                val state=cursor.getInt(0)
                check(state==0 || state==1) { "Unexpected MediaStore pending state" }
                state==1
            }
        }
        if(!stillPending) return 0
        // Never fall back to unconditional deletion if the provider refuses.
        return resolver.delete(uri,"$pending = ?",arrayOf("1"))
    }
}
