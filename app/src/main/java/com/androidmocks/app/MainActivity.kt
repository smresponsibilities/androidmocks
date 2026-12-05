package com.androidmocks.app

import android.os.Bundle
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.graphics.Bitmap
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import java.util.concurrent.Executors
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.view.MotionEvent
import android.view.Choreographer
import androidx.activity.ComponentActivity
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
import androidx.compose.ui.viewinterop.AndroidView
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
    private var photoTask: java.util.concurrent.Future<*>? = null
    private var photoGeneration = 0L
    private var photo: Bitmap? = null
    private var hasPhoto by mutableStateOf(false)
    private var importing by mutableStateOf(false)
    private var photoError by mutableStateOf(false)
    private var screenFit by mutableStateOf(ScreenFit.CONTAIN)
    private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val generation = ++photoGeneration
            photoTask?.cancel(true)
            importing = true
            photoError = false
            photoTask = photoWorker.submit {
                val result = try { PhotoImport.read(applicationContext,uri) }
                    catch (_: java.io.IOException) { null }
                    catch (_: RuntimeException) { null }
                runOnUiThread {
                    if (isDestroyed || generation != photoGeneration) result?.recycle()
                    else {
                        importing = false
                        if (result == null) photoError = true
                        else {
                            val previous = photo
                            photo = result
                            hasPhoto = true
                            studioViewport?.showPhoto(result,screenFit)
                            previous?.recycle()
                        }
                    }
                }
            }
        }
    }
    private val exportWorker = Executors.newSingleThreadExecutor()
    private val exportHandler = Handler(Looper.getMainLooper())
    private var exportBusy by mutableStateOf(false)
    private var exportMessage by mutableIntStateOf(0)
    private var exportGeneration = 0L
    private var pendingPng: ByteArray? = null
    private val saveDocument = registerForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val bytes = pendingPng
        pendingPng = null
        if (uri == null || bytes == null) {
            exportBusy = false
            exportMessage = if (uri == null) 0 else R.string.still_error
        } else {
            exportWorker.submit {
                val ok = runCatching { StillPng.writeDocument(applicationContext,uri,bytes) }.isSuccess
                runOnUiThread {
                    if (!isDestroyed) {
                        exportBusy = false
                        exportMessage = if (ok) R.string.still_saved else R.string.still_error
                    }
                }
            }
        }
    }

    private fun exportStill(transparent: Boolean, gallery: Boolean, aspect: StillAspect, longEdge: Int) {
        if (exportBusy || (gallery && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q)) return
        pauseMotion()
        exportBusy = true
        exportMessage = R.string.still_working
        val generation = ++exportGeneration
        val name = "AndroidMocks-${System.currentTimeMillis()}.png"
        val timeout = Runnable {
            if (!isDestroyed && generation == exportGeneration && exportBusy) {
                exportGeneration++
                exportBusy = false
                exportMessage = R.string.still_error
            }
        }
        val accepted = studioViewport?.captureStill(transparent,longEdge,aspect.size(longEdge)) { size, rgba ->
            exportHandler.removeCallbacks(timeout)
            if (!isDestroyed && generation == exportGeneration) exportWorker.submit {
                val bytes = runCatching { StillPng.encode(size,rgba) }.getOrNull()
                val gallerySaved = if (bytes != null && gallery && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                    runCatching { StillPng.writeGallery(applicationContext,name,bytes) }.isSuccess else false
                runOnUiThread {
                    if (!isDestroyed && generation == exportGeneration) {
                        if (bytes == null || gallery) {
                            exportBusy = false
                            exportMessage = if (gallerySaved) R.string.still_saved else R.string.still_error
                        } else {
                            pendingPng = bytes
                            try { saveDocument.launch(name) }
                            catch (_: RuntimeException) {
                                pendingPng = null
                                exportBusy = false
                                exportMessage = R.string.still_error
                            }
                        }
                    }
                }
            }
        } == true
        if (accepted) exportHandler.postDelayed(timeout,15000)
        else {
            exportBusy = false
            exportMessage = R.string.still_error
        }
    }

    private fun pickPhoto() = picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    private fun changeFit(mode: ScreenFit) {
        screenFit = mode
        studioViewport?.showPhoto(photo,mode)
    }
    private fun clearPhoto() {
        photoGeneration++
        photoTask?.cancel(true)
        importing = false
        photoError = false
        val previous = photo
        photo = null
        hasPhoto = false
        studioViewport?.showPhoto(null,screenFit)
        previous?.recycle()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val debug = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (debug && intent.getBooleanExtra("fixture_diagnostics", false)) {
            setContent { MaterialTheme { FoundationScreen(Scene()) { startActivity(Intent(this, FixtureActivity::class.java)) } } }
            return
        }
        restoreStudio(savedInstanceState)
        setContent { MaterialTheme { StudioScreen(editor, status, ::viewport, ::selectDevice, ::selectBackground, ::selectLighting, ::selectComposition, ::setContactShadows, ::selectFocus,
            ::resetCamera, { zoom(0.85) }, { zoom(1.18) }, ::undo, ::redo,
            hasPhoto, importing, photoError, screenFit, ::pickPhoto, ::clearPhoto, ::changeFit,
            exportBusy, exportMessage, ::exportStill,
            motionPreviewUs, motionPlaying, motionIndex, motionError, ::addMotionPose, ::selectMotionPose,
            ::replaceMotionPose, ::removeMotionPose, ::updateMotionSegment, ::appendMotionPreset,
            ::scrubMotion, ::toggleMotion, ::exitMotionPreview) } }
    }

    private fun viewport(): FixtureViewport = studioViewport ?: FixtureViewport(this).apply {
        statusListener = { status = it }
        studioTouch = { event -> touch.handle(event) }
        showStudioScene(displayScene())
        showPhoto(photo,screenFit)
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
        pauseMotion()
        motionPreviewUs = null
        val previous = editor.scene
        editor = editor.reduce(action)
        if (previous.motion != editor.scene.motion) {
            motionIndex = motionIndex.coerceIn(0,(editor.scene.motion?.keyframes?.lastIndex ?: 0))
        }
        studioViewport?.showStudioScene(editor.scene)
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
        motionStartNs = System.nanoTime()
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
    internal fun selectBackground(background: StudioBackground) =
        dispatch(EditorAction.Edit(editor.scene.copy(background = background)))
    internal fun selectLighting(lighting: StudioLighting) =
        dispatch(EditorAction.Edit(editor.scene.copy(lighting = lighting)))
    internal fun setContactShadows(enabled: Boolean) =
        dispatch(EditorAction.Edit(editor.scene.copy(contactShadows = enabled)))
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
    private fun currentRig() = editor.scene.studioRig ?: editor.scene.device.homeRig()
    private fun boundedRig(rig: CameraRig) = rig.copy(distanceMeters =
        rig.distanceMeters.coerceIn(editor.scene.device.minDistance, 2.0))

    private fun restoreStudio(saved: Bundle?) {
        val data = saved?.getDoubleArray("studio.rig") ?: return
        if (data.size != 9) return
        try {
            val device = StudioDevice.valueOf(saved.getString("studio.device") ?: return)
            val background = StudioBackground.valueOf(saved.getString("studio.background") ?: return)
            val rig = CameraRig(Vec3(data[0], data[1], data[2]), Rotation(data[3], data[4], data[5], data[6]),
                data[7], data[8])
            val lighting = StudioLighting.valueOf(saved.getString("studio.lighting") ?: StudioLighting.NEUTRAL.name)
            val motion = saved.getDoubleArray("studio.motion")?.let {
                runCatching { MotionTimeline.decode(it) }.getOrNull()
            }
            editor = EditorState.create(Scene(device = device, background = background, lighting = lighting,
                contactShadows = saved.getBoolean("studio.contactShadows",false),motion=motion,
                focus = StudioFocus.valueOf(saved.getString("studio.focus") ?: StudioFocus.OFF.name)).withStudioRig(rig))
            motionIndex = saved.getInt("studio.motionIndex",0).coerceIn(0,motion?.keyframes?.lastIndex ?: 0)
        } catch (_: IllegalArgumentException) { /* Invalid saved state retains defaults. */ }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val rig = currentRig()
        val q = rig.orientation
        outState.putDoubleArray("studio.rig", doubleArrayOf(rig.target.x, rig.target.y, rig.target.z,
            q.x, q.y, q.z, q.w, rig.distanceMeters, rig.verticalFovDegrees))
        outState.putString("studio.device", editor.scene.device.name)
        outState.putString("studio.background", editor.scene.background.name)
        outState.putString("studio.lighting", editor.scene.lighting.name)
        outState.putBoolean("studio.contactShadows", editor.scene.contactShadows)
        outState.putString("studio.focus",editor.scene.focus.name)
        editor.scene.motion?.let { outState.putDoubleArray("studio.motion",it.encode()) }
        outState.putInt("studio.motionIndex",motionIndex)
        super.onSaveInstanceState(outState)
    }
    override fun onStart() { super.onStart(); started = true; studioViewport?.setActive(true) }
    override fun onStop() { pauseMotion(); touch.cancel(); started = false; studioViewport?.setActive(false); super.onStop() }
    override fun onDestroy() {
        pauseMotion()
        photoGeneration++
        photoTask?.cancel(true)
        photoWorker.shutdownNow()
        exportGeneration++
        exportHandler.removeCallbacksAndMessages(null)
        pendingPng = null
        exportWorker.shutdownNow()
        studioViewport?.dispose(); studioViewport = null
        photo?.recycle(); photo = null
        super.onDestroy()
    }

    private inner class StudioTouch {
        private var id: Long? = null
        private var points = emptyMap<Int, Pair<Float, Float>>()
        fun cancel() { id?.let { dispatch(EditorAction.CancelGesture(it)) }; id = null; points = emptyMap() }
        private fun sample(e: MotionEvent, excluded: Int = -1) =
            (0 until e.pointerCount).filter { it != excluded }.associate { e.getPointerId(it) to (e.getX(it) to e.getY(it)) }
        fun handle(e: MotionEvent): Boolean {
            if (motionPreviewUs != null || exportBusy) return true
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cancel()
                    gestureId++
                    id = gestureId
                    dispatch(EditorAction.BeginGesture(gestureId))
                    points = sample(e)
                }
                MotionEvent.ACTION_POINTER_DOWN -> points = sample(e)
                MotionEvent.ACTION_POINTER_UP -> points = sample(e, e.actionIndex)
                MotionEvent.ACTION_MOVE -> {
                    val token = id ?: return true
                    val next = sample(e)
                    val common = points.keys.intersect(next.keys).sorted()
                    var rig = currentRig()
                    if (common.size == 1) {
                        val a = points.getValue(common[0]); val b = next.getValue(common[0])
                        rig = rig.orbit(-(b.first-a.first).toDouble()*0.45, -(b.second-a.second).toDouble()*0.45)
                    } else if (common.size >= 2) {
                        val a = points.getValue(common[0]); val b = points.getValue(common[1])
                        val c = next.getValue(common[0]); val d = next.getValue(common[1])
                        val old = hypot((a.first-b.first).toDouble(), (a.second-b.second).toDouble())
                        val span = hypot((c.first-d.first).toDouble(), (c.second-d.second).toDouble())
                        if (old > 2 && span > 2) rig = boundedRig(rig.dolly(old/span))
                        val scale = rig.distanceMeters / (studioViewport?.height ?: 1).coerceAtLeast(1)
                        rig = rig.pan(-((c.first+d.first-a.first-b.first)/2)*scale,
                            ((c.second+d.second-a.second-b.second)/2)*scale)
                    }
                    points = next
                    val nextScene = editor.scene.withStudioRig(rig)
                    dispatch(EditorAction.PreviewCamera(token, nextScene.camera, rig))
                }
                MotionEvent.ACTION_UP -> {
                    id?.let { dispatch(EditorAction.CommitGesture(it)) }
                    id = null; points = emptyMap(); studioViewport?.performClick()
                }
                MotionEvent.ACTION_CANCEL -> cancel()
            }
            return true
        }
    }
}

@Composable
private fun StudioScreen(state: EditorState, status: Int, viewport: () -> FixtureViewport,
    chooseDevice: (StudioDevice) -> Unit, chooseBackground: (StudioBackground) -> Unit,
    chooseLighting: (StudioLighting) -> Unit, chooseComposition: (StudioComposition) -> Unit,
    setContactShadows: (Boolean) -> Unit, chooseFocus: (StudioFocus) -> Unit,
    reset: () -> Unit, zoomIn: () -> Unit, zoomOut: () -> Unit, undo: () -> Unit, redo: () -> Unit,
    hasPhoto: Boolean, importing: Boolean, photoError: Boolean, fit: ScreenFit,
    pickPhoto: () -> Unit, clearPhoto: () -> Unit, changeFit: (ScreenFit) -> Unit,
    exportBusy: Boolean, exportMessage: Int, exportStill: (Boolean, Boolean, StillAspect, Int) -> Unit,
    motionTime: Long?, motionPlaying: Boolean, motionIndex: Int, motionError: Boolean,
    addPose: () -> Unit, selectPose: (Int) -> Unit, replacePose: () -> Unit, removePose: () -> Unit,
    updateSegment: (Long, Long, MotionEase) -> Unit, appendPreset: (StudioMotionPreset) -> Unit,
    scrubMotion: (Long) -> Unit, toggleMotion: () -> Unit, exitPreview: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var transparent by rememberSaveable { mutableStateOf(true) }
    var aspectName by rememberSaveable { mutableStateOf(StillAspect.MATCH.name) }
    val aspect = StillAspect.valueOf(aspectName)
    var longEdge by rememberSaveable { mutableIntStateOf(1440) }
    val tabs = listOf(R.string.studio_device, R.string.studio_camera, R.string.studio_background, R.string.studio_motion, R.string.studio_export)
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.safeDrawingPadding().fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.studio_title), style = MaterialTheme.typography.titleLarge)
                Row {
                    TextButton(onClick = { tab = 4 },enabled = !exportBusy) { Text(stringResource(R.string.studio_export)) }
                    TextButton(onClick = undo, enabled = state.canUndo) { Text(stringResource(R.string.studio_undo)) }
                    TextButton(onClick = redo, enabled = state.canRedo) { Text(stringResource(R.string.studio_redo)) }
                }
            }
            Text(stringResource(status), Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall)
            Box(Modifier.fillMaxWidth().weight(1f),contentAlignment = Alignment.Center) {
                val ratio = aspect.ratio
                AndroidView(factory = { viewport() },
                    modifier = if (ratio == null) Modifier.fillMaxSize() else Modifier.aspectRatio(ratio))
            }
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
                tabs.forEachIndexed { index, label ->
                    Tab(selected = tab == index, onClick = { tab = index }, text = { Text(stringResource(label), maxLines = 1) })
                }
            }
            val panelScroll = key(tab) { rememberScrollState() }
            Column(Modifier.fillMaxWidth().height(156.dp).verticalScroll(panelScroll).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                when (tab) {
                    0 -> {
                        val labels = listOf(R.string.studio_phone, R.string.studio_tablet, R.string.studio_slab)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StudioDevice.entries.forEachIndexed { i, device ->
                                FilterChip(selected = state.scene.device == device, onClick = { chooseDevice(device) },
                                    label = { Text(stringResource(labels[i])) })
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(onClick = pickPhoto, enabled = !importing) {
                                Text(stringResource(if (hasPhoto) R.string.photo_replace else R.string.photo_import))
                            }
                            if (hasPhoto) TextButton(onClick = clearPhoto) { Text(stringResource(R.string.photo_clear)) }
                        }
                        if (importing) Text(stringResource(R.string.photo_loading))
                        if (photoError) Text(stringResource(R.string.photo_error))
                        if (hasPhoto) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = fit == ScreenFit.CONTAIN, onClick = { changeFit(ScreenFit.CONTAIN) },
                                label = { Text(stringResource(R.string.photo_contain)) })
                            FilterChip(selected = fit == ScreenFit.COVER, onClick = { changeFit(ScreenFit.COVER) },
                                label = { Text(stringResource(R.string.photo_cover)) })
                        }
                    }
                    1 -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = zoomIn) { Text(stringResource(R.string.fixture_zoom_in)) }
                            TextButton(onClick = zoomOut) { Text(stringResource(R.string.fixture_zoom_out)) }
                            TextButton(onClick = reset) { Text(stringResource(R.string.fixture_reset)) }
                        }
                        val compositions = listOf(R.string.pose_front,R.string.pose_hero,R.string.pose_side,R.string.pose_detail)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StudioComposition.entries.forEachIndexed { index, preset ->
                                OutlinedButton(onClick = { chooseComposition(preset) }) { Text(stringResource(compositions[index])) }
                            }
                        }
                        Text(stringResource(R.string.studio_camera_help))
                        Text(stringResource(R.string.studio_focus),style = MaterialTheme.typography.labelMedium)
                        val focusLabels = listOf(R.string.focus_off,R.string.focus_subtle,R.string.focus_portrait)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StudioFocus.entries.forEachIndexed { i, mode ->
                                FilterChip(selected = state.scene.focus == mode,onClick = { chooseFocus(mode) },
                                    label = { Text(stringResource(focusLabels[i])) })
                            }
                        }
                    }
                    2 -> {
                        val labels = listOf(R.string.studio_charcoal, R.string.studio_ivory, R.string.studio_blue,
                            R.string.studio_black,R.string.studio_sage,R.string.studio_sand,
                            R.string.gradient_slate,R.string.gradient_amber,R.string.gradient_mint)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StudioBackground.entries.forEachIndexed { i, bg ->
                                FilterChip(selected = state.scene.background == bg, onClick = { chooseBackground(bg) },
                                    label = { Text(stringResource(labels[i])) })
                            }
                        }
                        Text(stringResource(R.string.studio_lighting),style = MaterialTheme.typography.labelMedium)
                        val lights = listOf(R.string.light_neutral,R.string.light_warm,R.string.light_edge)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StudioLighting.entries.forEachIndexed { index, light ->
                                FilterChip(selected = state.scene.lighting == light,onClick = { chooseLighting(light) },
                                    label = { Text(stringResource(lights[index])) })
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.studio_contact_shadows), Modifier.weight(1f))
                            Switch(checked = state.scene.contactShadows, onCheckedChange = setContactShadows)
                        }
                        Text(stringResource(R.string.studio_contact_shadows_help),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    3 -> MotionPanel(state.scene.motion,motionTime,motionPlaying,motionIndex,motionError,
                        !exportBusy,addPose,selectPose,replacePose,removePose,updateSegment,appendPreset,
                        scrubMotion,toggleMotion,exitPreview)
                    else -> {
                        Text(stringResource(R.string.still_aspect),style = MaterialTheme.typography.labelMedium)
                        val ratios = listOf(R.string.still_match,R.string.ratio_square,R.string.ratio_portrait,
                            R.string.ratio_classic,R.string.ratio_story,R.string.ratio_landscape,
                            R.string.ratio_classic_landscape,R.string.ratio_wide_portrait)
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StillAspect.entries.forEachIndexed { index, candidate ->
                                FilterChip(selected = aspect == candidate,enabled = !exportBusy,
                                    onClick = { aspectName = candidate.name },label = { Text(stringResource(ratios[index])) })
                            }
                        }
                        if (motionTime != null) Text(stringResource(R.string.motion_export_frame,motionTime/1_000_000.0))
                        Text(stringResource(R.string.still_resolution),style = MaterialTheme.typography.labelMedium)
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (edge in listOf(1080,1440,2048)) FilterChip(selected = longEdge == edge,
                                enabled = !exportBusy,onClick = { longEdge = edge },
                                label = { Text(stringResource(R.string.still_edge,edge)) })
                        }
                        val exact = aspect.size(longEdge)
                        if (exact != null) Text(stringResource(R.string.canvas_dimensions,exact.width,exact.height))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = transparent, onClick = { transparent = true },
                                label = { Text(stringResource(R.string.still_transparent)) })
                            FilterChip(selected = !transparent, onClick = { transparent = false },
                                label = { Text(stringResource(R.string.still_background)) })
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(onClick = { exportStill(transparent,false,aspect,longEdge) },
                                enabled = !exportBusy && status == R.string.fixture_ready) {
                                Text(stringResource(R.string.still_save))
                            }
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                TextButton(onClick = { exportStill(transparent,true,aspect,longEdge) },
                                    enabled = !exportBusy && status == R.string.fixture_ready) {
                                    Text(stringResource(R.string.still_gallery))
                                }
                            }
                        }
                        if (transparent && state.scene.focus != StudioFocus.OFF) {
                            Text(stringResource(R.string.focus_transparent_export_note),style = MaterialTheme.typography.bodySmall)
                        }
                        if (exportMessage != 0) Text(stringResource(exportMessage))
                    }
                }
            }
        }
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
