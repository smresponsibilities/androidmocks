package com.androidmocks.app

import android.content.ContentValues
import android.content.Context
import android.content.ContentResolver
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.graphics.createBitmap
import com.androidmocks.model.StillPixels
import com.androidmocks.model.StillSize
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer

/** Exact app-owned row and digest; an identity does not assert visibility. */
internal class GalleryStillIdentity(val uri:Uri,val name:String,val format:StillFormat,val proof:PublishedStillBytes)

internal data class GalleryStillWrite(val result:StillPublication.Result,val identity:GalleryStillIdentity?=null) {
    init {
        require((result==StillPublication.Result.VERIFIED ||
            result==StillPublication.Result.GALLERY_PUBLISH_UNCONFIRMED)==(identity!=null))
    }
    val image:GalleryStillIdentity? get() = identity.takeIf { result==StillPublication.Result.VERIFIED }

    companion object {
        /** Only a run that actually claimed publication can carry a recovery handle. */
        fun exactRow(still:GalleryStillIdentity,bytes:ByteArray,target:StillOutputTarget,
            attempt:PendingGalleryWrite,confirmVisible:()->Boolean):GalleryStillWrite {
            val result=StillPublication.saveGallery(bytes,target,attempt,confirmVisible)
            return GalleryStillWrite(result,still.takeIf {
                result==StillPublication.Result.VERIFIED || result==StillPublication.Result.GALLERY_PUBLISH_UNCONFIRMED
            })
        }
    }
}

/** CPU conversion, compression and provider writes run off the native owner thread. */
internal object StillPng {
    fun encode(size: StillSize, rgba: ByteBuffer, format: StillFormat = StillFormat.PNG): ByteArray {
        val bitmap = createBitmap(size.width,size.height,Bitmap.Config.ARGB_8888)
        try {
            val row = IntArray(size.width)
            var visible = false
            for (y in 0 until size.height) {
                StillPixels.rowToStraightArgb(rgba,size,y,row)
                if (format == StillFormat.JPEG) {
                    // JPEG must come from an opaque scene capture, never a hidden black matte.
                    require(row.all { it ushr 24 == 255 }) { "JPEG requires an opaque background" }
                }
                if (row.any { it ushr 24 != 0 }) visible = true
                bitmap.setPixels(row,0,size.width,0,y,size.width,1)
            }
            check(visible) { "No visible rendered pixels" }
            return ByteArrayOutputStream().use {
                val codec = if (format == StillFormat.PNG) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                val quality = if (format == StillFormat.PNG) 100 else 95
                check(bitmap.compress(codec,quality,it))
                it.toByteArray()
            }
        } finally { bitmap.recycle() }
    }

    fun writeDocument(context: Context, uri: Uri, bytes: ByteArray): StillPublication.Result {
        require(uri.scheme == "content")
        val resolver=context.contentResolver
        return StillPublication.saveDocument(bytes,
            open={openEmptyDocument { resolver.openFileDescriptor(uri,"rw") }},
            read={openReadback(resolver,uri)},
        )
    }

    /** ACTION_CREATE_DOCUMENT can also return a picker-selected existing document.
     * Inspect the same non-truncating read-write descriptor handed to the writer.
     * Unknown-size outputs are not safe empty-file destinations.
     */
    internal fun openEmptyDocument(open:()->ParcelFileDescriptor?):StillDocumentOpen {
        val descriptor=open() ?: return StillDocumentOpen.Unsupported
        var transferred=false
        try {
            val size=descriptor.statSize
            return when {
                size>0L -> StillDocumentOpen.Existing
                size<0L -> StillDocumentOpen.Unsupported
                else -> StillDocumentOpen.Empty(ParcelFileDescriptor.AutoCloseOutputStream(descriptor))
                    .also { transferred=true }
            }
        } finally {
            if(!transferred) descriptor.close()
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    fun writeGallery(context:Context,name:String,bytes:ByteArray,format:StillFormat=StillFormat.PNG,
        attempt:PendingGalleryWrite=PendingGalleryWrite(),
        prepareCheckpoint:(GalleryStillIdentity)->GalleryStillCheckpoint.Prepared?={null}):GalleryStillWrite {
        require(name.endsWith(".${format.extension}",ignoreCase=true))
        StillPublication.validate(bytes)
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME,name)
            put(MediaStore.Images.Media.MIME_TYPE,format.mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/AndroidMocks")
            put(MediaStore.Images.Media.IS_PENDING,1)
        }
        if(attempt.cancellationRequested) {
            attempt.sealUnpublished()
            return GalleryStillWrite(StillPublication.Result.CANCELLED)
        }
        val proof=PublishedStillBytes(bytes)
        if(attempt.cancellationRequested) {
            attempt.sealUnpublished()
            return GalleryStillWrite(StillPublication.Result.CANCELLED)
        }
        // Insert into a concrete volume, not Android's merged external view.
        // Use only the provider's returned item URI for the complete transaction.
        val collection=MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri=try { resolver.insert(collection,values) }
            catch (_:Exception) { null }
        if(uri==null) {
            // Without the exact returned URI we cannot prove what the provider
            // did, or safely infer a pending row by filename or creation time.
            attempt.sealUnpublished()
            return GalleryStillWrite(StillPublication.Result.CLEANUP_UNCONFIRMED)
        }
        val still=GalleryStillIdentity(uri,name,format,proof)
        return GalleryStillWrite.exactRow(still,bytes,StillOutputTarget(
            write={resolver.openOutputStream(uri,"wt")},
            read={openReadback(resolver,uri)},
            publish={resolver.update(uri,ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING,0)
            },"${MediaStore.Images.Media.IS_PENDING}=?",arrayOf("1"))==1},
            discard={removePendingGalleryRow(resolver,uri)},
            prepareCheckpoint={prepareCheckpoint(still)},
        ),attempt) { canConfirmGalleryVisibility(resolver,uri) }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    fun readPublishedGallery(resolver:ContentResolver,still:GalleryStillIdentity):ByteArray? {
        if(!canConfirmGalleryVisibility(resolver,still.uri)) return null
        val bytes=still.proof.readExact { openReadback(resolver,still.uri) } ?: return null
        if(!runCatching { canConfirmGalleryVisibility(resolver,still.uri) }.getOrDefault(false)) {
            bytes.fill(0)
            return null
        }
        return bytes
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    fun previewPublishedGallery(resolver:ContentResolver,still:GalleryStillIdentity):GalleryStillPreview? {
        val bytes=readPublishedGallery(resolver,still) ?: return null
        // Metadata and preview pixels come from the very same verified snapshot.
        return try {
            val options=BitmapFactory.Options().apply { inJustDecodeBounds=true }
            BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
            if(options.outMimeType!=still.format.mimeType || options.outWidth !in 1..2048 ||
                options.outHeight !in 1..2048) return null
            val size=StillSize(options.outWidth,options.outHeight)
            val bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply {
                inSampleSize=if(maxOf(size.width,size.height)>1024) 2 else 1
                inPreferredConfig=Bitmap.Config.ARGB_8888
            }) ?: return null
            GalleryStillPreview(size,bitmap)
        } finally { bytes.fill(0) }
    }

    /** Never treat an unreadable exact item as absent or visible. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun galleryPendingState(resolver:ContentResolver,uri:Uri):Int? {
        val cursor=resolver.query(uri,arrayOf(MediaStore.Images.Media.IS_PENDING),null,null,null)
            ?: throw java.io.IOException("Cannot inspect the exact Gallery image")
        return cursor.use { row ->
            if (!row.moveToFirst()) null
            else {
                if (row.count!=1 || row.getType(0)!=Cursor.FIELD_TYPE_INTEGER)
                    throw java.io.IOException("Invalid Gallery item state")
                val state=row.getInt(0)
                if (state !in 0..1) throw java.io.IOException("Unknown Gallery item state")
                state
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    internal fun canConfirmGalleryVisibility(resolver:ContentResolver,uri:Uri):Boolean =
        galleryPendingState(resolver,uri)==0

    /** Rollback applies to this attempt's new row only if it is still pending
     * at deletion time. Never remove any image that may have become visible. */
    @RequiresApi(Build.VERSION_CODES.Q)
    internal fun removePendingGalleryRow(resolver:ContentResolver,uri:Uri):Boolean =
        when (galleryPendingState(resolver,uri)) {
            null -> true
            0 -> false
            else -> {
                resolver.delete(uri,"${MediaStore.Images.Media.IS_PENDING}=?",arrayOf("1"))
                galleryPendingState(resolver,uri)==null
            }
        }

    /** An unknown-size pipe is not a stable readback proof. Never consume one to check an export. */
    private fun openReadback(resolver: ContentResolver,uri: Uri): InputStream? {
        val descriptor=resolver.openFileDescriptor(uri,"r") ?: return null
        var transferred=false
        try {
            if (descriptor.statSize<0L) return null
            return ParcelFileDescriptor.AutoCloseInputStream(descriptor).also { transferred=true }
        } finally {
            if (!transferred) descriptor.close()
        }
    }
}
