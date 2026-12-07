package com.androidmocks.app

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File

/** API 29+ owner-only pending MediaStore item. No broad storage permission.
 * Not a SAF transaction and not a pre-29 publication fallback.
 * Invoke on an export worker; caller owns the verified private stage.
 */
@RequiresApi(Build.VERSION_CODES.Q)
internal object GalleryVideoPublication {
    fun publish(resolver: ContentResolver, file: File, identity: VerifiedVideoBytes,
                filename: String, cancelled: () -> Boolean = { false }): Uri {
        require(filename.matches(Regex("[A-Za-z0-9_-]{1,100}\\.mp4")))
        return PendingVideoPublication.publish(file, identity, cancelled) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/AndroidMocks")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = requireNotNull(resolver.insert(
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values
            )) { "Cannot create pending video" }
            object : PendingVideoDestination<Uri> {
                override fun openWrite() = requireNotNull(resolver.openOutputStream(uri, "w"))
                override fun openRead() = requireNotNull(resolver.openInputStream(uri))
                override fun commit(): Uri {
                    val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                    check(resolver.update(uri, ready, null, null) == 1) { "Video publication failed" }
                    return uri
                }
                override fun rollback() {
                    check(PendingGalleryRows.deleteIfPending(resolver, uri) == 1) { "Pending video cleanup did not delete a row: $uri" }
                }
            }
        }
    }
}
