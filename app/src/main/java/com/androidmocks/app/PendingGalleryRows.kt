package com.androidmocks.app

import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
        if(pendingState(resolver,uri)!=1) return 0
        return deleteMatchingPending(resolver,uri)
    }

    @Suppress("DEPRECATION") // API29 compatibility only.
    internal fun pendingState(resolver:ContentResolver,uri:Uri):Int? {
        val pending=MediaStore.MediaColumns.IS_PENDING
        val result=if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.R) {
            resolver.query(uri,arrayOf(pending),Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING,MediaStore.MATCH_INCLUDE)
            },null)
        } else resolver.query(MediaStore.setIncludePending(uri),arrayOf(pending),null,null,null)
        return requireNotNull(result) { "MediaStore query unavailable" }.use { cursor ->
            if(!cursor.moveToFirst()) null
            else {
                check(!cursor.isNull(0))
                val state=cursor.getInt(0)
                check(state==0 || state==1) { "Unexpected MediaStore pending state" }
                check(!cursor.moveToNext()) { "Expected one MediaStore item" }
                state
            }
        }
    }

    @Suppress("DEPRECATION") // API29 compatibility only.
    internal fun deleteMatchingPending(resolver:ContentResolver,uri:Uri):Int {
        // Keep the pending restriction in the destructive operation itself.
        // No unconditional fallback even if publication races the precheck.
        val pending=MediaStore.MediaColumns.IS_PENDING
        return if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.R) {
            resolver.delete(uri,Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING,MediaStore.MATCH_ONLY)
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION,"$pending = ?")
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,arrayOf("1"))
            })
        } else resolver.delete(MediaStore.setIncludePending(uri),"$pending = ?",arrayOf("1"))
    }
}
