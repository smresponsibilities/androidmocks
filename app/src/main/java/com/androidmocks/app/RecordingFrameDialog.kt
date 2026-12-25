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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.androidmocks.model.RecordingSamples
import java.io.ByteArrayOutputStream
import java.io.InterruptedIOException
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore

/** At most one selected recording across Activities, including a cancel still
 * waiting for its provider/decoder. No receiver, media scan or persistent URI. */
internal object RecordingImportWorker {
    private val permit = Semaphore(1)
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r,"StudioRecordingFrame") }
    fun acquire() = permit.tryAcquire()
    fun release() = permit.release()
    fun execute(work: ()->Unit) = executor.execute(work)
}

internal class RecordingFrameController(
    private val context: Context,private val store: ProjectStore,
    private val apply: (String,ProjectStore.ImportedPhoto)->Unit,
) {
    data class Ui(
        val samples: RecordingSamples? = null,
        val preview: Bitmap? = null,
        val selected: Int = 0,
        val loading: Boolean = true,
        val saving: Boolean = false,
        val unavailable: Boolean = false,
    )

    var ui by mutableStateOf<Ui?>(null); private set
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var generation = 0L
    private var ownsWorker = false // Main thread only.
    private var owner: String? = null
    private var source: RecordingFrameSource? = null // Idle/close and decode are serialized on the worker.

    fun open(projectId: String,uri: Uri) {
        if (ui != null || uri.scheme != "content") return
        if (!RecordingImportWorker.acquire()) {
            ui = Ui(loading=false,unavailable=true)
            return
        }
        ownsWorker = true
        owner = projectId
        val expected = ++generation
        ui = Ui()
        RecordingImportWorker.execute {
            val ready = runCatching {
                val input = RecordingFrameSource.open(context.cacheDir,{ generation == expected }) {
                    requireNotNull(context.contentResolver.openInputStream(uri))
                }
                source = input
                input.samples to input.preview(0) { generation == expected }
            }.getOrNull()
            if (ready == null) {
                runCatching { source?.close() }
                source = null
            }
            main.post {
                if (generation != expected) ready?.second?.recycle()
                else ui = if (ready == null) Ui(loading=false,unavailable=true)
                          else Ui(ready.first,ready.second,loading=false)
            }
        }
    }

    fun select(index: Int) {
        val shown = ui ?: return
        val samples = shown.samples ?: return
        if (shown.loading || index !in 0 until samples.count) return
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
        if (shown.loading || shown.unavailable) return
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

@Composable
internal fun RecordingFrameDialog(controller: RecordingFrameController) {
    val state = controller.ui ?: return
    val samples = state.samples
    AlertDialog(
        onDismissRequest={ if(!state.saving) controller.dismiss() },
        title={ Text(stringResource(R.string.recording_title)) },
        text={ Column(Modifier.heightIn(max=370.dp).verticalScroll(rememberScrollState()),
            verticalArrangement=Arrangement.spacedBy(6.dp)) {
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.preview?.let { frame ->
                Image(remember(frame){frame.asImageBitmap()},stringResource(R.string.recording_preview),
                    Modifier.fillMaxWidth().heightIn(min=115.dp,max=188.dp),contentScale=ContentScale.Fit)
            }
            if (samples != null) {
                val time = samples.timeAt(state.selected)
                Text(stringResource(R.string.recording_time,time/1_000_000.0,state.selected+1,samples.count))
                var requested by remember(samples,state.selected) { mutableLongStateOf(time) }
                Slider(value=requested.toFloat(),onValueChange={requested=it.toLong()},
                    onValueChangeFinished={controller.select(samples.indexAt(requested))},
                    valueRange=samples.firstUs.toFloat()..(samples.lastUs.toFloat()).coerceAtLeast(samples.firstUs.toFloat()+8f),
                    enabled=!state.loading && samples.count>1)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick={controller.select(state.selected-1)},
                        enabled=!state.loading && state.selected>0,modifier=Modifier.weight(1f)) {
                        Text(stringResource(R.string.motion_previous_frame))
                    }
                    TextButton(onClick={controller.select(state.selected+1)},
                        enabled=!state.loading && state.selected+1<samples.count,modifier=Modifier.weight(1f)) {
                        Text(stringResource(R.string.motion_next_frame))
                    }
                }
            }
            Text(stringResource(if(state.unavailable) R.string.recording_unavailable else R.string.recording_note),
                color=if(state.unavailable) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        } },
        confirmButton={ TextButton(onClick=controller::useFrame,
            enabled=state.preview!=null && !state.loading && !state.unavailable) {
                Text(stringResource(R.string.recording_use_frame))
        } },
        dismissButton={ TextButton(onClick=controller::dismiss,enabled=!state.saving) {
            Text(stringResource(android.R.string.cancel))
        } },
    )
}
