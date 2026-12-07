package com.androidmocks.app

import android.content.Context
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File

/** API 29+ owner-only pending MediaStore item. No broad storage permission.
 * Not a SAF transaction and not a pre-29 publication fallback.
 * Invoke on an export worker; caller owns the verified private stage.
 */
@RequiresApi(Build.VERSION_CODES.Q)
internal object GalleryVideoPublication {
    fun publish(context: Context, file: File, identity: VerifiedVideoBytes,
                filename: String, cancelled: () -> Boolean = { false }): Uri {
        require(filename.matches(Regex("[A-Za-z0-9_-]{1,100}\\.mp4")))
        val resolver=context.contentResolver
        return GalleryPublicationJournal.publish(context,filename,"video/mp4") { uri ->
            PendingVideoPublication.publish(file, identity, cancelled) {
            object : PendingVideoDestination<Uri> {
                override fun openWrite() = requireNotNull(resolver.openOutputStream(uri, "w"))
                override fun openRead() = requireNotNull(resolver.openInputStream(uri))
                override fun commit(): Uri {
                    val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                    check(resolver.update(uri, ready, null, null) == 1) { "Video publication failed" }
                    return uri
                }
                // Journal owns rollback and retains unresolved entries.
                override fun rollback() = Unit
            }
            }
        }
    }
}
