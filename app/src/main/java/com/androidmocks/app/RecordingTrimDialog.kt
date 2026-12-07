package com.androidmocks.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import android.view.Gravity
import kotlin.math.roundToLong
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.androidmocks.model.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun RecordingTrimDialog(media:ProjectRecording,scene:Scene,fit:ScreenFit,
    dismiss:()->Unit,thumbnails:List<RecordingThumbnail>,playing:Boolean,
    play:(ProjectRecording)->Unit,stop:()->Unit,next:(ProjectDocument)->Unit) {
    var start by rememberSaveable(media.sha256) { mutableStateOf("0") }
    var end by rememberSaveable(media.sha256) { mutableStateOf(RecordingTrimDraft.seconds(media.durationUs)) }
    var staticCamera by rememberSaveable(media.sha256) { mutableStateOf(true) }
    val s=RecordingTrimDraft.parseUs(start)
    val e=RecordingTrimDraft.parseUs(end)
    val draft=if(s!=null && e!=null) runCatching {
        RecordingTrimDraft.build(media,scene,fit,s,e,staticCamera)
    }.getOrNull() else null
    if(playing) {
        Dialog(onDismissRequest=stop,properties=DialogProperties(usePlatformDefaultWidth=false)) {
            val window=(LocalView.current.parent as? DialogWindowProvider)?.window
            SideEffect {window?.setGravity(Gravity.BOTTOM);window?.setDimAmount(0f)}
            Surface(Modifier.fillMaxWidth().padding(12.dp),shape=MaterialTheme.shapes.large) {
                Row(Modifier.padding(8.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                    Text(stringResource(R.string.recording_preview_play),Modifier.weight(1f))
                    TextButton(onClick=stop,modifier=Modifier.heightIn(min=48.dp)) {
                        Text(stringResource(R.string.recording_preview_stop))
                    }
                }
            }
        }
        return
    }
    AlertDialog(onDismissRequest=dismiss,title={Text(stringResource(R.string.recording_trim))},
        text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.recording_transient_note))
                Text(stringResource(R.string.recording_source_duration,RecordingTrimDraft.seconds(media.durationUs)))
                if(thumbnails.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    thumbnails.forEach { thumbnail ->
                        val label=stringResource(R.string.recording_thumbnail,RecordingTrimDraft.seconds(thumbnail.timeUs))
                        Column(Modifier.width(64.dp).clickable {
                            start=RecordingTrimDraft.seconds(thumbnail.timeUs)
                        }) {
                            Image(thumbnail.bitmap.asImageBitmap(),label,Modifier.fillMaxWidth().height(86.dp))
                            Text(RecordingTrimDraft.seconds(thumbnail.timeUs),style=MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                TextButton(onClick={if(playing) stop() else draft?.recording?.let(play)},
                    enabled=playing || draft!=null,modifier=Modifier.heightIn(min=48.dp)) {
                    Text(stringResource(if(playing) R.string.recording_preview_stop else R.string.recording_preview_play))
                }
                if(s!=null && e!=null && s>=0 && s<e && e<=media.durationUs) {
                    RangeSlider(
                        value=(s.toFloat()/media.durationUs)..(e.toFloat()/media.durationUs),
                        onValueChange={ range ->
                            val from=(range.start.toDouble()*media.durationUs).roundToLong().coerceIn(0,media.durationUs-1)
                            val to=(range.endInclusive.toDouble()*media.durationUs).roundToLong().coerceIn(from+1,media.durationUs)
                            start=RecordingTrimDraft.seconds(from);end=RecordingTrimDraft.seconds(to)
                        },
                        modifier=Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(value=start,onValueChange={if(it.length<=10) {if(playing) stop();start=it}},
                    label={Text(stringResource(R.string.recording_start))},singleLine=true,
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
                OutlinedTextField(value=end,onValueChange={if(it.length<=10) {if(playing) stop();end=it}},
                    label={Text(stringResource(R.string.recording_end))},singleLine=true,
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
                FilterChip(selected=staticCamera,onClick={staticCamera=true},
                    label={Text(stringResource(R.string.recording_static_camera))},
                    modifier=Modifier.fillMaxWidth().heightIn(min=48.dp))
                FilterChip(selected=!staticCamera,onClick={staticCamera=false},
                    enabled=(scene.motion?.durationUs ?: 0)>0,
                    label={Text(stringResource(R.string.recording_authored_camera))},
                    modifier=Modifier.fillMaxWidth().heightIn(min=48.dp))
                scene.motion?.let { Text(stringResource(R.string.recording_camera_duration,
                    RecordingTrimDraft.seconds(it.durationUs))) }
                if(draft==null) Text(stringResource(R.string.recording_invalid_trim),
                    color=MaterialTheme.colorScheme.error)
            }
        },confirmButton={TextButton(onClick={draft?.let(next)},enabled=draft!=null,
            modifier=Modifier.heightIn(min=48.dp)){Text(stringResource(R.string.recording_next))}},
        dismissButton={TextButton(onClick=dismiss,modifier=Modifier.heightIn(min=48.dp)){
            Text(stringResource(android.R.string.cancel))}})
}
