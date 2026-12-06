package com.androidmocks.app

import androidx.compose.foundation.layout.*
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

@Composable internal fun RecordingTrimDialog(media:ProjectRecording,scene:Scene,fit:ScreenFit,
    dismiss:()->Unit,next:(ProjectDocument)->Unit) {
    var start by rememberSaveable(media.sha256) { mutableStateOf("0") }
    var end by rememberSaveable(media.sha256) { mutableStateOf(RecordingTrimDraft.seconds(media.durationUs)) }
    var staticCamera by rememberSaveable(media.sha256) { mutableStateOf(true) }
    val s=RecordingTrimDraft.parseUs(start)
    val e=RecordingTrimDraft.parseUs(end)
    val draft=if(s!=null && e!=null) runCatching {
        RecordingTrimDraft.build(media,scene,fit,s,e,staticCamera)
    }.getOrNull() else null
    AlertDialog(onDismissRequest=dismiss,title={Text(stringResource(R.string.recording_trim))},
        text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.recording_transient_note))
                Text(stringResource(R.string.recording_source_duration,RecordingTrimDraft.seconds(media.durationUs)))
                OutlinedTextField(value=start,onValueChange={if(it.length<=10) start=it},
                    label={Text(stringResource(R.string.recording_start))},singleLine=true,
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
                OutlinedTextField(value=end,onValueChange={if(it.length<=10) end=it},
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
