package com.androidmocks.app

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/**
 * Scoped MediaStore transport for the dormant motion exporter. It has no Studio
 * entry point. The only URI this class can write or remove is its own newly
 * allocated row, and no error after requesting visibility can authorize deletion.
 */
@RequiresApi(Build.VERSION_CODES.Q)
internal class MotionGalleryDestination private constructor(
    private val resolver:ContentResolver,
    val uri:Uri,
    private val displayName:String,
    // Instrumentation can advance the real provider after the advisory read.
    private val beforePendingDelete:(Uri)->Unit,
):StagedMotionExport.PendingDestination {
    private val owner=Thread.currentThread()
    private var commitAttempted=false
    private var aborted=false
    private var closed=false

    override fun openOutput():OutputStream {
        requirePending()
        return resolver.openOutputStream(uri,"wt") ?: throw IOException("MediaStore refused pending video write")
    }

    override fun openPendingReadback():InputStream? {
        requirePending()
        return resolver.openInputStream(uri)
    }

    override fun commit() {
        requirePending()
        commitAttempted=true
        val updated=resolver.update(uri,ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING,0) },
            PENDING_ITEM,arrayOf("1",displayName))
        if(updated!=1) throw IOException("MediaStore did not acknowledge video visibility")
    }

    override fun openPublishedReadback():InputStream? {
        checkOwner()
        check(commitAttempted && !aborted && !closed)
        return if(pendingState()==0) resolver.openInputStream(uri) else null
    }

    override fun abort() {
        checkOwner()
        check(!commitAttempted && !closed)
        if(aborted) return
        when(pendingState()) {
            null -> Unit
            1 -> {
                beforePendingDelete(uri)
                // The advisory state can change before the provider mutates it.
                // Never fall back to an unfiltered delete if the predicate fails.
                val deleted=try {
                    resolver.delete(uri,PENDING_ITEM,arrayOf("1",displayName))
                } catch(denied:SecurityException) {
                    // Some MediaProvider builds report a predicate mismatch as
                    // denial rather than zero updated rows. Recheck the exact
                    // identity read-only; never retry the destructive operation.
                    val remaining=try { pendingState() } catch (unverified:Exception) {
                        throw IOException("Could not confirm pending video removal",denied).apply {
                            addSuppressed(unverified)
                        }
                    }
                    val message=if(remaining==0) "Refusing to remove a visible video"
                        else "Could not confirm pending video removal"
                    throw IOException(message,denied)
                }
                val remaining=pendingState()
                if(remaining==0) throw IOException("Refusing to remove a visible video")
                if(deleted !in 0..1 || remaining!=null) throw IOException("Could not confirm pending video removal")
            }
            else -> throw IOException("Refusing to remove a visible video")
        }
        aborted=true
    }

    override fun close() {
        checkOwner()
        closed=true // Non-destructive; the transaction owns rollback policy.
    }

    private fun requirePending() {
        checkOwner()
        check(!closed && !aborted && !commitAttempted)
        if(pendingState()!=1) throw IOException("New video is no longer pending")
    }

    private fun checkOwner() = check(Thread.currentThread()===owner)

    private fun pendingState():Int? {
        val cursor=resolver.query(uri,arrayOf(MediaStore.Video.Media.IS_PENDING,MediaStore.Video.Media.DISPLAY_NAME),
            null,null,null)
            ?: throw IOException("Cannot read the exact video row")
        return cursor.use {
            if(!it.moveToFirst()) null
            else {
                val state=it.getInt(0)
                if(it.getString(1)!=displayName) throw IOException("Video row no longer belongs to this export")
                if(state !in 0..1 || it.moveToNext()) throw IOException("Unexpected video row state")
                state
            }
        }
    }

    companion object {
        private val PENDING_ITEM="${MediaStore.Video.Media.IS_PENDING} = ? AND ${MediaStore.Video.Media.DISPLAY_NAME} = ?"

        /** Call only after the job has verified its closed, private MP4. */
        fun open(context:Context,beforePendingDelete:(Uri)->Unit={}):MotionGalleryDestination {
            val resolver=context.contentResolver
            val videos=MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val displayName="AndroidMocks-${UUID.randomUUID()}.mp4"
            val item=resolver.insert(videos,ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME,displayName)
                put(MediaStore.Video.Media.MIME_TYPE,"video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH,"Movies/AndroidMocks")
                put(MediaStore.Video.Media.IS_PENDING,1)
            }) ?: throw IOException("MediaStore refused a new video row")
            return MotionGalleryDestination(resolver,item,displayName,beforePendingDelete)
        }
    }
}
