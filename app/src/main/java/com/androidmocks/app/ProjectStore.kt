package com.androidmocks.app

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.androidmocks.model.ScreenshotPalette
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.Callable
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.Future

/** Application-scoped I/O lane. Do not wait on returned futures on the main thread.
 * Activity owns UI callbacks, not the executor; rotation cannot cancel a committed save.
 * One process and one private root, matching ProjectStorage's ownership contract.
 */
internal class ProjectStore(
    storageProvider: ()->ProjectStorage<ProjectDocument>,
    private val openImage: (Uri)->InputStream?,
    private val io: ScheduledThreadPoolExecutor,
) {
    constructor(context: Context): this(
        { ProjectStorage(File(context.filesDir,"studio"),ProjectJson) },
        { uri -> context.contentResolver.openInputStream(uri) },
        ScheduledThreadPoolExecutor(1) { task -> Thread(task,"StudioProjectIO") }.apply {
            removeOnCancelPolicy = true
        },
    )
    private val storage by lazy(storageProvider)
    // Same serialized I/O lane as save and delete; the latest successful open owns the writer.
    private val editorSessions=mutableMapOf<String,ProjectEditorSession>()
    private val saves = ProjectSaveQueue(io,ProjectDocument::projectId,ProjectDocument::revision, { storage.save(it,existingOnly=true) })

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
        val bitmap: Bitmap?, val missingMedia: Boolean,val editorSession: ProjectEditorSession) {
        val palette: List<Int> = bitmap?.let(::photoPalette).orEmpty()
    }

    /** Non-mutating readback; Restore uses the nullable pointer contract instead. */
    fun selectedId(): Future<String> = io.submit(Callable { storage.selectedId() })
    fun listIds(): Future<List<String>> = io.submit(Callable { storage.listIds() })

    /** No image decode, writer lease, selection update or repair of a recovered source. */
    fun savedMotionForReuse(id: String): Future<SavedMotion?> = io.submit(Callable {
        val saved=requireExisting(id).value
        saved.scene.motion?.let { SavedMotion(saved.projectId,it) }
    })

    /** Flush pending work on the serialized lane, but never create on a Library open. */
    fun open(request: ProjectOpenRequest, previous: String? = null, remember: Boolean = false): Future<OpenProject> = io.submit(Callable {
        previous?.let { saves.drain(it).getOrThrow() }
        val plan = if (request == ProjectOpenRequest.Restore) {
            val selected = try { storage.selectedIdOrNull() } catch (_: IOException) {
                throw ProjectOpenException(ProjectOpenProblem.SELECTION_UNREADABLE)
            }
            if (selected != null) ProjectOpenRequest.Existing(selected) else {
                when (storage.listIds()) {
                    emptyList<String>() -> ProjectOpenRequest.Create("default")
                    // Recover a first-launch interruption between writing the only
                    // default and remembering it, without writing it again.
                    listOf("default") -> ProjectOpenRequest.Existing("default")
                    else -> throw ProjectOpenException(ProjectOpenProblem.CHOOSE_PROJECT)
                }
            }
        } else request
        val opened = when (plan) {
            is ProjectOpenRequest.Existing -> {
                // Check first so opening a stale row cannot drain an old target write
                // into a newly created project directory.
                requireExisting(plan.id)
                saves.drain(plan.id).getOrThrow()
                requireExisting(plan.id)
            }
            is ProjectOpenRequest.Create -> create(plan.id)
            is ProjectOpenRequest.DebugFixture -> {
                if (storage.load(plan.id) == ProjectStorage.Loaded.Missing) create(plan.id)
                else { saves.drain(plan.id).getOrThrow(); requireExisting(plan.id) }
            }
            ProjectOpenRequest.Restore -> error("Restore must resolve to a concrete request")
        }
        val document = opened.value
        if (remember && plan !is ProjectOpenRequest.DebugFixture) storage.rememberSelection(document.projectId)
        val bitmap = document.screenMedia?.let { media ->
            try { decodeVerified(media) } catch (_: Exception) { null }
        }
        val floor=maxOf(document.revision,saves.committedRevision(document.projectId) ?: 0L)
        val session=ProjectEditorSession(document.projectId,floor)
        editorSessions[document.projectId]=session
        OpenProject(document,opened.recovered,bitmap,document.screenMedia != null && bitmap == null,session)
    })

    private fun requireExisting(id: String): ProjectStorage.Loaded.Found<ProjectDocument> = when (val loaded=storage.load(id)) {
        is ProjectStorage.Loaded.Found -> loaded
        ProjectStorage.Loaded.Missing -> throw ProjectOpenException(ProjectOpenProblem.MISSING)
        is ProjectStorage.Loaded.Unsupported -> throw ProjectOpenException(ProjectOpenProblem.NEWER_SCHEMA)
        is ProjectStorage.Loaded.Corrupt -> throw ProjectOpenException(ProjectOpenProblem.NO_READABLE_REVISION)
    }

    private fun create(id: String): ProjectStorage.Loaded.Found<ProjectDocument> {
        if (storage.load(id) != ProjectStorage.Loaded.Missing) throw ProjectOpenException(ProjectOpenProblem.ALREADY_EXISTS)
        val document = ProjectDocument.empty(id)
        storage.createNew(document)
        return ProjectStorage.Loaded.Found(document,false)
    }

    /** Fork the exact supplied edit snapshot without writing the source or changing selection.
     * Only a full copy accesses the existing image blob; layout recovery works without it. */
    fun fork(source: ProjectDocument,newId: String,includeImage: Boolean): Future<ProjectDocument> = io.submit(Callable {
        val result = source.fork(newId,includeImage)
        val image = result.screenMedia
        if (image == null) storage.createNew(result)
        else storage.lease(setOf(image.sha256)).use {
            val file = storage.resolve(image.sha256) ?: throw IOException("Missing screen image")
            if (file.length() != image.byteSize || mimeType(file) != image.mimeType) {
                throw IOException("Screen image metadata does not match")
            }
            storage.createNew(result)
        }
        result
    })

    fun enqueueSave(session: ProjectEditorSession,value: ProjectDocument,pin: AutoCloseable? = null,
        completed: (Result<Unit>) -> Unit = {}) = saves.enqueue(value,pin,accept={
            editorSessions[session.projectId]===session && session.hasNewEdit(value)
        },completed=completed)
    fun flush(id: String): Future<Result<Unit>> = saves.flush(id)
    fun delete(id: String): Future<Unit> = io.submit(Callable {
        saves.drain(id).getOrThrow()
        storage.delete(id)
        editorSessions.remove(id)
        saves.forget(id)
    })
    fun release(imported: ImportedPhoto) { io.execute { imported.close() } }
    fun collect(): Future<ProjectStorage.Collection> = io.submit(Callable { storage.collect() })
    fun previewCleanup(): Future<ProjectStorage.CleanupPlan> = io.submit(Callable { storage.previewCleanup() })
    fun applyCleanup(plan: ProjectStorage.CleanupPlan): Future<ProjectStorage.CleanupResult> =
        io.submit(Callable { storage.applyCleanup(plan) })

    /** Import/inspect while serialized with GC, with decoded preview and uncommitted-media lease.
     * The consumer must close a rejected or abandoned result, even after Activity destruction.
     * If accepted, keep lease until the corresponding manifest save succeeds.
     */
    fun importPhoto(uri: Uri): Future<ImportedPhoto> {
        require(uri.scheme == "content")
        return importPhotoStream { requireNotNull(openImage(uri)) }
    }

    internal fun importPhotoStream(source: () -> java.io.InputStream): Future<ImportedPhoto> = io.submit(Callable {
        var preview: Bitmap? = null
        var mime: String? = null
        var staged: ProjectStorage.Imported? = null
        try {
            staged = source().use { input ->
                storage.ingest(requireNotNull(input),PhotoImport.MAX_BYTES) { file ->
                    mime = mimeType(file)
                    preview = PhotoImport.decode(file)
                }
            }
            val image = requireNotNull(preview)
            ImportedPhoto(ProjectMedia(staged.hash,requireNotNull(mime),image.width,image.height,staged.bytes),image,staged)
        } catch (failure: Exception) {
            preview?.recycle()
            staged?.close()
            throw failure
        }
    })

    fun restoreOriginalPhoto(request: OriginalPhotoRequest,uri: Uri): Future<ImportedPhoto> {
        require(uri.scheme=="content")
        return restoreOriginalPhotoStream(request) { requireNotNull(openImage(uri)) }
    }

    /** Restore just the private blob. Pending layout saves and both manifest revisions are untouched. */
    internal fun restoreOriginalPhotoStream(request: OriginalPhotoRequest,source: ()->InputStream): Future<ImportedPhoto> = io.submit(Callable {
        val saved = storage.load(request.projectId) as? ProjectStorage.Loaded.Found
        if (!request.appliesTo(saved?.value)) throw IOException("Original image no longer belongs to this project")
        val expected=request.media
        var preview: Bitmap? = null
        var staged: ProjectStorage.Imported? = null
        try {
            staged=source().use { input ->
                storage.restoreOriginal(input,expected.sha256,expected.byteSize) { file ->
                    require(mimeType(file)==expected.mimeType) { "Original image type does not match" }
                    val image=PhotoImport.decode(file)
                    preview=image
                    require(image.width==expected.width && image.height==expected.height) { "Original image size does not match" }
                }
            }
            ImportedPhoto(expected,requireNotNull(preview),staged)
        } catch (failure: Exception) {
            preview?.recycle()
            staged?.close()
            throw failure
        }
    })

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
