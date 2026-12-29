package com.androidmocks.app

import android.os.Bundle
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.net.toUri
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import android.content.Intent
import android.content.res.Configuration
import android.content.pm.ApplicationInfo
import android.view.MotionEvent
import android.view.HapticFeedbackConstants
import android.view.Choreographer
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.androidmocks.model.*
import kotlin.math.hypot

class MainActivity : ComponentActivity() {
    private var editor by mutableStateOf(EditorState.create(Scene().withStudioRig(StudioDevice.PHONE.homeRig())))
    private var status by mutableIntStateOf(R.string.fixture_waiting)
    internal var studioViewport: FixtureViewport? = null
        private set
    private var started = false
    private var motionPreviewUs by mutableStateOf<Long?>(null)
    private var motionPlaying by mutableStateOf(false)
    private var motionIndex by mutableIntStateOf(0)
    private var motionError by mutableStateOf(false)
    private var motionStartNs = 0L
    private var motionReviewScope by mutableStateOf(MotionReviewScope.WHOLE)
    private var motionReviewRange by mutableStateOf<MotionReviewRange?>(null)
    private var motionReviewRepeat by mutableStateOf(false)
    private var motionReuse by mutableStateOf<MotionReuseUi?>(null)
    private var initialMotionReview:MotionReviewResume?=null
    private var initialEditorHistory:EditorHistoryResume?=null
    private var motionPlayback: MotionPlayback? = null
    private val motionClock = Choreographer.getInstance()
    private val motionFrame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            val playback = motionPlayback
            if (!started || !motionPlaying || playback == null || playback.timeline !== editor.scene.motion) {
                pauseMotion(); return
            }
            if (motionStartNs == 0L) motionStartNs = frameTimeNanos
            val elapsed = ((frameTimeNanos-motionStartNs)/1_000L).coerceAtLeast(0L)
            val frame = playback.window.frame(playback.startUs,elapsed,playback.repeat)
            showMotionTime(frame.timeUs)
            if (frame.finished) pauseMotion()
            else motionClock.postFrameCallback(this)
        }
    }
    private var gestureId = 0L
    private val touch = StudioTouch()
    private val photoWorker = Executors.newSingleThreadExecutor()
    private var photoGeneration = 0L
    private val projectStore by lazy { ProjectStore.get(applicationContext) }
    private val motionExportAuthority=MotionExportAuthority(Build.VERSION.SDK_INT>=Build.VERSION_CODES.Q)
    private var documentState by mutableStateOf<ProjectDocument?>(null)
    private var document:ProjectDocument?
        get()=documentState
        set(value) {
            motionExportAuthority.retainOnly(projectEditorSession,value)
            documentState=value
        }
    // Observe the async open in the branch that mounts Studio, not only inside the
    // loading panel's child composition. Editing a loaded document does not switch routes.
    private val hasOpenProject by derivedStateOf(structuralEqualityPolicy()) { document != null }
    private var projectEditorSession:ProjectEditorSession?=null
        set(value) {
            motionExportAuthority.retainOnly(value,document)
            field=value
        }
    private var projectId by mutableStateOf("default")
    private var testProject = false
    private var projectsOpen by mutableStateOf(false)
    private var projectDialogGeneration by mutableIntStateOf(0)
    private var projectsLoading by mutableStateOf(false)
    private var projectIds by mutableStateOf<List<String>>(emptyList())
    private var projectActionFailed by mutableStateOf(false)
    private var projectDelete by mutableStateOf<String?>(null)
    private var cleanupUi by mutableStateOf<PrivateCleanupUi?>(null)
    private var projectName by mutableStateOf("")
    private var projectCreation by mutableStateOf(ProjectCreation.EMPTY)
    private var projectCopySaved by mutableStateOf<ProjectOpenRequest.SavedCopy?>(null)
    private var parkedRecoveryCopy by mutableStateOf<ProjectOpenRequest.SavedCopy?>(null)
    private var pendingRecoveryCopy:PendingRecoveryCopy?=null
    private var projectForkRange by mutableStateOf<MotionReviewRange?>(null)
    private var projectRecoveryCopy by mutableStateOf<ProjectRecoveryCopy?>(null)
    private var failedEditAtOpen by mutableStateOf<ProjectRecoveryCopy?>(null)
    private var projectLoading by mutableStateOf(true)
    private var projectOpenMessage by mutableStateOf<Int?>(null)
    private var openingProject = false
    private var startupRequest: ProjectOpenRequest = ProjectOpenRequest.Restore
    private var projectSaveFailed by mutableStateOf(false)
    private var resumedUnsavedDraft by mutableStateOf(false)
    private var initialEditResume:ProjectRecreationDraft?=null
    private var projectRecovered by mutableStateOf(false)
    private var missingMedia by mutableStateOf(false)
    internal val activeDocument: ProjectDocument? get() = document
    private var pendingPreview: Bitmap? = null
    private var hasPhoto by mutableStateOf(false)
    private var photoPalette by mutableStateOf<List<Int>>(emptyList())
    private var importing by mutableStateOf(false)
    private var activePhotoRead:ProviderPhotoRead<ProjectStore.ImportedPhoto>?=null
    private var photoImportCancelled by mutableStateOf(false)
    private var photoError by mutableStateOf<Int?>(null)
    private var screenChangeBusy by mutableStateOf(false)
    private var removedScreen by mutableStateOf<RemovedScreenImage?>(null)
    private val retainedScreenRemoval by lazy { ViewModelProvider(this)[RetainedScreenRemoval::class.java] }
    private var screenChangeNotice by mutableStateOf<Int?>(null)
    private var photoPickerWaiting by mutableStateOf(false)
    private var photoPickerRetry by mutableStateOf(false)
    private val photoPickTransaction=ScreenshotPickerSession()
    private val photoPickLaunchers=mutableMapOf<String,ActivityResultLauncher<PickVisualMediaRequest>>()
    private val retiredPhotoPickers=linkedSetOf<String>()
    private val photoPickerHandler=Handler(Looper.getMainLooper())
    private var originalPhotoRequest by mutableStateOf<OriginalPhotoRequest?>(null)
    private var restoringOriginal by mutableStateOf(false)
    private var originalRestoreMessage by mutableStateOf<Int?>(null)
    private val screenFit get()=editor.scene.screenFit
    private val stillExport get()=editor.scene.stillExport
    private var stillSurface by mutableStateOf<StudioSurfaceSize?>(null)
    private var stillScreenPreparation by mutableStateOf(StillScreenPreparation.READY)
    private var recordingRoute=RecordingPickerRoute<Uri>()
    private var recordingPickerWaiting by mutableStateOf(false)
    private var freshRecordingRequest=false
    private var recordingNotice by mutableStateOf<Int?>(null)
    private val recordingPickers=mutableMapOf<String,ActivityResultLauncher<PickVisualMediaRequest>>()
    private val retiredRecordingPickers=linkedSetOf<String>()
    private val recordingPickerHandler=Handler(Looper.getMainLooper())
    private val recording by lazy {
        RecordingFrameController(applicationContext,projectStore) { id,photo ->
            if (isDestroyed || document?.projectId != id || projectLoading) projectStore.release(photo)
            else acceptImported(photo)
        }
    }
    // Keep the old contract slot, but legacy results never authorize another import.
    @Suppress("unused")
    private val retiredVideoSlot=registerForActivityResult(ActivityResultContracts.PickVisualMedia(),::discardRecordingResult)

    private fun discardRecordingResult(uri:Uri?) {
        if(uri!=null && !isDestroyed && !freshRecordingRequest && !recordingRoute.unresolved && recording.ui==null)
            recordingNotice=R.string.recording_picker_reselect
    }

    private fun forgetRecordingPicker(key:String) {
        retiredRecordingPickers.remove(key)
        // A pending restored result can be delivered synchronously in register().
        recordingPickerHandler.post { recordingPickers.remove(key)?.unregister() }
    }

    private fun registerRecordingPicker(attempt:RecordingPickerRoute.Attempt):ActivityResultLauncher<PickVisualMediaRequest> {
        val launcher=activityResultRegistry.register(attempt.key,ActivityResultContracts.PickVisualMedia()) { uri ->
            forgetRecordingPicker(attempt.key)
            val accepted=uri?.takeIf { it.scheme=="content" && !it.authority.isNullOrBlank() }
            if(recordingRoute.result(attempt,accepted) && !isDestroyed) {
                if(uri!=null && accepted==null) recordingNotice=R.string.recording_picker_reselect
                deliverRecording()
            }
        }
        recordingPickers[attempt.key]=launcher
        return launcher
    }

    private fun restoreRecordingPickers(prior:List<String>?) {
        val waiting=recordingRoute.waiting
        for(key in RecordingPickerRoute.restorableKeys(prior,null)) {
            if(key==waiting?.key) continue
            retiredRecordingPickers.add(key)
            recordingPickers[key]=activityResultRegistry.register(key,ActivityResultContracts.PickVisualMedia()) { uri ->
                forgetRecordingPicker(key)
                discardRecordingResult(uri)
            }
        }
        waiting?.let(::registerRecordingPicker)
    }

    private fun deliverRecording() {
        if(isDestroyed || isFinishing) { recordingRoute.clear(); recordingPickerWaiting=false; return }
        val busy=exportBusy || photoPickerWaiting || importing || originalPhotoRequest!=null || recording.ui!=null
        when(val outcome=recordingRoute.resolve(document,projectLoading,busy)) {
            is RecordingPickerRoute.Delivery.Open -> recording.open(outcome.project,outcome.item)
            RecordingPickerRoute.Delivery.RetiredProject,RecordingPickerRoute.Delivery.Busy ->
                recordingNotice=R.string.recording_picker_reselect
            null -> Unit
        }
        recordingPickerWaiting=recordingRoute.unresolved
    }

    internal fun pickRecording() {
        if (projectLoading || exportingOrImporting()) return
        val attempt=recordingRoute.begin(document) ?: return
        freshRecordingRequest=true
        recordingPickerWaiting=true
        recordingNotice=null
        pauseMotion()
        try {
            registerRecordingPicker(attempt).launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        } catch (_:RuntimeException) {
            forgetRecordingPicker(attempt.key)
            recordingRoute.result(attempt,null)
            recordingPickerWaiting=false
            recordingNotice=R.string.recording_picker_unavailable
        }
    }
    // Retain the prior registry slot so restored video, document and relink results
    // keep their original contracts. Legacy screenshot results cannot authorize import.
    @Suppress("unused")
    private val retiredPhotoSlot = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri!=null && !photoPickerWaiting && !importing && !isDestroyed) photoPickerRetry=true
    }

    private fun forgetPhotoPicker(key: String) {
        retiredPhotoPickers.remove(key)
        // AndroidX removes its launched key after invoking our callback. Unregister
        // after that return, including when a restored result delivered synchronously.
        photoPickerHandler.post { photoPickLaunchers.remove(key)?.unregister() }
    }

    private fun drainRetiredPhotoPickers(keys: List<String>?) {
        for (key in ScreenshotPickerSession.restorableKeys(keys,null)) {
            retiredPhotoPickers.add(key)
            photoPickLaunchers[key]=activityResultRegistry.register(key,ActivityResultContracts.PickVisualMedia()) { uri ->
                forgetPhotoPicker(key)
                if(uri!=null && !photoPickerWaiting && !importing && !isDestroyed) photoPickerRetry=true
            }
        }
    }

    private fun onScreenshotPicked(attempt: ScreenshotPickerSession.Attempt,uri: Uri?) {
        forgetPhotoPicker(attempt.key)
        val blocked=isDestroyed || projectLoading || exportBusy || importing || screenChangeBusy || originalPhotoRequest!=null ||
            recordingPickerWaiting || recording.ui!=null
        val scheme=uri?.let { it.scheme ?: "" }
        val outcome=photoPickTransaction.accept(attempt,projectEditorSession,document,scheme,blocked)
        if (outcome==ScreenshotPickerSession.Outcome.UNKNOWN || isDestroyed) return
        photoPickerWaiting=false
        if (outcome!=ScreenshotPickerSession.Outcome.DECODE) {
            if (outcome==ScreenshotPickerSession.Outcome.REJECTED) photoPickerRetry=true
            return
        }
        importing=true
        photoError=null
        photoImportCancelled=false
        val future=projectStore.importPhoto(checkNotNull(uri))
        activePhotoRead=future
        future.whenComplete { result,failure ->
            runOnUiThread {
                if (activePhotoRead!==future || isDestroyed) {
                    result?.let(projectStore::release)
                    return@runOnUiThread
                }
                activePhotoRead=null
                importing=false
                if (!photoPickTransaction.finish(attempt,projectEditorSession,document)) {
                    result?.let(projectStore::release)
                    photoPickerRetry=true
                } else if (result==null) {
                    photoError=if(failure is AnimatedScreenImage) R.string.photo_animated_rejected else R.string.photo_error
                } else acceptImported(result)
            }
        }
    }

    private fun cancelActivePhotoRead() {
        val pending=activePhotoRead ?: return
        activePhotoRead=null // A cancellation callback may run immediately on this thread.
        if (!pending.cancel(false)) {
            activePhotoRead=pending
            return // Bounded local publication is already in progress.
        }
        photoGeneration++
        photoPickTransaction.invalidate()
        if (restoringOriginal) originalRestoreMessage=R.string.photo_read_cancelled
        else photoImportCancelled=true
        restoringOriginal=false
        importing=false
        photoError=null
    }

    internal fun acceptImported(result: ProjectStore.ImportedPhoto) {
        val current = document
        if (current == null || isDestroyed) { projectStore.release(result); return }
        val next = editOpenProject(current) { it.edit(screenMedia=result.media) }
        if (next==null) { projectStore.release(result); return }
        val bitmap = result.takeBitmap()
        forgetRemovedScreen()
        screenChangeNotice=null
        photoPalette = result.palette
        document = next
        hasPhoto = true
        missingMedia = false
        photoError = null
        // Transfer the pin to the serialized save queue before transferring the bitmap.
        if (next!=current) enqueueProject(next,result,immediate=true) else projectStore.release(result)
        viewport().showPhoto(bitmap,screenFit)
    }

    private fun editOpenProject(current: ProjectDocument,change:(ProjectDocument)->ProjectDocument): ProjectDocument? =
        projectEditorSession?.edit(current,change).also { if(it==null) projectSaveFailed=true }

    private fun enqueueProject(value: ProjectDocument,pin: AutoCloseable? = null,immediate: Boolean = false) {
        val session=checkNotNull(projectEditorSession)
        projectStore.enqueueSave(session,value,pin) { result ->
            runOnUiThread {
                if (!isDestroyed && projectEditorSession===session && document?.revision==value.revision && document?.projectId==value.projectId) {
                    projectSaveFailed = result.isFailure
                    if (result.isSuccess) {
                        projectRecovered = false
                        resumedUnsavedDraft=false
                        failedEditAtOpen=null
                    }
                }
            }
        }
        if (immediate) projectStore.flush(value.projectId)
    }

    private fun saveEditor(immediate: Boolean = false) {
        val current = document ?: return
        if (editor.activeGestureId != null || projectLoading) return
        val next = editOpenProject(current) { base -> base.edit(scene=editor.scene,
            motionIndex=motionIndex.coerceIn(0,editor.scene.motion?.keyframes?.lastIndex ?: 0)) } ?: return
        if (next != current) { document = next; enqueueProject(next,immediate=immediate) }
        else if (immediate && projectEditorSession?.hasNewEdit(current)==true) enqueueProject(current,immediate=true)
    }

    // No production UI calls this yet. Start only with one exact live editor.
    internal fun authorizeDormantMotionExport(output:VideoOutput):ProjectMotionExport? {
        check(Looper.myLooper()===Looper.getMainLooper())
        val source=document ?: return null
        val owner=projectEditorSession ?: return null
        if(!started || !resumed || !hasWindowFocus() || isFinishing || isDestroyed || projectLoading ||
            exportingOrImporting() || resumedUnsavedDraft || missingMedia || motionPlaying ||
            editor.activeGestureId!=null || (source.scene.motion?.durationUs ?: 0L)==0L) return null
        val ticket=motionExportAuthority.issue(owner,source,output) ?: return null
        return ProjectMotionExport(projectStore,ticket)
    }

    internal fun changeStillExport(value: StillExportRecipe) {
        if (document==null || projectLoading || exportingOrImporting() ||
            editor.activeGestureId!=null || stillExport==value) return
        dispatch(EditorAction.Edit(editor.scene.copy(stillExport=value)))
    }

    internal fun openProject(request: ProjectOpenRequest,resumeStartupReview:Boolean=false) {
        if (openingProject || projectsLoading || document != null && exportingOrImporting()) return
        val prior = document
        if(request is ProjectOpenRequest.SavedCopy &&
            (projectCopySaved!==request || !projectsOpen ||
                !request.matchesLiveEditor(prior,projectEditorSession,editor.scene,motionIndex,editor.activeGestureId!=null))) return
        motionExportAuthority.invalidate()
        // This ticket can survive another configuration change while the
        // first load is pending, but only one live startup attempt can claim it.
        val resumeReview=initialMotionReview
        val resumeHistory=initialEditorHistory.takeIf { prior==null && request==startupRequest }
        if (prior != null) {
            exportHolder.clearGalleryReview()
            pauseMotion(); touch.cancel()
            if((request as? ProjectOpenRequest.SavedCopy)?.exactLiveRecovery!=true) saveEditor(immediate=true)
        }
        photoGeneration++
        openingProject = true
        projectLoading = true
        projectOpenMessage = null
        projectActionFailed = false
        val resumeEdit=initialEditResume.takeIf { prior==null && request==startupRequest }
        val future = projectStore.open(request,prior?.projectId,remember=!testProject,
            restoreReview=resumeStartupReview && resumeReview==null,recreation=resumeEdit)
        photoWorker.execute {
            val opened = runCatching { future.get() }
            val savedStill=opened.getOrNull()?.document?.projectId?.takeIf { Build.VERSION.SDK_INT>=Build.VERSION_CODES.Q }
                ?.let { (applicationContext as StudioApplication).galleryStillCheckpoint.forProject(it) }
            runOnUiThread {
                val result = opened.getOrNull()
                if (isDestroyed) { result?.bitmap?.recycle(); return@runOnUiThread }
                if(initialMotionReview===resumeReview) initialMotionReview=null
                openingProject = false
                if (result == null) {
                    projectLoading = false
                    val failure = opened.exceptionOrNull()
                    val reason = ((failure as? ExecutionException)?.cause ?: failure) as? ProjectOpenException
                    projectOpenMessage = when (reason?.problem) {
                        ProjectOpenProblem.MISSING -> R.string.project_open_missing
                        ProjectOpenProblem.NEWER_SCHEMA -> R.string.project_open_newer_schema
                        ProjectOpenProblem.NO_READABLE_REVISION -> R.string.project_open_corrupt
                        ProjectOpenProblem.ALREADY_EXISTS -> R.string.project_open_exists
                        ProjectOpenProblem.CHOOSE_PROJECT -> R.string.project_choose_saved
                        ProjectOpenProblem.SELECTION_UNREADABLE -> R.string.project_selection_unreadable
                        ProjectOpenProblem.SAVED_COPY_CHANGED -> R.string.project_open_copy_changed
                        null -> R.string.project_open_failed
                    }
                    if (reason?.problem == ProjectOpenProblem.MISSING && request is ProjectOpenRequest.Existing) {
                        projectIds = projectIds.filterNot { it == request.id }
                    }
                    if (prior != null && !projectsOpen) projectActionFailed = true
                    deliverRecording()
                    return@runOnUiThread
                }
                projectsOpen = false
                projectCopySaved = null
                photoImportCancelled=false
                val value = result.document
                parkedRecoveryCopy=if(result.resumedUnsaved && !result.recovered && !result.missingMedia &&
                    !isChangingConfigurations) resumeEdit?.takeRecoveryCopy(value,result.editorSession) else null
                initialEditResume=null
                initialEditorHistory=null
                val history=resumeHistory?.restore(value,!result.recovered && !result.missingMedia)
                if(result.resumedUnsaved) exportHolder.retireUnsavedRecreation()
                exportHolder.keepGalleryFor(value.projectId)
                savedStill?.let {
                    exportHolder.restoreGalleryCheck(value.projectId,GalleryStillIdentity(it.uri.toUri(),it.name,it.format,it.proof))
                }
                val cleanOpen=!result.recovered && !result.missingMedia && !result.resumedUnsaved
                val review=when {
                    resumeReview!=null -> resumeReview.restore(value,cleanOpen)
                    resumeStartupReview -> result.motionReview
                    else -> {
                        if(cleanOpen) projectStore.rememberMotionReview(result.editorSession,value,null)
                        null
                    }
                }
                studioViewport?.dispose(); studioViewport = null
                stillSurface=null
                stillScreenPreparation=StillScreenPreparation.READY
                pendingPreview?.recycle(); pendingPreview = null
                forgetRemovedScreen()
                removedScreen=if(prior==null && request==startupRequest && !result.recovered && !result.missingMedia)
                    retainedScreenRemoval.claim(result.editorSession,value)
                else { retainedScreenRemoval.discard(); null }
                screenChangeNotice=null
                projectId = value.projectId
                projectEditorSession = result.editorSession
                document = value
                editor = history?.editor ?: EditorState.create(value.scene)
                history?.let { gestureId=it.gestureSerial }
                motionIndex = value.motionIndex
                motionPreviewUs = review?.timeUs
                motionReviewScope = review?.scope ?: MotionReviewScope.WHOLE
                motionReviewRange = review?.range
                motionReviewRepeat = review?.repeat ?: false
                motionReuse = null
                hasPhoto = value.screenMedia != null
                photoPalette = result.palette
                missingMedia = result.missingMedia
                photoError = null // Missing media has its own recovery status and actions.
                originalRestoreMessage = null
                projectRecovered = result.recovered
                projectSaveFailed = result.resumedUnsaved
                failedEditAtOpen=result.failedEdit?.let { ProjectRecoveryCopy(it.value,result.editorSession,value,it.mediaAvailable) }
                resumedUnsavedDraft = result.resumedUnsaved
                status = R.string.fixture_waiting
                pendingPreview = result.bitmap
                projectLoading = false
                deliverRecording()
            }
        }
    }

    private fun listProjects() = showProjects(null)

    private fun openRecoveryCopy(source:ProjectDocument?,owner:ProjectEditorSession?) {
        if(source==null || owner==null || projectEditorSession!==owner || document!=source ||
            !projectSaveFailed || editor.activeGestureId!=null || source.scene!=editor.scene || source.motionIndex!=motionIndex) return
        showProjects(null,ProjectRecoveryCopy(source,owner))
    }

    private fun openFailedEditCopy(ticket:ProjectRecoveryCopy) {
        if(failedEditAtOpen!==ticket || editor.activeGestureId!=null ||
            ticket.resolve(document,projectEditorSession,editor.scene,motionIndex)==null) return
        showProjects(null,ticket)
    }

    private fun closeProjectDialog(generation:Long, origin:ProjectDialogExit):Boolean {
        val accepted=canCloseProjectDialog(projectsOpen,projectLoading || projectsLoading,
            projectDialogGeneration.toLong(),generation)
        if(accepted) {
            projectsOpen=false
            projectDelete=null
            projectForkRange=null
            projectRecoveryCopy=null
            projectCopySaved=null
        }
        // Synthetic Studio tests only. Distinguish touch dispatch from a delivered
        // callback without logging names, content, coordinates or identifiers.
        if(testProject) android.util.Log.i("AndroidMocksRecovery","close origin=${origin.name} accepted=$accepted")
        return accepted
    }

    private fun reviewableRecoveryCopy() = parkedRecoveryCopy?.takeIf {
        projectSaveFailed && it.canReviewFrom(document,projectEditorSession,editor.scene,motionIndex,editor.activeGestureId!=null)
    }

    private fun reviewSavedRecoveryCopy(ticket:ProjectOpenRequest.SavedCopy) {
        if(reviewableRecoveryCopy()!==ticket) return
        showProjects(null,ProjectRecoveryCopy(ticket.source,ticket.owner),savedRecovery=ticket)
    }

    private fun showProjects(clip: MotionReviewRange?,recovery:ProjectRecoveryCopy?=null,
        savedRecovery:ProjectOpenRequest.SavedCopy?=null) {
        if (projectLoading || exportingOrImporting() || projectsLoading) return
        pauseMotion()
        projectDialogGeneration++
        projectsOpen = true
        projectsLoading = true
        projectActionFailed = false
        if (document != null) projectOpenMessage = null
        projectName = ""
        projectForkRange = clip
        projectRecoveryCopy = recovery
        projectCreation = if (clip==null && recovery==null) ProjectCreation.EMPTY
            else if (canCreateProject(ProjectCreation.WITH_IMAGE)) ProjectCreation.WITH_IMAGE else ProjectCreation.LAYOUT
        projectCopySaved = savedRecovery
        val future = projectStore.listSingleDeviceIds()
        photoWorker.execute {
            val ids = runCatching { future.get() }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                projectsLoading = false
                projectActionFailed = ids.isFailure
                projectIds = ids.getOrDefault(emptyList())
            }
        }
    }
    private fun exportingOrImporting() = exportBusy || photoPickerWaiting || importing || screenChangeBusy || originalPhotoRequest!=null ||
        recordingPickerWaiting || recording.ui!=null
    private fun deleteProject(id: String) {
        if (id == document?.projectId || exportingOrImporting() || projectLoading || projectsLoading) return
        projectDelete = null
        projectsLoading = true
        val future = projectStore.delete(id)
        photoWorker.execute {
            val ok = runCatching { future.get() }.isSuccess
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                projectsLoading = false
                if(ok) {
                    projectIds=projectIds.filterNot { it == id }
                    if(parkedRecoveryCopy?.saved?.projectId==id) parkedRecoveryCopy=null
                    if(projectCopySaved?.saved?.projectId==id) projectCopySaved=null
                } else projectActionFailed=true
            }
        }
    }

    private fun forkProject() {
        if (!projectsOpen || projectsLoading || projectLoading || exportingOrImporting() ||
            editor.activeGestureId != null || projectCreation == ProjectCreation.EMPTY) return
        val current = document ?: return
        val owner = projectEditorSession ?: return
        val includeImage = projectCreation == ProjectCreation.WITH_IMAGE
        if (includeImage && !canCreateProject(ProjectCreation.WITH_IMAGE)) return
        val live = current.copy(scene=editor.scene,
            motionIndex=motionIndex.coerceIn(0,editor.scene.motion?.keyframes?.lastIndex ?: 0))
        val clip=projectForkRange
        val recovery=projectRecoveryCopy
        val source=when {
            recovery!=null -> recovery.resolve(current,projectEditorSession,editor.scene,motionIndex)
            clip!=null -> clip.takeIf { it===motionReviewRange && motionReviewScope==MotionReviewScope.CUSTOM }
                ?.let(live::motionVariant)
            else -> live
        } ?: run { projectActionFailed=true; return }
        projectsLoading = true
        projectActionFailed = false
        projectCopySaved = null
        val destinationId=projectName
        val future = projectStore.fork(source,destinationId,includeImage,recovery?.failedBase)
        val submitted=if(recovery!=null && recovery.failedBase==null && current==source &&
            projectSaveFailed && includeImage==(source.screenMedia!=null)) {
            PendingRecoveryCopy(source,owner,destinationId,future)
        } else null
        pendingRecoveryCopy=submitted
        photoWorker.execute {
            val saved = runCatching { future.get() }.getOrNull()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                projectsLoading = false
                if(pendingRecoveryCopy===submitted) pendingRecoveryCopy=null
                if (saved == null) {
                    projectActionFailed = true
                } else {
                    projectIds = (projectIds + saved.projectId).distinct().sorted()
                    val receipt=submitted?.completedReceipt()
                        ?: ProjectOpenRequest.SavedCopy(saved,current,owner,exactLiveRecovery=false)
                    projectCopySaved=receipt
                    if(receipt.exactLiveRecovery) parkedRecoveryCopy=receipt
                    if(recovery!=null && failedEditAtOpen===recovery && saved.screenMedia==recovery.source.screenMedia)
                        failedEditAtOpen=null
                    projectName = ""
                    if (clip!=null && projectForkRange===clip) {
                        projectForkRange=null
                        projectCreation=ProjectCreation.EMPTY
                    }
                }
            }
        }
    }

    private fun canCreateProject(mode: ProjectCreation) = when(mode) {
        ProjectCreation.EMPTY -> true
        ProjectCreation.LAYOUT -> document != null
        ProjectCreation.WITH_IMAGE -> (projectRecoveryCopy?.source ?: document)?.screenMedia != null &&
            projectRecoveryCopy?.mediaAvailable!=false && (!missingMedia || projectRecoveryCopy?.failedBase!=null)
    }

    private fun previewPrivateCleanup() {
        if (!projectsOpen || cleanupUi!=null || projectDelete!=null || projectsLoading || projectLoading || exportingOrImporting()) return
        val pending=PrivateCleanupUi.Checking()
        cleanupUi=pending
        val task=projectStore.previewCleanup()
        photoWorker.execute {
            val receipt=runCatching { task.get() }.getOrNull()
            runOnUiThread {
                if (!isDestroyed && cleanupUi===pending) cleanupUi=receipt?.let { PrivateCleanupUi.Review(it) } ?: PrivateCleanupUi.Failed
            }
        }
    }

    private fun applyPrivateCleanup(review: PrivateCleanupUi.Review) {
        if (cleanupUi!==review || review.plan.blocked || review.plan.count==0) return
        val pending=PrivateCleanupUi.Removing()
        cleanupUi=pending
        val task=projectStore.applyCleanup(review.plan)
        photoWorker.execute {
            val receipt=runCatching { task.get() }.getOrNull()
            runOnUiThread {
                if (!isDestroyed && cleanupUi===pending) cleanupUi=receipt?.let { PrivateCleanupUi.Done(it) } ?: PrivateCleanupUi.Failed
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable private fun ProjectDialogs() {
        cleanupUi?.let { state -> PrivateCleanupDialog(state,{cleanupUi=null},::applyPrivateCleanup) }
        val recovery=projectRecoveryCopy
        if(projectsOpen && cleanupUi==null) key(projectDialogGeneration) {
            val busy=projectsLoading || projectLoading
            val saved=projectCopySaved
            // A recovery receipt addresses one exact copy. Reviewing it must not
            // reopen the draft name field or let lingering typing retarget Open.
            val reviewRecovery=saved!=null && recovery!=null
            val generation=projectDialogGeneration.toLong()
            StudioProjectDialog(
                title=stringResource(when {
                    recovery!=null -> R.string.project_recovery_copy
                    projectForkRange!=null -> R.string.motion_copy_review
                    else -> R.string.project_list
                }),
                onDismiss={ origin -> closeProjectDialog(generation,origin) },
                status={
                    if(projectActionFailed) Text(stringResource(R.string.project_action_failed))
                    projectOpenMessage?.let { Text(stringResource(it),
                        modifier=Modifier.studioActionId(StudioActionId.PROJECT_OPEN_ERROR)
                            .semantics { liveRegion=LiveRegionMode.Polite }) }
                    if(saved!=null) Text(stringResource(R.string.project_copy_saved,saved.saved.projectId),
                        modifier=Modifier.studioActionId(StudioActionId.PROJECT_COPY_SAVED)
                            .semantics { liveRegion=LiveRegionMode.Polite })
                },
                form={ finishTyping ->
                    if(busy) CircularProgressIndicator()
                    if(recovery!=null) {
                        Text(stringResource(R.string.project_recovery_copy_note,recovery.source.projectId))
                        if(!recovery.mediaAvailable) Text(stringResource(R.string.project_recovery_missing_screen),
                            modifier=Modifier.studioActionId(StudioActionId.RECOVERY_MISSING_SCREEN))
                    }
                    if(projectForkRange!=null) Text(stringResource(R.string.motion_copy_review_note))
                    if(!reviewRecovery) {
                        OutlinedTextField(value=projectName,onValueChange={ if(it.length<=64) projectName=it },
                            enabled=!busy,singleLine=true,
                            modifier=Modifier.fillMaxWidth().studioActionId(StudioActionId.PROJECT_NAME),
                            label={ Text(stringResource(R.string.project_name)) },
                            keyboardOptions=KeyboardOptions(imeAction=ImeAction.Done),
                            keyboardActions=KeyboardActions(onDone={ finishTyping() }))
                        Text(stringResource(R.string.project_name_hint),style=MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            ProjectCreation.entries.filter { projectForkRange==null && recovery==null || it!=ProjectCreation.EMPTY }.forEach { mode ->
                                FilterChip(selected=projectCreation==mode,onClick={projectCreation=mode},
                                    enabled=!busy && canCreateProject(mode),label={Text(stringResource(mode.label))})
                            }
                        }
                        if(projectCreation!=ProjectCreation.EMPTY) Text(stringResource(if(projectCreation==ProjectCreation.LAYOUT)
                            R.string.project_copy_layout_help else R.string.project_copy_image_help),
                            style=MaterialTheme.typography.bodySmall)
                    }
                    if(projectForkRange==null && recovery==null) {
                        TextButton(onClick={
                            if(finishProjectDialogDismissal(
                                    { closeProjectDialog(generation,ProjectDialogExit.OPEN_STAGE_LIBRARY) },finishTyping)) {
                                startActivity(Intent(this@MainActivity,FixedStageActivity::class.java))
                            }
                        },enabled=!busy,modifier=Modifier.heightIn(min=48.dp)) {
                            Text(stringResource(R.string.stage_library))
                        }
                        if(!busy && projectIds.isEmpty() && !projectActionFailed) Text(stringResource(R.string.project_list_empty))
                        TextButton(onClick={ finishTyping(); previewPrivateCleanup() },enabled=!busy,
                            modifier=Modifier.heightIn(min=48.dp)) { Text(stringResource(R.string.project_storage_review)) }
                        for(id in projectIds) Row(verticalAlignment=Alignment.CenterVertically) {
                            TextButton(onClick={ finishTyping(); openProject(ProjectOpenRequest.Existing(id)) },
                                enabled=!busy && id!=document?.projectId,modifier=Modifier.weight(1f)) { Text(id) }
                            if(id!=document?.projectId) TextButton(onClick={finishTyping();projectDelete=id},enabled=!busy) {
                                Text(stringResource(R.string.project_delete))
                            }
                        }
                    }
                },
                actions={ finishTyping,cancel ->
                    TextButton(onClick=cancel,enabled=!busy,
                        modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.CLOSE_PROJECTS)) {
                        Text(stringResource(android.R.string.cancel))
                    }
                    if(saved!=null && (reviewRecovery || projectName.isEmpty())) {
                        TextButton(onClick={ finishTyping(); openProject(saved) },enabled=!busy,
                            modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.OPEN_SAVED_COPY)) {
                            Text(stringResource(R.string.project_copy_open))
                        }
                    } else {
                        TextButton(onClick={
                            finishTyping()
                            if(projectCreation==ProjectCreation.EMPTY) openProject(ProjectOpenRequest.Create(projectName)) else forkProject()
                        },modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.CREATE_PROJECT),
                            enabled=!busy && canCreateProject(projectCreation) &&
                                projectName.matches(Regex("[A-Za-z0-9_-]{1,64}")) && projectName !in projectIds) {
                            Text(stringResource(when {
                                projectCreation==ProjectCreation.EMPTY -> R.string.project_create
                                recovery?.mediaAvailable==false -> R.string.project_create_layout_copy
                                else -> R.string.project_create_copy
                            }))
                        }
                    }
                })
        }
        projectDelete?.let { id -> AlertDialog(onDismissRequest={projectDelete=null},
            title={Text(stringResource(R.string.project_delete))},text={Text(id)},
            confirmButton={TextButton(onClick={deleteProject(id)}){Text(stringResource(R.string.project_delete))}},
            dismissButton={TextButton(onClick={projectDelete=null}){Text(stringResource(android.R.string.cancel))}}) }
    }

    private var exportHolder = StillExportRetainer()
    // Identity of this Activity only, never a retained Context or chooser authorization.
    private val galleryShareOwner=Any()
    private var topResumed=false
    private val exportHandler = Handler(Looper.getMainLooper())
    private var resumed = false
    // A Studio bottom sheet has its own Window, so window focus alone would
    // reject a legitimate tap in that sheet. Use Android's Activity authority.
    private val canPresentStillChooser:Boolean get() =
        resumed && (Build.VERSION.SDK_INT<Build.VERSION_CODES.Q || topResumed)
    private val exportBusy: Boolean get() { exportHolder.revision; return exportHolder.session.stage != StillExportSession.Stage.IDLE }
    private val exportMessage: Int get() = exportHolder.message
    private val documentPickerHandler=Handler(Looper.getMainLooper())
    private val documentLaunchers=mutableMapOf<String,ActivityResultLauncher<String>>()
    private val retiredDocumentPickers=linkedSetOf<String>()
    // Keep the old slots for Android restored state; neither carries authorization.
    @Suppress("unused")
    private val retiredPngSlot = registerForActivityResult(ActivityResultContracts.CreateDocument(StillFormat.PNG.mimeType),::retiredDocumentReturned)
    @Suppress("unused")
    private val retiredJpegSlot = registerForActivityResult(ActivityResultContracts.CreateDocument(StillFormat.JPEG.mimeType),::retiredDocumentReturned)
    // Register after the existing picker/export contracts so their keys stay in order.
    private val originalPhotoPicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val request = originalPhotoRequest
        originalPhotoRequest = null
        if (request!=null && uri!=null && missingMedia && request.appliesTo(document) &&
            !projectLoading && !exportingOrImporting()) restoreOriginalSelection(request,uri)
    }

    private fun pickOriginalPhoto() {
        if (!missingMedia || projectLoading || exportingOrImporting()) return
        val current=document ?: return
        val media=current.screenMedia ?: return
        originalPhotoRequest=OriginalPhotoRequest(current.projectId,media)
        originalRestoreMessage=null
        photoImportCancelled=false
        pauseMotion()
        try { originalPhotoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        catch (_: RuntimeException) { originalPhotoRequest=null; originalRestoreMessage=R.string.photo_relink_error }
    }

    private fun restoreOriginalSelection(request: OriginalPhotoRequest,uri: Uri) {
        if (uri.scheme!="content") { originalRestoreMessage=R.string.photo_relink_error; return }
        motionExportAuthority.invalidate()
        restoringOriginal=true
        importing=true
        photoError=null
        originalRestoreMessage=R.string.photo_relink_running
        val generation=++photoGeneration
        val future=projectStore.restoreOriginalPhoto(request,uri)
        activePhotoRead=future
        future.whenComplete { result,failure ->
            runOnUiThread {
                if (activePhotoRead!==future || isDestroyed) {
                    result?.let(projectStore::release)
                    return@runOnUiThread
                }
                activePhotoRead=null
                restoringOriginal=false
                importing=false
                if (generation!=photoGeneration || !request.appliesTo(document)) {
                    result?.let(projectStore::release)
                    return@runOnUiThread
                }
                if (result==null) {
                    originalRestoreMessage=if(failure is ProjectStorage.OriginalMediaMismatch)
                        R.string.photo_relink_mismatch else R.string.photo_relink_error
                } else try {
                    val view=viewport()
                    view.showPhoto(result.takeBitmap(),screenFit)
                    photoPalette=result.palette
                    hasPhoto=true
                    missingMedia=false
                    originalRestoreMessage=R.string.photo_relink_success
                    // The same verified blob serves the existing manifest. Do not create
                    // an undo entry, change its revision, or rewrite a recovered primary.
                } catch (_: RuntimeException) {
                    originalRestoreMessage=R.string.photo_relink_preview_retry
                } finally {
                    projectStore.release(result)
                }
            }
        }
    }

    private fun retiredDocumentReturned(uri: Uri?) {
        if(uri!=null && !isDestroyed && exportHolder.session.stage==StillExportSession.Stage.IDLE) {
            exportHolder.message=R.string.still_files_expired_selection
        }
    }

    private fun forgetDocumentPicker(key:String) {
        retiredDocumentPickers.remove(key)
        // AndroidX drops its launch record after dispatch returns.
        documentPickerHandler.post { documentLaunchers.remove(key)?.unregister() }
    }

    private fun registerDocumentPicker(request:StillFilesRequest): ActivityResultLauncher<String> {
        val launcher=activityResultRegistry.register(request.key,ActivityResultContracts.CreateDocument(request.format.mimeType)) { uri ->
            forgetDocumentPicker(request.key)
            onStillDocument(request,uri)
        }
        documentLaunchers[request.key]=launcher
        return launcher
    }

    private fun restoreDocumentPickers(prior: List<String>?) {
        val active=exportHolder.session.filesRequest
        for (key in StillFilesRequest.restorableKeys(prior,null)) {
            if(key==active?.key) continue
            retiredDocumentPickers.add(key)
            // Parsing CreateDocument results does not depend on the MIME type.
            documentLaunchers[key]=activityResultRegistry.register(key,ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
                forgetDocumentPicker(key)
                retiredDocumentReturned(uri)
            }
        }
        // Only real in-memory configuration retention can keep an authorization.
        active?.let(::registerDocumentPicker)
    }

    private fun onStillDocument(request: StillFilesRequest,uri: Uri?) {
        val holder=exportHolder
        if (isDestroyed || !holder.session.ownsDocument(request)) { retiredDocumentReturned(uri); return }
        if (uri==null || uri.scheme!="content") {
            holder.finish(request.generation,if(uri==null) R.string.still_files_cancelled else R.string.still_error)
            return
        }
        if(holder.holdDocument(request,uri)) launchReadyExport()
    }

    private fun writeSelectedDocument(request:StillFilesRequest,uri:Uri,bytes:ByteArray) {
        val holder=exportHolder
        holder.message=R.string.still_finishing
        holder.changed()
        val context=applicationContext
        val handler=exportHandler
        holder.worker.execute {
            val receipt=runCatching { StillPng.writeDocument(context,uri,bytes) }.getOrDefault(StillPublication.Result.FAILED)
            handler.post { holder.finish(request.generation,receipt.message()) }
        }
    }
    private fun launchReadyExport() {
        val holder=exportHolder
        if (!resumed || isDestroyed || isFinishing) return
        // A recreated Activity may not receive the original window-mode event.
        // Check the captured mode again before using a retained result.
        val inMultiWindow=isInMultiWindowMode
        holder.revokeDirectShareIfWindowModeChanged(inMultiWindow)
        val source=document?.takeUnless { missingMedia || resumedUnsavedDraft }
        if(holder.session.destination!=StillDestination.GALLERY) {
            if(holder.session.stage!=StillExportSession.Stage.READY && holder.session.stage!=StillExportSession.Stage.PICKER) return
            when(holder.session.sourceAccess(source,projectLoading)) {
                StillExportSession.SourceAccess.WAITING -> return
                StillExportSession.SourceAccess.RETIRED -> { holder.retireAlternate(); return }
                StillExportSession.SourceAccess.MATCHED -> Unit
            }
        }
        if (holder.session.destination == StillDestination.SHARE) {
            val share = holder.session.takeShare(source,projectLoading,canPresentStillChooser,inMultiWindow) ?: return
            val token = holder.session.generation
            try {
                startActivity(StillShares.chooser(applicationContext, share))
                holder.finish(token,R.string.still_share_open)
            } catch (_: RuntimeException) {
                share.discard()
                holder.finish(token,R.string.still_share_error)
            }
            return
        }
        if (holder.session.destination == StillDestination.GALLERY) {
            val ready=holder.takeGallery(source,projectLoading) ?: return
            val (token,id,name,format,bytes)=ready
            val context = applicationContext
            val handler = exportHandler
            val attempt=PendingGalleryWrite { handler.post { holder.gallerySealed(token) } }
            holder.stageGallery(token,attempt)
            holder.worker.execute {
                val failed=GalleryStillWrite(StillPublication.Result.FAILED)
                val receipt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val checkpoint=(context as StudioApplication).galleryStillCheckpoint
                    runCatching { StillPng.writeGallery(context,name,bytes,format,attempt,prepareCheckpoint={ still ->
                        checkpoint.stage(GalleryStillCheckpoint.Entry(id,still.uri.toString(),still.name,still.format,still.proof))
                    }) }.getOrDefault(failed)
                } else failed
                handler.post { holder.finishGallery(token,receipt,receipt.result.message()) }
            }
            return
        }
        if(holder.session.stage==StillExportSession.Stage.PICKER) {
            val (selection,uri,bytes)=holder.takeDocument(source,projectLoading) ?: return
            writeSelectedDocument(selection,uri,bytes)
            return
        }
        val request=holder.session.launchPicker(source,projectLoading) ?: return
        holder.changed()
        try { registerDocumentPicker(request).launch(request.name) }
        catch (_: RuntimeException) {
            forgetDocumentPicker(request.key)
            holder.finish(request.generation,R.string.still_error)
        }
    }
    private fun reviewSavedGallery() {
        if(Build.VERSION.SDK_INT<Build.VERSION_CODES.Q || !resumed || isDestroyed || projectLoading || exportBusy) return
        val id=document?.projectId ?: return
        exportHolder.checkGallery(applicationContext.contentResolver,id)
    }

    private fun requestGalleryShare() {
        if(Build.VERSION.SDK_INT<Build.VERSION_CODES.Q || !resumed || !topResumed || isFinishing || isDestroyed ||
            projectLoading || exportBusy) return
        val exact=exportHolder.galleryShareFor(document?.projectId) ?: return
        val app=applicationContext as StudioApplication
        exportHolder.galleryReview.requestShare(app.contentResolver,app.stillShares,galleryShareOwner,exact)
    }

    private fun dispatchGalleryShare() {
        val review=exportHolder.galleryReview
        val exact=exportHolder.galleryShareFor(document?.projectId)
        if(!resumed || !topResumed || isFinishing || isDestroyed || projectLoading || exportBusy || exact==null) {
            review.revokeShare(galleryShareOwner)
            return
        }
        val file=review.takeShare(galleryShareOwner,exact) ?: return
        try { startActivity(StillShares.chooser(applicationContext,file)) }
        catch (_:RuntimeException) {
            file.discard()
            review.shareLaunchFailed(exact)
        }
    }

    private fun stillExportBlock(): StillExportBlock? = StillExportPreflight.block(
        projectReady=document!=null && !projectLoading,missingMedia=missingMedia,
        unsavedRecovery=resumedUnsavedDraft,
        mediaActive=photoPickerWaiting || importing || screenChangeBusy || originalPhotoRequest!=null || recordingPickerWaiting || recording.ui!=null,
        cameraActive=editor.activeGestureId!=null,busy=exportBusy,previewReady=status==R.string.fixture_ready,
        previewFailed=status==R.string.fixture_error,surface=stillSurface,screen=stillScreenPreparation)

    private fun exportStill(transparent: Boolean, destination: StillDestination,
                            aspect: StillAspect, longEdge: Int, format: StillFormat) {
        val why=stillExportBlock() ?: StillExportBlock.NO_GALLERY.takeIf {
            destination==StillDestination.GALLERY && Build.VERSION.SDK_INT<Build.VERSION_CODES.Q
        }
        if (why!=null) {
            if (why==StillExportBlock.NO_GALLERY) { exportHolder.message=why.label; exportHolder.changed() }
            return
        }
        pauseMotion()
        val holder = exportHolder
        if(destination==StillDestination.SHARE && !canPresentStillChooser) {
            holder.message=R.string.still_share_focus_required
            return
        }
        val source=document ?: return
        if(source.scene!=editor.scene || source.motionIndex!=motionIndex) {
            holder.message=R.string.still_original_project
            holder.changed()
            return
        }
        val name = "AndroidMocks-${System.currentTimeMillis()}.${format.extension}"
        val token = if(destination==StillDestination.GALLERY) holder.beginGallery(source,name,format)
            else holder.beginAlternate(source,name,format,destination,
                directShareMultiWindow=isInMultiWindowMode)
        holder.message = R.string.still_working
        holder.changed()
        val handler=exportHandler
        val context=applicationContext
        val shares = if (destination == StillDestination.SHARE) (context as StudioApplication).stillShares else null
        val accepted = studioViewport?.captureStill(format.allowsTransparency(transparent),longEdge,aspect.size(longEdge),
            onFailure = { holder.finish(token,R.string.still_error) }) { size, rgba ->
            if(holder.session.captured(token)) {
                holder.changed()
                holder.worker.execute {
                    val bytes=runCatching { StillPng.encode(size,rgba,format) }.getOrNull()
                    when (destination) {
                        StillDestination.GALLERY, StillDestination.DOCUMENT -> handler.post {
                            if (bytes != null && holder.session.ready(token,bytes)) holder.changed()
                            else holder.finish(token,R.string.still_error)
                        }
                        StillDestination.SHARE -> {
                            val share = bytes?.let { runCatching { requireNotNull(shares).prepare(format,it) }.getOrNull() }
                            handler.post {
                                if (share == null) holder.finish(token,R.string.still_share_error)
                                else if (holder.session.readyShare(token,share)) holder.changed()
                                else {
                                    share.discard()
                                    holder.finish(token,R.string.still_share_error)
                                }
                            }
                        }
                    }
                }
            } else if (holder.session.cancellationPending) holder.finish(token,R.string.still_cancelled)
        } == true
        if(!accepted) holder.finish(token,R.string.still_error)
    }

    private fun pickPhoto() {
        if (projectLoading || exportingOrImporting()) return
        val attempt=photoPickTransaction.begin(projectEditorSession,document) ?: return
        originalRestoreMessage=null
        photoPickerRetry=false
        photoError=null
        photoImportCancelled=false
        photoPickerWaiting=true
        pauseMotion()
        try {
            val launcher=activityResultRegistry.register(attempt.key,ActivityResultContracts.PickVisualMedia()) {
                onScreenshotPicked(attempt,it)
            }
            photoPickLaunchers[attempt.key]=launcher
            launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (_: RuntimeException) {
            photoPickTransaction.failLaunch(attempt)
            forgetPhotoPicker(attempt.key)
            photoPickerWaiting=false
            photoPickerRetry=true
        }
    }
    internal fun changeFit(mode: ScreenFit) {
        if(document==null || projectLoading || exportingOrImporting() ||
            editor.activeGestureId!=null || mode==screenFit) return
        dispatch(EditorAction.Edit(editor.scene.copy(screenFit=mode)))
    }
    private fun forgetRemovedScreen() {
        val retired=removedScreen ?: return
        removedScreen=null
        projectStore.releaseRemovedScreen(retired)
    }

    private fun clearPhoto() {
        if(isDestroyed || projectLoading || exportingOrImporting() || restoringOriginal || editor.activeGestureId!=null) return
        val source=document ?: return
        val owner=projectEditorSession ?: return
        if(source.screenMedia==null) return
        screenChangeNotice=null
        // Removing an already-missing reference must not promise bytes we do not have.
        if(missingMedia) { finishScreenRemoval(source,null); return }
        screenChangeBusy=true
        val pending=projectStore.pinScreenForRemoval(owner,source)
        photoWorker.execute {
            val ticket=runCatching { pending.get() }.getOrNull()
            runOnUiThread {
                screenChangeBusy=false
                val current=document
                if(isDestroyed || isFinishing || projectLoading || editor.activeGestureId!=null ||
                    current==null || projectEditorSession!==owner || current.screenMedia!=source.screenMedia) {
                    ticket?.let(projectStore::releaseRemovedScreen)
                    return@runOnUiThread
                }
                if(ticket?.canRemove(owner,current)!=true) {
                    ticket?.let(projectStore::releaseRemovedScreen)
                    screenChangeNotice=R.string.photo_remove_failed
                } else finishScreenRemoval(current,ticket)
            }
        }
    }

    private fun finishScreenRemoval(current:ProjectDocument,ticket:RemovedScreenImage?) {
        val next=editOpenProject(current) { it.edit(screenMedia=null) }
        if(next==null) {
            ticket?.let(projectStore::releaseRemovedScreen)
            screenChangeNotice=R.string.photo_remove_failed
            return
        }
        forgetRemovedScreen()
        removedScreen=ticket
        originalRestoreMessage=null
        photoGeneration++
        photoError=null
        photoPickerRetry=false
        hasPhoto=false
        photoPalette=emptyList()
        missingMedia=false
        document=next
        enqueueProject(next,immediate=true)
        studioViewport?.showPhoto(null,screenFit)
    }

    private fun undoScreenRemoval(ticket:RemovedScreenImage) {
        val source=document ?: return
        val owner=projectEditorSession ?: return
        if(isDestroyed || projectLoading || exportingOrImporting() || editor.activeGestureId!=null ||
            removedScreen!==ticket || !ticket.canRestore(owner,source)) return
        screenChangeBusy=true
        screenChangeNotice=null
        val pending=projectStore.restoreRemovedScreen(owner,source,ticket)
        photoWorker.execute {
            val result=runCatching { pending.get() }.getOrNull()
            runOnUiThread {
                screenChangeBusy=false
                if(isDestroyed || isFinishing || projectLoading || editor.activeGestureId!=null ||
                    removedScreen!==ticket || !ticket.canRestore(projectEditorSession,document)) {
                    result?.let(projectStore::release)
                    return@runOnUiThread
                }
                if(result==null) screenChangeNotice=R.string.photo_remove_undo_failed
                else acceptImported(result)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        drainRetiredPhotoPickers(savedInstanceState?.getStringArrayList("studio.retiredScreenshotKeys"))
        val debug = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (debug && intent.getBooleanExtra("fixture_diagnostics", false)) {
            setContent { MaterialTheme { FoundationScreen(Scene()) { startActivity(Intent(this, FixtureActivity::class.java)) } } }
            return
        }
        enableEdgeToEdge(statusBarStyle=SystemBarStyle.dark(0xFF0D0F12.toInt()),
            navigationBarStyle=SystemBarStyle.dark(0xFF0D0F12.toInt()))
        // Test-only project namespace prevents persisted edits from polluting unrelated native tests.
        val explicit = if(debug) intent.getStringExtra("studio_test_project") else null
        testProject = explicit != null
        @Suppress("DEPRECATION")
        val retained = lastCustomNonConfigurationInstance as? RetainedStudioTasks
        if(retained!=null) {
            exportHolder.dispose()
            exportHolder=retained.stills
            recordingRoute=retained.recordingPicker
            recordingPickerWaiting=recordingRoute.unresolved
            freshRecordingRequest=retained.freshRecordingRequest
            initialMotionReview=retained.motionReview
            initialEditResume=retained.unsavedEdit
            initialEditorHistory=retained.editorHistory
        }
        if(savedInstanceState?.getBoolean("studio.interruptedRecordingReview")==true && !recordingPickerWaiting)
            recordingNotice=R.string.recording_picker_reselect
        restoreRecordingPickers(savedInstanceState?.getStringArrayList("studio.retiredRecordingKeys"))
        restoreDocumentPickers(savedInstanceState?.getStringArrayList("studio.retiredStillFilesKeys"))
        // The persisted selection is authoritative for real projects, including a rotation during a switch.
        val restored = if(testProject) savedInstanceState?.getString("studio.projectId") ?: explicit else null
        startupRequest = restored?.let { ProjectOpenRequest.DebugFixture(it) } ?: ProjectOpenRequest.Restore
        openProject(startupRequest,resumeStartupReview=true)
        setContent { StudioTheme {
            // Encoding and restoring the original project can finish in either order.
            LaunchedEffect(exportHolder.revision,projectLoading,document,missingMedia,resumedUnsavedDraft) { launchReadyExport() }
            ProjectDialogs()
            motionReuse?.let { ui ->
                MotionReuseDialog(ui,{motionReuse=null},{readSavedMotion(ui,it)},
                    {if(motionReuse===ui) motionReuse=ui.copy(stage=MotionReuseStage.CHOOSE,source=null,plan=null)},
                    {reuseSavedMotion(ui)})
            }
            RecordingFrameDialog(recording)
            val review=exportHolder.galleryReview
            LaunchedEffect(review.state) {
                if(review.state is GalleryStillReview.State.ShareReady) dispatchGalleryShare()
            }
            val galleryPanel=review.state?.takeIf {
                hasOpenProject && !projectLoading && exportHolder.galleryCheckFor(document?.projectId)!=null
            }?.let { GalleryReviewPanel(it,exportHolder.needsGalleryVerification,
                review.canShare && exportHolder.galleryShareFor(document?.projectId)!=null,
                review::dismiss,::requestGalleryShare,{review.revokeShare(galleryShareOwner)}) }
            if (!hasOpenProject) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.safeDrawingPadding().padding(24.dp),verticalArrangement=Arrangement.Center) {
                        if (projectLoading) { CircularProgressIndicator(); Text(stringResource(R.string.project_loading)) }
                        else {
                            Text(stringResource(projectOpenMessage ?: R.string.project_open_failed),
                                modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
                            Button(onClick=::listProjects) { Text(stringResource(R.string.project_list)) }
                            TextButton(onClick={ openProject(startupRequest) }) { Text(stringResource(R.string.project_retry)) }
                        }
                    }
                }
            } else key(projectId) {
                val writer=projectEditorSession
                val source=document
                val selected=motionIndex
                val renderedTime=motionPreviewUs
                val failedViewport=studioViewport?.takeIf { status==R.string.fixture_error }
                val retryRenderer=if(source!=null && failedViewport!=null)
                    ({ retryRendererPreview(source,failedViewport) }) else null
                val poseScope=remember(writer,source,editor.scene,selected) { captureMotionPoseScope() }
                val savedRecovery=failedEditAtOpen?.takeIf {
                    it.resolve(source,writer,editor.scene,motionIndex)!=null
                }
                StudioScreen(editor,status,::viewport,
                DeviceTools(::selectDevice,::selectFinish,hasPhoto,importing,photoError,photoPickerWaiting,photoPickerRetry,screenFit,
                    ::pickPhoto,::pickRecording,::clearPhoto,::changeFit,::cancelActivePhotoRead,photoImportCancelled,
                    screenChangeBusy,screenChangeNotice,removedScreen?.takeIf { it.canRestore(writer,source) }
                        ?.let { ticket -> { undoScreenRemoval(ticket) } },
                    if(stillScreenPreparation==StillScreenPreparation.FAILED && status!=R.string.fixture_error &&
                        source?.screenMedia!=null && !missingMedia) ({ retryScreenPreview(source) }) else null,::pickOriginalPhoto,
                    originalPhotoRequest!=null || restoringOriginal,originalRestoreMessage,recordingPickerWaiting,recordingNotice),
                PoseTools(::selectComposition,::resetCamera,{zoom(.85)},{zoom(1.18)},::adjustPose,::saveNamedPose,::recallNamedPose,::removeNamedPose),
                LookTools(::selectBackground,::selectLighting,::setContactShadows,::selectFocus,photoPalette,::selectPaletteBackground,
                    ::selectGlare,canEditStudioLook(),::selectLookPreset),
                MotionTools(motionPreviewUs,motionPlaying,motionIndex,motionError,poseScope,
                    {applyMotionPoseAction(poseScope,MotionPoseUiAction.Add)},
                    {applyMotionPoseAction(poseScope,MotionPoseUiAction.Select(it))},
                    {applyMotionPoseAction(poseScope,MotionPoseUiAction.Replace)},
                    {applyMotionPoseAction(poseScope,MotionPoseUiAction.Remove)},
                    {hold,transition,ease -> applyMotionPoseAction(poseScope,MotionPoseUiAction.Timing(hold,transition,ease))},
                    {applyMotionPoseAction(poseScope,MotionPoseUiAction.Preset(it))},
                    ::scrubMotion,::toggleMotion,::exitMotionPreview,
                    {index,time -> applyMotionPoseAction(poseScope,MotionPoseUiAction.Move(index,time))},
                    {applyMotionPoseAction(poseScope,MotionPoseUiAction.Insert(renderedTime))},
                    {applyMotionPoseAction(poseScope,MotionPoseUiAction.Organize(it))},
                    ::retimeMotion,::seekExactMotion,::takePreviewCamera,MotionReviewOptions(motionReviewScope,motionReviewRange,motionReviewRepeat,
                        ::chooseMotionReviewScope,{timeline,start,end ->
                            if(poseScope?.allows(projectEditorSession,document,editor.scene,motionIndex)==true)
                                setMotionReviewRange(timeline,start,end)
                        },::chooseMotionReviewRepeat,::trimMotionReviewRange,::forkMotionReviewRange),
                    ::pauseMotion,::chooseSavedMotion),
                OutputTools(exportBusy,exportMessage,stillExport,stillExportBlock(),stillSurface,
                    exportHolder.canCancelExport,exportHolder::cancelExport,exportHolder::cancelPreparation,::changeStillExport,::exportStill,
                    exportHolder.galleryCheckFor(document?.projectId)?.takeUnless { projectLoading }?.let {
                        GalleryExportReviewAction(exportHolder.checkGalleryLabel,exportHolder.confirmAnotherGallerySave,::reviewSavedGallery)
                    },galleryPanel),
                ProjectTools(projectSaveFailed,projectRecovered,missingMedia,projectActionFailed,{saveEditor(immediate=true)},
                    { openRecoveryCopy(source,writer) },savedRecovery?.let { ticket -> { openFailedEditCopy(ticket) } },
                    reviewableRecoveryCopy()?.let { ticket -> { reviewSavedRecoveryCopy(ticket) } },
                    retryRenderer,::listProjects,::undo,::redo)) } } }
    }

    private fun retryRendererPreview(source:ProjectDocument,viewport:FixtureViewport) {
        if(document!==source || studioViewport!==viewport || status!=R.string.fixture_error ||
            projectLoading || exportingOrImporting() || editor.activeGestureId!=null) return
        viewport.retryRenderer()
    }

    private fun retryScreenPreview(source:ProjectDocument) {
        if(document!==source || projectLoading || missingMedia || exportingOrImporting() ||
            editor.activeGestureId!=null || stillScreenPreparation!=StillScreenPreparation.FAILED) return
        studioViewport?.retryScreenPreparation()
    }

    private fun viewport(): FixtureViewport = studioViewport ?: FixtureViewport(this).apply {
        statusListener = { status = it }
        studioTouch = { event -> touch.handle(event) }
        showStudioScene(displayScene())
        stillScreenListener = { stillScreenPreparation=it }
        stillSurfaceListener = { stillSurface=it }
        changeScreenFit(screenFit)
        pendingPreview?.let { showPhoto(it,screenFit); pendingPreview = null }
        setActive(started)
        studioViewport = this
    }

    private fun displayScene(): Scene {
        val scene = editor.scene
        val timeline=scene.motion ?: return scene
        val time=motionPreviewUs ?: return scene
        return MotionPreviewCamera.sample(scene,timeline,time) ?: scene
    }

    private fun dispatch(action: EditorAction,targetMotionIndex:Int=motionIndex,exitPreview:Boolean=false) {
        pauseMotion()
        val previous = editor.scene
        val retargeting=(action is EditorAction.Edit || action is EditorAction.SelectMotionPose) &&
            targetMotionIndex!=motionIndex && editor.activeGestureId==null
        val scoped=if(action is EditorAction.Edit && previous.motion!=action.scene.motion) {
            action.copy(motionSelection=MotionSelectionChange(motionIndex,targetMotionIndex))
        } else action
        val previousEditor=editor
        editor=previousEditor.reduce(scoped)
        val edited=editor.scene
        val trimReview=editor.restoredTrimReview.takeIf { editor!==previousEditor }
        if (trimReview!=null) {
            motionPreviewUs=trimReview.timeUs
            motionReviewRange=trimReview.range
            motionReviewScope=if (trimReview.range==null) MotionReviewScope.WHOLE else MotionReviewScope.CUSTOM
        } else motionPreviewUs=if (exitPreview || action is EditorAction.SelectMotionPose) null
            else MotionPreviewCamera.afterSceneEdit(previous,edited,motionPreviewUs)
        val restored=editor.restoredMotionIndex.takeIf {
            editor!==previousEditor && (action===EditorAction.Undo || action===EditorAction.Redo)
        }
        if (previous.motion!=edited.motion || retargeting || restored!=null) {
            motionIndex=(restored ?: targetMotionIndex).coerceIn(0,edited.motion?.keyframes?.lastIndex ?: 0)
        }
        if (motionReviewRange!=null && motionReviewRange?.forTimeline(editor.scene.motion)==null) {
            motionReviewRange=null
            if (motionReviewScope==MotionReviewScope.CUSTOM) motionReviewScope=MotionReviewScope.WHOLE
        }
        studioViewport?.showStudioScene(displayScene())
        if(previous.screenFit!=edited.screenFit) studioViewport?.changeScreenFit(edited.screenFit)
        if (editor.activeGestureId == null) saveEditor()
    }

    internal fun captureMotionPoseScope():MotionPoseEditScope? =
        MotionPoseEditScope.capture(projectEditorSession,document,editor.scene,motionIndex)

    internal fun applyMotionPoseAction(scope:MotionPoseEditScope?,action:MotionPoseUiAction) {
        if(projectLoading || exportingOrImporting() || editor.activeGestureId!=null ||
            scope?.allows(projectEditorSession,document,editor.scene,motionIndex)!=true) return
        when(action) {
            MotionPoseUiAction.Add -> addMotionPose()
            MotionPoseUiAction.Replace -> replaceMotionPose()
            MotionPoseUiAction.Remove -> removeMotionPose()
            is MotionPoseUiAction.Insert -> if(motionPreviewUs==action.displayedTimeUs) insertMotionPose()
            is MotionPoseUiAction.Select -> selectMotionPose(action.index)
            is MotionPoseUiAction.Move -> moveMotionPose(action.index,action.timeUs)
            is MotionPoseUiAction.Timing -> updateMotionSegment(action.holdUs,action.transitionUs,action.ease)
            is MotionPoseUiAction.Preset -> appendMotionPreset(action.preset)
            is MotionPoseUiAction.Organize -> editMotionStoryboard(action.command)
        }
    }

    internal fun addMotionPose() = editMotion(selectLast=true) {
        val pose = MotionKeyframe(currentRig(),holdUs=500_000)
        it?.append(listOf(pose)) ?: MotionTimeline(listOf(pose))
    }

    internal fun selectMotionPose(index: Int) {
        if(projectLoading || exportingOrImporting() || editor.activeGestureId!=null) return
        if(editor.scene.motion?.keyframes?.getOrNull(index)==null) return
        // Camera and selected keyframe enter the same edit. An identical camera
        // still lets the user pick another timing row without an undo entry.
        dispatch(EditorAction.SelectMotionPose(motionIndex,index),index)
    }

    internal fun replaceMotionPose() = editMotion { timeline ->
        timeline?.let { it.replace(motionIndex,it.keyframes[motionIndex].copy(rig=currentRig())) }
    }

    internal fun removeMotionPose() {
        if(!canChangeMotionReview() || exportingOrImporting() || motionPreviewUs!=null) return
        val removal=MotionStoryboard.removePose(editor.scene,motionIndex) ?: return
        dispatch(EditorAction.Edit(removal.scene),removal.selectedIndex)
        motionError=false
    }
    internal fun moveMotionPose(index:Int,timeUs:Long) {
        if(!canChangeMotionReview() || exportingOrImporting() || motionPreviewUs!=null) return
        val timeline=editor.scene.motion ?: return
        val edit=MotionStoryboard.movePoseStart(timeline,index,timeUs) ?: return
        dispatch(EditorAction.Edit(edit.applyTo(editor.scene)),edit.selectedIndex)
        motionError=false
    }

    internal fun insertMotionPose() {
        if (exportBusy || motionPlaying || editor.activeGestureId != null) return
        val time = motionPreviewUs ?: return
        val timeline = editor.scene.motion ?: return
        val added = TimelineLayout.insertPose(timeline,time) ?: return
        // The displayed pose becomes editable in the same history entry as the insertion.
        dispatch(EditorAction.Edit(editor.scene.withStudioRig(added.rig).copy(motion=added.timeline)),added.index)
        motionError = false
    }

    internal fun editMotionStoryboard(command: MotionStoryboard.Command) {
        if (exportBusy || motionPlaying || motionPreviewUs != null || editor.activeGestureId != null) return
        val timeline = editor.scene.motion ?: return
        val edit = MotionStoryboard.edit(timeline,motionIndex,command) ?: return
        dispatch(EditorAction.Edit(edit.applyTo(editor.scene)),edit.selectedIndex)
        motionError = false
    }

    internal fun retimeMotion(expected: MotionTimeline,targetUs: Long) {
        if (projectLoading || exportBusy || motionPlaying || motionPreviewUs!=null || editor.activeGestureId!=null) return
        val edited = MotionRetiming.edit(editor.scene,expected,targetUs) ?: return
        dispatch(EditorAction.Edit(edited))
        motionError=false
    }

    internal fun updateMotionSegment(holdUs: Long, transitionUs: Long, ease: MotionEase) = editMotion { timeline ->
        timeline?.let { it.replace(motionIndex,it.keyframes[motionIndex].copy(
            holdUs=holdUs,transitionUs=transitionUs,ease=ease)) }
    }

    internal fun appendMotionPreset(preset:StudioMotionPreset) {
        if(!canChangeMotionReview() || exportingOrImporting() || motionPreviewUs!=null) return
        val edit=preset.appendTo(editor.scene)
        if(edit==null) { motionError=true; return }
        dispatch(EditorAction.Edit(edit.applyTo(editor.scene)),edit.selectedIndex)
        motionError=false
    }

    private fun editMotion(selectLast:Boolean=false,change: (MotionTimeline?) -> MotionTimeline?) {
        if (exportBusy || editor.activeGestureId != null) return
        val next=try {
            change(editor.scene.motion)
        } catch (_:IllegalArgumentException) {
            motionError=true
            return
        }
        val selected=if(selectLast) next?.keyframes?.lastIndex ?: 0 else motionIndex
        dispatch(EditorAction.Edit(editor.scene.copy(motion=next)),selected)
        motionError=false
    }

    private fun showMotionTime(timeUs: Long) {
        val motion = editor.scene.motion ?: return
        motionPreviewUs = timeUs.coerceIn(0,motion.durationUs)
        studioViewport?.showStudioScene(displayScene())
    }

    internal fun scrubMotion(timeUs: Long) {
        if (exportBusy || editor.activeGestureId != null) return
        pauseMotion()
        showMotionTime(timeUs)
    }

    internal fun seekExactMotion(expected: MotionTimeline,timeUs: Long) {
        if (projectLoading || motionPlaying || editor.scene.motion !== expected || timeUs !in 0..expected.durationUs) return
        scrubMotion(timeUs)
    }

    internal fun takePreviewCamera(expected: MotionTimeline,timeUs: Long) {
        if (!canChangeMotionReview() || exportingOrImporting() || motionPreviewUs!=timeUs) return
        val next=MotionPreviewCamera.sample(editor.scene,expected,timeUs) ?: return
        // Leave preview even if the sampled camera already matches the editable one.
        dispatch(EditorAction.Edit(next),exitPreview=true)
    }

    internal fun toggleMotion() {
        if (motionPlaying) { pauseMotion(); return }
        val motion = editor.scene.motion ?: return
        if (!started || exportBusy || projectLoading || editor.activeGestureId != null) return
        val window = motionReviewScope.window(motion,motionIndex,motionReviewRange) ?: return
        val start = window.startPlaybackFrom(motionPreviewUs)
        motionPlayback = MotionPlayback(motion,window,start,motionReviewRepeat)
        motionStartNs = 0L // anchor to the first Choreographer callback
        motionPlaying = true
        showMotionTime(start)
        motionClock.postFrameCallback(motionFrame)
    }

    private fun canChangeMotionReview(): Boolean =
        !motionPlaying && !exportBusy && !projectLoading && editor.activeGestureId==null

    private fun chooseMotionReviewScope(scope: MotionReviewScope) {
        if (!canChangeMotionReview()) return
        val motion=editor.scene.motion ?: return
        if (scope.window(motion,motionIndex,motionReviewRange)==null) return
        motionReviewScope=scope
    }

    internal fun setMotionReviewRange(expected: MotionTimeline,startUs: Long,endUs: Long) {
        if (!canChangeMotionReview() || editor.scene.motion !== expected) return
        motionReviewRange=MotionReviewRange.create(expected,startUs,endUs) ?: return
        motionReviewScope=MotionReviewScope.CUSTOM
        showMotionTime(startUs)
    }

    private fun chooseSavedMotion() {
        if (motionReuse!=null || !canChangeMotionReview() || exportingOrImporting()) return
        val writer=projectEditorSession ?: return
        pauseMotion()
        val waiting=MotionReuseUi(MotionReuseTarget(writer,editor.scene))
        motionReuse=waiting
        val listing=projectStore.listIds()
        photoWorker.execute {
            val result=runCatching { listing.get() }
            runOnUiThread {
                if (!isDestroyed && motionReuse===waiting) {
                    motionReuse=waiting.copy(stage=if(result.isSuccess) MotionReuseStage.CHOOSE else MotionReuseStage.ERROR,
                        names=result.getOrDefault(emptyList()).filterNot { it==waiting.target.projectId })
                }
            }
        }
    }

    private fun readSavedMotion(from: MotionReuseUi,id: String) {
        if (motionReuse!==from || from.stage!=MotionReuseStage.CHOOSE || id !in from.names) return
        val waiting=from.copy(stage=MotionReuseStage.READING)
        motionReuse=waiting
        val pending=projectStore.savedMotionForReuse(id)
        photoWorker.execute {
            val loaded=runCatching { pending.get() }
            runOnUiThread {
                if (isDestroyed || motionReuse!==waiting) return@runOnUiThread
                val source=loaded.getOrNull()
                val plan=source?.let(waiting.target::plan)
                val stage=when {
                    loaded.isFailure -> MotionReuseStage.ERROR
                    plan==null -> MotionReuseStage.NO_MOTION
                    else -> MotionReuseStage.REVIEW
                }
                motionReuse=waiting.copy(stage=stage,source=source,plan=plan)
            }
        }
    }

    private fun reuseSavedMotion(review: MotionReuseUi) {
        if (motionReuse!==review || review.stage!=MotionReuseStage.REVIEW ||
            !canChangeMotionReview() || exportingOrImporting()) return
        val plan=review.plan ?: return
        val next=review.target.apply(plan,projectEditorSession,editor.scene)
        if (next==null) {
            motionReuse=review.copy(stage=MotionReuseStage.ERROR,plan=null,source=null)
            return
        }
        motionReuse=null
        if (next==editor.scene) return
        dispatch(EditorAction.Edit(next),0)
        motionError=false
    }

    private fun forkMotionReviewRange(expected: MotionReviewRange) {
        if (!canChangeMotionReview() || exportingOrImporting() || motionReviewScope!=MotionReviewScope.CUSTOM ||
            motionReviewRange!==expected || MotionTrim.edit(editor.scene,expected)==null) return
        showProjects(expected)
    }

    private fun trimMotionReviewRange(expected: MotionReviewRange) {
        if (!canChangeMotionReview() || exportingOrImporting() || motionReviewScope!=MotionReviewScope.CUSTOM ||
            motionReviewRange!==expected) return
        dispatch(EditorAction.TrimMotionReview(expected,motionPreviewUs,motionIndex),0)
        motionError=false
    }

    private fun chooseMotionReviewRepeat(repeat: Boolean) {
        if (!canChangeMotionReview()) return
        motionReviewRepeat=repeat
    }

    private fun pauseMotion() {
        motionClock.removeFrameCallback(motionFrame)
        motionPlayback = null
        motionPlaying = false
    }

    internal fun exitMotionPreview() {
        pauseMotion()
        motionPreviewUs = null
        studioViewport?.showStudioScene(editor.scene)
        rememberMotionReview()
    }

    internal fun selectDevice(device: StudioDevice) {
        val current=editor.scene
        val changed=current.changeStudioDevice(device,motionIndex)
        if(changed!==current) dispatch(EditorAction.Edit(changed))
    }
    internal fun selectFinish(finish: StudioFinish) =
        dispatch(EditorAction.Edit(editor.scene.copy(finish = finish)))
    internal fun selectBackground(background: StudioBackground) {
        if (!canEditStudioLook()) return
        dispatch(EditorAction.Edit(editor.scene.chooseStillBackdrop(background)))
    }
    internal fun selectPaletteBackground(rgb: Int) {
        if (!canEditStudioLook() || rgb !in photoPalette) return
        dispatch(EditorAction.Edit(editor.scene.chooseStillBackdrop(StudioBackground.CHARCOAL,rgb)))
    }
    internal fun selectLighting(lighting: StudioLighting) =
        dispatch(EditorAction.Edit(editor.scene.copy(lighting = lighting)))
    internal fun setContactShadows(enabled: Boolean) =
        dispatch(EditorAction.Edit(editor.scene.copy(contactShadows = enabled)))
    internal fun selectGlare(glare: StudioGlare) =
        dispatch(EditorAction.Edit(editor.scene.copy(glare=glare)))
    internal fun selectFocus(focus: StudioFocus) =
        dispatch(EditorAction.Edit(editor.scene.copy(focus = focus)))
    internal fun selectComposition(preset: StudioComposition) =
        dispatch(EditorAction.Edit(editor.scene.withStudioRig(preset.rig(editor.scene.device))),exitPreview=true)
    private fun canEditStudioLook() = document != null && !projectLoading && !exportingOrImporting() &&
        editor.activeGestureId == null && !motionPlaying
    private fun canEditNamedPose() = canEditStudioLook() && motionPreviewUs==null
    internal fun selectLookPreset(preset: StudioLookPreset) {
        if (!canEditStudioLook()) return
        val current = editor.scene
        val next = preset.applyTo(current)
        if (next !== current) dispatch(EditorAction.Edit(next))
    }
    internal fun saveNamedPose(name: String) {
        val scene = editor.scene
        if (!canEditNamedPose() || !scene.poses.canSave(name)) return
        dispatch(EditorAction.Edit(scene.copy(poses = scene.poses.save(name,currentRig()))))
    }
    internal fun recallNamedPose(name: String) {
        if (canEditNamedPose()) dispatch(EditorAction.Edit(editor.scene.recallPose(name)))
    }
    internal fun removeNamedPose(name: String) {
        val scene = editor.scene
        if (canEditNamedPose()) dispatch(EditorAction.Edit(scene.copy(poses = scene.poses.remove(name))))
    }
    internal fun resetCamera() = dispatch(EditorAction.Edit(editor.scene.withStudioRig(editor.scene.device.homeRig())),exitPreview=true)
    internal fun undo() = dispatch(EditorAction.Undo)
    internal fun redo() = dispatch(EditorAction.Redo)
    internal fun zoom(factor: Double) {
        dispatch(EditorAction.Edit(editor.scene.withStudioRig(boundedRig(currentRig().dolly(factor)))),exitPreview=true)
    }
    private fun adjustPose(axis: PoseAxis, value: Double) {
        if (exportBusy || !value.isFinite()) return
        val rig = axis.adjust(currentRig(), value,editor.scene.device)
        dispatch(EditorAction.Edit(editor.scene.withStudioRig(rig)),exitPreview=true)
    }
    private fun currentRig() = editor.scene.studioRig ?: editor.scene.device.homeRig()
    private fun boundedRig(rig: CameraRig) = editor.scene.device.bound(rig)

    override fun onSaveInstanceState(outState: Bundle) {
        touch.cancel()
        saveEditor(immediate=true)
        outState.putString("studio.projectId",document?.projectId ?: (startupRequest as? ProjectOpenRequest.DebugFixture)?.id ?: projectId)
        outState.putStringArrayList("studio.retiredScreenshotKeys",
            ArrayList(ScreenshotPickerSession.restorableKeys(retiredPhotoPickers.toList(),photoPickTransaction.waitingKey)))
        outState.putStringArrayList("studio.retiredStillFilesKeys",ArrayList(
            StillFilesRequest.restorableKeys(retiredDocumentPickers.toList(),exportHolder.session.filesRequest?.key)))
        outState.putStringArrayList("studio.retiredRecordingKeys",ArrayList(
            RecordingPickerRoute.restorableKeys(retiredRecordingPickers.toList(),recordingRoute.waiting?.key)))
        outState.putBoolean("studio.interruptedRecordingReview",recording.ui!=null)
        super.onSaveInstanceState(outState)
    }
    private class RetainedStudioTasks(val stills:StillExportRetainer,val recordingPicker:RecordingPickerRoute<Uri>,
        val freshRecordingRequest:Boolean,val motionReview:MotionReviewResume?,val unsavedEdit:ProjectRecreationDraft?,
        val editorHistory:EditorHistoryResume?)
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onRetainCustomNonConfigurationInstance(): Any {
        val review=if(document==null && openingProject) initialMotionReview else
            motionReviewDocument()?.let(::captureMotionReview)
        val draft=if(document==null && openingProject) initialEditResume else {
            val source=document
            val owner=projectEditorSession
            if(!projectLoading && source!=null && owner!=null && editor.activeGestureId==null &&
                source.scene==editor.scene && source.motionIndex==motionIndex && owner.hasNewEdit(source))
                ProjectRecreationDraft(source,owner,reviewableRecoveryCopy(),pendingRecoveryCopy)
            else null
        }
        val history=if(document==null && openingProject) initialEditorHistory else
            document?.takeUnless { projectLoading || projectRecovered || missingMedia }?.let {
                EditorHistoryResume.capture(it,editor,motionIndex,gestureId)
            }
        // An Undo already decoding in the old Activity may finish privately,
        // but cannot install its result there once its token has been parked.
        val removed=removedScreen
        val source=document
        val owner=projectEditorSession
        if(removed!=null && source!=null && owner!=null && !projectLoading && !projectRecovered && !missingMedia &&
            editor.activeGestureId==null && editor.scene==source.scene && motionIndex==source.motionIndex &&
            retainedScreenRemoval.park(owner,source,removed,projectStore::releaseRemovedScreen)) removedScreen=null
        return RetainedStudioTasks(exportHolder,recordingRoute,freshRecordingRequest,review,draft,history)
    }

    private fun motionReviewDocument()=document?.takeIf {
        !projectLoading && !projectRecovered && !missingMedia && !projectSaveFailed &&
            editor.activeGestureId==null && it.scene==editor.scene && it.motionIndex==motionIndex
    }

    private fun captureMotionReview(source:ProjectDocument)=
        MotionReviewResume.capture(source,motionPreviewUs,motionReviewScope,motionReviewRange,motionReviewRepeat)

    private fun rememberMotionReview() {
        val source=motionReviewDocument() ?: return
        val session=projectEditorSession ?: return
        projectStore.rememberMotionReview(session,source,captureMotionReview(source))
    }
    override fun onResume() {
        super.onResume()
        resumed=true
        motionExportAuthority.onResume(hasWindowFocus())
        launchReadyExport()
    }

    override fun onWindowFocusChanged(hasFocus:Boolean) {
        // A competing window can take input without changing Activity lifecycle.
        motionExportAuthority.onWindowFocus(hasFocus)
        super.onWindowFocusChanged(hasFocus)
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    override fun onTopResumedActivityChanged(isTopResumedActivity:Boolean) {
        // Both panes can stay resumed. Losing the top Activity revokes the old
        // pane's pending motion publication, even if focus callbacks lag.
        motionExportAuthority.onTopResumed(isTopResumedActivity)
        super.onTopResumedActivityChanged(isTopResumedActivity)
        val lostTopResumed=topResumed && !isTopResumedActivity
        topResumed=isTopResumedActivity
        if(!isTopResumedActivity) {
            exportHolder.galleryReview.revokeShare(galleryShareOwner)
            // No chooser should spring from the old tap when this visible pane
            // regains focus. Normal single-window configuration retention is
            // not revocation: it must still reopen the exact source project.
            if(lostTopResumed && resumed && isInMultiWindowMode) exportHolder.revokeDirectShareFocus()
        } else if(exportHolder.session.destination==StillDestination.SHARE) {
            launchReadyExport()
        }
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode:Boolean,newConfig:Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode,newConfig)
        exportHolder.revokeDirectShareIfWindowModeChanged(isInMultiWindowMode)
    }

    override fun onPause() {
        motionExportAuthority.leaveForeground()
        // On Oreo/Pie a split pane can lose input and pause without stopping;
        // the top-resumed callback is only available from Android 10.
        if(Build.VERSION.SDK_INT<Build.VERSION_CODES.Q && resumed && isInMultiWindowMode)
            exportHolder.revokeDirectShareFocus()
        resumed=false
        topResumed=false
        exportHolder.galleryReview.revokeShare(galleryShareOwner)
        pauseMotion()
        super.onPause()
    }
    override fun onStart() { super.onStart(); started = true; studioViewport?.setActive(true) }
    override fun onStop() {
        // A genuinely hidden Studio cannot keep an unhanded Share, even if
        // Android rotates and recreates it later while it is still stopped.
        // Immediate configuration recreation retains the exact-project check.
        if(!isChangingConfigurations) exportHolder.revokeDirectShareFocus()
        motionExportAuthority.leaveForeground(); recording.stopLoop(); pauseMotion(); touch.cancel(); saveEditor(immediate=true)
        rememberMotionReview()
        started=false
        studioViewport?.setActive(false)
        super.onStop()
    }
    override fun onDestroy() {
        motionExportAuthority.leaveForeground()
        pauseMotion()
        photoGeneration++
        val photoRead=activePhotoRead
        activePhotoRead=null
        photoRead?.cancel(false)
        photoPickTransaction.invalidate()
        // In-flight registry keys are restored only as discard callbacks. Do not
        // carry the old project authorization across an Activity recreation.
        photoPickLaunchers.values.forEach { it.unregister() }
        photoPickLaunchers.clear()
        photoPickerHandler.removeCallbacksAndMessages(null)
        documentLaunchers.values.forEach { it.unregister() }
        documentLaunchers.clear()
        documentPickerHandler.removeCallbacksAndMessages(null)
        recordingPickers.values.forEach { it.unregister() }
        recordingPickers.clear()
        recordingPickerHandler.removeCallbacksAndMessages(null)
        if(!isChangingConfigurations) recordingRoute.clear()
        recording.dismiss()
        // Pending imports/restores still own results; let their stale callbacks dispose safely.
        forgetRemovedScreen()
        photoWorker.shutdown()
        pendingPreview?.recycle(); pendingPreview = null
        // Native readback belongs to the old viewport; encoded data and publication do not.
        exportHolder.viewportDestroyed()
        // Do not remove holder-owned completion callbacks; they target only the retained state.
        exportHolder.galleryReview.revokeShare(galleryShareOwner)
        if(!isChangingConfigurations) exportHolder.dispose()
        studioViewport?.dispose(); studioViewport = null
        super.onDestroy()
    }

    private inner class StudioTouch {
        private var id: Long? = null
        private var points = emptyMap<Int, Pair<Float, Float>>()
        private val twist = StudioTwist()
        fun cancel() { id?.let { dispatch(EditorAction.CancelGesture(it)) }; id = null; points = emptyMap(); twist.reset() }
        private fun sample(e: MotionEvent, excluded: Int = -1) =
            (0 until e.pointerCount).filter { it != excluded }.associate { e.getPointerId(it) to (e.getX(it) to e.getY(it)) }
        fun handle(e: MotionEvent): Boolean {
            if (exportBusy) return true
            if (motionPreviewUs != null) {
                if(e.actionMasked != MotionEvent.ACTION_DOWN) return true
                exitMotionPreview()
            }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cancel()
                    gestureId++
                    id = gestureId
                    dispatch(EditorAction.BeginGesture(gestureId))
                    points = sample(e)
                }
                MotionEvent.ACTION_POINTER_DOWN -> { points = sample(e); twist.reset() }
                MotionEvent.ACTION_POINTER_UP -> { points = sample(e, e.actionIndex); twist.reset() }
                MotionEvent.ACTION_MOVE -> {
                    val token = id ?: return true
                    val next = sample(e)
                    val common = points.keys.intersect(next.keys).sorted()
                    var rig = currentRig()
                    if (common.size == 1) {
                        val a = points.getValue(common[0]); val b = next.getValue(common[0])
                        val sensitivity = .28 / resources.displayMetrics.density.coerceAtLeast(.1f)
                        rig = rig.orbit(-(b.first-a.first).toDouble()*sensitivity, -(b.second-a.second).toDouble()*sensitivity)
                    } else if (common.size >= 2) {
                        val a = points.getValue(common[0]); val b = points.getValue(common[1])
                        val c = next.getValue(common[0]); val d = next.getValue(common[1])
                        val old = hypot((a.first-b.first).toDouble(), (a.second-b.second).toDouble())
                        val span = hypot((c.first-d.first).toDouble(), (c.second-d.second).toDouble())
                        val minimumSpan = 8 * resources.displayMetrics.density
                        if (old > minimumSpan && span > minimumSpan) {
                            rig = boundedRig(rig.dolly(old/span))
                            val turn = twist.step(-StudioTwist.delta(b.first-a.first,b.second-a.second,d.first-c.first,d.second-c.second),StudioTwist.bank(rig))
                            rig = rig.roll(turn.roll)
                            if(turn.snapped) studioViewport?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        val scale = 2 * rig.distanceMeters * kotlin.math.tan(Math.toRadians(rig.verticalFovDegrees/2)) /
                            (studioViewport?.height ?: 1).coerceAtLeast(1)
                        rig = rig.pan(-((c.first+d.first-a.first-b.first)/2)*scale,
                            ((c.second+d.second-a.second-b.second)/2)*scale)
                    }
                    points = next
                    val nextScene = editor.scene.withStudioRig(rig)
                    dispatch(EditorAction.PreviewCamera(token, nextScene.camera, rig))
                }
                MotionEvent.ACTION_UP -> {
                    id?.let { dispatch(EditorAction.CommitGesture(it)) }
                    id = null; points = emptyMap(); twist.reset(); studioViewport?.performClick()
                }
                MotionEvent.ACTION_CANCEL -> cancel()
            }
            return true
        }
    }
}

private enum class ProjectCreation(val label: Int) {
    EMPTY(R.string.project_blank),
    LAYOUT(R.string.project_copy_layout),
    WITH_IMAGE(R.string.project_copy_image),
}

// UI state and actions are grouped by inspector domain rather than passed as a flat screen signature.
private data class DeviceTools(val chooseDevice:(StudioDevice)->Unit,val chooseFinish:(StudioFinish)->Unit,
    val hasPhoto:Boolean,val importing:Boolean,val photoError:Int?,val photoPickerWaiting:Boolean,val photoPickerRetry:Boolean,val fit:ScreenFit,
    val pickPhoto:()->Unit,val pickRecording:()->Unit,val clearPhoto:()->Unit,val changeFit:(ScreenFit)->Unit,
    val cancelPhotoRead:()->Unit,val photoImportCancelled:Boolean,
    val screenChangeBusy:Boolean,val screenChangeNotice:Int?,val undoScreenRemoval:(()->Unit)?,
    val retryScreenPreview:(()->Unit)?,val pickOriginal:()->Unit,val originalBusy:Boolean,val originalMessage:Int?,val recordingPickerWaiting:Boolean,val recordingNotice:Int?)
private data class PoseTools(val chooseComposition:(StudioComposition)->Unit,val reset:()->Unit,
    val zoomIn:()->Unit,val zoomOut:()->Unit,val adjustPose:(PoseAxis,Double)->Unit,
    val saveNamed:(String)->Unit,val recallNamed:(String)->Unit,val removeNamed:(String)->Unit)
private data class LookTools(val chooseBackground:(StudioBackground)->Unit,val chooseLighting:(StudioLighting)->Unit,
    val setContactShadows:(Boolean)->Unit,val chooseFocus:(StudioFocus)->Unit,val palette:List<Int>,val choosePalette:(Int)->Unit,
    val chooseGlare:(StudioGlare)->Unit,val canApplyPreset:Boolean,val choosePreset:(StudioLookPreset)->Unit)
private data class MotionPlayback(val timeline: MotionTimeline,val window: MotionPreviewWindow,val startUs: Long,val repeat: Boolean)
private data class MotionTools(val motionTime:Long?,val motionPlaying:Boolean,val motionIndex:Int,val motionError:Boolean,
    val poseScope:MotionPoseEditScope?,val addPose:()->Unit,val selectPose:(Int)->Unit,val replacePose:()->Unit,val removePose:()->Unit,
    val updateSegment:(Long,Long,MotionEase)->Unit,val appendPreset:(StudioMotionPreset)->Unit,
    val scrubMotion:(Long)->Unit,val toggleMotion:()->Unit,val exitPreview:()->Unit,val movePose:(Int,Long)->Unit,val insertPose:()->Unit,
    val organize:(MotionStoryboard.Command)->Unit,val retime:(MotionTimeline,Long)->Unit,val seekExact:(MotionTimeline,Long)->Unit,
    val takePreviewCamera:(MotionTimeline,Long)->Unit,val review:MotionReviewOptions,val pausePreview:()->Unit,val reuseMotion:()->Unit)
private data class OutputTools(val exportBusy:Boolean,val exportMessage:Int,val recipe:StillExportRecipe,
    val block:StillExportBlock?,val surface:StudioSurfaceSize?,val canCancel:Boolean,val cancelExport:()->Unit,val cancelPreparation:()->Unit,
    val changeRecipe:(StillExportRecipe)->Unit,val exportStill:(Boolean,StillDestination,StillAspect,Int,StillFormat)->Unit,
    val reviewGallery:GalleryExportReviewAction?,val galleryPanel:GalleryReviewPanel?)
private data class ProjectTools(val projectSaveFailed:Boolean,val projectRecovered:Boolean,val missingMedia:Boolean,
    val projectActionFailed:Boolean,val retrySave:()->Unit,val recoveryCopy:()->Unit,val priorFailedCopy:(()->Unit)?,
    val reviewSavedRecovery:(()->Unit)?,val retryRenderer:(()->Unit)?,val projects:()->Unit,val undo:()->Unit,val redo:()->Unit)

private fun StillPublication.Result.message(): Int = when (this) {
    StillPublication.Result.VERIFIED -> R.string.still_saved
    StillPublication.Result.WRITTEN_UNVERIFIED -> R.string.still_saved_unverified
    StillPublication.Result.FAILED -> R.string.still_destination_error
    StillPublication.Result.CANCELLED -> R.string.still_cancelled
    StillPublication.Result.CLEANUP_UNCONFIRMED -> R.string.still_incomplete_output
    StillPublication.Result.GALLERY_PUBLISH_UNCONFIRMED -> R.string.still_gallery_publish_unconfirmed
    StillPublication.Result.DOCUMENT_EXISTING -> R.string.still_files_existing
    StillPublication.Result.DOCUMENT_UNSUPPORTED -> R.string.still_files_unsupported
    StillPublication.Result.DOCUMENT_INCOMPLETE -> R.string.still_files_incomplete
    StillPublication.Result.DOCUMENT_WRITE_UNCONFIRMED -> R.string.still_files_write_unconfirmed
}

private const val MOTION_INSPECTOR_TAB=4

@Composable
private fun StudioScreen(state:EditorState,status:Int,viewport:()->FixtureViewport,device:DeviceTools,
    pose:PoseTools,look:LookTools,motion:MotionTools,output:OutputTools,project:ProjectTools) {
    val tab = rememberSaveable { mutableIntStateOf(0) }
    val recipe = output.recipe
    val transparent = recipe.transparent
    val format = recipe.format
    val aspect = recipe.aspect
    val longEdge = recipe.longEdge
    var showExport by rememberSaveable { mutableStateOf(false) }
    // StudioChrome can reparent its toolbar when constraints/insets change.
    // A live range editor belongs to the motion source, not the button's dock.
    val rangeOwner=MotionRangeDialogOwner.of(state.scene.motion,motion.poseScope,motion.review.custom,
        tab.intValue==MOTION_INSPECTOR_TAB && !showExport && !output.exportBusy &&
            !motion.motionPlaying && state.activeGestureId==null)
    var editingRange by remember(rangeOwner) { mutableStateOf(false) }
    StudioChrome(tab, { next ->
        if (tab.intValue==MOTION_INSPECTOR_TAB && next!=tab.intValue) motion.pausePreview()
        tab.intValue=next
    }, aspect, state.activeGestureId != null, status, state.canUndo, state.canRedo,
        project.undo,project.redo,project.projects,!output.exportBusy && !device.importing && !device.photoPickerWaiting && !device.screenChangeBusy,
        {motion.pausePreview(); showExport=true},viewport,longEdge,
        project.projectSaveFailed,project.projectRecovered,project.missingMedia,project.projectActionFailed,project.retrySave,project.recoveryCopy,project.priorFailedCopy,
        project.reviewSavedRecovery,project.retryRenderer,primaryTools={ pinned ->
            if(tab.intValue==MOTION_INSPECTOR_TAB) state.scene.motion?.let { timeline ->
                MotionTransport(timeline,motion.motionTime,motion.motionPlaying,motion.motionIndex,motion.poseScope,
                    !output.exportBusy,state.activeGestureId==null,motion.review,motion.toggleMotion,
                    { if(rangeOwner!=null) editingRange=true },
                    if(pinned) Modifier.padding(start=14.dp,end=14.dp,top=8.dp) else Modifier)
            }
        }) {
            when (tab.intValue) {
                    0 -> {
                        val labels = listOf(R.string.studio_phone, R.string.studio_tablet, R.string.studio_slab)
                        val largeText=androidx.compose.ui.platform.LocalDensity.current.fontScale>=1.5f
                        val photoToolsReady=!device.importing && !device.photoPickerWaiting && !device.screenChangeBusy &&
                            !device.recordingPickerWaiting && !output.exportBusy && state.activeGestureId==null
                        val clear:@Composable ()->Unit = {
                            if(device.hasPhoto) TextButton(onClick=device.clearPhoto,enabled=photoToolsReady && !device.originalBusy,
                                modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.REMOVE_SCREEN_IMAGE)) {
                                Text(stringResource(R.string.photo_clear))
                            }
                        }
                        if(largeText) {
                            Button(onClick=device.pickPhoto,enabled=photoToolsReady,
                                modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).studioActionId(StudioActionId.PICK_SCREEN_IMAGE)) {
                                Text(stringResource(if(device.hasPhoto) R.string.photo_replace else R.string.photo_import))
                            }
                            clear()
                        } else Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            Button(onClick=device.pickPhoto,enabled=photoToolsReady,
                                modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.PICK_SCREEN_IMAGE)) {
                                Text(stringResource(if(device.hasPhoto) R.string.photo_replace else R.string.photo_import))
                            }
                            clear()
                        }
                        device.undoScreenRemoval?.let { undo ->
                            TextButton(onClick=undo,enabled=photoToolsReady,
                                modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.UNDO_REMOVE_SCREEN_IMAGE)) {
                                Text(stringResource(R.string.photo_remove_undo))
                            }
                        }
                        if(device.screenChangeBusy) Text(stringResource(R.string.photo_screen_change_busy),
                            modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
                        device.screenChangeNotice?.let { note ->
                            Text(stringResource(note),modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
                        }
                        device.photoError?.let { note ->
                            Text(stringResource(note),modifier=Modifier.studioActionId(StudioActionId.SCREEN_IMAGE_ERROR)
                                .semantics { liveRegion=LiveRegionMode.Polite })
                        }
                        device.retryScreenPreview?.let { retry ->
                            Text(stringResource(R.string.photo_preview_failed),modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
                            TextButton(onClick=retry,enabled=photoToolsReady,modifier=Modifier.heightIn(min=48.dp)) {
                                Text(stringResource(R.string.photo_retry_preview))
                            }
                        }
                        // Keep screen sources and recovery near the start of the compact Device inspector.
                        OutlinedButton(onClick=device.pickRecording,enabled=photoToolsReady,
                            modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) {
                            Text(stringResource(R.string.recording_title))
                        }
                        DeviceCards(state.scene.device,labels,device.chooseDevice)
                        FinishSwatches(state.scene.finish,device.chooseFinish)
                        if (project.missingMedia) {
                            OutlinedButton(onClick=device.pickOriginal,
                                enabled=!device.importing && !device.photoPickerWaiting && !device.recordingPickerWaiting && !device.originalBusy && !output.exportBusy,
                                modifier=Modifier.heightIn(min=48.dp)) { Text(stringResource(R.string.photo_relink_action)) }
                            Text(stringResource(R.string.photo_relink_help),style=MaterialTheme.typography.bodySmall)
                        }
                        device.originalMessage?.let { Text(stringResource(it),modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite }) }
                        device.recordingNotice?.let { note ->
                            Text(stringResource(note),style=MaterialTheme.typography.bodySmall,
                                modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
                        }

                        if (device.photoPickerWaiting) Text(stringResource(R.string.photo_picker_waiting))
                        if (device.photoPickerRetry) Text(stringResource(R.string.photo_picker_retry),
                            modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
                        if (device.importing && !device.originalBusy) Text(stringResource(R.string.photo_loading))
                        if (device.importing) TextButton(onClick=device.cancelPhotoRead,modifier=Modifier.heightIn(min=48.dp)) {
                            Text(stringResource(R.string.photo_read_cancel_action))
                        }
                        if (device.photoImportCancelled) Text(stringResource(R.string.photo_read_cancelled),
                            modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
                        if (device.hasPhoto) {
                            val enabled=!device.importing && !device.photoPickerWaiting && !device.recordingPickerWaiting &&
                                !device.originalBusy && !output.exportBusy && state.activeGestureId==null
                            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected=!device.fit.fills,onClick={device.changeFit(ScreenFit.CONTAIN)},enabled=enabled,
                                    modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.photo_contain))})
                                FilterChip(selected=device.fit.fills,onClick={device.changeFit(ScreenFit.COVER)},enabled=enabled,
                                    modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.photo_cover))})
                            }
                            if(device.fit.fills) {
                                Text(stringResource(R.string.photo_crop_alignment),style=MaterialTheme.typography.labelMedium)
                                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                    val placements=listOf(ScreenFit.COVER_START to R.string.photo_crop_start,
                                        ScreenFit.COVER to R.string.photo_crop_center,ScreenFit.COVER_END to R.string.photo_crop_end)
                                    for((fit,label) in placements) FilterChip(selected=device.fit==fit,onClick={device.changeFit(fit)},
                                        enabled=enabled,modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(label))})
                                }
                            }
                        }
                    }
                    1 -> {
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = pose.zoomIn) { Text(stringResource(R.string.fixture_zoom_in)) }
                            TextButton(onClick = pose.zoomOut) { Text(stringResource(R.string.fixture_zoom_out)) }
                            TextButton(onClick = pose.reset) { Text(stringResource(R.string.fixture_reset)) }
                        }
                        val compositions = listOf(R.string.pose_front,R.string.pose_hero,R.string.pose_side,R.string.pose_detail)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StudioComposition.entries.forEachIndexed { index, preset ->
                                OutlinedButton(onClick = { pose.chooseComposition(preset) }) { Text(stringResource(compositions[index])) }
                            }
                        }
                        SavedPosePanel(state.scene.poses, !output.exportBusy && !device.importing &&
                            motion.motionTime==null && !motion.motionPlaying && state.activeGestureId==null,
                            pose.saveNamed,pose.recallNamed,pose.removeNamed)
                        TextButton(onClick=motion.addPose,enabled=!output.exportBusy && motion.motionTime==null && (state.scene.motion?.keyframes?.size ?: 0)<MotionTimeline.MAX_KEYFRAMES) { Text(stringResource(R.string.save_pose)) }
                        PoseRulers(state.scene.studioRig ?: state.scene.device.homeRig(),state.scene.device,pose.adjustPose)
                        Text(stringResource(R.string.studio_camera_help))
                    }
                    2 -> {
                        StudioLookPicker(state.scene,look.canApplyPreset,format.allowsTransparency(transparent),look.choosePreset)
                        HorizontalDivider(color=StudioStroke)
                        val lights = listOf(R.string.light_neutral,R.string.light_warm,R.string.light_edge,R.string.light_rear)
                        LightCards(state.scene.lighting,lights,look.chooseLighting)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.studio_contact_shadows), Modifier.weight(1f))
                            Switch(checked = state.scene.contactShadows, onCheckedChange = look.setContactShadows)
                        }
                        Text(stringResource(R.string.studio_contact_shadows_help),style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(R.string.screen_glare),style=MaterialTheme.typography.labelMedium)
                        val glareLabels=listOf(R.string.focus_off,R.string.focus_subtle,R.string.glare_crisp)
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            StudioGlare.entries.forEachIndexed { i,mode ->
                                FilterChip(selected=state.scene.glare==mode,onClick={look.chooseGlare(mode)},
                                    enabled=!output.exportBusy,modifier=Modifier.heightIn(min=48.dp),
                                    label={Text(stringResource(glareLabels[i]))})
                            }
                        }
                        Text(stringResource(R.string.glare_note),style=MaterialTheme.typography.bodySmall)
                        Text(stringResource(R.string.studio_focus),style = MaterialTheme.typography.labelMedium)
                        val focusLabels = listOf(R.string.focus_off,R.string.focus_subtle,R.string.focus_portrait)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StudioFocus.entries.forEachIndexed { i, mode ->
                                FilterChip(selected = state.scene.focus == mode,onClick = { look.chooseFocus(mode) },
                                    label = { Text(stringResource(focusLabels[i])) })
                            }
                        }
                    }
                    3 -> {
                        val labels = listOf(R.string.studio_charcoal, R.string.studio_ivory, R.string.studio_blue,
                            R.string.studio_black,R.string.studio_sage,R.string.studio_sand,
                            R.string.gradient_slate,R.string.gradient_amber,R.string.gradient_mint)
                        BackdropCards(state.scene.background,transparent,labels,
                            {output.changeRecipe(recipe.chooseTransparency())},
                            look.chooseBackground,state.scene.customBackgroundRgb,look.canApplyPreset)
                        PaletteCards(look.palette,state.scene.customBackgroundRgb,transparent,look.canApplyPreset,look.choosePalette)
                    }
                    else -> VisualTimeline(state.scene.motion,motion.motionTime,motion.motionPlaying,motion.motionIndex,motion.motionError,
                        motion.poseScope,!output.exportBusy,motion.addPose,motion.selectPose,motion.replacePose,motion.removePose,motion.updateSegment,motion.appendPreset,
                        motion.scrubMotion,motion.exitPreview,motion.movePose,motion.insertPose,motion.organize,motion.retime,motion.seekExact,motion.takePreviewCamera,
                        state.activeGestureId==null,motion.review,motion.reuseMotion)
            }
    }
    if(editingRange && rangeOwner!=null) ReviewRangeDialog(rangeOwner.source,motion.motionTime,
        rangeOwner.bookmark?.forTimeline(rangeOwner.source),{editingRange=false}) { bounds ->
        motion.review.setRange(rangeOwner.source,bounds.startUs,bounds.endUs)
        editingRange=false
    }
    if(showExport || output.galleryPanel!=null) ExportSheet(aspect,longEdge,format.allowsTransparency(transparent),format,output.exportBusy,output.block,
        StillExportPreflight.dimensions(aspect,longEdge,output.surface),motion.motionTime,state.scene.focus,output.exportMessage,
        output.canCancel,output.cancelExport,output.reviewGallery,output.galleryPanel,
        {output.changeRecipe(recipe.copy(aspect=it))},{output.changeRecipe(recipe.copy(longEdge=it))},
        {output.changeRecipe(recipe.copy(transparent=format.allowsTransparency(it)))},
        {output.changeRecipe(recipe.chooseFormat(it))},
        {
            if(output.galleryPanel!=null) output.galleryPanel.dismiss()
            else output.cancelPreparation()
            showExport=false
        },
        {showExport=false; tab.intValue=0},
        {destination -> output.exportStill(transparent,destination,aspect,longEdge,format)})
}

@Composable
private fun FoundationScreen(scene: Scene, openFixture: () -> Unit) {
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.safeDrawingPadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.foundation_title), style = MaterialTheme.typography.headlineLarge)
            Text(stringResource(R.string.foundation_status), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.foundation_description))
            Text(stringResource(R.string.canvas_dimensions, scene.canvas.width, scene.canvas.height))
            Button(onClick = openFixture) { Text(stringResource(R.string.open_fixture)) }
        }
    }
}
