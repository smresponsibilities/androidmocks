package com.androidmocks.studio.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.androidmocks.studio.media.ScreenshotLoader
import com.androidmocks.studio.media.UvFixture
import com.androidmocks.studio.model.BackgroundPreset
import com.androidmocks.studio.model.CameraState
import com.androidmocks.studio.model.StudioSettings
import com.androidmocks.studio.render.MockupGLSurfaceView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val EXPORT_WIDTH = 1080
private const val EXPORT_HEIGHT = 1920

@Composable
fun MockupStudioScreen(onSurfaceReady: (MockupGLSurfaceView) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val initialFixture = remember { UvFixture.create() }
    var screenshot by remember { mutableStateOf(initialFixture) }
    var camera by remember { mutableStateOf(CameraState.DEFAULT) }
    var settings by remember { mutableStateOf(StudioSettings.DEFAULT) }
    var transparentPng by remember { mutableStateOf(false) }
    var sceneView by remember { mutableStateOf<MockupGLSurfaceView?>(null) }
    var importing by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                importing = true
                try {
                    val loaded = withContext(Dispatchers.IO) {
                        ScreenshotLoader.load(context.contentResolver, uri)
                    }
                    screenshot = loaded
                    sceneView?.setScreenshot(loaded)
                    snackbarHostState.showSnackbar("Screenshot loaded on this device")
                } catch (_: Exception) {
                    snackbarHostState.showSnackbar("Couldn't open that image. Choose a readable PNG or JPEG.")
                } finally {
                    importing = false
                }
            }
        }
    }

    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri: Uri? ->
        if (uri != null) {
            val view = sceneView
            if (view == null) {
                scope.launch { snackbarHostState.showSnackbar("The preview is still starting. Try export again.") }
            } else {
                exporting = true
                view.renderPng(
                    EXPORT_WIDTH,
                    EXPORT_HEIGHT,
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
                                if (saved) "Saved 1080 × 1920 PNG" else "Couldn't save the PNG. Choose another location and retry.",
                            )
                        }
                    }.onFailure {
                        exporting = false
                        scope.launch {
                            snackbarHostState.showSnackbar(it.message ?: "PNG export failed. Try again.")
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(camera, sceneView) {
        sceneView?.setCamera(camera)
    }
    LaunchedEffect(screenshot, sceneView) {
        sceneView?.setScreenshot(screenshot)
    }
    LaunchedEffect(settings, sceneView) {
        sceneView?.setStudioSettings(settings)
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(
                            text = "AndroidMocks",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = "OFFLINE MOCKUP STUDIO",
                            fontSize = 10.sp,
                            letterSpacing = 1.4.sp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    TextButton(onClick = { camera = CameraState.DEFAULT }) {
                        Text("Reset view")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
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
                        onClick = { exportPicker.launch("AndroidMocks-1080p.png") },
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
                        Box(
                            modifier = Modifier.fillMaxWidth().height(340.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            AndroidView(
                                factory = { viewContext ->
                                    MockupGLSurfaceView(viewContext, screenshot).also { view ->
                                        view.id = com.androidmocks.studio.R.id.mockup_preview
                                        sceneView = view
                                        onSurfaceReady(view)
                                    }
                                },
                                modifier = Modifier.height(340.dp).aspectRatio(9f / 16f),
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
                    }
                }

                Spacer(Modifier.height(18.dp))
                Text(
                    text = "CAMERA",
                    fontSize = 12.sp,
                    letterSpacing = 1.4.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                StudioSlider(
                    label = "Orbit horizontal",
                    valueText = "${camera.yawDegrees.toInt()}°",
                    value = camera.yawDegrees,
                    range = -180f..180f,
                    onValueChange = { camera = camera.withYaw(it) },
                )
                StudioSlider(
                    label = "Orbit vertical",
                    valueText = "${camera.pitchDegrees.toInt()}°",
                    value = camera.pitchDegrees,
                    range = -32f..32f,
                    onValueChange = { camera = camera.withPitch(it) },
                )
                StudioSlider(
                    label = "Zoom",
                    valueText = "${(camera.zoom * 100).toInt()}%",
                    value = camera.zoom,
                    range = 0f..1f,
                    onValueChange = { camera = camera.withZoom(it) },
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "LIGHTING",
                    fontSize = 12.sp,
                    letterSpacing = 1.4.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                StudioSlider(
                    label = "Light intensity",
                    valueText = "${(settings.lightIntensity * 100).toInt()}%",
                    value = settings.lightIntensity,
                    range = StudioSettings.MIN_LIGHT_INTENSITY..StudioSettings.MAX_LIGHT_INTENSITY,
                    onValueChange = { settings = settings.withLightIntensity(it) },
                )
                StudioSlider(
                    label = "Light azimuth",
                    valueText = "${settings.lightAzimuthDegrees.toInt()}°",
                    value = settings.lightAzimuthDegrees,
                    range = StudioSettings.MIN_LIGHT_AZIMUTH_DEGREES..StudioSettings.MAX_LIGHT_AZIMUTH_DEGREES,
                    onValueChange = { settings = settings.withLightAzimuth(it) },
                )
                StudioSlider(
                    label = "Light elevation",
                    valueText = "${settings.lightElevationDegrees.toInt()}°",
                    value = settings.lightElevationDegrees,
                    range = StudioSettings.MIN_LIGHT_ELEVATION_DEGREES..StudioSettings.MAX_LIGHT_ELEVATION_DEGREES,
                    onValueChange = { settings = settings.withLightElevation(it) },
                )

                Spacer(Modifier.height(16.dp))
                Text(
                    text = "BACKGROUND",
                    fontSize = 12.sp,
                    letterSpacing = 1.4.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                BackgroundPreset.values().toList().chunked(2).forEach { presets ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        presets.forEach { preset ->
                            FilterChip(
                                selected = settings.background == preset,
                                onClick = { settings = settings.copy(background = preset) },
                                label = { Text(preset.label) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                Text(
                    text = "DEPTH OF FIELD",
                    fontSize = 12.sp,
                    letterSpacing = 1.4.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                StudioSlider(
                    label = "Focus distance",
                    valueText = "${formatMeters(settings.focusDistanceMeters)} m",
                    value = settings.focusDistanceMeters,
                    range = StudioSettings.MIN_FOCUS_DISTANCE_METERS..StudioSettings.MAX_FOCUS_DISTANCE_METERS,
                    onValueChange = { settings = settings.withFocusDistanceMeters(it) },
                )
                StudioSlider(
                    label = "Blur amount",
                    valueText = "${(settings.blurAmount * 100).toInt()}%",
                    value = settings.blurAmount,
                    range = StudioSettings.MIN_BLUR_AMOUNT..StudioSettings.MAX_BLUR_AMOUNT,
                    onValueChange = { settings = settings.withBlurAmount(it) },
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Transparent PNG", color = MaterialTheme.colorScheme.onBackground)
                        Text(
                            "Clear pixels outside the device",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                        )
                    }
                    Switch(
                        checked = transparentPng,
                        onCheckedChange = { transparentPng = it },
                        modifier = Modifier.semantics { contentDescription = "Transparent PNG output" },
                    )
                }

                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Processed locally. Export uses the system save sheet.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                    modifier = Modifier.padding(bottom = 20.dp),
                )
            }
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding(),
            )
        }
    }
}

private fun formatMeters(value: Float): String = String.format(java.util.Locale.US, "%.2f", value)

@Composable
private fun StudioSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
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
            valueRange = range,
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
}
