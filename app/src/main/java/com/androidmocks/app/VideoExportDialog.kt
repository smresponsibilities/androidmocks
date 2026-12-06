package com.androidmocks.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.unit.dp
import com.androidmocks.model.VideoFraming
import com.androidmocks.model.VideoOutput
import com.androidmocks.model.VideoQuality
import com.androidmocks.model.VideoStage

@Composable internal fun VideoExportOptions(dismiss: () -> Unit, start: (VideoOutput) -> Unit) {
    var qualityName by rememberSaveable { mutableStateOf(VideoQuality.HD.name) }
    var framingName by rememberSaveable { mutableStateOf(VideoFraming.PORTRAIT.name) }
    val output = VideoOutput(VideoQuality.valueOf(qualityName),VideoFraming.valueOf(framingName))
    AlertDialog(onDismissRequest=dismiss,title={ Text(stringResource(R.string.video_export)) },
        text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.video_description))
                VideoQuality.entries.forEach { quality ->
                    FilterChip(selected=output.quality==quality,onClick={qualityName=quality.name},
                        modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),
                        label={Text(stringResource(if(quality==VideoQuality.HD) R.string.video_hd else R.string.video_fhd))})
                }
                VideoFraming.entries.forEach { framing ->
                    val label=when(framing) {
                        VideoFraming.PORTRAIT -> R.string.ratio_portrait
                        VideoFraming.LANDSCAPE -> R.string.ratio_landscape
                        VideoFraming.SQUARE -> R.string.ratio_square
                    }
                    FilterChip(selected=output.framing==framing,onClick={framingName=framing.name},
                        modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),label={Text(stringResource(label))})
                }
                Text(stringResource(R.string.canvas_dimensions,output.size.width,output.size.height))
            }
        },
        confirmButton={TextButton(onClick={start(output)},modifier=Modifier.heightIn(min=48.dp)){
            Text(stringResource(R.string.video_save_gallery))
        }},
        dismissButton={TextButton(onClick=dismiss,modifier=Modifier.heightIn(min=48.dp)){Text(stringResource(android.R.string.cancel))}})
}

@Composable internal fun VideoExportStatus(holder: VideoExportRetainer) {
    if (!holder.busy && holder.message==0) return
    val state=holder.state
    AlertDialog(onDismissRequest={if(!holder.busy) holder.dismissResult()},
        title={Text(stringResource(R.string.video_export))},
        text={
            Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
                if(holder.busy) {
                    val label=when {
                        holder.cancelling -> R.string.video_cancelling
                        state?.stage==VideoStage.ENCODING -> R.string.video_encoding
                        state?.stage==VideoStage.VERIFYING || state?.stage==VideoStage.READY_TO_PUBLISH -> R.string.video_verifying
                        state?.stage==VideoStage.PUBLISHING -> R.string.video_publishing
                        else -> R.string.video_preparing
                    }
                    Text(stringResource(label))
                    if(state?.stage==VideoStage.ENCODING) {
                        LinearProgressIndicator(progress={state.submitted.toFloat()/state.totalFrames},modifier=Modifier.fillMaxWidth())
                        Text(pluralStringResource(R.plurals.video_frames,state.totalFrames.toInt(),state.submitted,state.totalFrames))
                    } else LinearProgressIndicator(modifier=Modifier.fillMaxWidth())
                } else Text(stringResource(holder.message))
            }
        },
        confirmButton={
            if(holder.busy) TextButton(onClick=holder::cancel,
                enabled=state?.canCancel==true && !holder.cancelling,
                modifier=Modifier.heightIn(min=48.dp)){Text(stringResource(android.R.string.cancel))}
            else TextButton(onClick=holder::dismissResult,modifier=Modifier.heightIn(min=48.dp)){Text(stringResource(android.R.string.ok))}
        })
}
