package com.androidmocks.app

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.androidmocks.model.RecordingSamples
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InterruptedIOException
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** At most one open decoder across Activities. No provider reads on this lane. */
internal object RecordingImportWorker {
    private val permit = Semaphore(1)
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r,"StudioRecordingFrame") }
    fun acquire() = permit.tryAcquire()
    fun release() = permit.release()
    fun execute(work: ()->Unit) = executor.execute(work)
}

/** A stalled provider may outlive its cancelled dialog but never owns the decoder.
 * One retry can use the other slot. Never queue URI grants behind stuck reads. */
private object RecordingProviderReads {
    private val workers=ThreadPoolExecutor(0,2,10L,TimeUnit.SECONDS,SynchronousQueue()) { work ->
        Thread(work,"StudioRecordingProvider").apply { isDaemon=true }
    }

    fun start(work: ()->Unit): Boolean = try {
        workers.execute(work)
        true
    } catch (_: RejectedExecutionException) { false }
}

internal class RecordingFrameController(
    private val context: Context,private val store: ProjectStore,
    private val apply: (String,ProjectStore.ImportedPhoto)->Unit,
) {
    data class Playing(val range: RecordingSamples.Loop,val frames: List<Bitmap>)

    data class Ui(
        val samples: RecordingSamples? = null,
        val preview: Bitmap? = null,
        val selected: Int = 0,
        val loading: Boolean = true,
        val saving: Boolean = false,
        val unavailable: Boolean = false,
        val workerBusy: Boolean = false,
        val inIndex: Int = 0,
        val outIndex: Int = 0,
        val preparingLoop: Boolean = false,
        val loopFailed: Boolean = false,
        val playing: Playing? = null,
    )

    var ui by mutableStateOf<Ui?>(null); private set
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var generation = 0L
    @Volatile private var loopGeneration = 0L
    private var ownsWorker = false // Main thread only.
    private var owner: String? = null
    private var source: RecordingFrameSource? = null // Idle/close and decode are serialized on the worker.

    fun open(projectId: String,uri: Uri) {
        if (uri.scheme != "content") return
        openStream(projectId) { requireNotNull(context.contentResolver.openInputStream(uri)) }
    }

    internal fun openStream(projectId: String,read: ()->InputStream) {
        if (ui != null) return
        owner=projectId
        val expected=++generation
        ui=Ui()
        val started=RecordingProviderReads.start {
            val prepared=runCatching {
                PreparedRecording.stage(context.cacheDir,{ generation==expected },read)
            }.getOrNull()
            main.post { attachPrepared(expected,prepared) }
        }
        if (!started) ui=Ui(loading=false,unavailable=true,workerBusy=true)
    }

    private fun attachPrepared(expected: Long,prepared: PreparedRecording?) {
        if (generation!=expected) {
            prepared?.let { runCatching { it.close() } }
            return
        }
        if (prepared==null) {
            ui=Ui(loading=false,unavailable=true)
            return
        }
        if (!RecordingImportWorker.acquire()) {
            runCatching { prepared.close() }
            ui=Ui(loading=false,unavailable=true,workerBusy=true)
            return
        }
        ownsWorker=true
        RecordingImportWorker.execute {
            val ready=runCatching {
                prepared.use {
                    val input=RecordingFrameSource.open(it) { generation==expected }
                    source=input
                    input.samples to input.preview(0) { generation==expected }
                }
            }.getOrNull()
            if (ready==null) {
                runCatching { source?.close() }
                source=null
            }
            main.post {
                if (generation!=expected) ready?.second?.recycle()
                else ui=if (ready==null) Ui(loading=false,unavailable=true)
                        else Ui(ready.first,ready.second,loading=false,outIndex=ready.first.count)
            }
        }
    }

    fun select(index: Int) {
        val shown = ui ?: return
        val samples = shown.samples ?: return
        if (shown.loading || shown.preparingLoop || shown.playing!=null || index !in 0 until samples.count) return
        if (index == shown.selected) {
            ui = shown.copy(unavailable=false)
            return
        }
        val expected = generation
        ui = shown.copy(loading=true,unavailable=false)
        RecordingImportWorker.execute {
            val bitmap = runCatching { requireNotNull(source).preview(index) { generation == expected } }.getOrNull()
            main.post {
                if (generation != expected) bitmap?.recycle()
                else ui = if (bitmap == null) shown.copy(loading=false,unavailable=true)
                          else shown.copy(preview=bitmap,selected=index,loading=false,unavailable=false)
            }
        }
    }

    fun useFrame() {
        val shown = ui ?: return
        val bitmap = shown.preview ?: return
        val id = owner ?: return
        if (shown.loading || shown.unavailable || shown.preparingLoop || shown.playing!=null) return
        val expected = generation
        ui = shown.copy(loading=true,saving=true)
        RecordingImportWorker.execute {
            val imported = runCatching {
                if (generation != expected) throw InterruptedIOException()
                val encoded = ByteArrayOutputStream().use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
                    it.toByteArray()
                }
                if (generation != expected) throw InterruptedIOException()
                store.importPhotoStream { encoded.inputStream() }.get()
            }.getOrNull()
            main.post {
                if (generation != expected) imported?.let(store::release)
                else if (imported == null) ui = shown.copy(loading=false,saving=false,unavailable=true)
                else {
                    dismiss()
                    apply(id,imported)
                }
            }
        }
    }

    fun setIn() = changeRange { it.copy(inIndex=it.selected) }
    fun setOut() = changeRange { it.copy(outIndex=it.selected) }
    fun resetTrim() = changeRange { it.copy(inIndex=0,outIndex=requireNotNull(it.samples).count) }

    private fun changeRange(change: (Ui)->Ui) {
        val shown = ui ?: return
        val samples = shown.samples ?: return
        if (shown.loading || shown.preparingLoop || shown.playing!=null || shown.unavailable) return
        val changed = change(shown)
        if (changed.inIndex in 0 until samples.count && changed.outIndex in (changed.inIndex+1)..samples.count)
            ui = changed.copy(loopFailed=false)
    }

    fun playLoop() {
        val shown = ui ?: return
        val samples = shown.samples ?: return
        if (shown.loading || shown.preparingLoop || shown.playing!=null) return
        val range = samples.loop(shown.inIndex,shown.outIndex)
        if (!range.canPreview) return
        val expected = generation
        val loopExpected = ++loopGeneration
        fun current() = generation == expected && loopGeneration == loopExpected
        ui = shown.copy(preparingLoop=true,loopFailed=false)
        RecordingImportWorker.execute {
            val frames = runCatching {
                requireNotNull(source).previewLoop(shown.inIndex,shown.outIndex,::current)
            }.getOrNull()
            main.post {
                if (!current()) frames?.forEach(Bitmap::recycle)
                else ui = shown.copy(loopFailed=frames==null,playing=frames?.let { Playing(range,it) })
            }
        }
    }

    fun stopLoop() {
        val shown = ui ?: return
        if (!shown.preparingLoop && shown.playing==null) return
        loopGeneration++
        // Compose can still reference a previously displayed frame until the
        // next draw; don't recycle published Bitmaps. Their owner is discarded.
        ui = shown.copy(preparingLoop=false,playing=null)
    }

    fun inspect(index: Int) {
        stopLoop()
        select(index)
    }

    fun dismiss() {
        if (ui == null) return
        generation++
        ui = null
        owner = null
        if (!ownsWorker) return
        ownsWorker = false
        RecordingImportWorker.execute {
            try { runCatching { source?.close() }; source = null }
            finally { RecordingImportWorker.release() }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecordingFrameDialog(controller: RecordingFrameController) {
    val state = controller.ui ?: return
    val samples = state.samples
    val playing = state.playing
    var offset by remember(playing) { mutableIntStateOf(0) }
    LaunchedEffect(playing) {
        if (playing==null) return@LaunchedEffect
        val started = withFrameNanos { it }
        while (true) withFrameNanos { now -> offset = playing.range.offsetAt((now-started)/1_000L) }
    }
    AlertDialog(
        onDismissRequest={ if(!state.saving) controller.dismiss() },
        title={ Text(stringResource(R.string.recording_title)) },
        text={ Column(Modifier.heightIn(max=370.dp).verticalScroll(rememberScrollState()),
            verticalArrangement=Arrangement.spacedBy(6.dp)) {
            if (state.loading || state.preparingLoop) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (state.preparingLoop) Text(stringResource(R.string.recording_preparing_loop),style=MaterialTheme.typography.bodySmall)
            val activeFrame = playing?.frames?.get(offset) ?: state.preview
            activeFrame?.let { frame ->
                Image(remember(frame){frame.asImageBitmap()},stringResource(R.string.recording_preview),
                    Modifier.fillMaxWidth().heightIn(min=115.dp,max=188.dp),contentScale=ContentScale.Fit)
            }
            if (samples != null) {
                val index = playing?.let { it.range.indices.first+offset } ?: state.selected
                val time = samples.timeAt(index)
                val editing = !state.loading && !state.preparingLoop && playing==null
                Text(stringResource(R.string.recording_time,time/1_000_000.0,index+1,samples.count))
                if (playing==null) {
                    var requested by remember(samples,state.selected) { mutableLongStateOf(time) }
                    Slider(value=requested.toFloat(),onValueChange={requested=it.toLong()},
                        onValueChangeFinished={controller.select(samples.indexAt(requested))},
                        valueRange=samples.firstUs.toFloat()..(samples.lastUs.toFloat()).coerceAtLeast(samples.firstUs.toFloat()+8f),
                        enabled=editing && samples.count>1)
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick={controller.select(state.selected-1)},
                            enabled=editing && state.selected>0,modifier=Modifier.weight(1f)) {
                            Text(stringResource(R.string.motion_previous_frame))
                        }
                        TextButton(onClick={controller.select(state.selected+1)},
                            enabled=editing && state.selected+1<samples.count,modifier=Modifier.weight(1f)) {
                            Text(stringResource(R.string.motion_next_frame))
                        }
                    }
                }
                if (samples.count>1) {
                    val range = samples.loop(state.inIndex,state.outIndex)
                    Text(pluralStringResource(R.plurals.recording_trim_summary,range.count,
                        range.startUs/1_000_000.0,range.endUs/1_000_000.0,range.count),
                        style=MaterialTheme.typography.labelLarge)
                    if (editing) {
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick=controller::setIn,enabled=!state.unavailable &&
                                state.selected!=state.inIndex && state.selected<state.outIndex) {
                                Text(stringResource(R.string.recording_set_in))
                            }
                            TextButton(onClick=controller::setOut,enabled=!state.unavailable &&
                                state.selected!=state.outIndex && state.selected>state.inIndex) {
                                Text(stringResource(R.string.recording_set_out))
                            }
                            TextButton(onClick=controller::resetTrim,enabled=!state.unavailable && (state.inIndex!=0 || state.outIndex!=samples.count)) {
                                Text(stringResource(R.string.recording_reset_trim))
                            }
                        }
                        if (range.canPreview) {
                            OutlinedButton(onClick=controller::playLoop) { Text(stringResource(R.string.recording_play_loop)) }
                        } else {
                            Text(stringResource(R.string.recording_loop_limits),style=MaterialTheme.typography.bodySmall)
                        }
                    } else if (state.preparingLoop || playing!=null) {
                        TextButton(onClick=controller::stopLoop) {
                            Text(stringResource(if (state.preparingLoop) R.string.recording_cancel_loop else R.string.recording_stop_loop))
                        }
                        if (playing!=null) TextButton(onClick={controller.inspect(index)}) {
                            Text(stringResource(R.string.recording_inspect_frame))
                        }
                    }
                }
            }
            if(state.loopFailed) Text(stringResource(R.string.recording_loop_failed),color=MaterialTheme.colorScheme.error)
            Text(stringResource(when {
                state.workerBusy -> R.string.recording_worker_busy
                state.unavailable -> R.string.recording_unavailable
                else -> R.string.recording_note
            }),
                color=if(state.unavailable) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        } },
        confirmButton={
            if(state.preview!=null && !state.unavailable && playing==null) {
                TextButton(onClick=controller::useFrame,enabled=!state.loading && !state.preparingLoop) {
                    Text(stringResource(R.string.recording_use_frame))
                }
            }
        },
        dismissButton={ TextButton(onClick=controller::dismiss,enabled=!state.saving) {
            Text(stringResource(android.R.string.cancel))
        } },
    )
}
