package com.androidmocks.studio.ui

import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.androidmocks.studio.data.LocalDeviceStore
import com.androidmocks.studio.data.LocalProjectStore
import com.androidmocks.studio.data.ProjectRestoreResult
import com.androidmocks.studio.device.DeviceDefinition
import com.androidmocks.studio.device.DeviceLibrary
import com.androidmocks.studio.device.ImportedDeviceCatalog
import com.androidmocks.studio.media.ScreenshotLoader
import com.androidmocks.studio.media.UvFixture
import com.androidmocks.studio.media.VideoClipLoader
import com.androidmocks.studio.model.BackgroundPreset
import com.androidmocks.studio.model.CameraPosePreset
import com.androidmocks.studio.model.CameraState
import com.androidmocks.studio.model.CameraTimeline
import com.androidmocks.studio.model.ExportFrame
import com.androidmocks.studio.model.EditHistory
import com.androidmocks.studio.model.ProjectArchiveCodec
import com.androidmocks.studio.model.ProjectDocument
import com.androidmocks.studio.model.StudioSettings
import com.androidmocks.studio.model.VideoTrimTimeline
import com.androidmocks.studio.motion.RotationVectorMotionController
import com.androidmocks.studio.render.MockupGLSurfaceView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private const val RECORD_INTERVAL_US = 500_000L
private val CONTROL_PANEL_HEIGHT = 300.dp
private val PANEL_BOTTOM_CLEARANCE = 60.dp

private enum class StudioPanel(val label: String, val title: String) {
    PHONE("Phone", "PHONE"),
    POSE("Pose", "POSE"),
    LOOK("Look", "STUDIO LOOK"),
    MOTION("Motion", "MOTION STUDIO"),
    EXPORT("Export", "OUTPUT"),
}

@Composable
fun MockupStudioScreen(
    onSurfaceReady: (MockupGLSurfaceView) -> Unit,
    sharedImageUri: Uri?,
    onSharedImageHandled: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = context as? LifecycleOwner
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val projectStore = remember(context) {
        LocalProjectStore(File(context.filesDir, "projects/current"))
    }
    val deviceStore = remember(context) {
        LocalDeviceStore(File(context.filesDir, "devices"))
    }
    var importedDevices by remember { mutableStateOf<List<DeviceDefinition>>(emptyList()) }
    var importingDevice by remember { mutableStateOf(false) }
    var removingDevice by remember { mutableStateOf(false) }
    var pendingDeviceGlbUri by remember { mutableStateOf<Uri?>(null) }
    var devicePendingRemoval by remember { mutableStateOf<DeviceDefinition?>(null) }
    val deviceCatalog = remember(importedDevices) { ImportedDeviceCatalog(importedDevices) }
    val initialFixture = remember { UvFixture.create() }
    var screenshot by remember { mutableStateOf(initialFixture) }
    var project by remember { mutableStateOf(ProjectDocument()) }
    var transparentPng by remember { mutableStateOf(false) }
    var projectLoaded by remember { mutableStateOf(false) }
    var projectReadOnly by remember { mutableStateOf(false) }
    var mediaAvailable by remember { mutableStateOf(false) }
    var projectNotice by remember { mutableStateOf<String?>(null) }
    var motionStatus by remember { mutableStateOf("Motion off · manual controls remain available") }
    var isRecording by remember { mutableStateOf(false) }
    var recordingStartElapsedNanos by remember { mutableStateOf<Long?>(null) }
    var recordingStartPlayheadUs by remember { mutableStateOf(0L) }
    var sceneView by remember { mutableStateOf<MockupGLSurfaceView?>(null) }
    var importing by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var exportingProject by remember { mutableStateOf(false) }
    var importingProject by remember { mutableStateOf(false) }
    var importingRecording by remember { mutableStateOf(false) }
    var pendingProjectImport by remember { mutableStateOf<Uri?>(null) }
    var renamingProject by remember { mutableStateOf(false) }
    var renameDraft by remember { mutableStateOf("") }
    var activePanel by remember { mutableStateOf<StudioPanel?>(null) }
    val panelScroll = rememberScrollState()

    val camera = project.camera
    val settings = project.settings
    val device = remember(project.deviceId, deviceCatalog) {
        deviceCatalog.find(project.deviceId) ?: DeviceLibrary.defaultDevice()
    }
    val timeline = project.timeline
    val playheadUs = project.playheadUs
    val motionEnabled = project.motionEnabled

    val motionController = remember(context) {
        RotationVectorMotionController(
            context = context,
            onCameraChanged = { sensorCamera -> project = project.copy(camera = sensorCamera) },
            onStatusChanged = { motionStatus = it },
        )
    }

    // Undo/redo over committed project snapshots. Committed means "debounced state settled into a
    // save"; drag gestures coalesce through the same debounce before a history entry is recorded.
    val projectHistory = remember { EditHistory<ProjectDocument>() }
    var lastCommittedProject by remember { mutableStateOf<ProjectDocument?>(null) }
    var historyStamp by remember { mutableStateOf(0) }

    fun undoProjectEdit() {
        val restored = projectHistory.undo(project) ?: return
        project = restored
        motionController.setManualCamera(restored.camera)
        historyStamp++
    }

    fun redoProjectEdit() {
        val restored = projectHistory.redo(project) ?: return
        project = restored
        motionController.setManualCamera(restored.camera)
        historyStamp++
    }
    val nearestKeyframeUs = timeline.keyframes
        .minByOrNull { kotlin.math.abs(it.timeUs - playheadUs) }
        ?.timeUs
        ?.takeIf { kotlin.math.abs(it - playheadUs) <= RECORD_INTERVAL_US / 2L }

    fun handlePreviewGesture(dx: Float, dy: Float, scale: Float) {
        val current = project.camera
        var updated = current
        if (scale != 1f) updated = updated.withZoom(current.zoom + (scale - 1f) * 0.9f)
        if (dx != 0f || dy != 0f) {
            updated = updated
                .withYaw(updated.yawDegrees + dx * 0.35f)
                .withPitch(updated.pitchDegrees + dy * 0.25f)
        }
        if (updated != project.camera) {
            project = project.copy(camera = updated)
            motionController.setManualCamera(updated)
        }
    }

    fun finishRecording(message: String): ProjectDocument {
        var updated = project
        var notice = message
        val startedAt = recordingStartElapsedNanos
        if (isRecording && startedAt != null) {
            val elapsedUs = ((SystemClock.elapsedRealtimeNanos() - startedAt).coerceAtLeast(0L) / 1_000L)
            val endUs = (recordingStartPlayheadUs + elapsedUs)
                .coerceAtMost(CameraTimeline.MAX_DURATION_US)
            if (endUs > recordingStartPlayheadUs) {
                try {
                    updated = updated.copy(
                        playheadUs = endUs,
                        timeline = updated.timeline.upsert(endUs, updated.camera),
                    )
                    project = updated
                } catch (_: IllegalArgumentException) {
                    notice = "$message The keyframe limit was reached before the final pose could be saved."
                }
            }
        }
        isRecording = false
        recordingStartElapsedNanos = null
        projectNotice = notice
        return updated
    }

    var videoPlayer by remember { mutableStateOf<android.media.MediaPlayer?>(null) }
    var videoOnScreen by remember { mutableStateOf(false) }

    fun stopOnScreenVideo() {
        videoOnScreen = false
        videoPlayer?.run {
            runCatching { stop() }
            release()
        }
        videoPlayer = null
        sceneView?.stopVideo()
    }

    DisposableEffect(motionController, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> motionController.setLifecycleResumed(true, project.camera)
                Lifecycle.Event.ON_PAUSE -> {
                    motionController.setLifecycleResumed(false, project.camera)
                    stopOnScreenVideo()
                    val documentToSave = if (isRecording) {
                        finishRecording("Recording paused when the app left the foreground.")
                    } else {
                        project
                    }
                    val saveScope = lifecycleOwner?.lifecycleScope ?: scope
                    saveScope.launch {
                        if (projectLoaded && !projectReadOnly) {
                            withContext(Dispatchers.IO + NonCancellable) {
                                runCatching { projectStore.save(documentToSave) }
                            }
                        }
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        motionController.setLifecycleResumed(
            lifecycleOwner?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == true,
            project.camera,
        )
        onDispose {
            lifecycleOwner?.lifecycle?.removeObserver(observer)
            motionController.dispose()
        }
    }

    fun importScreenshot(uri: Uri) {
        scope.launch {
            importing = true
            try {
                val loaded = withContext(Dispatchers.IO) {
                    ScreenshotLoader.load(context.contentResolver, uri)
                }
                val hash = runCatching {
                    withContext(Dispatchers.IO) { projectStore.persistScreenshot(loaded) }
                }.getOrNull()
                screenshot = loaded
                project = project.copy(mediaSha256 = hash)
                mediaAvailable = hash != null
                projectNotice = if (hash == null) {
                    "Screenshot loaded for this session, but local recovery could not save it."
                } else {
                    "Screenshot saved in this device's private project storage."
                }
                sceneView?.setScreenshot(loaded)
                snackbarHostState.showSnackbar(
                    if (hash == null) "Screenshot loaded locally; project recovery could not save the media."
                    else "Screenshot loaded and saved on this device",
                )
            } catch (_: Exception) {
                snackbarHostState.showSnackbar("Couldn't open that image. Choose a readable PNG or JPEG.")
            } finally {
                importing = false
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) importScreenshot(uri)
    }

    fun importDevice(manifestUri: Uri, glbUri: Uri) {
        scope.launch {
            importingDevice = true
            try {
                val definition = withContext(Dispatchers.IO) {
                    val manifestInput = context.contentResolver.openInputStream(manifestUri)
                        ?: error("Could not open the selected device manifest.")
                    val manifestJson = deviceStore.readManifest(manifestInput)
                    val glbInput = context.contentResolver.openInputStream(glbUri)
                        ?: error("Could not open the selected GLB file.")
                    deviceStore.persist(manifestJson, glbInput)
                }
                importedDevices = deviceCatalog.register(definition).imported
                project = project.copy(deviceId = definition.id)
                projectNotice = "Device \"${definition.displayName}\" imported and saved in this device's private storage."
                snackbarHostState.showSnackbar("Device imported: ${definition.displayName}")
            } catch (error: Exception) {
                snackbarHostState.showSnackbar(error.message ?: "Couldn't import that device asset.")
            } finally {
                importingDevice = false
            }
        }
    }

    val deviceManifestPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val glbUri = pendingDeviceGlbUri
        pendingDeviceGlbUri = null
        if (uri != null && glbUri != null) importDevice(uri, glbUri)
    }

    val deviceGlbPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            pendingDeviceGlbUri = uri
            deviceManifestPicker.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
        }
    }

    fun removeImportedDevice(id: String) {
        scope.launch {
            removingDevice = true
            try {
                val removed = withContext(Dispatchers.IO) { deviceStore.delete(id) }
                importedDevices = deviceCatalog.remove(id).imported
                if (project.deviceId == id) {
                    project = project.copy(deviceId = DeviceLibrary.DEFAULT_DEVICE_ID)
                }
                projectNotice = if (removed) {
                    "Imported device removed from this device's storage."
                } else {
                    "Imported device was not in local storage; it was removed from this session."
                }
            } catch (error: Exception) {
                snackbarHostState.showSnackbar(error.message ?: "Couldn't remove that device.")
            } finally {
                removingDevice = false
            }
        }
    }

    LaunchedEffect(sharedImageUri, projectLoaded) {
        val uri = sharedImageUri
        if (projectLoaded && uri != null) {
            onSharedImageHandled()
            importScreenshot(uri)
        }
    }

    fun applyRestored(restored: ProjectRestoreResult) {
        project = restored.document
        projectReadOnly = restored.readOnly
        projectNotice = restored.statusMessage
        val restoredScreenshot = restored.screenshot
        if (restoredScreenshot != null) {
            screenshot = restoredScreenshot
            mediaAvailable = true
        } else {
            mediaAvailable = false
        }
        lastCommittedProject = restored.document
        projectHistory.clear()
        historyStamp++
        projectLoaded = true
    }

    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri: Uri? ->
        if (uri != null) {
            val frame = project.exportFrame
            val view = sceneView
            if (view == null) {
                scope.launch { snackbarHostState.showSnackbar("The preview is still starting. Try export again.") }
            } else {
                exporting = true
                view.renderPng(
                    frame.width,
                    frame.height,
                    transparentBackground = transparentPng,
                ) { result ->
                    result.onSuccess { bitmap ->
                        scope.launch {
                            val saved = withContext(Dispatchers.IO) {
                                runCatching {
                                    val output = context.contentResolver.openOutputStream(uri, "w")
                                        ?: error("Could not create the selected file.")
                                    output.use { stream ->
                                        check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream)) {
                                            "PNG encoding failed."
                                        }
                                    }
                                }.isSuccess
                            }
                            bitmap.recycle()
                            exporting = false
                            snackbarHostState.showSnackbar(
                                if (saved) "Saved ${frame.dimensionsLabel} PNG" else "Couldn't save the PNG. Choose another location and retry.",
                            )
                        }
                    }.onFailure {
                        exporting = false
                        scope.launch { snackbarHostState.showSnackbar(it.message ?: "PNG export failed. Try again.") }
                    }
                }
            }
        }
    }

    LaunchedEffect(projectStore) {
        applyRestored(withContext(Dispatchers.IO) { projectStore.load() })
        importedDevices = withContext(Dispatchers.IO) {
            runCatching { deviceStore.loadAll() }.getOrDefault(emptyList())
        }
    }

    fun importProjectArchive(uri: Uri) {
        scope.launch {
            importingProject = true
            try {
                val decoded = withContext(Dispatchers.IO) {
                    ProjectArchiveCodec.decode(readBoundedArchiveBytes(context, uri))
                }
                withContext(Dispatchers.IO) {
                    projectStore.importDocument(decoded.projectJson, decoded.mediaBytes)
                }
                applyRestored(withContext(Dispatchers.IO) { projectStore.load() })
                projectNotice = "Project imported from the archive and saved on this device."
                snackbarHostState.showSnackbar("Project imported and saved on this device")
            } catch (error: Exception) {
                snackbarHostState.showSnackbar(error.message ?: "Couldn't import that project archive.")
            } finally {
                importingProject = false
            }
        }
    }

    fun importRecording(uri: Uri) {
        scope.launch {
            importingRecording = true
            try {
                val (facts, hash) = withContext(Dispatchers.IO) {
                    val bytes = readBoundedVideoBytes(context, uri)
                    val loaded = VideoClipLoader.load(context, uri)
                    loaded to projectStore.persistVideo(bytes)
                }
                project = project.copy(
                    videoSha256 = hash,
                    videoTrim = VideoTrimTimeline(sourceDurationUs = facts.durationUs),
                )
                projectNotice = "Recording saved in this device's private project storage; trim it below."
                snackbarHostState.showSnackbar("Recording imported and saved on this device")
            } catch (error: Exception) {
                snackbarHostState.showSnackbar(error.message ?: "Couldn't import that recording.")
            } finally {
                importingRecording = false
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { videoPlayer?.release() }
            videoPlayer = null
            sceneView?.stopVideo()
        }
    }

    fun toggleOnScreenVideo(enabled: Boolean) {
        if (!enabled) {
            stopOnScreenVideo()
            return
        }
        val trim = project.videoTrim
        val hash = project.videoSha256
        val path = if (hash != null) projectStore.videoPath(hash) else null
        if (trim == null || path == null || !path.isFile) {
            scope.launch { snackbarHostState.showSnackbar("Reimport the recording to preview it on the screen.") }
            return
        }
        stopOnScreenVideo()
        val player = android.media.MediaPlayer()
        videoPlayer = player
        videoOnScreen = true
        player.setVolume(0f, 0f)
        player.setOnErrorListener { _, _, _ ->
            stopOnScreenVideo()
            true
        }
        sceneView?.setOnVideoDetached {
            if (videoPlayer === player) stopOnScreenVideo()
        }
        sceneView?.startVideo { surface ->
            runCatching {
                player.setDataSource(path.absolutePath)
                player.setSurface(surface)
                player.isLooping = true
                player.prepare()
                player.seekTo((trim.startUs / 1_000L).toInt())
                player.start()
            }.onFailure {
                stopOnScreenVideo()
                scope.launch { snackbarHostState.showSnackbar("Video preview failed: ${it.message ?: "unknown error"}") }
            }
        }
    }

    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) importRecording(uri)
    }

    val projectImportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) pendingProjectImport = uri
    }

    val projectExportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                exportingProject = true
                try {
                    val archive = withContext(Dispatchers.IO) {
                        val inputs = projectStore.archiveInputs()
                        ProjectArchiveCodec.encode(inputs.projectJson, inputs.mediaBytes)
                    }
                    val saved = withContext(Dispatchers.IO) {
                        runCatching {
                            context.contentResolver.openOutputStream(uri, "w")?.use { it.write(archive) }
                                ?: error("Could not create the selected file.")
                        }.isSuccess
                    }
                    snackbarHostState.showSnackbar(
                        if (saved) "Project archive saved" else "Couldn't save the project archive. Choose another location and retry.",
                    )
                } catch (error: Exception) {
                    snackbarHostState.showSnackbar(error.message ?: "Project export failed. Try again.")
                } finally {
                    exportingProject = false
                }
            }
        }
    }

    LaunchedEffect(projectLoaded, projectReadOnly) {
        if (projectLoaded && !projectReadOnly) {
            snapshotFlow { project }.collect {
                delay(600L)
                val latest = project
                val committed = lastCommittedProject
                if (committed != null && committed != latest) {
                    projectHistory.pushUndo(committed)
                    historyStamp++
                }
                lastCommittedProject = latest
                runCatching { withContext(Dispatchers.IO) { projectStore.save(latest) } }
                    .onFailure { projectNotice = "Local project save failed. Free device storage and try again." }
            }
        }
    }

    LaunchedEffect(project.motionEnabled) {
        motionController.setEnabled(project.motionEnabled, project.camera)
    }
    LaunchedEffect(camera, sceneView) {
        sceneView?.setCamera(camera)
    }
    LaunchedEffect(device, sceneView) {
        sceneView?.setDevice(device)
    }
    LaunchedEffect(project.exportFrame, sceneView) {
        sceneView?.requestRender()
    }
    LaunchedEffect(screenshot, sceneView) {
        sceneView?.setScreenshot(screenshot)
    }
    LaunchedEffect(settings, sceneView) {
        sceneView?.setStudioSettings(settings)
    }
    LaunchedEffect(activePanel) {
        panelScroll.scrollTo(0)
    }

    LaunchedEffect(isRecording) {
        if (isRecording) {
            while (isRecording) {
                delay(RECORD_INTERVAL_US / 1_000L)
                if (!isRecording) break
                val start = recordingStartElapsedNanos ?: break
                val elapsedUs = ((SystemClock.elapsedRealtimeNanos() - start).coerceAtLeast(0L) / 1_000L)
                val elapsedBucketUs = (elapsedUs / RECORD_INTERVAL_US) * RECORD_INTERVAL_US
                val remainingUs = CameraTimeline.MAX_DURATION_US - recordingStartPlayheadUs
                val lastBucketUs = ((remainingUs - 1L).coerceAtLeast(0L) / RECORD_INTERVAL_US) * RECORD_INTERVAL_US
                if (elapsedBucketUs > lastBucketUs) {
                    project = project.copy(playheadUs = CameraTimeline.MAX_DURATION_US)
                    isRecording = false
                    recordingStartElapsedNanos = null
                    projectNotice = "Recording reached the end of the 60-second timeline."
                    break
                }
                if (elapsedBucketUs > 0L) {
                    val sampleTimeUs = recordingStartPlayheadUs + elapsedBucketUs
                    val previousCamera = project.timeline.keyframes.lastOrNull { it.timeUs <= sampleTimeUs }?.camera
                    if (previousCamera != project.camera) {
                        try {
                            project = project.copy(
                                playheadUs = sampleTimeUs,
                                timeline = project.timeline.upsert(sampleTimeUs, project.camera),
                            )
                        } catch (_: IllegalArgumentException) {
                            isRecording = false
                            recordingStartElapsedNanos = null
                            projectNotice = "Recording stopped at the keyframe limit."
                        }
                    } else {
                        project = project.copy(playheadUs = sampleTimeUs)
                    }
                }
            }
        }
    }

    BackHandler(enabled = activePanel != null) { activePanel = null }

    Surface(color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier
                            .clickable {
                                renameDraft = project.title
                                renamingProject = true
                            }
                            .semantics { contentDescription = "Rename project ${project.title}" },
                    ) {
                        Text("AndroidMocks", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
                        Text("OFFLINE MOCKUP STUDIO", fontSize = 9.sp, letterSpacing = 1.4.sp, color = MaterialTheme.colorScheme.primary)
                        Text(
                            project.title,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.72f),
                            maxLines = 1,
                        )
                    }
                    // historyStamp is read so the enabled flags recompose when the stacks change.
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        TextButton(
                            onClick = ::undoProjectEdit,
                            enabled = projectHistory.canUndo && historyStamp >= 0,
                        ) { Text("Undo") }
                        TextButton(
                            onClick = ::redoProjectEdit,
                            enabled = projectHistory.canRedo && historyStamp >= 0,
                        ) { Text("Redo") }
                        TextButton(onClick = {
                            project = project.copy(camera = CameraState.DEFAULT)
                            motionController.setManualCamera(CameraState.DEFAULT)
                        }) {
                            Text("Reset view")
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        enabled = !importing,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        if (importing) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(if (importing) "Loading…" else "Import screenshot")
                    }
                    Button(
                        onClick = {
                            val frame = project.exportFrame
                            exportPicker.launch("AndroidMocks-${frame.width}x${frame.height}.png")
                        },
                        enabled = !exporting && sceneView != null,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(if (exporting) "Rendering…" else "Export 1080p PNG")
                    }
                }

                if (!projectLoaded) {
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Restoring local project…", fontSize = 11.sp)
                    }
                }
                projectNotice?.let { notice ->
                    Text(notice, fontSize = 11.sp, maxLines = 2, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(top = 4.dp))
                }
                if (projectReadOnly) {
                    Text("This project is read-only to protect its original data.", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                }
                if (projectLoaded && project.mediaSha256 != null && !mediaAvailable) {
                    Text("Project screenshot unavailable · reimport it to restore the preview", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                }

                Spacer(Modifier.height(10.dp))
                Card(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "DRAG TO ORBIT · PINCH TO ZOOM",
                            fontSize = 9.sp,
                            letterSpacing = 0.9.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                        )
                        val frameAspect = project.exportFrame.aspectRatio
                        BoxWithConstraints(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            contentAlignment = Alignment.Center,
                        ) {
                            val previewWidth = minOf(maxWidth.value, maxHeight.value * frameAspect).dp
                            val previewHeight = (previewWidth.value / frameAspect).dp
                            AndroidView(
                                factory = { viewContext ->
                                    MockupGLSurfaceView(viewContext, screenshot, device).also { view ->
                                        view.id = com.androidmocks.studio.R.id.mockup_preview
                                        view.contentDescription = "3D device preview. Drag to orbit and pinch to zoom."
                                        view.setOnCameraGestureListener(::handlePreviewGesture)
                                        sceneView = view
                                        onSurfaceReady(view)
                                    }
                                },
                                modifier = Modifier.size(previewWidth, previewHeight),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = if (screenshot === initialFixture) "SYNTHETIC UV FIXTURE · A / B / C / D" else "SCREENSHOT PREVIEW",
                                fontSize = 10.sp,
                                letterSpacing = 0.2.sp,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                            )
                            Text(
                                text = "FOCUS PLANE · ${formatMeters(settings.focusDistanceMeters)} m",
                                fontSize = 10.sp,
                                letterSpacing = 0.2.sp,
                                color = MaterialTheme.colorScheme.secondary,
                                maxLines = 1,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StudioPanel.values().forEach { panel ->
                        ControlTab(
                            label = panel.label,
                            selected = activePanel == panel,
                            onClick = { activePanel = if (activePanel == panel) null else panel },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
            }

            activePanel?.let { panel ->
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = PANEL_BOTTOM_CLEARANCE)
                        .fillMaxWidth()
                        .height(CONTROL_PANEL_HEIGHT),
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 3.dp,
                    shadowElevation = 12.dp,
                ) {
                    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = panel.title,
                                fontSize = 11.sp,
                                letterSpacing = 1.4.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            TextButton(onClick = { activePanel = null }) {
                                Text("Close", fontSize = 12.sp)
                            }
                        }
                        Column(
                            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(panelScroll),
                        ) {
                            when (panel) {
                                StudioPanel.PHONE -> {
                SectionTitle("TEMPLATES")
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            val template = project.copy(
                                deviceId = "built-in-tall-frame",
                                camera = CameraPosePreset.HERO.applyTo(project.camera),
                                exportFrame = ExportFrame.PORTRAIT_9_16,
                                settings = project.settings.copy(background = BackgroundPreset.MIDNIGHT),
                            )
                            project = template
                            motionController.setManualCamera(template.camera)
                            projectNotice = "Template applied: product demo pose, 9:16 frame, Midnight backdrop."
                        },
                        enabled = !isRecording,
                        modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                    ) { Text("Product demo") }
                    OutlinedButton(
                        onClick = {
                            val template = project.copy(
                                deviceId = DeviceLibrary.DEFAULT_DEVICE_ID,
                                camera = CameraPosePreset.TABLETOP.applyTo(project.camera),
                                exportFrame = ExportFrame.PORTRAIT_4_5,
                                settings = project.settings.copy(background = BackgroundPreset.SOFT_WHITE),
                            )
                            project = template
                            motionController.setManualCamera(template.camera)
                            projectNotice = "Template applied: tabletop pose, 4:5 frame, Soft White backdrop."
                        },
                        enabled = !isRecording,
                        modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                    ) { Text("Tabletop") }
                }

                SectionTitle("DEVICE")
                deviceCatalog.all().toList().chunked(2).forEach { options ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        options.forEach { option ->
                            DeviceTile(
                                device = option,
                                selected = option.id == project.deviceId,
                                onClick = { project = project.copy(deviceId = option.id) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (options.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                OutlinedButton(
                    onClick = {
                        deviceGlbPicker.launch(arrayOf("model/gltf-binary", "application/octet-stream"))
                    },
                    enabled = !importingDevice,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .heightIn(min = 44.dp)
                        .semantics { contentDescription = "Import device from a GLB file and its manifest" },
                ) {
                    if (importingDevice) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (importingDevice) "Validating device…" else "Import device (GLB + manifest)")
                }
                Text(
                    (if (device.imported) "Imported device · " else "Original unbranded geometry · ") +
                        "${(device.dimensions.widthMeters * 1000).toInt()} × " +
                        "${(device.dimensions.heightMeters * 1000).toInt()} × " +
                        "${(device.dimensions.depthMeters * 1000).toInt()} mm",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                    modifier = Modifier.padding(top = 6.dp),
                )
                if (device.imported) {
                    TextButton(
                        onClick = { devicePendingRemoval = device },
                        enabled = !removingDevice && !importingDevice,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 40.dp)
                            .semantics { contentDescription = "Remove the selected imported device" },
                    ) {
                        if (removingDevice) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text("Remove imported device")
                    }
                }

                }
                StudioPanel.POSE -> {
                    SectionTitle("CAMERA")
                    Spacer(Modifier.height(8.dp))
                CameraPosePreset.values().toList().chunked(3).forEach { presets ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        presets.forEach { preset ->
                            AnglePresetTile(
                                preset = preset,
                                selected = preset.matches(camera),
                                onClick = {
                                    val updated = preset.applyTo(camera)
                                    project = project.copy(camera = updated)
                                    motionController.setManualCamera(updated)
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                StudioSlider(
                    label = "Orbit horizontal", valueText = "${camera.yawDegrees.toInt()}°", value = camera.yawDegrees,
                    range = -180f..180f,
                    onValueChange = { value ->
                        val updated = camera.withYaw(value)
                        project = project.copy(camera = updated)
                        motionController.setManualCamera(updated)
                    },
                )
                StudioSlider(
                    label = "Orbit vertical", valueText = "${camera.pitchDegrees.toInt()}°", value = camera.pitchDegrees,
                    range = -32f..32f,
                    onValueChange = { value ->
                        val updated = camera.withPitch(value)
                        project = project.copy(camera = updated)
                        motionController.setManualCamera(updated)
                    },
                )
                StudioSlider(
                    label = "Zoom", valueText = "${(camera.zoom * 100).toInt()}%", value = camera.zoom, range = 0f..1f,
                    onValueChange = { value ->
                        val updated = camera.withZoom(value)
                        project = project.copy(camera = updated)
                        motionController.setManualCamera(updated)
                    },
                )

                }
                StudioPanel.MOTION -> {
                    SectionTitle("MOTION")
                    Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Motion posing", color = MaterialTheme.colorScheme.onBackground)
                        Text("Optional rotation-vector sensor", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                    }
                    Switch(
                        checked = motionEnabled,
                        onCheckedChange = { enabled -> project = project.copy(motionEnabled = enabled) },
                        modifier = Modifier.semantics { contentDescription = "Motion posing" },
                    )
                }
                Text(motionStatus, fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
                OutlinedButton(
                    onClick = { motionController.recenter(camera) },
                    enabled = motionEnabled,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text("Recenter motion") }

                Spacer(Modifier.height(12.dp))
                SectionTitle("CAMERA TIMELINE")
                StudioSlider(
                    label = "Playhead", valueText = formatTime(playheadUs),
                    value = playheadUs / 1_000_000f, range = 0f..(CameraTimeline.MAX_DURATION_US / 1_000_000f),
                    enabled = !isRecording,
                    onValueChange = { seconds ->
                        val requestedUs = (seconds * 1_000_000f).toLong().coerceIn(0L, CameraTimeline.MAX_DURATION_US)
                        val snappedUs = timeline.keyframes
                            .minByOrNull { kotlin.math.abs(it.timeUs - requestedUs) }
                            ?.timeUs
                            ?.takeIf { kotlin.math.abs(it - requestedUs) <= RECORD_INTERVAL_US / 2L }
                        val timeUs = snappedUs ?: requestedUs
                        val sampled = if (timeline.keyframes.isEmpty()) camera else timeline.sampleAt(timeUs)
                        project = project.copy(playheadUs = timeUs, camera = sampled)
                        motionController.setManualCamera(sampled)
                    },
                )
                Text("${timeline.keyframes.size} keyframes · samples every 0.5 s while recording", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            runCatching { timeline.upsert(playheadUs, camera) }
                                .onSuccess { project = project.copy(timeline = it); projectNotice = "Keyframe saved at ${formatTime(playheadUs)}." }
                                .onFailure { projectNotice = it.message ?: "Keyframe could not be saved." }
                        },
                        enabled = !isRecording,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) { Text("Set keyframe") }
                    OutlinedButton(
                        onClick = {
                            nearestKeyframeUs?.let { timeUs ->
                                project = project.copy(timeline = timeline.removeAt(timeUs))
                                projectNotice = "Keyframe removed at ${formatTime(timeUs)}."
                            }
                        },
                        enabled = !isRecording && nearestKeyframeUs != null,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) { Text("Delete keyframe") }
                }
                Button(
                    onClick = {
                        if (isRecording) {
                            finishRecording("Camera keyframe recording stopped.")
                        } else {
                            runCatching { timeline.upsert(playheadUs, camera) }
                                .onSuccess { updated ->
                                    project = project.copy(timeline = updated)
                                    recordingStartElapsedNanos = SystemClock.elapsedRealtimeNanos()
                                    recordingStartPlayheadUs = playheadUs
                                    isRecording = true
                                    projectNotice = "Recording camera poses locally. Motion sensor is optional; manual controls remain available."
                                }
                                .onFailure { projectNotice = it.message ?: "Recording could not start." }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    shape = RoundedCornerShape(14.dp),
                ) { Text(if (isRecording) "Stop recording" else "Record motion") }
                Spacer(Modifier.height(12.dp))
                }
                StudioPanel.LOOK -> {
                    SectionTitle("LIGHTING")
                    Spacer(Modifier.height(8.dp))
                StudioSlider(
                    label = "Light intensity", valueText = "${(settings.lightIntensity * 100).toInt()}%", value = settings.lightIntensity,
                    range = StudioSettings.MIN_LIGHT_INTENSITY..StudioSettings.MAX_LIGHT_INTENSITY,
                    onValueChange = { project = project.copy(settings = settings.withLightIntensity(it)) },
                )
                StudioSlider(
                    label = "Light azimuth", valueText = "${settings.lightAzimuthDegrees.toInt()}°", value = settings.lightAzimuthDegrees,
                    range = StudioSettings.MIN_LIGHT_AZIMUTH_DEGREES..StudioSettings.MAX_LIGHT_AZIMUTH_DEGREES,
                    onValueChange = { project = project.copy(settings = settings.withLightAzimuth(it)) },
                )
                StudioSlider(
                    label = "Light elevation", valueText = "${settings.lightElevationDegrees.toInt()}°", value = settings.lightElevationDegrees,
                    range = StudioSettings.MIN_LIGHT_ELEVATION_DEGREES..StudioSettings.MAX_LIGHT_ELEVATION_DEGREES,
                    onValueChange = { project = project.copy(settings = settings.withLightElevation(it)) },
                )

                Spacer(Modifier.height(16.dp))
                SectionTitle("BACKGROUND")
                (listOf<BackgroundPreset?>(null) + BackgroundPreset.values().toList()).chunked(2).forEach { choices ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        choices.forEach { choice ->
                            if (choice == null) {
                                TransparentBackdropSwatch(
                                    selected = transparentPng,
                                    onClick = { transparentPng = !transparentPng },
                                    modifier = Modifier.weight(1f),
                                )
                            } else {
                                BackgroundSwatch(
                                    preset = choice,
                                    selected = !transparentPng && settings.background == choice,
                                    onClick = {
                                        transparentPng = false
                                        project = project.copy(settings = settings.copy(background = choice))
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        if (choices.size == 1) Spacer(Modifier.weight(1f))
                    }
                }

                Spacer(Modifier.height(16.dp))
                SectionTitle("DEPTH OF FIELD")
                StudioSlider(
                    label = "Focus distance", valueText = "${formatMeters(settings.focusDistanceMeters)} m", value = settings.focusDistanceMeters,
                    range = StudioSettings.MIN_FOCUS_DISTANCE_METERS..StudioSettings.MAX_FOCUS_DISTANCE_METERS,
                    onValueChange = { project = project.copy(settings = settings.withFocusDistanceMeters(it)) },
                )
                StudioSlider(
                    label = "Focus range", valueText = "${formatMeters(settings.blurRange)} m", value = settings.blurRange,
                    range = StudioSettings.MIN_BLUR_RANGE..StudioSettings.MAX_BLUR_RANGE,
                    onValueChange = { project = project.copy(settings = settings.withBlurRange(it)) },
                )
                StudioSlider(
                    label = "Blur amount", valueText = "${(settings.blurAmount * 100).toInt()}%", value = settings.blurAmount,
                    range = StudioSettings.MIN_BLUR_AMOUNT..StudioSettings.MAX_BLUR_AMOUNT,
                    onValueChange = { project = project.copy(settings = settings.withBlurAmount(it)) },
                )

                }
                StudioPanel.EXPORT -> {
                    SectionTitle("EXPORT FRAME")
                    Spacer(Modifier.height(8.dp))
                ExportFrame.values().toList().chunked(2).forEach { frames ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        frames.forEach { frame ->
                            ExportFrameTile(
                                frame = frame,
                                selected = project.exportFrame == frame,
                                onClick = { project = project.copy(exportFrame = frame) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (frames.size == 1) Spacer(Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Text(
                    "PNG output · ${project.exportFrame.dimensionsLabel} px",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                    modifier = Modifier.padding(top = 6.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Transparent PNG", color = MaterialTheme.colorScheme.onBackground)
                        Text("Clear pixels outside the device", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                    }
                    Switch(
                        checked = transparentPng,
                        onCheckedChange = { transparentPng = it },
                        modifier = Modifier.semantics { contentDescription = "Transparent PNG output" },
                    )
                }
                Spacer(Modifier.height(16.dp))
                SectionTitle("SCREEN RECORDING")
                val videoTrim = project.videoTrim
                OutlinedButton(
                    onClick = { videoPicker.launch(arrayOf("video/*")) },
                    enabled = !importingRecording,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .heightIn(min = 44.dp)
                        .semantics { contentDescription = "Import a screen recording for video output" },
                ) {
                    if (importingRecording) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (importingRecording) "Analyzing…" else "Import recording")
                }
                if (videoTrim != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Play on device screen", color = MaterialTheme.colorScheme.onBackground)
                            Text(
                                "Muted preview from the trim start; stills export keeps the screenshot",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                            )
                        }
                        Switch(
                            checked = videoOnScreen,
                            onCheckedChange = { enabled -> toggleOnScreenVideo(enabled) },
                            modifier = Modifier.semantics { contentDescription = "Play the recording on the device screen" },
                        )
                    }
                    StudioSlider(
                        label = "Trim start",
                        valueText = formatTime(videoTrim.startUs),
                        value = videoTrim.startUs / 1_000_000f,
                        range = 0f..(videoTrim.sourceDurationUs / 1_000_000f),
                        onValueChange = { seconds ->
                            project = project.copy(
                                videoTrim = videoTrim.withTrim(
                                    (seconds * 1_000_000f).toLong(),
                                    videoTrim.endUs,
                                ),
                            )
                        },
                    )
                    StudioSlider(
                        label = "Trim end",
                        valueText = formatTime(videoTrim.endUs),
                        value = videoTrim.endUs / 1_000_000f,
                        range = 0f..(videoTrim.sourceDurationUs / 1_000_000f),
                        onValueChange = { seconds ->
                            project = project.copy(
                                videoTrim = videoTrim.withTrim(
                                    videoTrim.startUs,
                                    (seconds * 1_000_000f).toLong(),
                                ),
                            )
                        },
                    )
                    Text(
                        "Trimmed length ${formatTime(videoTrim.trimmedDurationUs)} · " +
                            "${videoTrim.frameCount()} frames at ${videoTrim.exportFps} fps on export",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                Text(
                    "The recording is saved privately on this device and previews and video export arrive with the codec pipeline.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                    modifier = Modifier.padding(top = 4.dp),
                )

                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            projectExportPicker.launch("AndroidMocks-project.androidmocks")
                        },
                        enabled = !exportingProject,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                            .semantics { contentDescription = "Export the project as an archive" },
                    ) {
                        if (exportingProject) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(if (exportingProject) "Packing…" else "Export project")
                    }
                    OutlinedButton(
                        onClick = {
                            projectImportPicker.launch(arrayOf("application/zip", "application/octet-stream"))
                        },
                        enabled = !importingProject,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                            .semantics { contentDescription = "Import a project archive" },
                    ) {
                        if (importingProject) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(if (importingProject) "Importing…" else "Import project")
                    }
                }
                Text(
                    "Project export bundles this project and its saved screenshot into one archive; it contains your original media. Importing replaces the current project.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                    modifier = Modifier.padding(top = 6.dp),
                )
                Text(
                    "Project and imported screenshot are stored privately on this device. Export uses the system save sheet.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                                }
                            }
                        }
                    }
                }
            }
            if (renamingProject) {
                AlertDialog(
                    onDismissRequest = { renamingProject = false },
                    title = { Text("Rename project") },
                    text = {
                        OutlinedTextField(
                            value = renameDraft,
                            onValueChange = { renameDraft = it },
                            singleLine = true,
                            label = { Text("Project name") },
                            modifier = Modifier.semantics { contentDescription = "Project name" },
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            val cleaned = renameDraft.trim().take(120)
                            if (cleaned.isNotEmpty()) project = project.copy(title = cleaned)
                            renamingProject = false
                        }) { Text("Rename") }
                    },
                    dismissButton = {
                        TextButton(onClick = { renamingProject = false }) { Text("Cancel") }
                    },
                )
            }
            pendingProjectImport?.let { importUri ->
                AlertDialog(
                    onDismissRequest = { pendingProjectImport = null },
                    title = { Text("Import this project?") },
                    text = {
                        Text("Importing replaces the current local project and its saved screenshot. The previous revision is kept as a backup.")
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            pendingProjectImport = null
                            importProjectArchive(importUri)
                        }) { Text("Import") }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingProjectImport = null }) { Text("Cancel") }
                    },
                )
            }
            devicePendingRemoval?.let { deviceToRemove ->
                AlertDialog(
                    onDismissRequest = { devicePendingRemoval = null },
                    title = { Text("Remove \"${deviceToRemove.displayName}\"?") },
                    text = {
                        Text("This deletes the imported GLB and manifest from app-private storage. You can import it again later.")
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            val id = deviceToRemove.id
                            devicePendingRemoval = null
                            removeImportedDevice(id)
                        }) { Text("Remove") }
                    },
                    dismissButton = {
                        TextButton(onClick = { devicePendingRemoval = null }) { Text("Cancel") }
                    },
                )
            }
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = PANEL_BOTTOM_CLEARANCE),
            )
        }
    }
}

private fun formatMeters(value: Float): String = String.format(Locale.US, "%.2f", value)

private fun readBoundedArchiveBytes(context: android.content.Context, uri: Uri): ByteArray {
    val limit = ProjectArchiveCodec.MAX_TOTAL_BYTES
    val output = java.io.ByteArrayOutputStream()
    val input = context.contentResolver.openInputStream(uri)
        ?: throw IllegalArgumentException("Could not open the selected project archive.")
    input.use { stream ->
        val buffer = ByteArray(8192)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            output.write(buffer, 0, count)
            if (output.size() > limit) {
                throw IllegalArgumentException("The selected project archive exceeds the 64 MiB limit.")
            }
        }
    }
    return output.toByteArray()
}

private const val MAX_RECORDING_BYTES = 64 * 1024 * 1024

private fun readBoundedVideoBytes(context: android.content.Context, uri: Uri): ByteArray {
    val output = java.io.ByteArrayOutputStream()
    val input = context.contentResolver.openInputStream(uri)
        ?: throw IllegalArgumentException("Could not open the selected recording.")
    input.use { stream ->
        val buffer = ByteArray(8192)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            output.write(buffer, 0, count)
            if (output.size() > MAX_RECORDING_BYTES) {
                throw IllegalArgumentException("The recording exceeds the 64 MiB local storage limit.")
            }
        }
    }
    return output.toByteArray()
}

private fun formatTime(timeUs: Long): String {
    val totalSeconds = timeUs / 1_000_000L
    return String.format(Locale.US, "%02d:%02d", totalSeconds / 60L, totalSeconds % 60L)
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        text = title,
        fontSize = 12.sp,
        letterSpacing = 1.4.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun StudioSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean = true,
    onValueChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = MaterialTheme.colorScheme.onBackground)
            Text(valueText, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.72f))
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            valueRange = range,
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
}

@Composable
private fun AnglePresetTile(
    preset: CameraPosePreset,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    val tileBackground = if (selected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    }
    val outline = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
    }
    val bodyColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (selected) 0.72f else 0.45f)
    val screenColor = MaterialTheme.colorScheme.primary.copy(alpha = if (selected) 0.92f else 0.62f)
    val lensColor = MaterialTheme.colorScheme.background
    Column(
        modifier = modifier
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .clip(shape)
                .background(tileBackground)
                .border(width = if (selected) 2.dp else 1.dp, color = outline, shape = shape),
        ) {
            val yawRadians = Math.toRadians(preset.yawDegrees.toDouble())
            val facing = kotlin.math.cos(yawRadians).toFloat()
            val sideways = kotlin.math.sin(yawRadians).toFloat()
            val phoneHeight = size.height * 0.68f
            val phoneWidth = phoneHeight * 0.50f
            val centerPoint = center
            val top = centerPoint.y - phoneHeight / 2f
            val left = centerPoint.x - phoneWidth / 2f
            val corner = CornerRadius(phoneWidth * 0.18f)
            val depth = phoneWidth * 0.22f * kotlin.math.abs(sideways)
            val tilt = preset.pitchDegrees * 0.45f + if (preset == CameraPosePreset.TABLETOP) 8f else 0f
            rotate(degrees = tilt, pivot = centerPoint) {
                if (depth > 0.75f) {
                    val shift = if (sideways >= 0f) depth else -depth
                    drawRoundRect(
                        color = bodyColor.copy(alpha = 0.45f),
                        topLeft = Offset(left + shift, top),
                        size = Size(phoneWidth, phoneHeight),
                        cornerRadius = corner,
                    )
                }
                scale(
                    scaleX = kotlin.math.abs(facing).coerceIn(0.34f, 1f),
                    scaleY = 1f,
                    pivot = centerPoint,
                ) {
                    drawRoundRect(
                        color = bodyColor,
                        topLeft = Offset(left, top),
                        size = Size(phoneWidth, phoneHeight),
                        cornerRadius = corner,
                    )
                    if (facing >= 0f) {
                        val inset = phoneWidth * 0.08f
                        drawRoundRect(
                            color = screenColor,
                            topLeft = Offset(left + inset, top + inset * 1.5f),
                            size = Size(phoneWidth - inset * 2f, phoneHeight - inset * 3f),
                            cornerRadius = CornerRadius(phoneWidth * 0.10f),
                        )
                    } else {
                        val module = phoneWidth * 0.30f
                        val moduleLeft = left + phoneWidth * 0.10f
                        val moduleTop = top + phoneHeight * 0.08f
                        drawRoundRect(
                            color = bodyColor.copy(alpha = 0.85f),
                            topLeft = Offset(moduleLeft, moduleTop),
                            size = Size(module, module * 1.2f),
                            cornerRadius = CornerRadius(module * 0.26f),
                        )
                        listOf(
                            Offset(moduleLeft + module * 0.32f, moduleTop + module * 0.30f),
                            Offset(moduleLeft + module * 0.68f, moduleTop + module * 0.30f),
                            Offset(moduleLeft + module * 0.32f, moduleTop + module * 0.86f),
                        ).forEach { lensCenter ->
                            drawCircle(color = lensColor, radius = module * 0.15f, center = lensCenter)
                        }
                    }
                }
            }
        }
        Text(
            text = preset.label,
            fontSize = 11.sp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
            },
            modifier = Modifier.padding(top = 4.dp),
            maxLines = 1,
        )
    }
}

@Composable
private fun BackgroundSwatch(
    preset: BackgroundPreset,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    val brush = if (preset.isScene) {
        Brush.radialGradient(
            colors = listOf(
                Color(preset.red, preset.green, preset.blue, 1f),
                Color(preset.bottomRed, preset.bottomGreen, preset.bottomBlue, 1f),
            ),
            center = Offset(0.5f, 0.55f),
            radius = 520f,
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                Color(preset.red, preset.green, preset.blue, 1f),
                Color(preset.bottomRed, preset.bottomGreen, preset.bottomBlue, 1f),
            ),
        )
    }
    Column(
        modifier = modifier
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(shape)
                .background(brush)
                .border(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
                    },
                    shape = shape,
                ),
        )
        Text(
            text = preset.label,
            fontSize = 11.sp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
            },
            modifier = Modifier.padding(top = 4.dp),
            maxLines = 1,
        )
    }
}

@Composable
private fun DeviceTile(
    device: com.androidmocks.studio.device.DeviceDefinition,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    val tileBackground = if (selected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    }
    val outline = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
    }
    val bodyColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (selected) 0.72f else 0.45f)
    val screenColor = MaterialTheme.colorScheme.primary.copy(alpha = if (selected) 0.92f else 0.62f)
    Column(
        modifier = modifier
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 4.dp)
            .semantics { contentDescription = "Device ${device.displayName}" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp)
                .clip(shape)
                .background(tileBackground)
                .border(width = if (selected) 2.dp else 1.dp, color = outline, shape = shape),
        ) {
            val aspect = device.dimensions.widthMeters / device.dimensions.heightMeters
            val phoneHeight = size.height * 0.74f
            val phoneWidth = phoneHeight * aspect
            val topLeft = Offset(center.x - phoneWidth / 2f, center.y - phoneHeight / 2f)
            drawRoundRect(
                color = bodyColor,
                topLeft = topLeft,
                size = Size(phoneWidth, phoneHeight),
                cornerRadius = CornerRadius(phoneWidth * 0.16f),
            )
            val inset = phoneWidth * 0.06f
            val screenWidth = phoneWidth - inset * 2f
            val screenHeight = (screenWidth / device.screenAspect)
                .coerceAtMost(phoneHeight * 0.9f)
            drawRoundRect(
                color = screenColor,
                topLeft = Offset(topLeft.x + inset, topLeft.y + phoneHeight * 0.05f),
                size = Size(screenWidth, screenHeight),
                cornerRadius = CornerRadius(screenWidth * 0.08f),
            )
            if (device.imported) {
                drawCircle(
                    color = bodyColor,
                    radius = phoneWidth * 0.05f,
                    center = Offset(topLeft.x + phoneWidth * 0.16f, topLeft.y + phoneHeight * 0.02f),
                )
            }
        }
        Text(
            text = device.displayName,
            fontSize = 11.sp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
            },
            modifier = Modifier.padding(top = 4.dp),
            maxLines = 1,
        )
    }
}

@Composable
private fun ExportFrameTile(
    frame: ExportFrame,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    val tileBackground = if (selected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    }
    val outline = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
    }
    val frameColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (selected) 0.72f else 0.45f)
    val screenColor = MaterialTheme.colorScheme.primary.copy(alpha = if (selected) 0.92f else 0.62f)
    Column(
        modifier = modifier
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 4.dp)
            .semantics { contentDescription = "Export frame ${frame.label}" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp)
                .clip(shape)
                .background(tileBackground)
                .border(width = if (selected) 2.dp else 1.dp, color = outline, shape = shape),
        ) {
            val aspect = frame.aspectRatio.coerceIn(0.45f, 2.1f)
            var frameHeight = size.height * 0.72f
            var frameWidth = frameHeight * aspect
            if (frameWidth > size.width * 0.78f) {
                frameWidth = size.width * 0.78f
                frameHeight = frameWidth / aspect
            }
            val topLeft = Offset(center.x - frameWidth / 2f, center.y - frameHeight / 2f)
            drawRoundRect(
                color = frameColor,
                topLeft = topLeft,
                size = Size(frameWidth, frameHeight),
                cornerRadius = CornerRadius(frameWidth * 0.08f),
            )
            val inset = minOf(frameWidth, frameHeight) * 0.10f
            drawRoundRect(
                color = screenColor,
                topLeft = Offset(topLeft.x + inset, topLeft.y + inset),
                size = Size(frameWidth - inset * 2f, frameHeight - inset * 2f),
                cornerRadius = CornerRadius(inset * 0.8f),
            )
        }
        Text(
            text = frame.label,
            fontSize = 11.sp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
            },
            modifier = Modifier.padding(top = 4.dp),
            maxLines = 1,
        )
        Text(
            text = frame.dimensionsLabel,
            fontSize = 9.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
            maxLines = 1,
        )
    }
}

@Composable
private fun TransparentBackdropSwatch(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    val outline = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
    }
    Column(
        modifier = modifier
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 4.dp)
            .semantics { contentDescription = "Transparent background" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(shape)
                .background(Color(0xFF171A21))
                .border(width = if (selected) 2.dp else 1.dp, color = outline, shape = shape),
        ) {
            val cells = 6
            val cell = size.width / cells
            for (row in 0 until cells) {
                for (column in 0 until cells) {
                    if ((row + column) % 2 == 0) {
                        drawRect(
                            color = Color(0xFF333844),
                            topLeft = Offset(column * cell, row * cell),
                            size = Size(cell, size.height / cells),
                        )
                    }
                }
            }
        }
        Text(
            text = "Transparent",
            fontSize = 11.sp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
            },
            modifier = Modifier.padding(top = 4.dp),
            maxLines = 1,
        )
    }
}

@Composable
private fun ControlTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val background = if (selected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val foreground = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
    }
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(background)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = foreground,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}
