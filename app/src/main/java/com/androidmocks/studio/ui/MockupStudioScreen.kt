package com.androidmocks.studio.ui

import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.androidmocks.studio.data.LocalProjectStore
import com.androidmocks.studio.device.DeviceLibrary
import com.androidmocks.studio.media.ScreenshotLoader
import com.androidmocks.studio.media.UvFixture
import com.androidmocks.studio.model.BackgroundPreset
import com.androidmocks.studio.model.CameraPosePreset
import com.androidmocks.studio.model.CameraState
import com.androidmocks.studio.model.CameraTimeline
import com.androidmocks.studio.model.ExportFrame
import com.androidmocks.studio.model.ProjectDocument
import com.androidmocks.studio.model.StudioSettings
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

    val camera = project.camera
    val settings = project.settings
    val device = remember(project.deviceId) {
        DeviceLibrary.find(project.deviceId) ?: DeviceLibrary.defaultDevice()
    }
    val timeline = project.timeline
    val playheadUs = project.playheadUs
    val motionEnabled = project.motionEnabled
    val nearestKeyframeUs = timeline.keyframes
        .minByOrNull { kotlin.math.abs(it.timeUs - playheadUs) }
        ?.timeUs
        ?.takeIf { kotlin.math.abs(it - playheadUs) <= RECORD_INTERVAL_US / 2L }

    val motionController = remember(context) {
        RotationVectorMotionController(
            context = context,
            onCameraChanged = { sensorCamera -> project = project.copy(camera = sensorCamera) },
            onStatusChanged = { motionStatus = it },
        )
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

    DisposableEffect(motionController, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> motionController.setLifecycleResumed(true, project.camera)
                Lifecycle.Event.ON_PAUSE -> {
                    motionController.setLifecycleResumed(false, project.camera)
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

    LaunchedEffect(sharedImageUri, projectLoaded) {
        val uri = sharedImageUri
        if (projectLoaded && uri != null) {
            onSharedImageHandled()
            importScreenshot(uri)
        }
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
        val restored = withContext(Dispatchers.IO) { projectStore.load() }
        project = restored.document
        projectReadOnly = restored.readOnly
        projectNotice = restored.statusMessage
        if (restored.screenshot != null) {
            screenshot = restored.screenshot
            mediaAvailable = true
        } else {
            mediaAvailable = false
        }
        projectLoaded = true
    }

    LaunchedEffect(projectLoaded, projectReadOnly) {
        if (projectLoaded && !projectReadOnly) {
            snapshotFlow { project }.collect {
                delay(600L)
                val latest = project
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

    Surface(color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().height(64.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text("AndroidMocks", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
                        Text("OFFLINE MOCKUP STUDIO", fontSize = 10.sp, letterSpacing = 1.4.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    TextButton(onClick = {
                        project = project.copy(camera = CameraState.DEFAULT)
                        motionController.setManualCamera(CameraState.DEFAULT)
                    }) {
                        Text("Reset view")
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        enabled = !importing,
                        modifier = Modifier.weight(1f).height(50.dp),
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
                        modifier = Modifier.weight(1f).height(50.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(if (exporting) "Rendering…" else "Export 1080p PNG")
                    }
                }

                Spacer(Modifier.height(16.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val frameAspect = project.exportFrame.aspectRatio
                        BoxWithConstraints(
                            modifier = Modifier.fillMaxWidth().height(340.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            val previewWidth = minOf(maxWidth.value, maxHeight.value * frameAspect).dp
                            val previewHeight = (previewWidth.value / frameAspect).dp
                            AndroidView(
                                factory = { viewContext ->
                                    MockupGLSurfaceView(viewContext, screenshot, device).also { view ->
                                        view.id = com.androidmocks.studio.R.id.mockup_preview
                                        sceneView = view
                                        onSurfaceReady(view)
                                    }
                                },
                                modifier = Modifier.size(previewWidth, previewHeight),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = if (screenshot === initialFixture) "SYNTHETIC UV FIXTURE · A / B / C / D" else "SCREENSHOT PREVIEW",
                            fontSize = 11.sp,
                            letterSpacing = 0.6.sp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "FOCUS PLANE · ${formatMeters(settings.focusDistanceMeters)} m",
                            fontSize = 11.sp,
                            letterSpacing = 0.6.sp,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                        Text(
                            text = "${device.displayName.uppercase(Locale.US)} · ${(device.dimensions.widthMeters * 1000).toInt()} × ${(device.dimensions.heightMeters * 1000).toInt()} MM",
                            fontSize = 11.sp,
                            letterSpacing = 0.6.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                        )
                    }
                }

                if (!projectLoaded) {
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Restoring local project…", fontSize = 12.sp)
                    }
                }
                projectNotice?.let { notice ->
                    Text(notice, fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(top = 10.dp))
                }
                if (projectReadOnly) {
                    Text("This project is read-only to protect its original data.", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
                if (projectLoaded && project.mediaSha256 != null && !mediaAvailable) {
                    Text("Project screenshot unavailable · reimport it to restore the preview", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }

                Spacer(Modifier.height(18.dp))
                SectionTitle("DEVICE")
                DeviceLibrary.builtIns().toList().chunked(2).forEach { options ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        options.forEach { option ->
                            FilterChip(
                                selected = option.id == project.deviceId,
                                onClick = { project = project.copy(deviceId = option.id) },
                                label = { Text(option.displayName) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (options.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                Text(
                    "Original unbranded geometry · ${(device.dimensions.widthMeters * 1000).toInt()} × ${(device.dimensions.heightMeters * 1000).toInt()} × ${(device.dimensions.depthMeters * 1000).toInt()} mm",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                    modifier = Modifier.padding(top = 6.dp),
                )

                Spacer(Modifier.height(18.dp))
                SectionTitle("CAMERA")
                CameraPosePreset.values().toList().chunked(2).forEach { presets ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        presets.forEach { preset ->
                            FilterChip(
                                selected = preset.matches(camera),
                                onClick = {
                                    val updated = preset.applyTo(camera)
                                    project = project.copy(camera = updated)
                                    motionController.setManualCamera(updated)
                                },
                                label = { Text(preset.label) },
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

                Spacer(Modifier.height(10.dp))
                SectionTitle("MOTION")
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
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
                    modifier = Modifier.fillMaxWidth().height(48.dp),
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
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) { Text("Set keyframe") }
                    OutlinedButton(
                        onClick = {
                            nearestKeyframeUs?.let { timeUs ->
                                project = project.copy(timeline = timeline.removeAt(timeUs))
                                projectNotice = "Keyframe removed at ${formatTime(timeUs)}."
                            }
                        },
                        enabled = !isRecording && nearestKeyframeUs != null,
                        modifier = Modifier.weight(1f).height(48.dp),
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
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                ) { Text(if (isRecording) "Stop recording" else "Record motion") }

                Spacer(Modifier.height(18.dp))
                SectionTitle("LIGHTING")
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
                BackgroundPreset.values().toList().chunked(2).forEach { presets ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        presets.forEach { preset ->
                            FilterChip(
                                selected = settings.background == preset,
                                onClick = { project = project.copy(settings = settings.copy(background = preset)) },
                                label = { Text(preset.label) },
                                modifier = Modifier.weight(1f),
                            )
                        }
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
                    label = "Blur amount", valueText = "${(settings.blurAmount * 100).toInt()}%", value = settings.blurAmount,
                    range = StudioSettings.MIN_BLUR_AMOUNT..StudioSettings.MAX_BLUR_AMOUNT,
                    onValueChange = { project = project.copy(settings = settings.withBlurAmount(it)) },
                )

                Spacer(Modifier.height(16.dp))
                SectionTitle("EXPORT FRAME")
                ExportFrame.values().toList().chunked(2).forEach { frames ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        frames.forEach { frame ->
                            FilterChip(
                                selected = project.exportFrame == frame,
                                onClick = { project = project.copy(exportFrame = frame) },
                                label = { Text(frame.label) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (frames.size == 1) Spacer(Modifier.weight(1f))
                    }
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
                Spacer(Modifier.height(12.dp))
                Text(
                    "Project and imported screenshot are stored privately on this device. Export uses the system save sheet.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                    modifier = Modifier.padding(bottom = 20.dp),
                )
            }
            SnackbarHost(hostState = snackbarHostState, modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        }
    }
}

private fun formatMeters(value: Float): String = String.format(Locale.US, "%.2f", value)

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
