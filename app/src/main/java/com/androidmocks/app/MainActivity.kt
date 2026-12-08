package com.androidmocks.app

import android.os.Bundle
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.activity.result.PickVisualMediaRequest
import androidx.core.content.edit
import androidx.activity.result.contract.ActivityResultContracts
import java.util.concurrent.Executors
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.view.MotionEvent
import android.view.HapticFeedbackConstants
import android.view.Choreographer
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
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
    private var motionStartUs = 0L
    private val motionClock = Choreographer.getInstance()
    private val motionFrame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            val timeline = editor.scene.motion
            if (!started || !motionPlaying || timeline == null) { pauseMotion(); return }
            if (motionStartNs == 0L) motionStartNs = frameTimeNanos
            val elapsed = ((frameTimeNanos-motionStartNs)/1_000L).coerceAtLeast(0L)
            val time = (motionStartUs+elapsed).coerceAtMost(timeline.durationUs)
            showMotionTime(time)
            if (time == timeline.durationUs) pauseMotion()
            else motionClock.postFrameCallback(this)
        }
    }
    private var gestureId = 0L
    private val touch = StudioTouch()
    private val photoWorker = Executors.newSingleThreadExecutor()
    private var photoGeneration = 0L
    private val projectStore by lazy { ProjectStore.get(applicationContext) }
    private var document: ProjectDocument? = null
    private var projectId = "default"
    private var testProject = false
    private var projectsOpen by mutableStateOf(false)
    private var diagnosticsOpen by mutableStateOf(false)
    private var diagnosticsSnapshot by mutableStateOf<DeviceDiagnostics.Snapshot?>(null)
    private var diagnosticsCheckRunning by mutableStateOf(false)
    private var diagnosticsCheckResult by mutableStateOf<DeviceDiagnostics.PngSelfCheck?>(null)
    private var diagnosticsCheckFailed by mutableStateOf(false)
    private var diagnosticsVideoRunning by mutableStateOf(false)
    private var diagnosticsVideoResult by mutableStateOf<DeviceDiagnostics.VideoSelfCheck?>(null)
    private var diagnosticsStillResult by mutableStateOf<HardwareStillDiagnostics.Report?>(null)
    private var diagnosticsVideoFailed by mutableStateOf(false)
    private val diagnosticsVideoCancel = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun runDiagnosticsVideo() {
        if (Build.VERSION.SDK_INT < 29 || !diagnosticsOpen || diagnosticsCheckRunning ||
            exportBusy || importing || !started) return
        diagnosticsVideoCancel.set(false)
        diagnosticsVideoRunning = true
        diagnosticsVideoResult = null
        diagnosticsStillResult = null
        diagnosticsVideoFailed = false
        val app = applicationContext
        photoWorker.execute {
            var still: HardwareStillDiagnostics.Report? = null
            val result = try {
                still = HardwareStillDiagnostics.run(app, diagnosticsVideoCancel::get)
                DeviceDiagnostics.checkSyntheticVideo(app, diagnosticsVideoCancel::get, full = true)
            } catch (failure: Exception) {
                if (failure is NativeCleanupFailure || failure is VideoNativeOwnershipFailure) throw failure
                null
            }
            runOnUiThread {
                if (!isDestroyed) {
                    diagnosticsStillResult = still
                    diagnosticsVideoResult = result
                    diagnosticsVideoFailed = result == null
                    diagnosticsVideoRunning = false
                }
            }
        }
    }

    private fun runDiagnosticsCheck() {
        if (!diagnosticsOpen || diagnosticsCheckRunning || diagnosticsVideoRunning) return
        diagnosticsCheckRunning = true
        diagnosticsCheckResult = null
        diagnosticsCheckFailed = false
        photoWorker.execute {
            val result = try { DeviceDiagnostics.checkSyntheticPngs() }
                catch (_: Exception) { null }
            runOnUiThread {
                if (!isDestroyed) {
                    diagnosticsCheckResult = result
                    diagnosticsCheckFailed = result == null
                    diagnosticsCheckRunning = false
                }
            }
        }
    }

    private fun openDiagnostics() {
        projectsOpen = false
        diagnosticsSnapshot = null
        if (!diagnosticsCheckRunning) {
            diagnosticsCheckResult = null
            diagnosticsCheckFailed = false
        }
        diagnosticsOpen = true
        photoWorker.execute {
            val snapshot = DeviceDiagnostics.collect(applicationContext)
            runOnUiThread {
                if (!isDestroyed && diagnosticsOpen) diagnosticsSnapshot = snapshot
            }
        }
    }

    private fun copyDiagnosticsReport() {
        val snapshot = diagnosticsSnapshot ?: return
        val report = buildString {
            append(snapshot.report()).append('\n')
            val png = diagnosticsCheckResult
            append("PNG codec self-check: ").append(when {
                diagnosticsCheckRunning -> "running"
                diagnosticsCheckFailed -> "failed"
                png != null -> "${png.verified}/${png.total} verified"
                else -> "not run"
            }).append('\n')
            val video = diagnosticsVideoResult
            append("Native still and batch self-check: ").append(
                if (Build.VERSION.SDK_INT >= 29) diagnosticsStillResult?.report() ?: "not completed"
                else "requires API 29").append('\n')
            append("Native AVC stage self-check: ").append(when {
                diagnosticsVideoRunning -> "running"
                diagnosticsVideoFailed -> "failed or cancelled"
                video != null -> video.report()
                else -> "not run"
            }).append('\n')
            append("GL driver strings and physical-device certification outside this smoke are not included. PSS peak is sampled, not an absolute maximum.")
        }
        getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(
            android.content.ClipData.newPlainText("AndroidMocks diagnostics", report))
    }

    @Composable private fun DiagnosticsDialog() {
        if (!diagnosticsOpen) return
        val snapshot = diagnosticsSnapshot
        val unavailable = stringResource(R.string.diagnostics_unavailable)
        fun number(value: Number?): String = value?.toString() ?: unavailable
        fun mib(value: Long?): String = value?.let { (it / (1024L * 1024L)).toString() } ?: unavailable
        AlertDialog(
            onDismissRequest = { if (!diagnosticsVideoRunning) diagnosticsOpen = false },
            title = { Text(stringResource(R.string.diagnostics_title)) },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.diagnostics_note))
                    if (snapshot == null) {
                        CircularProgressIndicator()
                    } else {
                        Text(stringResource(R.string.diagnostics_api, snapshot.sdk))
                        Text(stringResource(R.string.diagnostics_page, number(snapshot.pageBytes)))
                        Text(stringResource(R.string.diagnostics_backend))
                        Text(stringResource(R.string.diagnostics_fds, number(snapshot.fdCount)))
                        Text(stringResource(R.string.diagnostics_heap, mib(snapshot.nativeHeapBytes)))
                        Text(stringResource(R.string.diagnostics_storage, mib(snapshot.availableBytes)))
                        Text(stringResource(R.string.diagnostics_thermal, number(snapshot.thermalStatus)))
                        Text(stringResource(R.string.diagnostics_codec,
                            number(snapshot.advertisedAvcProfiles), snapshot.totalAvcProfiles))
                        Text(snapshot.report(), style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = ::copyDiagnosticsReport,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.diagnostics_copy_report))
                        }
                        HorizontalDivider()
                        Text(stringResource(R.string.diagnostics_png_scope))
                        OutlinedButton(onClick = ::runDiagnosticsCheck, enabled = !diagnosticsCheckRunning && !diagnosticsVideoRunning,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.diagnostics_png_run))
                        }
                        if (diagnosticsCheckRunning) CircularProgressIndicator()
                        if (diagnosticsCheckFailed) Text(stringResource(R.string.diagnostics_png_failed))
                        diagnosticsCheckResult?.let { result ->
                            Text(stringResource(R.string.diagnostics_png_result, result.verified, result.total))
                        }
                        if (Build.VERSION.SDK_INT >= 29) {
                            HorizontalDivider()
                            Text(stringResource(R.string.diagnostics_video_scope))
                            OutlinedButton(onClick = ::runDiagnosticsVideo,
                                enabled = !diagnosticsCheckRunning && !diagnosticsVideoRunning && !exportBusy,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                Text(stringResource(R.string.diagnostics_video_run))
                            }
                            if (diagnosticsVideoRunning) {
                                CircularProgressIndicator()
                                TextButton(onClick = { diagnosticsVideoCancel.set(true) },
                                    modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text(stringResource(android.R.string.cancel))
                                }
                            }
                            if (diagnosticsVideoFailed) Text(stringResource(R.string.diagnostics_video_failed))
                            diagnosticsStillResult?.let { Text(it.report(), style = MaterialTheme.typography.bodySmall) }
                            diagnosticsVideoResult?.let { result ->
                                Text(stringResource(R.string.diagnostics_video_result, result.frames, result.bytes))
                                Text(result.report(), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { diagnosticsOpen = false }, enabled = !diagnosticsVideoRunning,
                    modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(android.R.string.ok))
                }
            }
        )
    }
    private var projectsLoading by mutableStateOf(false)
    private var projectIds by mutableStateOf<List<String>>(emptyList())
    private var projectActionFailed by mutableStateOf(false)
    private var projectDelete by mutableStateOf<String?>(null)
    private var projectName by mutableStateOf("")
    private var projectLoading by mutableStateOf(true)
    private var projectOpenFailed by mutableStateOf(false)
    private var projectSaveFailed by mutableStateOf(false)
    private var projectRecovered by mutableStateOf(false)
    private var missingMedia by mutableStateOf(false)
    internal val activeDocument: ProjectDocument? get() = document
    private var pendingPreview: Bitmap? = null
    private var hasPhoto by mutableStateOf(false)
    private var tapScreenImport by mutableStateOf(false)
    private fun toggleTapScreenImport(value:Boolean) {
        tapScreenImport=value
        getSharedPreferences("studio-settings",MODE_PRIVATE).edit {putBoolean("tap-screen-import",value)}
    }
    internal data class BatchOptions(val transparent:Boolean,val aspect:StillAspect,val longEdge:Int,val format:StillFormat,val play:PlayPreset?)
    private data class BatchRequest(val options:BatchOptions,val project:String,val revision:Long)
    private var batchRequest:BatchRequest?=null
    private var batchResult by mutableIntStateOf(0)
    private val batchHandler=Handler(Looper.getMainLooper())
    private var batchBusy by mutableStateOf(false)
    private var batchCompleted by mutableIntStateOf(0)
    private var batchTotal by mutableIntStateOf(0)
    private var batchGeneration=0L
    private var batchCancelled by mutableStateOf(false)
    internal val batchProgress:Pair<Int,Int> get()=batchCompleted to batchTotal
    internal val batchRunning:Boolean get()=batchBusy
    private var batchCommitGate:BatchCommitGate?=null
    internal fun cancelBatch() {
        if(batchBusy) {
            batchCommitGate?.cancel()
            batchCancelled=true
        }
    }
    internal var batchExportStem:String?=null
        private set
    private val batchPicker=registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        val request=batchRequest
        batchRequest=null
        if(uris.isNotEmpty() && Build.VERSION.SDK_INT>=29) {
            when {
                request==null -> batchResult=R.string.batch_still_stale_picker
                uris.size>10 -> batchResult=R.string.batch_still_limit
                uris.any {it.scheme!="content"} -> batchResult=R.string.still_error
                else -> acceptBatchSelection(request,uris)
            }
        }
    }

    /** Activity-result delivery may precede SurfaceView readiness after the picker.
     * Bind the request to the originating project and revision; never export a
     * different project on a stale result or hold a provider URI across process death. */
    @androidx.annotation.RequiresApi(29)
    private fun acceptBatchSelection(request:BatchRequest,uris:List<android.net.Uri>) {
        val deadline=android.os.SystemClock.uptimeMillis()+5_000L
        fun attempt() {
            if(isDestroyed)return
            val doc=document
            if(doc==null || doc.projectId!=request.project || doc.revision!=request.revision ||
                exportBusy || importing || projectLoading || missingMedia || editor.activeGestureId!=null) {
                batchResult=R.string.batch_still_stale_picker;return
            }
            val view=studioViewport
            if(started && status==R.string.fixture_ready && view!=null &&
                view.surfaceBound && !view.screenPreparationPending && !view.screenPreparationFailed) {
                startBatch(uris,request.options)
            } else if(android.os.SystemClock.uptimeMillis()<deadline) {
                batchHandler.postDelayed({attempt()},100L)
            } else batchResult=R.string.batch_still_stale_picker
        }
        attempt()
    }

    private fun pickBatch(transparent:Boolean,aspect:StillAspect,longEdge:Int,format:StillFormat,play:PlayPreset?) {
        if(Build.VERSION.SDK_INT<29 || exportBusy || importing || projectLoading || missingMedia ||
            editor.activeGestureId!=null || status!=R.string.fixture_ready || batchRequest!=null) return
        val doc=document ?: return
        batchRequest=BatchRequest(BatchOptions(transparent,aspect,longEdge,format,play),doc.projectId,doc.revision)
        try {batchPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))}
        catch(_:RuntimeException) {batchRequest=null;batchResult=R.string.still_error}
    }

    @androidx.annotation.RequiresApi(29)
    internal fun startBatch(uris:List<android.net.Uri>,options:BatchOptions,
                            onItemPublished: (Int)->Unit = {}) {
        require(uris.size in 1..10 && uris.all {it.scheme=="content"})
        require(options.play==null || (options.aspect==options.play.aspect && options.longEdge==options.play.longEdge))
        if(document==null || studioViewport==null || importing || exportBusy || projectLoading || missingMedia ||
            editor.activeGestureId!=null || !started) return
        pauseMotion()
        batchResult=0;batchBusy=true;batchCancelled=false;batchTotal=uris.size;batchCompleted=0
        val commitGate=BatchCommitGate(uris.size)
        batchCommitGate=commitGate
        val token=++batchGeneration
        val stem="AndroidMocks-Batch-${java.util.UUID.randomUUID()}"
        batchExportStem=stem
        val frozenDevice=editor.scene.device
        val frozenFit=screenFit
        val context=applicationContext
        fun current()=batchBusy && batchGeneration==token && !isDestroyed
        fun finish() {
            if(!current())return
            check(commitGate.finish()==batchCompleted)
            batchCommitGate=null
            studioViewport?.clearRecordingPreview()
            batchBusy=false
            batchResult=when {
                batchCompleted==batchTotal -> R.string.batch_still_complete
                batchCancelled -> R.string.batch_still_cancelled
                else -> R.string.batch_still_failed
            }
        }
        fun next(index:Int) {
            if(!current())return
            if(batchCancelled || !started || index==uris.size) {finish();return}
            val uri=uris[index]
            photoWorker.execute {
                val pixels=runCatching {
                    projectStore.importPhoto(uri).get().use { item ->
                        val bitmap=item.takeBitmap()
                        try {screenPixels(bitmap,frozenDevice,frozenFit)} finally {bitmap.recycle()}
                    }
                }.getOrNull()
                runOnUiThread {
                    if(!current())return@runOnUiThread
                    val view=studioViewport
                    if(pixels==null || view==null || batchCancelled || !started) {finish();return@runOnUiThread}
                    view.showRecordingPreview(pixels)
                    val accepted=view.captureStill(options.play==null && options.format.allowsTransparency(options.transparent),
                        options.longEdge,options.aspect.size(options.longEdge),onFailure={finish()}) { size,rgba ->
                        if(!current())return@captureStill
                        if(batchCancelled || !started) {finish();return@captureStill}
                        photoWorker.execute {
                            val committed=runCatching {
                                val bytes=StillPng.encode(size,rgba,options.format,requireOpaque=options.play!=null)
                                val name="$stem-${index+1}.${options.format.extension}"
                                // Cancellation during compression must not admit a later publication.
                                if(!commitGate.beginPublication(index)) return@runCatching null
                                try {
                                    StillPng.writeGallery(context,name,bytes,options.format)
                                } catch(failure:Throwable) {
                                    commitGate.failPublication(index)
                                    throw failure
                                }
                                commitGate.completePublication(index)
                            }.getOrNull()
                            runOnUiThread {
                                if(current()) {
                                    if(committed!=null) {
                                        batchCompleted=committed
                                        // A completed publication is the cancellation boundary.
                                        // Never schedule the next item before notifying the observer.
                                        onItemPublished(batchCompleted)
                                        next(index+1)
                                    } else finish()
                                }
                            }
                        }
                    }
                    if(!accepted)finish()
                }
            }
        }
        next(0)
    }
    private var photoPalette by mutableStateOf<List<Int>>(emptyList())
    private var importing by mutableStateOf(false)
    private var photoError by mutableStateOf(false)
    private var screenFit by mutableStateOf(ScreenFit.CONTAIN)
    private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null && document != null && !projectLoading) {
            val generation = ++photoGeneration
            importing = true
            photoError = false
            // Do not cancel a Future that may already own a bitmap and a media pin.
            val future = projectStore.importPhoto(uri)
            photoWorker.execute {
                val result = runCatching { future.get() }.getOrNull()
                runOnUiThread {
                    if (isDestroyed || generation != photoGeneration) result?.let(projectStore::release)
                    else {
                        importing = false
                        if (result == null) photoError = true
                        else acceptImported(result)
                    }
                }
            }
        }
    }

    // Recording export is initially a transient operation; never replace the
    // active photo project or persist an unpreviewable recording scene.
    private var pendingRecording by mutableStateOf<ProjectStore.ImportedRecording?>(null)
    private var recordingDraft by mutableStateOf<ProjectDocument?>(null)
    private var recordingError by mutableStateOf(false)
    private val recordingPreview=RecordingPreviewController()
    private var recordingThumbnails by mutableStateOf<List<RecordingThumbnail>>(emptyList())
    private var recordingPlaying by mutableStateOf(false)
    private var recordingStartingExport by mutableStateOf(false)

    private fun stopRecordingPreview() {
        recordingPreview.stop()
        recordingPlaying=false
        studioViewport?.clearRecordingPreview()
    }

    @androidx.annotation.RequiresApi(29)
    private fun loadRecordingThumbnails(media:ProjectRecording) {
        recordingPreview.thumbnails(projectStore,media,{recordingThumbnails=it},{recordingError=true})
    }

    @androidx.annotation.RequiresApi(29)
    private fun playRecordingPreview(media:ProjectRecording) {
        recordingPlaying=true
        recordingPreview.play(projectStore,media,editor.scene.device,screenFit,
            {studioViewport?.showLiveRecordingPreview(it)},
            {recordingPlaying=false},
            {recordingPlaying=false;studioViewport?.clearRecordingPreview();recordingError=true})
    }
    private val recordingPicker=registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if(uri!=null && Build.VERSION.SDK_INT>=29 && document!=null && !projectLoading &&
            !exportBusy && !importing && pendingRecording==null) {
            val generation=++photoGeneration
            importing=true
            recordingError=false
            val future=projectStore.importRecording(uri)
            photoWorker.execute {
                val result=runCatching { future.get() }.getOrNull()
                runOnUiThread {
                    if(isDestroyed || generation!=photoGeneration) result?.close()
                    else {
                        importing=false
                        recordingError=result==null
                        pendingRecording=result
                        if(result!=null) loadRecordingThumbnails(result.media)
                    }
                }
            }
        }
    }

    private fun pickRecording() {
        if(Build.VERSION.SDK_INT>=29 && !exportBusy && !importing && !projectLoading &&
            document!=null && editor.activeGestureId==null && pendingRecording==null) {
            pauseMotion()
            recordingError=false
            recordingPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }
    }

    private fun dismissRecording() {
        stopRecordingPreview()
        recordingThumbnails=emptyList()
        recordingStartingExport=false
        recordingDraft=null
        pendingRecording?.close()
        pendingRecording=null
    }

    @Composable private fun RecordingDialogs() {
        val imported=pendingRecording
        val draft=recordingDraft
        if(imported!=null && draft==null) RecordingTrimDialog(imported.media,editor.scene,screenFit,
            ::dismissRecording,recordingThumbnails,recordingPlaying,
            { media -> if(Build.VERSION.SDK_INT>=29) playRecordingPreview(media) },::stopRecordingPreview
        ) { selected -> stopRecordingPreview();recordingDraft=selected }
        if(imported!=null && draft!=null && !exportBusy && !recordingStartingExport) VideoExportOptions(::dismissRecording) { selected ->
            if(Build.VERSION.SDK_INT>=29) {
                try {
                    val plan=RecordingExportPlan.from(draft,selected)
                    recordingStartingExport=true
                    stopRecordingPreview()
                    recordingPreview.stop {
                        if(!isDestroyed && pendingRecording===imported && recordingStartingExport) {
                            try {
                                videoHolder.startRecording(applicationContext,plan,imported)
                                pendingRecording=null
                                recordingDraft=null
                                recordingThumbnails=emptyList()
                            } catch(_:IllegalArgumentException) {recordingError=true;dismissRecording()}
                            catch(_:IllegalStateException) {recordingError=true;dismissRecording()}
                            finally {recordingStartingExport=false}
                        }
                    }
                } catch(_: IllegalArgumentException) {
                    recordingError=true
                    dismissRecording()
                } catch(_: IllegalStateException) {
                    recordingError=true
                    dismissRecording()
                }
            }
        }
        if(recordingError) AlertDialog(onDismissRequest={recordingError=false},
            title={Text(stringResource(R.string.recording_import))},
            text={Text(stringResource(R.string.recording_error))},
            confirmButton={TextButton(onClick={recordingError=false}){Text(stringResource(android.R.string.ok))}})
    }

    internal fun acceptImported(result: ProjectStore.ImportedPhoto) {
        val current = document
        if (current == null || isDestroyed) { projectStore.release(result); return }
        val bitmap = result.takeBitmap()
        photoPalette = result.palette
        val next = current.edit(screenMedia=result.media)
        document = next
        hasPhoto = true
        missingMedia = false
        photoError = false
        // Transfer the pin to the serialized save queue before transferring the bitmap.
        enqueueProject(next,result,immediate=true)
        viewport().showPhoto(bitmap,screenFit)
    }

    private fun enqueueProject(value: ProjectDocument, pin: AutoCloseable? = null, immediate: Boolean = false) {
        projectStore.enqueueSave(value,pin) { result ->
            runOnUiThread {
                if (!isDestroyed && document?.revision == value.revision && document?.projectId == value.projectId) {
                    projectSaveFailed = result.isFailure
                    if (result.isSuccess) projectRecovered = false
                }
            }
        }
        if (immediate) projectStore.flush(value.projectId)
    }

    private fun saveEditor(immediate: Boolean = false) {
        val current = document ?: return
        if (editor.activeGestureId != null || projectLoading) return
        val next = current.edit(scene=editor.scene,screenFit=screenFit.name,
            motionIndex=motionIndex.coerceIn(0,editor.scene.motion?.keyframes?.lastIndex ?: 0))
        if (next != current) { document = next; enqueueProject(next,immediate=immediate) }
        else if (immediate) enqueueProject(current,immediate=true)
    }

    private fun openProject(target: String = projectId, createOnly: Boolean = false) {
        if (document != null && exportingOrImporting()) return
        val prior = document
        if (prior != null) { pauseMotion(); touch.cancel(); saveEditor(immediate=true) }
        photoGeneration++
        projectLoading = true
        projectOpenFailed = false
        projectActionFailed = false
        projectsOpen = false
        val future = projectStore.open(target,prior?.projectId,remember=!testProject,createOnly=createOnly)
        photoWorker.execute {
            val result = runCatching { future.get() }.getOrNull()
            runOnUiThread {
                if (isDestroyed) { result?.bitmap?.recycle(); return@runOnUiThread }
                if (result == null) {
                    projectLoading = false
                    if (prior == null) projectOpenFailed = true else projectActionFailed = true
                    return@runOnUiThread
                }
                val value = result.document
                studioViewport?.dispose(); studioViewport = null
                pendingPreview?.recycle(); pendingPreview = null
                projectId = value.projectId
                document = value
                editor = EditorState.create(value.scene)
                motionIndex = value.motionIndex
                motionPreviewUs = null
                screenFit = ScreenFit.valueOf(value.screenFit)
                hasPhoto = value.screenMedia != null
                photoPalette = result.palette
                missingMedia = result.missingMedia
                photoError = result.missingMedia
                projectRecovered = result.recovered
                projectSaveFailed = false
                status = R.string.fixture_waiting
                pendingPreview = result.bitmap
                projectLoading = false
            }
        }
    }

    private fun listProjects() {
        if (projectLoading || exportingOrImporting()) return
        projectsOpen = true
        projectsLoading = true
        projectActionFailed = false
        projectName = ""
        val future = projectStore.listIds()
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
    private fun exportingOrImporting() = exportBusy || importing
    private fun deleteProject(id: String) {
        if (id == projectId || exportingOrImporting() || projectLoading) return
        projectDelete = null
        projectsLoading = true
        val future = projectStore.delete(id)
        photoWorker.execute {
            val ok = runCatching { future.get() }.isSuccess
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                projectsLoading = false
                if(ok) projectIds=projectIds.filterNot { it == id } else projectActionFailed=true
            }
        }
    }

    @Composable private fun ProjectDialogs() {
        if (projectsOpen) AlertDialog(onDismissRequest={ projectsOpen=false; projectDelete=null },
            title={ Text(stringResource(R.string.project_list)) },
            text={ Column(Modifier.heightIn(max=350.dp).verticalScroll(rememberScrollState())) {
                if (projectsLoading) CircularProgressIndicator()
                if (projectActionFailed) Text(stringResource(R.string.project_action_failed))
                for (id in projectIds) Row(verticalAlignment=Alignment.CenterVertically) {
                    TextButton(onClick={ openProject(id) },enabled=!projectsLoading && id!=projectId,modifier=Modifier.weight(1f)) { Text(id) }
                    if(id!=projectId) TextButton(onClick={ projectDelete=id },enabled=!projectsLoading) { Text(stringResource(R.string.project_delete)) }
                }
                OutlinedTextField(value=projectName,onValueChange={ if(it.length<=64) projectName=it },
                    singleLine=true,label={ Text(stringResource(R.string.project_name)) })
                Text(stringResource(R.string.project_name_hint),style=MaterialTheme.typography.bodySmall)
                TextButton(onClick = ::openDiagnostics, enabled = !projectsLoading,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.diagnostics_title))
                }
            } },confirmButton={ TextButton(onClick={ openProject(projectName,createOnly=true) },
                enabled=!projectsLoading && projectName.matches(Regex("[A-Za-z0-9_-]{1,64}")) && projectName !in projectIds) {
                Text(stringResource(R.string.project_create)) } },
            dismissButton={ TextButton(onClick={projectsOpen=false}) { Text(stringResource(android.R.string.cancel)) } })
        projectDelete?.let { id -> AlertDialog(onDismissRequest={projectDelete=null},
            title={Text(stringResource(R.string.project_delete))},text={Text(id)},
            confirmButton={TextButton(onClick={deleteProject(id)}){Text(stringResource(R.string.project_delete))}},
            dismissButton={TextButton(onClick={projectDelete=null}){Text(stringResource(android.R.string.cancel))}}) }
    }

    private data class RetainedExports(val still: StillExportRetainer,val video: VideoExportRetainer)
    private var exportHolder = StillExportRetainer()
    private var videoHolder = VideoExportRetainer()
    private val exportHandler = Handler(Looper.getMainLooper())
    private var resumed = false
    private val exportBusy: Boolean get() { exportHolder.revision; return diagnosticsVideoRunning || batchBusy || recordingStartingExport || exportHolder.session.stage != StillExportSession.Stage.IDLE || videoHolder.busy }
    private val exportMessage: Int get() = exportHolder.message
    private val savePngDocument = registerForActivityResult(ActivityResultContracts.CreateDocument(StillFormat.PNG.mimeType)) { uri ->
        onStillDocument(StillFormat.PNG,uri)
    }
    private val saveJpegDocument = registerForActivityResult(ActivityResultContracts.CreateDocument(StillFormat.JPEG.mimeType)) { uri ->
        onStillDocument(StillFormat.JPEG,uri)
    }
    private fun onStillDocument(format: StillFormat, uri: android.net.Uri?) {
        val holder = exportHolder
        if (holder.session.stage != StillExportSession.Stage.PICKER || holder.session.format != format) {
            // No matching retained bytes after process death or an unrelated result.
            if (uri != null && holder.session.stage == StillExportSession.Stage.IDLE) {
                holder.message=R.string.still_error
            }
            return
        }
        val token = holder.session.generation
        val bytes = holder.session.documentBytes(format)
        if (uri == null || bytes == null) {
            holder.finish(token,if(uri==null) 0 else R.string.still_error)
            if(bytes==null && uri!=null) holder.message=R.string.still_error
        } else {
            holder.changed()
            val context = applicationContext
            val handler = exportHandler
            holder.worker.execute {
                val ok=runCatching { StillPng.writeDocument(context,uri,bytes) }.isSuccess
                handler.post { holder.finish(token,if(ok) R.string.still_saved else R.string.still_error) }
            }
        }
    }
    private fun launchReadyExport() {
        val holder=exportHolder
        if(!resumed || isDestroyed || !holder.session.launchPicker()) return
        holder.changed()
        try {
            when(holder.session.format) {
                StillFormat.PNG -> savePngDocument.launch(holder.session.name)
                StillFormat.JPEG -> saveJpegDocument.launch(holder.session.name)
            }
        }
        catch (_: RuntimeException) { holder.finish(holder.session.generation,R.string.still_error) }
    }
    private fun exportStill(transparent: Boolean, gallery: Boolean, aspect: StillAspect, longEdge: Int, format: StillFormat, play:PlayPreset?) {
        if (document == null || missingMedia || importing || projectLoading || exportBusy || editor.activeGestureId!=null || (gallery && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q)) return
        if(play!=null && (aspect!=play.aspect || longEdge!=play.longEdge)) return
        pauseMotion()
        val holder = exportHolder
        val name = "AndroidMocks-${System.currentTimeMillis()}.${format.extension}"
        val token = holder.session.begin(name,format)
        holder.message = R.string.still_working
        holder.changed()
        val handler=exportHandler
        val context=applicationContext
        val accepted = studioViewport?.captureStill(play==null && format.allowsTransparency(transparent),longEdge,aspect.size(longEdge),
            onFailure = { holder.finish(token,R.string.still_error) }) { size, rgba ->
            if(holder.session.captured(token)) {
                holder.changed()
                holder.worker.execute {
                    val bytes=runCatching { StillPng.encode(size,rgba,format,requireOpaque=play!=null) }.getOrNull()
                    val gallerySaved=if(bytes!=null && gallery && Build.VERSION.SDK_INT>=Build.VERSION_CODES.Q)
                        runCatching { StillPng.writeGallery(context,name,bytes,format) }.isSuccess else false
                    handler.post {
                        if(bytes==null || gallery) holder.finish(token,if(gallerySaved) R.string.still_saved else R.string.still_error)
                        else if(holder.session.ready(token,bytes)) holder.changed()
                    }
                }
            }
        } == true
        if(!accepted) holder.finish(token,R.string.still_error)
    }

    private fun exportVideo(output: VideoOutput) {
        if(Build.VERSION.SDK_INT<Build.VERSION_CODES.Q || document==null || missingMedia || importing ||
            projectLoading || exportBusy || editor.activeGestureId!=null || (editor.scene.motion?.durationUs ?: 0L)<=0L) return
        val view=studioViewport ?: return
        if(status!=R.string.fixture_ready || view.screenPreparationPending || view.screenPreparationFailed) return
        val pixels=view.videoScreenPixels()
        // Built-in Field Notes also owns prepared pixels; it is not an imported photo.
        if(hasPhoto && pixels==null) return
        pauseMotion()
        videoHolder.start(applicationContext,editor.scene,output,pixels)
    }

    private fun pickPhoto() {
        if(!exportBusy && !importing && !projectLoading && pendingRecording==null) picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    internal fun changeFit(mode: ScreenFit) {
        if(batchBusy || recordingStartingExport) return
        screenFit = mode
        studioViewport?.changeScreenFit(mode)
        saveEditor()
    }
    private fun clearPhoto() {
        if(batchBusy || recordingStartingExport) return
        photoGeneration++
        importing = false
        photoError = false
        hasPhoto = false
        photoPalette = emptyList()
        missingMedia = false
        document?.let { current ->
            val next = current.edit(screenMedia=null)
            document = next
            enqueueProject(next,immediate=true)
        }
        studioViewport?.showDemo(editor.scene.device)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tapScreenImport=getSharedPreferences("studio-settings",MODE_PRIVATE).getBoolean("tap-screen-import",false)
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
        val retained = lastCustomNonConfigurationInstance as? RetainedExports
        if(retained!=null) { exportHolder.dispose(); videoHolder.dispose(); exportHolder=retained.still; videoHolder=retained.video }
        // The persisted selection is authoritative for real projects, including a rotation during a switch.
        val restored = if(testProject) savedInstanceState?.getString("studio.projectId") ?: explicit else null
        if(restored!=null) { projectId=restored; openProject() }
        else {
            val selected=projectStore.selectedId()
            photoWorker.execute {
                val id=runCatching { selected.get() }.getOrNull()
                runOnUiThread {
                    if(!isDestroyed) {
                        if(id==null) { projectLoading=false; projectOpenFailed=true }
                        else { projectId=id; openProject() }
                    }
                }
            }
        }
        setContent { StudioTheme {
            LaunchedEffect(exportHolder.revision) { launchReadyExport() }
            ProjectDialogs()
            DiagnosticsDialog()
            RecordingDialogs()
            VideoExportStatus(videoHolder)
            if(batchBusy) AlertDialog(onDismissRequest={},title={Text(stringResource(R.string.batch_still_export))},
                text={Column {
                    Text(stringResource(R.string.batch_still_progress,batchCompleted,batchTotal))
                    LinearProgressIndicator(progress={batchCompleted.toFloat()/batchTotal.coerceAtLeast(1)},modifier=Modifier.fillMaxWidth())
                }},confirmButton={TextButton(onClick=::cancelBatch,enabled=!batchCancelled) {
                    Text(stringResource(android.R.string.cancel))
                }})
            if(!batchBusy && batchResult!=0) AlertDialog(onDismissRequest={batchResult=0},
                title={Text(stringResource(R.string.batch_still_export))},
                text={Column {
                    Text(stringResource(batchResult))
                    if(batchTotal>0 && batchResult in setOf(R.string.batch_still_complete,R.string.batch_still_cancelled,R.string.batch_still_failed))
                        Text(stringResource(R.string.batch_still_progress,batchCompleted,batchTotal))
                }},confirmButton={TextButton(onClick={batchResult=0}){Text(stringResource(android.R.string.ok))}})
            if (projectLoading || projectOpenFailed) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.safeDrawingPadding().padding(24.dp),verticalArrangement=Arrangement.Center) {
                        if (projectLoading) { CircularProgressIndicator(); Text(stringResource(R.string.project_loading)) }
                        else {
                            Text(stringResource(R.string.project_open_failed))
                            TextButton(onClick={ openProject() }) { Text(stringResource(R.string.project_retry)) }
                        }
                    }
                }
            } else StudioScreen(editor,status,::viewport,touch.dragging,
                DeviceTools(::selectDevice,::selectFinish,hasPhoto,importing,photoError,screenFit,::pickPhoto,::clearPhoto,::changeFit,tapScreenImport,::toggleTapScreenImport),
                PoseTools(::selectComposition,::resetCamera,{zoom(.85)},{zoom(1.18)},::adjustPose,::beginPoseGesture,::previewPoseGesture,::endPoseGesture,::previewPanGesture,::resetPan,::nudgePan),
                LookTools(::selectBackground,::selectLighting,::setContactShadows,::selectShadowPlacement,::selectFocus,::setFocusDistance,photoPalette,::selectPaletteBackground,::selectGlare,::autoMatchBackground,::previewLightGesture,::setLightAim),
                MotionTools(motionPreviewUs,motionPlaying,motionIndex,motionError,::addMotionPose,::selectMotionPose,
                    ::replaceMotionPose,::removeMotionPose,::updateMotionSegment,::appendMotionPreset,::scrubMotion,::toggleMotion,::exitMotionPreview,::moveMotionPose),
                OutputTools(exportBusy,exportMessage,::exportStill,::exportVideo,::pickRecording,::pickBatch),
                ProjectTools(projectSaveFailed,projectRecovered,missingMedia,projectActionFailed,{saveEditor(immediate=true)},::listProjects,::undo,::redo)) } }
    }

    private fun viewport(): FixtureViewport = studioViewport ?: FixtureViewport(this).apply {
        statusListener = { status = it }
        studioTouch = { event -> touch.handle(event) }
        showStudioScene(displayScene())
        screenStatusListener = { ok -> photoError = !ok }
        changeScreenFit(screenFit)
        val imported=pendingPreview
        if(imported!=null) {showPhoto(imported,screenFit);pendingPreview=null}
        else if(!hasPhoto && !missingMedia) showDemo(editor.scene.device)
        setActive(started)
        studioViewport = this
    }

    private fun displayScene(): Scene {
        val scene = editor.scene
        val timeline = scene.motion
        val time = motionPreviewUs
        return if (timeline != null && time != null) scene.withStudioRig(timeline.evaluate(time.coerceIn(0,timeline.durationUs))) else scene
    }

    private fun dispatch(action: EditorAction) {
        if((videoHolder.busy || batchBusy || recordingStartingExport) && action !is EditorAction.CancelGesture) return
        pauseMotion()
        motionPreviewUs = null
        val previous = editor.scene
        editor = editor.reduce(action)
        if (previous.motion != editor.scene.motion) {
            motionIndex = motionIndex.coerceIn(0,(editor.scene.motion?.keyframes?.lastIndex ?: 0))
        }
        studioViewport?.showStudioScene(editor.scene)
        if (editor.activeGestureId == null) saveEditor()
    }

    internal fun addMotionPose() = editMotion {
        val pose = MotionKeyframe(currentRig(),holdUs=500_000)
        val next = it?.append(listOf(pose)) ?: MotionTimeline(listOf(pose))
        motionIndex = next.keyframes.lastIndex
        next
    }

    internal fun selectMotionPose(index: Int) {
        val key = editor.scene.motion?.keyframes?.getOrNull(index) ?: return
        motionIndex = index
        dispatch(EditorAction.Edit(editor.scene.withStudioRig(key.rig)))
    }

    internal fun replaceMotionPose() = editMotion { timeline ->
        timeline?.let { it.replace(motionIndex,it.keyframes[motionIndex].copy(rig=currentRig())) }
    }

    internal fun removeMotionPose() = editMotion { it?.remove(motionIndex) }
    internal fun moveMotionPose(index:Int,timeUs:Long) = editMotion { it?.let { timeline ->
        TimelineLayout.move(timeline,index,timeUs).also { motionIndex=index }
    } }

    internal fun updateMotionSegment(holdUs: Long, transitionUs: Long, ease: MotionEase) = editMotion { timeline ->
        timeline?.let { it.replace(motionIndex,it.keyframes[motionIndex].copy(
            holdUs=holdUs,transitionUs=transitionUs,ease=ease)) }
    }

    internal fun appendMotionPreset(preset: StudioMotionPreset) = editMotion { timeline ->
        val start = timeline?.keyframes?.last()?.rig ?: currentRig()
        val added = preset.keyframes(start,editor.scene.device)
        val next = if (timeline == null) MotionTimeline(added) else {
            // The terminal transition was previously ignored. Configure the newly active
            // segment from the preset while preserving the user's existing terminal hold.
            val last = timeline.keyframes.last()
            timeline.replace(timeline.keyframes.lastIndex,last.copy(
                transitionUs=added.first().transitionUs,ease=added.first().ease)).append(added.drop(1))
        }
        motionIndex = next.keyframes.lastIndex
        next
    }

    private fun editMotion(change: (MotionTimeline?) -> MotionTimeline?) {
        if (exportBusy || editor.activeGestureId != null) return
        val oldIndex = motionIndex
        try {
            val next = change(editor.scene.motion)
            dispatch(EditorAction.Edit(editor.scene.copy(motion=next)))
            motionIndex = motionIndex.coerceIn(0,next?.keyframes?.lastIndex ?: 0)
            motionError = false
        } catch (_: IllegalArgumentException) {
            motionIndex = oldIndex
            motionError = true
        }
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

    internal fun toggleMotion() {
        if (motionPlaying) { pauseMotion(); return }
        val motion = editor.scene.motion ?: return
        if (!started || exportBusy || editor.activeGestureId != null || motion.durationUs == 0L) return
        motionStartUs = (motionPreviewUs ?: 0L).let { if (it >= motion.durationUs) 0L else it }
        motionStartNs = 0L // anchor to the first Choreographer callback
        motionPlaying = true
        showMotionTime(motionStartUs)
        motionClock.postFrameCallback(motionFrame)
    }

    private fun pauseMotion() {
        motionClock.removeFrameCallback(motionFrame)
        motionPlaying = false
    }

    internal fun exitMotionPreview() {
        pauseMotion()
        motionPreviewUs = null
        studioViewport?.showStudioScene(editor.scene)
    }

    internal fun selectDevice(device: StudioDevice) {
        if (editor.scene.device == device) return
        dispatch(EditorAction.Edit(editor.scene.copy(device = device,
            motion = editor.scene.motion?.forDevice(device)).withStudioRig(device.homeRig())))
    }
    internal fun selectFinish(finish: StudioFinish) =
        dispatch(EditorAction.Edit(editor.scene.copy(finish = finish)))
    internal fun selectBackground(background: StudioBackground) =
        dispatch(EditorAction.Edit(editor.scene.copy(background = background,customBackgroundRgb=null)))
    internal fun selectPaletteBackground(rgb: Int) {
        if(rgb !in photoPalette || importing || projectLoading || exportBusy) return
        dispatch(EditorAction.Edit(editor.scene.copy(background=StudioBackground.CHARCOAL,customBackgroundRgb=rgb)))
    }
    private fun autoMatchBackground() {
        if(importing || projectLoading || exportBusy || editor.activeGestureId!=null) return
        val source=photoPalette.firstOrNull()?:return
        val tint=BackdropPalette.studioTint(source,editor.scene.finish)
        dispatch(EditorAction.Edit(editor.scene.copy(background=StudioBackground.GRADIENT_SLATE,
            customBackgroundRgb=tint)))
    }
    internal fun selectLighting(lighting: StudioLighting) =
        dispatch(EditorAction.Edit(editor.scene.copy(lighting = lighting,lightAim=null)))
    internal fun setContactShadows(enabled: Boolean) =
        dispatch(EditorAction.Edit(editor.scene.copy(contactShadows = enabled)))
    internal fun selectShadowPlacement(placement:ShadowPlacement) =
        dispatch(EditorAction.Edit(editor.scene.copy(shadowPlacement=placement,contactShadows=true)))
    internal fun setFocusDistance(distance:Double?) =
        dispatch(EditorAction.Edit(editor.scene.copy(focusDistanceMeters=distance)))
    internal fun selectGlare(glare: StudioGlare) =
        dispatch(EditorAction.Edit(editor.scene.copy(glare=glare)))
    internal fun selectFocus(focus: StudioFocus) =
        dispatch(EditorAction.Edit(editor.scene.copy(focus = focus)))
    internal fun selectComposition(preset: StudioComposition) =
        dispatch(EditorAction.Edit(editor.scene.withStudioRig(preset.rig(editor.scene.device))))
    internal fun resetCamera() = dispatch(EditorAction.Edit(editor.scene.withStudioRig(editor.scene.device.homeRig())))
    internal fun undo() = dispatch(EditorAction.Undo)
    internal fun redo() = dispatch(EditorAction.Redo)
    internal fun zoom(factor: Double) {
        dispatch(EditorAction.Edit(editor.scene.withStudioRig(boundedRig(currentRig().dolly(factor)))))
    }
    private fun adjustPose(axis: PoseAxis, value: Double) {
        if (exportBusy || !value.isFinite()) return
        val rig = axis.adjust(currentRig(), value,editor.scene.device)
        dispatch(EditorAction.Edit(editor.scene.withStudioRig(rig)))
    }
    private fun beginPoseGesture():Long? {
        if(exportBusy || importing || projectLoading || editor.activeGestureId!=null) return null
        val token=++gestureId
        dispatch(EditorAction.BeginGesture(token))
        return token.takeIf { editor.activeGestureId==it }
    }
    private fun previewPoseGesture(token:Long,axis:PoseAxis,value:Double) {
        if(editor.activeGestureId!=token || !value.isFinite() || exportBusy) return
        val rig=axis.adjust(currentRig(),value,editor.scene.device)
        val next=editor.scene.withStudioRig(rig)
        dispatch(EditorAction.PreviewCamera(token,next.camera,rig))
    }
    private fun previewPanGesture(token:Long,dx:Double,dy:Double) {
        if(editor.activeGestureId!=token || exportBusy || !dx.isFinite() || !dy.isFinite()) return
        val rig=panRig(dx,dy)
        val next=editor.scene.withStudioRig(rig)
        dispatch(EditorAction.PreviewCamera(token,next.camera,rig))
    }
    private fun panRig(dx:Double,dy:Double):CameraRig {
        val rig=currentRig()
        val scale=2*rig.distanceMeters*kotlin.math.tan(Math.toRadians(rig.verticalFovDegrees/2))
        return rig.pan(dx.coerceIn(-1.0,1.0)*scale,dy.coerceIn(-1.0,1.0)*scale)
    }
    private fun nudgePan(dx:Double,dy:Double) {
        if(!exportBusy) dispatch(EditorAction.Edit(editor.scene.withStudioRig(panRig(dx,dy))))
    }
    private fun resetPan() {
        if(!exportBusy) dispatch(EditorAction.Edit(editor.scene.withStudioRig(currentRig().copy(target=Vec3(0.0,0.0,0.0)))))
    }
    private fun previewLightGesture(token:Long,aim:LightAim) {
        if(editor.activeGestureId==token && !exportBusy) dispatch(EditorAction.PreviewLight(token,aim))
    }
    private fun setLightAim(aim:LightAim?) {
        if(!exportBusy) dispatch(EditorAction.Edit(editor.scene.copy(lightAim=aim)))
    }
    private fun endPoseGesture(token:Long,commit:Boolean) {
        dispatch(if(commit) EditorAction.CommitGesture(token) else EditorAction.CancelGesture(token))
    }
    private fun currentRig() = editor.scene.studioRig ?: editor.scene.device.homeRig()
    private fun boundedRig(rig: CameraRig) = editor.scene.device.bound(rig)

    override fun onSaveInstanceState(outState: Bundle) {
        touch.cancel()
        editor.activeGestureId?.let { dispatch(EditorAction.CancelGesture(it)) }
        saveEditor(immediate=true)
        outState.putString("studio.projectId",projectId)
        super.onSaveInstanceState(outState)
    }
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onRetainCustomNonConfigurationInstance(): Any = RetainedExports(exportHolder,videoHolder)
    override fun onResume() { super.onResume(); resumed=true; launchReadyExport() }
    override fun onPause() { resumed=false; super.onPause() }
    override fun onStart() {
        super.onStart();started=true;studioViewport?.setActive(true)
        if(Build.VERSION.SDK_INT>=29 && !recordingStartingExport && recordingDraft==null && recordingThumbnails.isEmpty())
            pendingRecording?.let {loadRecordingThumbnails(it.media)}
    }
    override fun onStop() { diagnosticsVideoCancel.set(true); cancelBatch(); stopRecordingPreview(); pauseMotion(); touch.cancel(); editor.activeGestureId?.let { dispatch(EditorAction.CancelGesture(it)) }; saveEditor(immediate=true); started = false; studioViewport?.setActive(false); super.onStop() }
    override fun onDestroy() {
        pauseMotion()
        photoGeneration++
        batchHandler.removeCallbacksAndMessages(null)
        cancelBatch();batchCommitGate=null;batchGeneration++;batchBusy=false
        dismissRecording()
        recordingPreview.close()
        // Pending imports/restores still own results; let their stale callbacks dispose safely.
        photoWorker.shutdown()
        pendingPreview?.recycle(); pendingPreview = null
        // Native readback belongs to the old viewport; encoded data and publication do not.
        if(exportHolder.session.cancelCapture()) { exportHolder.message=R.string.still_error; exportHolder.changed() }
        // Do not remove holder-owned completion callbacks; they target only the retained state.
        if(!isChangingConfigurations) { exportHolder.dispose(); videoHolder.dispose() }
        studioViewport?.dispose(); studioViewport = null
        super.onDestroy()
    }

    private inner class StudioTouch {
        private var id: Long? = null
        val dragging:Boolean get()=id!=null
        private var points = emptyMap<Int, Pair<Float, Float>>()
        private val twist = StudioTwist()
        private var screenTap:ScreenImportTap?=null
        private fun hit(e:MotionEvent):Boolean {
            val view=studioViewport ?: return false
            if(view.width !in 1..8192 || view.height !in 1..8192)return false
            return StudioScreenHit.contains(currentRig(),editor.scene.device,CanvasSize(view.width,view.height),e.x.toDouble(),e.y.toDouble())
        }
        fun cancel() { id?.let { dispatch(EditorAction.CancelGesture(it)) }; id = null; points = emptyMap(); twist.reset();screenTap=null }
        private fun sample(e: MotionEvent, excluded: Int = -1) =
            (0 until e.pointerCount).filter { it != excluded }.associate { e.getPointerId(it) to (e.getX(it) to e.getY(it)) }
        private fun observeTapHistory(e:MotionEvent) {
            for(i in 0 until e.historySize) {
                if(screenTap?.move(e.getHistoricalX(i).toDouble(),e.getHistoricalY(i).toDouble(),e.getHistoricalEventTime(i))!=true) {
                    screenTap=null;return
                }
            }
        }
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
                    if(tapScreenImport && !importing && !projectLoading && pendingRecording==null && hit(e)) {
                        screenTap=ScreenImportTap(android.view.ViewConfiguration.get(this@MainActivity).scaledTouchSlop.toDouble()).also {
                            it.down(e.x.toDouble(),e.y.toDouble(),e.eventTime,true)
                        }
                    }
                }
                MotionEvent.ACTION_POINTER_DOWN -> { screenTap=null; points = sample(e); twist.reset() }
                MotionEvent.ACTION_POINTER_UP -> { points = sample(e, e.actionIndex); twist.reset() }
                MotionEvent.ACTION_MOVE -> {
                    val token = id ?: return true
                    observeTapHistory(e)
                    if(screenTap?.move(e.x.toDouble(),e.y.toDouble(),e.eventTime)==true) return true
                    screenTap=null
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
                    observeTapHistory(e)
                    val open=tapScreenImport && screenTap?.up(e.x.toDouble(),e.y.toDouble(),e.eventTime,hit(e))==true
                    id?.let { dispatch(if(open) EditorAction.CancelGesture(it) else EditorAction.CommitGesture(it)) }
                    id = null; points = emptyMap(); twist.reset();screenTap=null;studioViewport?.performClick()
                    if(open)pickPhoto()
                }
                MotionEvent.ACTION_CANCEL -> cancel()
            }
            return true
        }
    }
}

// UI state and actions are grouped by inspector domain rather than passed as a flat screen signature.
private data class DeviceTools(val chooseDevice:(StudioDevice)->Unit,val chooseFinish:(StudioFinish)->Unit,
    val hasPhoto:Boolean,val importing:Boolean,val photoError:Boolean,val fit:ScreenFit,
    val pickPhoto:()->Unit,val clearPhoto:()->Unit,val changeFit:(ScreenFit)->Unit,
    val tapScreenImport:Boolean,val toggleTapScreenImport:(Boolean)->Unit)
private data class PoseTools(val chooseComposition:(StudioComposition)->Unit,val reset:()->Unit,
    val zoomIn:()->Unit,val zoomOut:()->Unit,val adjustPose:(PoseAxis,Double)->Unit,
    val begin:()->Long?,val preview:(Long,PoseAxis,Double)->Unit,val end:(Long,Boolean)->Unit,
    val pan:(Long,Double,Double)->Unit,val resetPan:()->Unit,val nudgePan:(Double,Double)->Unit)
private data class LookTools(val chooseBackground:(StudioBackground)->Unit,val chooseLighting:(StudioLighting)->Unit,
    val setContactShadows:(Boolean)->Unit,val chooseShadowPlacement:(ShadowPlacement)->Unit,val chooseFocus:(StudioFocus)->Unit,val setFocusDistance:(Double?)->Unit,val palette:List<Int>,val choosePalette:(Int)->Unit,val chooseGlare:(StudioGlare)->Unit,val autoMatch:()->Unit,val previewAim:(Long,LightAim)->Unit,val setAim:(LightAim?)->Unit)
private data class MotionTools(val motionTime:Long?,val motionPlaying:Boolean,val motionIndex:Int,val motionError:Boolean,
    val addPose:()->Unit,val selectPose:(Int)->Unit,val replacePose:()->Unit,val removePose:()->Unit,
    val updateSegment:(Long,Long,MotionEase)->Unit,val appendPreset:(StudioMotionPreset)->Unit,
    val scrubMotion:(Long)->Unit,val toggleMotion:()->Unit,val exitPreview:()->Unit,val movePose:(Int,Long)->Unit)
private data class OutputTools(val exportBusy:Boolean,val exportMessage:Int,
    val exportStill:(Boolean,Boolean,StillAspect,Int,StillFormat,PlayPreset?)->Unit,val exportVideo:(VideoOutput)->Unit,
    val pickRecording:()->Unit,val pickBatch:(Boolean,StillAspect,Int,StillFormat,PlayPreset?)->Unit)
private data class ProjectTools(val projectSaveFailed:Boolean,val projectRecovered:Boolean,val missingMedia:Boolean,
    val projectActionFailed:Boolean,val retrySave:()->Unit,val projects:()->Unit,val undo:()->Unit,val redo:()->Unit)

@Composable
private fun StudioScreen(state:EditorState,status:Int,viewport:()->FixtureViewport,viewportDragging:Boolean,device:DeviceTools,
    pose:PoseTools,look:LookTools,motion:MotionTools,output:OutputTools,project:ProjectTools) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var videoMode by rememberSaveable { mutableStateOf(false) }
    var playName by rememberSaveable { mutableStateOf<String?>(null) }
    val play=playName?.let(PlayPreset::valueOf)
    val videoAvailable=Build.VERSION.SDK_INT>=Build.VERSION_CODES.Q
    var transparent by rememberSaveable { mutableStateOf(true) }
    var formatName by rememberSaveable { mutableStateOf(StillFormat.PNG.name) }
    val format = StillFormat.valueOf(formatName)
    var aspectName by rememberSaveable { mutableStateOf(StillAspect.MATCH.name) }
    val aspect = StillAspect.valueOf(aspectName)
    var longEdge by rememberSaveable { mutableIntStateOf(1440) }
    var showExport by rememberSaveable { mutableStateOf(false) }
    var showVideo by rememberSaveable { mutableStateOf(false) }
    StudioChrome(tab, { tab=it }, aspect,{playName=null;aspectName=it.name}, viewportDragging, status, state.canUndo, state.canRedo,
        project.undo,project.redo,project.projects,!output.exportBusy && !device.importing,{showExport=true},viewport,longEdge,
        project.projectSaveFailed,project.projectRecovered,project.missingMedia,project.projectActionFailed,project.retrySave,
        videoAvailable,videoMode,{ selected ->
            if(selected && videoAvailable) { videoMode=true;tab=4 }
            else { videoMode=false;if(tab==4) { motion.exitPreview();tab=1 } }
        }) { activeTab ->
            when (activeTab) {
                    0 -> {
                        val labels = listOf(R.string.studio_phone, R.string.studio_tablet, R.string.studio_slab)
                        val largeText=androidx.compose.ui.platform.LocalDensity.current.fontScale>=1.5f
                        val photoActions: @Composable ()->Unit = {
                            if(largeText) Column(Modifier.fillMaxWidth()) {
                                Button(onClick=device.pickPhoto,enabled=!device.importing,
                                    modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) {
                                    Text(stringResource(if(device.hasPhoto) R.string.photo_replace else R.string.photo_import))
                                }
                                if(device.hasPhoto) TextButton(onClick=device.clearPhoto,modifier=Modifier.heightIn(min=48.dp)) {
                                    Text(stringResource(R.string.photo_clear))
                                }
                            } else Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                Button(onClick=device.pickPhoto,enabled=!device.importing) {
                                    Text(stringResource(if(device.hasPhoto) R.string.photo_replace else R.string.photo_import))
                                }
                                if(device.hasPhoto) TextButton(onClick=device.clearPhoto) { Text(stringResource(R.string.photo_clear)) }
                            }
                        }
                        if(largeText) photoActions()
                        DeviceCards(state.scene.device,labels,device.chooseDevice)
                        FinishSwatches(state.scene.finish,device.chooseFinish)
                        if(!largeText) photoActions()
                        Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
                            Text(stringResource(R.string.tap_screen_import),Modifier.weight(1f))
                            Switch(checked=device.tapScreenImport,onCheckedChange=device.toggleTapScreenImport,enabled=!output.exportBusy && !device.importing)
                        }
                        if (device.importing) Text(stringResource(R.string.photo_loading))
                        if (device.photoError) Text(stringResource(R.string.photo_error))
                        if (device.hasPhoto) Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = device.fit == ScreenFit.CONTAIN, onClick = { device.changeFit(ScreenFit.CONTAIN) },
                                label = { Text(stringResource(R.string.photo_contain)) })
                            FilterChip(selected = device.fit == ScreenFit.COVER, onClick = { device.changeFit(ScreenFit.COVER) },
                                label = { Text(stringResource(R.string.photo_cover)) })
                        }
                    }
                    1 -> {
                        val editable=!output.exportBusy && !device.importing
                        val rulers: @Composable ()->Unit = {
                            PoseRulers(state.scene.studioRig ?: state.scene.device.homeRig(),state.scene.device,pose.adjustPose,
                                pose.begin,pose.preview,pose.end,editable)
                        }
                        val movePad: @Composable ()->Unit = {
                            PanPad(editable,pose.begin,pose.pan,pose.end,pose.resetPan,pose.nudgePan)
                        }
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            if(maxWidth<270.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale>=1.5f) {
                                Column { rulers();movePad() }
                            } else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                Column(Modifier.weight(1f)) { rulers() }
                                movePad()
                            }
                        }
                        val compositions = listOf(R.string.pose_front,R.string.pose_hero,R.string.pose_side,R.string.pose_detail)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StudioToolButton(R.string.fixture_reset,8,editable,pose.reset)
                            StudioComposition.entries.forEachIndexed { index, preset ->
                                OutlinedButton(onClick = { pose.chooseComposition(preset) }) { Text(stringResource(compositions[index])) }
                            }
                        }
                        TextButton(onClick=motion.addPose,enabled=!output.exportBusy && motion.motionTime==null && (state.scene.motion?.keyframes?.size ?: 0)<MotionTimeline.MAX_KEYFRAMES) { Text(stringResource(R.string.save_pose)) }
                        Text(stringResource(R.string.studio_camera_help))
                    }
                    2 -> {
                        val aim=state.scene.lightAim ?: LightAim.fromPreset(state.scene.lighting)
                        LightAimControls(aim,!output.exportBusy && !device.importing,pose.begin,look.previewAim,pose.end,look.setAim)
                        val lights = listOf(R.string.light_neutral,R.string.light_warm,R.string.light_edge,R.string.light_rear)
                        LightCards(state.scene.lighting,lights,look.chooseLighting)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.studio_contact_shadows), Modifier.weight(1f))
                            Switch(checked = state.scene.contactShadows, onCheckedChange = look.setContactShadows)
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            val shadowLabels=listOf(R.string.shadow_auto,R.string.shadow_floor,R.string.shadow_behind)
                            ShadowPlacement.entries.forEachIndexed { i,placement ->
                                FilterChip(selected=state.scene.shadowPlacement==placement && state.scene.contactShadows,
                                    onClick={look.chooseShadowPlacement(placement)},enabled=!output.exportBusy,
                                    modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(shadowLabels[i]))})
                            }
                        }
                        Text(stringResource(R.string.studio_contact_shadows_help),style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(R.string.studio_focus),style = MaterialTheme.typography.labelMedium)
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
                        FocusDistanceControl(state.scene.focusDistanceMeters,
                            (state.scene.studioRig ?: state.scene.device.homeRig()).distanceMeters,
                            !output.exportBusy && state.scene.focus!=StudioFocus.OFF,look.setFocusDistance)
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
                        BackdropCards(state.scene.background,transparent,labels,{playName=null;transparent=true; formatName=StillFormat.PNG.name},{transparent=false; look.chooseBackground(it)},state.scene.customBackgroundRgb,
                            autoMatch=if(look.palette.isNotEmpty() && !output.exportBusy && !device.importing) {
                                { transparent=false; look.autoMatch() }
                            } else null)
                        PaletteCards(look.palette,state.scene.customBackgroundRgb,transparent,!device.importing && !output.exportBusy) {
                            transparent=false; look.choosePalette(it)
                        }
                    }
                    else -> {
                        if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.Q) {
                            OutlinedButton(onClick=output.pickRecording,
                                enabled=!output.exportBusy && !device.importing && state.activeGestureId==null,
                                modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) {
                                Text(stringResource(R.string.recording_import))
                            }
                        }
                        if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.Q && (state.scene.motion?.durationUs ?: 0L)>0L) {
                            Button(onClick={showVideo=true},enabled=!output.exportBusy && !device.importing &&
                                !device.photoError && !project.missingMedia && state.activeGestureId==null && status==R.string.fixture_ready,
                                modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) {Text(stringResource(R.string.video_export))}
                        }
                        VisualTimeline(state.scene.motion,motion.motionTime,motion.motionPlaying,motion.motionIndex,motion.motionError,
                        !output.exportBusy,motion.addPose,motion.selectPose,motion.replacePose,motion.removePose,motion.updateSegment,motion.appendPreset,
                        motion.scrubMotion,motion.toggleMotion,motion.exitPreview,motion.movePose)
                    }
            }
    }
    if(showVideo && !output.exportBusy) VideoExportOptions({showVideo=false}) { selected ->
        showVideo=false
        output.exportVideo(selected)
    }
    if(showExport) {
        val view=viewport()
        ExportSheet(aspect,longEdge,play==null && format.allowsTransparency(transparent),format,output.exportBusy,status,motion.motionTime,state.scene.focus,output.exportMessage,
            {playName=null;aspectName=it.name},{playName=null;longEdge=it},{transparent=play==null && it},
            {selected -> formatName=selected.name; if(selected==StillFormat.JPEG) transparent=false },
            {showExport=false},
            {gallery -> output.exportStill(transparent,gallery,aspect,longEdge,format,play)},
            play,{ selected ->
                playName=selected.name;aspectName=selected.aspect.name;longEdge=selected.longEdge;transparent=false
            },view.width,view.height,videoAvailable,
            {showExport=false;output.pickBatch(transparent,aspect,longEdge,format,play)},
            if(videoAvailable && (state.scene.motion?.durationUs ?: 0L)>0L && !output.exportBusy &&
                !device.importing && !device.photoError && !project.missingMedia && state.activeGestureId==null &&
                status==R.string.fixture_ready) ({showExport=false;showVideo=true}) else null)
    }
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
