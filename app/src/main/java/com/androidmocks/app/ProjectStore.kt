package com.androidmocks.app

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.androidmocks.model.ScreenshotPalette
import java.io.File
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.Future

/** Application-scoped I/O lane. Do not wait on returned futures on the main thread.
 * Activity owns UI callbacks, not the executor; rotation cannot cancel a committed save.
 * One process and one private root, matching ProjectStorage's ownership contract.
 */
internal class ProjectStore(private val context: Context) {
    private val io = ScheduledThreadPoolExecutor(1) { r -> Thread(r,"StudioProjectIO") }.apply {
        removeOnCancelPolicy = true
    }
    private val storage by lazy { ProjectStorage(File(context.filesDir,"studio"),ProjectJson) }
    private val saves = ProjectSaveQueue(io,ProjectDocument::projectId,ProjectDocument::revision, { storage.save(it) })

    companion object {
        fun get(context: Context): ProjectStore =
            (context.applicationContext as StudioApplication).projectStore
    }

    /** A preview bitmap belongs to the caller after takeBitmap; the media pin stays until close. */
    internal class ImportedPhoto(val media: ProjectMedia, bitmap: Bitmap, private val pin: AutoCloseable): AutoCloseable {
        val palette: List<Int> = photoPalette(bitmap)
        private var preview: Bitmap? = bitmap
        private var closed = false
        @Synchronized fun takeBitmap(): Bitmap {
            check(!closed)
            return requireNotNull(preview).also { preview = null }
        }
        @Synchronized override fun close() {
            if (closed) return
            closed = true
            try { preview?.recycle(); preview = null } finally { pin.close() }
        }
    }

    // A recreated Activity cannot read an older manifest while a prior Activity's save is queued.
    fun load(id: String): Future<ProjectStorage.Loaded<ProjectDocument>> = io.submit(Callable {
        saves.drain(id).getOrThrow()
        storage.load(id)
    })
    internal class OpenProject(val document: ProjectDocument, val recovered: Boolean,
        val bitmap: Bitmap?, val missingMedia: Boolean) {
        val palette: List<Int> = bitmap?.let(::photoPalette).orEmpty()
    }

    fun selectedId(): Future<String> = io.submit(Callable { storage.selectedId() })
    fun listIds(): Future<List<String>> = io.submit(Callable { storage.listIds() })

    /** Flush prior owner's pending writes before switching. The selection file is only a UI pointer. */
    fun open(id: String, previous: String? = null, remember: Boolean = false,
        createOnly: Boolean = false): Future<OpenProject> = io.submit(Callable {
        previous?.let { saves.drain(it).getOrThrow() }
        saves.drain(id).getOrThrow()
        val loaded = storage.load(id)
        if (createOnly && loaded != ProjectStorage.Loaded.Missing) throw IOException("Project already exists")
        val document = when (loaded) {
            is ProjectStorage.Loaded.Found -> loaded.value
            ProjectStorage.Loaded.Missing -> ProjectDocument.empty(id).also(storage::save)
            is ProjectStorage.Loaded.Unsupported -> throw ProjectStorage.FutureSchema(loaded.version)
            is ProjectStorage.Loaded.Corrupt -> throw IOException(loaded.reason)
        }
        // Until the recording editor/decoder exists, never open a video project
        // as a photo-less scene or allow a UI save to silently discard its media.
        if(document.recording!=null) throw IOException("Recording projects require the recording editor")
        if (remember) storage.rememberSelection(id)
        val bitmap = document.screenMedia?.let { media ->
            try { decodeVerified(media) } catch (_: Exception) { null }
        }
        OpenProject(document, (loaded as? ProjectStorage.Loaded.Found)?.recovered == true,
            bitmap, document.screenMedia != null && bitmap == null)
    })

    fun enqueueSave(value: ProjectDocument, pin: AutoCloseable? = null,
        completed: (Result<Unit>) -> Unit = {}) = saves.enqueue(value,pin,completed)
    fun flush(id: String): Future<Result<Unit>> = saves.flush(id)
    fun delete(id: String): Future<Unit> = io.submit(Callable {
        saves.drain(id).getOrThrow()
        storage.delete(id)
        saves.forget(id)
    })
    fun release(imported: ImportedPhoto) { io.execute { imported.close() } }
    fun collect(): Future<ProjectStorage.Collection> = io.submit(Callable { storage.collect() })

    /** Import/inspect while serialized with GC, with decoded preview and uncommitted-media lease.
     * The consumer must close a rejected or abandoned result, even after Activity destruction.
     * If accepted, keep lease until the corresponding manifest save succeeds.
     */
    fun importPhoto(uri: Uri): Future<ImportedPhoto> {
        require(uri.scheme == "content")
        return importPhotoStream { requireNotNull(context.contentResolver.openInputStream(uri)) }
    }

    internal fun importPhotoStream(source: () -> java.io.InputStream): Future<ImportedPhoto> = io.submit(Callable {
        var preview: Bitmap? = null
        var mime: String? = null
        var staged: ProjectStorage.Imported? = null
        try {
            staged = withOwnedImport(source) { input ->
                storage.ingest(input,PhotoImport.MAX_BYTES) { file ->
                    mime = mimeType(file)
                    preview = PhotoImport.decode(file)
                }
            }
            val image = requireNotNull(preview)
            ImportedPhoto(ProjectMedia(staged.hash,requireNotNull(mime),image.width,image.height,staged.bytes),image,staged)
        } catch (failure: Throwable) {
            try { preview?.recycle() }
            catch(cleanup:Throwable) { if(cleanup!==failure) failure.addSuppressed(cleanup) }
            try { staged?.close() }
            catch(cleanup:Throwable) { if(cleanup!==failure) failure.addSuppressed(cleanup) }
            throw failure
        }
    })

    /** Caller owns this pin until a save queue accepts it or the import is rejected.
     * Do not Future.cancel an operation that may already own a successful result.
     */
    internal class ImportedRecording(val media: ProjectRecording,
        private val pin: AutoCloseable) : AutoCloseable {
        override fun close() = pin.close()
    }

    /** Export/decoder owner retains this lease until all file reads have retired. */
    internal class PinnedRecording(val media: ProjectRecording, val file: File, val inspection: RecordingImport.Inspection,
        private val pin: AutoCloseable) : AutoCloseable {
        override fun close() = pin.close()
    }

    fun importRecording(uri: Uri): Future<ImportedRecording> {
        require(uri.scheme=="content")
        return importRecordingStream { requireNotNull(context.contentResolver.openInputStream(uri)) }
    }

    internal fun importRecordingStream(source: () -> java.io.InputStream): Future<ImportedRecording> =
        io.submit(Callable {
            var staged: ProjectStorage.Imported? = null
            var inspection: RecordingImport.Inspection? = null
            try {
                staged=withOwnedImport(source) { input ->
                    storage.ingest(input,RecordingImport.MAX_BYTES) { file ->
                        inspection=RecordingImport.inspect(file)
                    }
                }
                val value=requireNotNull(staged)
                val info=requireNotNull(inspection)
                ImportedRecording(recordingMetadata(value.hash,value.bytes,info),value)
            } catch(failure: Throwable) {
                try { staged?.close() }
                catch(cleanup:Throwable) { if(cleanup!==failure) failure.addSuppressed(cleanup) }
                throw failure
            }
        })

    fun pinRecording(media: ProjectRecording): Future<PinnedRecording> = io.submit(Callable {
        val pin=storage.lease(setOf(media.sha256))
        try {
            val file=storage.resolve(media.sha256) ?: throw IOException("Missing recording")
            require(file.length()==media.byteSize)
            val info=RecordingImport.inspect(file)
            val actual=recordingMetadata(media.sha256,file.length(),info)
                .copy(trimStartUs=media.trimStartUs,trimEndUs=media.trimEndUs)
            require(actual==media) { "Recording metadata mismatch" }
            PinnedRecording(media,file,info,pin)
        } catch(failure: Throwable) {
            try { pin.close() } catch(cleanup: Exception) { failure.addSuppressed(cleanup) }
            throw failure
        }
    })

    private fun recordingMetadata(hash: String, bytes: Long, info: RecordingImport.Inspection) =
        ProjectRecording(hash,bytes,info.width,info.height,info.rotation,info.colorTransfer,
            info.timeline.originUs,info.timeline.durationUs,info.timeline.sampleCount)

    /** Verify hash and metadata before reconstructing preview. No stale provider URI required. */
    fun decodePhoto(media: ProjectMedia): Future<Bitmap> = io.submit(Callable { decodeVerified(media) })

    private fun decodeVerified(media: ProjectMedia): Bitmap = storage.lease(setOf(media.sha256)).use {
            val file = storage.resolve(media.sha256) ?: throw IOException("Missing media")
            require(file.length() == media.byteSize && mimeType(file) == media.mimeType)
            val bitmap = PhotoImport.decode(file)
            if (bitmap.width != media.width || bitmap.height != media.height) {
                bitmap.recycle()
                throw IOException("Decoded media metadata mismatch")
            }
            bitmap
    }

    private fun mimeType(file: File): String {
        val bytes = ByteArray(12)
        val length = file.inputStream().use { input ->
            var offset = 0
            while(offset < bytes.size) {
                val n=input.read(bytes,offset,bytes.size-offset)
                if(n<0) break
                if(n==0) throw IOException("Empty media read")
                offset+=n
            }
            offset
        }
        return when {
            length>=8 && bytes.take(8).map { it.toInt() and 255 }==listOf(137,80,78,71,13,10,26,10) -> "image/png"
            length>=3 && bytes.take(3).map { it.toInt() and 255 }==listOf(255,216,255) -> "image/jpeg"
            length>=12 && String(bytes,0,4,Charsets.US_ASCII)=="RIFF" && String(bytes,8,4,Charsets.US_ASCII)=="WEBP" -> "image/webp"
            else -> throw IOException("Unsupported media format")
        }
    }
}

/** Called on project I/O before transferring the decoded bitmap. Optional analysis never owns it. */
private fun photoPalette(bitmap: Bitmap): List<Int> =
    try { ScreenshotPalette.extract(bitmap.width,bitmap.height,bitmap::getPixel) }
    catch (_: RuntimeException) { emptyList() }
