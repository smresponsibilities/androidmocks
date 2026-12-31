package com.androidmocks.app

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.androidmocks.model.ScreenshotPalette
import com.androidmocks.model.StudioDevice
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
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
    private val photoCache: File,
    saveDebounceMs: Long = 400L,
) {
    constructor(context: Context): this(
        { ProjectStorage(File(context.filesDir,"studio"),ProjectJson) },
        { uri -> context.contentResolver.openInputStream(uri) },
        ScheduledThreadPoolExecutor(1) { task -> Thread(task,"StudioProjectIO") }.apply {
            removeOnCancelPolicy = true
        },
        context.cacheDir,
    )
    private val storage by lazy(storageProvider)
    // A cancelled external provider still owns its lane until it actually returns.
    private val providerRead=ProviderPhotoLanes()
    // Same serialized I/O lane as save and delete; the latest successful open owns the writer.
    private val editorSessions=mutableMapOf<String,ProjectEditorSession>()
    private val saves:ProjectSaveQueue<ProjectDocument> =
        ProjectSaveQueue(io,ProjectDocument::projectId,ProjectDocument::revision,::writeSave,saveDebounceMs)

    private fun writeSave(value:ProjectDocument) {
        val base=saves.committedValue(value.projectId) ?: editorSessions[value.projectId]?.durableAtOpen
        try {
            storage.save(value,existingOnly=true)
        } catch(failure:Exception) {
            if(base!=null) runCatching { storage.stageFailedEdit(base,value) }
            throw failure
        }
        runCatching { storage.clearFailedEdit(value) }
    }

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
        val bitmap: Bitmap?, val missingMedia: Boolean,val editorSession: ProjectEditorSession,
        val motionReview: MotionReviewResume.Review?,val resumedUnsaved:Boolean=false,
        val failedEdit:ProjectStorage.RecoveryDraft<ProjectDocument>?=null) {
        val palette: List<Int> = bitmap?.let(::photoPalette).orEmpty()
    }

    /** Non-mutating readback; Restore uses the nullable pointer contract instead. */
    fun selectedId(): Future<String> = io.submit(Callable { storage.selectedId() })
    fun listIds(): Future<List<String>> = io.submit(Callable { storage.listIds() })

    /** No image decode, writer lease, selection update or repair of a recovered source. */
    fun savedMotionForReuse(id: String): Future<SavedMotion?> = io.submit(Callable {
        val saved=requireExisting(id).value
        if(saved.stageCompanion!=null) throw ProjectOpenException(ProjectOpenProblem.NEWER_SCHEMA)
        saved.scene.motion?.let { SavedMotion(saved.projectId,it) }
    })

    /** Flush pending work on the serialized lane, but never create on a Library open. */
    fun open(request: ProjectOpenRequest, previous: String? = null, remember: Boolean = false,
        restoreReview:Boolean=false,recreation:ProjectRecreationDraft?=null): Future<OpenProject> = io.submit(Callable {
        val handoff=request as? ProjectOpenRequest.SavedCopy
        if(handoff!=null) {
            val source=handoff.source
            if(previous!=source.projectId || handoff.saved.projectId==source.projectId ||
                editorSessions[source.projectId]!==handoff.owner)
                throw IOException("The copy no longer belongs to the open editor")
            if(handoff.exactLiveRecovery) {
                // A saved full copy can open even if the original's manifest still cannot
                // be written. Do not flush, reap, or transfer the original's pending edit.
                val latest=saves.pendingValue(source.projectId) ?: saves.committedValue(source.projectId)
                if(latest!=source || handoff.saved!=source.fork(handoff.saved.projectId,source.screenMedia!=null))
                    throw IOException("The recovery copy no longer matches the unsaved edit")
            }
        }
        if(handoff?.exactLiveRecovery!=true) previous?.let { saves.drain(it).getOrThrow() }
        var restoredSelection=false
        val plan = if (request == ProjectOpenRequest.Restore) {
            val selected = try { storage.selectedIdOrNull() } catch (_: IOException) {
                throw ProjectOpenException(ProjectOpenProblem.SELECTION_UNREADABLE)
            }
            if (selected != null) {
                restoredSelection=true
                ProjectOpenRequest.Existing(selected)
            } else {
                when (storage.listIds()) {
                    emptyList<String>() -> {
                        if(recreation!=null) throw ProjectOpenException(ProjectOpenProblem.MISSING)
                        ProjectOpenRequest.Create("default")
                    }
                    // Recover a first-launch interruption between writing the only
                    // default and remembering it, without writing it again.
                    listOf("default") -> ProjectOpenRequest.Existing("default")
                    else -> throw ProjectOpenException(ProjectOpenProblem.CHOOSE_PROJECT)
                }
            }
        } else request
        var unsavedBase: ProjectDocument?=null
        fun openExisting(id:String):ProjectStorage.Loaded.Found<ProjectDocument> {
            // A stale row cannot drain an old target write into a replacement directory.
            if(requireExisting(id).value.stageCompanion!=null) throw ProjectOpenException(ProjectOpenProblem.NEWER_SCHEMA)
            val flushed=saves.drain(id)
            if(flushed.isSuccess) return requireExisting(id)
            val durable=requireExisting(id)
            val writer=editorSessions[id]
            val expected=saves.committedValue(id) ?: writer?.durableAtOpen
            if(previous==null && (restoredSelection || plan is ProjectOpenRequest.DebugFixture) && !durable.recovered &&
                recreation?.document?.projectId==id &&
                recreation.accepts(writer,saves.pendingValue(id),durable.value,expected)) {
                unsavedBase=durable.value
                return ProjectStorage.Loaded.Found(recreation.document,false)
            }
            flushed.getOrThrow()
            error("Unreachable save result")
        }
        val opened = when (plan) {
            is ProjectOpenRequest.Existing -> openExisting(plan.id)
            is ProjectOpenRequest.SavedCopy -> {
                val saved=requireExisting(plan.saved.projectId)
                if(saved.recovered || saved.value!=plan.saved || saves.pendingValue(plan.saved.projectId)!=null)
                    throw ProjectOpenException(ProjectOpenProblem.SAVED_COPY_CHANGED)
                saved
            }
            is ProjectOpenRequest.Create -> create(plan.id)
            is ProjectOpenRequest.DebugFixture -> {
                if (storage.load(plan.id) == ProjectStorage.Loaded.Missing && recreation?.document?.projectId!=plan.id)
                    create(plan.id)
                else openExisting(plan.id)
            }
            ProjectOpenRequest.Restore -> error("Restore must resolve to a concrete request")
        }
        val document = opened.value
        // The current editor/renderer only understands the main slot. Never
        // present a partial scene as complete, take a writer lease or export it.
        if(document.stageCompanion!=null) throw ProjectOpenException(ProjectOpenProblem.NEWER_SCHEMA)
        // Don't require a redundant disk write to reopen an already-selected
        // durable project, even if storage no longer accepts writes.
        val bitmap = document.screenMedia?.let { media ->
            try { decodeVerified(media) } catch (_: Exception) { null }
        }
        if(handoff!=null && document.screenMedia!=null && bitmap==null)
            throw IOException("The saved copy's screen could not be read")
        try {
            if(remember && !restoredSelection && plan !is ProjectOpenRequest.DebugFixture)
                storage.rememberSelection(document.projectId)
        } catch(failure:Exception) {
            bitmap?.recycle()
            throw failure
        }
        val durable=unsavedBase ?: document
        val floor=maxOf(durable.revision,saves.committedRevision(document.projectId) ?: 0L)
        val session=ProjectEditorSession(document.projectId,floor,durable)
        editorSessions[document.projectId]=session
        if(unsavedBase!=null) requireNotNull(recreation).rebind(session)
        val missingMedia=document.screenMedia!=null && bitmap==null
        val review=if(restoreReview && unsavedBase==null && !opened.recovered && !missingMedia && document.scene.motion!=null) runCatching {
            storage.readMotionBookmark(document.projectId)?.let {
                MotionReviewResume.restoreBookmark(document,it,motionBookmarkDigest(document))
            }
        }.getOrNull() else null
        val failedEdit=if(unsavedBase==null && !opened.recovered) storage.readRecoveryDraft(document) else null
        OpenProject(document,opened.recovered,bitmap,missingMedia,session,review,unsavedBase!=null,failedEdit)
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
    fun fork(source: ProjectDocument,newId: String,includeImage: Boolean,failedBase:ProjectDocument?=null): Future<ProjectDocument> = io.submit(Callable {
        if(source.stageCompanion!=null) throw ProjectOpenException(ProjectOpenProblem.NEWER_SCHEMA)
        if(failedBase!=null) {
            val draft=storage.readRecoveryDraft(failedBase)
            if(draft==null || draft.value!=source) throw IOException("The recovery draft changed")
            if(includeImage && !draft.mediaAvailable) throw IOException("The recovery screen is unavailable")
        }
        val result = source.fork(newId,includeImage)
        val image = result.screenMedia
        if (image == null) storage.createNew(result)
        else storage.lease(setOf(image.sha256)).use {
            val file = storage.resolve(image.sha256) ?: throw IOException("Missing screen image")
            if (file.length() != image.byteSize || mimeType(file) != image.mimeType) {
                throw IOException("Screen image metadata does not match")
            }
            if(failedBase!=null) decodeVerified(image).recycle()
            storage.createNew(result)
        }
        // A layout-only copy has not secured the recovered screenshot.
        if(failedBase!=null && result.screenMedia==source.screenMedia)
            runCatching { storage.clearFailedEdit(failedBase,source) }
        result
    })

    fun enqueueSave(session: ProjectEditorSession,value: ProjectDocument,pin: AutoCloseable? = null,
        completed: (Result<Unit>) -> Unit = {}) = saves.enqueue(value,pin,accept={
            editorSessions[session.projectId]===session && session.hasNewEdit(value)
        },completed=completed)
    /** Freeze view state on the same lane after accepted edits. A stale
     * Activity, recovered project, or failed manifest write cannot install it. */
    fun rememberMotionReview(session:ProjectEditorSession,source:ProjectDocument,review:MotionReviewResume?) {
        io.execute {
            runCatching {
                if(editorSessions[source.projectId]!==session) return@runCatching
                saves.drain(source.projectId).getOrThrow()
                val bytes=review?.let { it.bookmark(source,motionBookmarkDigest(source)) ?: return@runCatching }
                storage.saveMotionBookmark(source,bytes)
            }
        }
    }

    private fun motionBookmarkDigest(source:ProjectDocument):ByteArray =
        MessageDigest.getInstance("SHA-256").digest(ProjectJson.encode(source))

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
    fun importPhoto(uri: Uri): ProviderPhotoRead<ImportedPhoto> {
        require(uri.scheme == "content")
        return importPhotoStream { requireNotNull(openImage(uri)) }
    }

    internal fun importPhotoStream(source: ()->InputStream): ProviderPhotoRead<ImportedPhoto> =
        readPhoto(source,PhotoImport.MAX_BYTES,false) { read,input ->
            importStagedPhoto(read,input,null)
        }

    fun restoreOriginalPhoto(request: OriginalPhotoRequest,uri: Uri): ProviderPhotoRead<ImportedPhoto> {
        require(uri.scheme=="content")
        return restoreOriginalPhotoStream(request) { requireNotNull(openImage(uri)) }
    }

    /** Restore just the private blob. Verify exact identity on the storage lane after the provider read. */
    internal fun restoreOriginalPhotoStream(request: OriginalPhotoRequest,source: ()->InputStream): ProviderPhotoRead<ImportedPhoto> =
        readPhoto(source,request.media.byteSize,true) { read,input ->
            val saved = storage.load(request.projectId) as? ProjectStorage.Loaded.Found
            // The debounce queue may already own an edit removing/replacing this image.
            // Merely relinking must not publish that layout edit as a side effect.
            val next=saves.pendingValue(request.projectId)
            if (!request.appliesTo(saved?.value) || next?.let { !request.appliesTo(it) }==true) {
                throw IOException("Original image no longer belongs to this project")
            }
            importStagedPhoto(read,input,request.media)
        }

    private fun readPhoto(source:()->InputStream,limit:Long,exact:Boolean,
        finish:(ProviderPhotoRead<ImportedPhoto>,InputStream)->ImportedPhoto): ProviderPhotoRead<ImportedPhoto> {
        val read=ProviderPhotoRead<ImportedPhoto>()
        providerRead.submit(read) {
            withProviderPhoto(photoCache,read,limit,exact,source) { local ->
                try {
                    io.submit(Callable { read.checkActive(); finish(read,local) }).get()
                } catch(failure:ExecutionException) {
                    throw failure.cause ?: failure
                }
            }
        }
        return read
    }

    private fun importStagedPhoto(read:ProviderPhotoRead<ImportedPhoto>,input:InputStream,
        expected:ProjectMedia?): ImportedPhoto {
        var preview: Bitmap? = null
        var mime: String? = null
        var staged: ProjectStorage.Imported? = null
        val inspect:(File)->Unit = { file ->
            read.checkActive()
            val format=mimeType(file)
            mime=format
            // Validate newly selected media only. Do not change the behavior of
            // an existing remembered source or an exact restore of its bytes.
            if(expected==null) StaticScreenImage.check(file,format)
            else require(format==expected.mimeType) { "Original image type does not match" }
            val image=PhotoImport.decode(file)
            preview=image
            if (expected!=null) require(image.width==expected.width && image.height==expected.height) {
                "Original image size does not match"
            }
        }
        try {
            staged=if (expected==null) storage.ingest(input,PhotoImport.MAX_BYTES,read::beginPromotion,inspect)
            else storage.restoreOriginal(input,expected.sha256,expected.byteSize,read::beginPromotion,inspect)
            val image=requireNotNull(preview)
            return ImportedPhoto(expected ?: ProjectMedia(staged.hash,requireNotNull(mime),image.width,image.height,staged.bytes),image,staged)
        } catch(failure:Throwable) {
            preview?.recycle()
            staged?.close()
            throw failure
        }
    }

    /** Verify hash and metadata before reconstructing preview. No stale provider URI required. */
    /** Pin the current app-owned bytes before an editor removes the reference. */
    fun pinScreenForRemoval(owner:ProjectEditorSession,source:ProjectDocument):Future<RemovedScreenImage> = io.submit(Callable {
        require(editorSessions[source.projectId]===owner)
        val media=requireNotNull(source.screenMedia)
        RemovedScreenImage(owner,media,storage.lease(setOf(media.sha256)))
    })

    /** No provider is contacted. Decode the original and transfer a save lease to the normal import path. */
    fun restoreRemovedScreen(owner:ProjectEditorSession,source:ProjectDocument,removed:RemovedScreenImage):Future<ImportedPhoto> =
        io.submit(Callable {
            require(editorSessions[source.projectId]===owner && removed.canRestore(owner,source))
            val pin=storage.lease(setOf(removed.media.sha256))
            var preview:Bitmap?=null
            try {
                preview=decodeVerified(removed.media)
                ImportedPhoto(removed.media,preview,pin)
            } catch(failure:Throwable) {
                try { preview?.recycle() } finally { pin.close() }
                throw failure
            }
        })

    fun releaseRemovedScreen(removed:RemovedScreenImage) { io.execute { removed.close() } }

    fun decodePhoto(media: ProjectMedia): Future<Bitmap> = io.submit(Callable { decodeVerified(media) })

    fun listSingleDeviceIds():Future<List<String>> = io.submit(Callable {
        storage.listIds().filter { id ->
            (storage.load(id) as? ProjectStorage.Loaded.Found)?.value?.stageCompanion==null
        }
    })

    fun listFixedStageIds():Future<List<String>> = io.submit(Callable {
        storage.listIds().filter { id ->
            val found=storage.load(id) as? ProjectStorage.Loaded.Found
            found!=null && !found.recovered && found.value.stageCompanion!=null
        }
    })

    /** Dedicated v8 project; never upgrades or changes the selected single-device editor. */
    fun createFixedStage(id:String,threeDevices:Boolean=false):Future<ProjectDocument> = io.submit(Callable {
        val value=ProjectDocument.empty(id).copy(stageCompanion=StageCompanion(
            StudioDevice.TABLET,com.androidmocks.model.StudioFinish.TITANIUM,ScreenFit.CONTAIN,null),
            stageThird=defaultThird().takeIf { threeDevices })
        storage.createNew(value)
        value
    })

    private fun defaultThird()=StageCompanion(StudioDevice.PHONE,com.androidmocks.model.StudioFinish.TITANIUM,
        ScreenFit.CONTAIN,null)

    /** Upgrade by creating a separate identity. The exact v8 source, its backup and archive are untouched. */
    fun createThreeDeviceCopy(expected:FixedStageRevision,newId:String):Future<ProjectDocument> = io.submit(Callable {
        require(newId!=expected.id)
        val saved=requireExisting(expected.id)
        val source=saved.value
        if(saved.recovered || source.stageCompanion==null || source.stageThird!=null ||
            saves.pendingValue(expected.id)!=null || FixedStageRevision.of(source)!=expected)
            throw IOException("Review an exact two-device Stage before copying")
        val copy=source.copy(projectId=newId,revision=0,stageThird=defaultThird())
        storage.createNew(copy)
        copy
    })

    /** Cinema is a new format. Keep the authored v8/v9 source and its backup untouched. */
    fun createCinemaCopy(expected:FixedStageRevision,newId:String):Future<ProjectDocument> = io.submit(Callable {
        require(newId!=expected.id)
        val saved=requireExisting(expected.id)
        val source=saved.value
        if(saved.recovered || source.stageCompanion==null || source.stageCinema!=null ||
            saves.pendingValue(expected.id)!=null || FixedStageRevision.of(source)!=expected)
            throw IOException("Review an exact Stage before making its Cinema copy")
        val copy=source.copy(projectId=newId,revision=0,
            stageCinema=com.androidmocks.model.StageCinemaTrack.from(source.scene.lighting).let { track ->
                track.copy(start=track.start.copy(direction=source.scene.lightDirection),
                    end=track.end.copy(direction=source.scene.lightDirection))
            })
        storage.createNew(copy)
        copy
    })

    fun editFixedStage(expected:FixedStageRevision,edit:FixedStageEdit):Future<ProjectDocument> =
        io.submit(Callable {
            // New media may only arrive with a still-live import lease.
            require(edit !is FixedStageEdit.Screen || edit.media==null)
            commitFixedStage(expected,edit)
        })

    /** Bind the displayed source and the destination under the same serialized I/O lane. */
    fun listFixedStageLooks(exclude:String):Future<List<FixedStageLookSource>> = io.submit(Callable {
        storage.listIds().asSequence().filter { it!=exclude }.mapNotNull { id ->
            val found=storage.load(id) as? ProjectStorage.Loaded.Found
            val source=found?.value
            if(found==null || found.recovered || source?.stageCompanion==null) null
            else FixedStageLookSource(FixedStageRevision.of(source),FixedStageAppearance.of(source))
        }.toList()
    })

    fun applyFixedStageLook(destination:FixedStageRevision,source:FixedStageLookSource):Future<ProjectDocument> =
        io.submit(Callable {
            require(destination.id!=source.revision.id)
            val template=requireExisting(source.revision.id)
            if(template.recovered || template.value.stageCompanion==null ||
                saves.pendingValue(source.revision.id)!=null ||
                FixedStageRevision.of(template.value)!=source.revision ||
                FixedStageAppearance.of(template.value)!=source.appearance)
                throw IOException("Stage look changed; reopen the template list")
            commitFixedStage(destination,FixedStageEdit.Appearance(source.appearance))
        })

    /** Hold the verified app-owned blob until the exact targeted slot is durably saved. */
    fun attachFixedStagePhoto(expected:FixedStageRevision,slot:FixedStageSlot,photo:ImportedPhoto):Future<ProjectDocument> =
        io.submit(Callable { photo.use { commitFixedStage(expected,FixedStageEdit.Screen(slot,it.media)) } })

    private fun commitFixedStage(expected:FixedStageRevision,edit:FixedStageEdit):ProjectDocument {
        val loaded=requireExisting(expected.id)
        val prior=loaded.value
        if (loaded.recovered || prior.stageCompanion==null || saves.pendingValue(expected.id)!=null ||
            FixedStageRevision.of(prior)!=expected) throw IOException("Two-device project changed; reopen it")
        val next=edit.apply(prior)
        if (next!=prior) storage.save(next,existingOnly=true)
        return next
    }

    /** Read the actual v8 manifest on the project I/O lane. No writer, selection, or partial scene. */
    fun loadFixedStageSnapshot(id:String,expected:FixedStageRevision?=null):Future<FixedStageSnapshot> = io.submit(Callable {
        val saved=requireExisting(id)
        if(saved.recovered) throw IOException("Two-device preview requires the current manifest")
        val document=saved.value
        val companion=document.stageCompanion ?: throw IOException("Expected a two-device project")
        if(expected!=null && (expected.id!=id || saves.pendingValue(id)!=null ||
            FixedStageRevision.of(document)!=expected)) throw IOException("Stage changed; review before saving")
        fun prepare(media:ProjectMedia?,device:StudioDevice,fit:ScreenFit):ScreenPixels? = media?.let {
            val image=decodeVerified(it)
            try {
                val pixels=screenPixels(image,device,fit)
                pixels.copy(rgba=pixels.rgba.asReadOnlyBuffer())
            } finally { image.recycle() }
        }
        FixedStageSnapshot(document,
            prepare(document.screenMedia,document.scene.device,document.scene.screenFit),
            prepare(companion.screenMedia,companion.device,companion.screenFit),
            document.stageThird?.let { prepare(it.screenMedia,it.device,it.screenFit) })
    })

    /** Render pixels from the exact verified local original. No live texture, picker or provider. */
    fun prepareMotionScreen(media:ProjectMedia,device:StudioDevice,fit:ScreenFit):Future<ScreenPixels> = io.submit(Callable {
        val decoded=decodeVerified(media)
        try {
            val pixels=screenPixels(decoded,device,fit)
            pixels.copy(rgba=pixels.rgba.asReadOnlyBuffer())
        } finally { decoded.recycle() }
    })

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
