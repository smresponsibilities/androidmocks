package com.androidmocks.app

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.androidmocks.model.MotionEase
import com.androidmocks.model.MotionKeyframe
import com.androidmocks.model.MotionPreviewWindow
import com.androidmocks.model.MotionReviewRange
import com.androidmocks.model.MotionReviewScope
import com.androidmocks.model.MotionRetiming
import com.androidmocks.model.MotionSeconds
import com.androidmocks.model.MotionStoryboard
import com.androidmocks.model.MotionTimeline
import com.androidmocks.model.MotionTrim
import com.androidmocks.model.StudioMotionPreset
import com.androidmocks.model.TimelineLayout

internal data class MotionReviewOptions(val scope: MotionReviewScope,val custom: MotionReviewRange?,val repeat: Boolean,
    val chooseScope:(MotionReviewScope)->Unit,val setRange:(MotionTimeline,Long,Long)->Unit,val chooseRepeat:(Boolean)->Unit,
    val trimRange:(MotionReviewRange)->Unit,val copyRange:(MotionReviewRange)->Unit)

/** Keep Range outside the inspector's scrolling body wherever the dock can fit it. */
@Composable
internal fun MotionTransport(timeline:MotionTimeline,time:Long?,playing:Boolean,index:Int,
    poseScope:MotionPoseEditScope?,enabled:Boolean,organizeReady:Boolean,review:MotionReviewOptions,
    toggle:()->Unit,modifier:Modifier=Modifier) {
    val duration=timeline.durationUs
    val window=remember(timeline,index,review.scope,review.custom) {
        review.scope.window(timeline,index,review.custom)
    }
    val rangeEnabled=enabled && !playing && duration>0 && organizeReady && poseScope!=null
    val configuredRange=review.custom?.forTimeline(timeline)
    var editingRange by remember(poseScope,timeline,review.custom,rangeEnabled) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            if(duration>0) TextButton(onClick={editingRange=true},enabled=rangeEnabled,
                modifier=Modifier.sizeIn(minWidth=48.dp,minHeight=48.dp).studioActionId(StudioActionId.EDIT_REVIEW_RANGE)) {
                Text(stringResource(R.string.motion_review_range_action))
            }
            Text(stringResource(R.string.motion_time,MotionSeconds.format(time ?: 0L),MotionSeconds.format(duration)),
                modifier=Modifier.weight(1f).studioActionId(StudioActionId.DISPLAYED_PLAYHEAD))
            Button(onClick=toggle,enabled=enabled && (playing || window!=null),
                contentPadding=PaddingValues(horizontal=16.dp),
                modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.PLAYBACK)) {
                Text(stringResource(if (playing) R.string.motion_pause else R.string.motion_play))
            }
        }
        val custom=review.custom
        if(rangeEnabled && review.scope==MotionReviewScope.CUSTOM && custom!=null && window!=null) {
            TrimReviewedMotion(timeline,custom,window,poseScope,review.trimRange,review.copyRange)
        }
    }
    if (editingRange && rangeEnabled) ReviewRangeDialog(timeline,time,configuredRange,{editingRange=false}) { bounds ->
        review.setRange(timeline,bounds.startUs,bounds.endUs)
        editingRange=false
    }
}

@Composable
internal fun VisualTimeline(timeline: MotionTimeline?, time: Long?, playing: Boolean, index: Int,
    error: Boolean, poseScope:MotionPoseEditScope?,enabled: Boolean, add: () -> Unit, select: (Int) -> Unit, replace: () -> Unit,
    remove: () -> Unit, update: (Long,Long,MotionEase) -> Unit, preset: (StudioMotionPreset) -> Unit,
    scrub: (Long) -> Unit, exit: () -> Unit, move:(Int,Long)->Unit,insert:()->Unit,
    organize:(MotionStoryboard.Command)->Unit,retime:(MotionTimeline,Long)->Unit,seekExact:(MotionTimeline,Long)->Unit,
    takePreviewCamera:(MotionTimeline,Long)->Unit,organizeReady:Boolean,review:MotionReviewOptions,reuseMotion:()->Unit) {
    val keys = timeline?.keyframes.orEmpty()
    val selected = keys.getOrNull(index)
    val duration = timeline?.durationUs ?: 0L
    val selectedRange = remember(timeline,index) { timeline?.let { MotionPreviewWindow.selected(it,index) } }
    val reviewWindow = remember(timeline,index,review.scope,review.custom) {
        timeline?.let { review.scope.window(it,index,review.custom) }
    }
    val scopedRange = reviewWindow.takeUnless { review.scope==MotionReviewScope.WHOLE }
    if (timeline==null) {
        // Start at the first visible row. An empty timeline has nothing to
        // play, scrub, or return from; do not render disabled transport above it.
        MotionStarters(preset,enabled && organizeReady,fullWidth=true)
        TextButton(onClick=add,enabled=enabled && organizeReady,
            modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.ADD_FIRST_POSE)) {
            Text(stringResource(R.string.motion_add))
        }
    } else {
        val cursor = time ?: 0L
        val seek = enabled && !playing && duration>0
        val custom=review.custom?.takeIf { review.scope==MotionReviewScope.CUSTOM && scopedRange!=null }
        if (seek && custom!=null && scopedRange!=null) {
            FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                TextButton(onClick={seekExact(timeline,scopedRange.startUs)},enabled=organizeReady,
                    modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.JUMP_REVIEW_IN)) {
                    Text(stringResource(R.string.motion_review_jump_in))
                }
                TextButton(onClick={seekExact(timeline,scopedRange.endUs)},enabled=organizeReady,
                    modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.JUMP_REVIEW_OUT)) {
                    Text(stringResource(R.string.motion_review_jump_out))
                }
            }
        }
        if (duration>0) {
            FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick={scrub(duration)},enabled=seek && cursor<duration,
                    contentPadding=PaddingValues(horizontal=12.dp),
                    modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.END_POSE)) {
                    Text(stringResource(R.string.motion_end_frame))
                }
                OutlinedButton(onClick={scrub(TimelineLayout.step(cursor,duration,forward=true))},
                    enabled=seek && cursor<duration,contentPadding=PaddingValues(horizontal=12.dp),
                    modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.NEXT_FRAME)) {
                    Text(stringResource(R.string.motion_next_frame))
                }
            }
        }
        if (duration>0 && time!=null) {
            // Inserting the reviewed frame belongs with seeking. Keep its full
            // touch target before helper actions, not clipped at the dock edge.
            OutlinedButton(onClick=insert,enabled=seek && TimelineLayout.canInsert(timeline,cursor),
                modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).studioActionId(StudioActionId.INSERT_POSE)) {
                Text(stringResource(R.string.motion_insert_at_playhead))
            }
        }
        FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            if (time!=null) TextButton(onClick=exit,enabled=enabled,modifier=Modifier.heightIn(min=48.dp)) {
                Text(stringResource(R.string.motion_edit))
            } else TextButton(onClick=add,enabled=enabled && keys.size<MotionTimeline.MAX_KEYFRAMES,
                modifier=Modifier.heightIn(min=48.dp)) { Text(stringResource(R.string.motion_add)) }
            if (time==null && poseScope!=null && selected!=null) key(poseScope) {
                PreciseTiming(timeline,index,selected,enabled && organizeReady && !playing,update)
            }
        }
        if (duration>0 && time!=null) {
            OutlinedButton(onClick={takePreviewCamera(timeline,time)},enabled=seek && organizeReady,
                modifier=Modifier.heightIn(min=48.dp)) { Text(stringResource(R.string.motion_take_camera)) }
            Text(stringResource(R.string.motion_take_camera_note),style=MaterialTheme.typography.bodySmall)
        }
        val native=LocalView.current
        TimelineTrack(timeline,cursor,index,enabled,enabled && organizeReady && !playing && time==null,
            select,move,scopedRange,poseScope)
        var lastSnap by remember(timeline) { mutableLongStateOf(-1L) }
        Slider(value=cursor.toFloat().coerceIn(0f,duration.toFloat()),
            onValueChange={
                val snapped=TimelineLayout.snap(it.toLong(),duration)
                if(snapped!=lastSnap){lastSnap=snapped;native.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);scrub(snapped)}
            },
            valueRange=0f..duration.coerceAtLeast(1).toFloat(),enabled=enabled && duration>0)
        if (duration>0) {
            FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                TextButton(onClick={scrub(0)},enabled=seek && (time==null || cursor>0),modifier=Modifier.heightIn(min=48.dp)) {
                    Text(stringResource(R.string.motion_first_frame))
                }
                TextButton(onClick={scrub(TimelineLayout.step(cursor,duration,forward=false))},
                    enabled=seek && cursor>0,modifier=Modifier.heightIn(min=48.dp)) {
                    Text(stringResource(R.string.motion_previous_frame))
                }
                MotionSeek(timeline,cursor,seek && organizeReady,seekExact)
            }
            MotionReviewControls(timeline,review,scopedRange,selectedRange!=null,index,
                enabled && organizeReady && !playing)
        }
        MotionDuration(timeline,enabled && organizeReady && !playing && time==null,retime)
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            keys.indices.forEach { i ->
                FilterChip(selected=index==i,onClick={select(i)},enabled=enabled,
                    label={Text(stringResource(R.string.motion_pose,i+1))})
            }
        }
    }
    if (selected!=null && timeline!=null) {
        val editingPose=enabled && organizeReady && !playing && time==null
        PoseStoryboard(timeline,index,editingPose,organize)
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            TextButton(onClick=replace,enabled=editingPose,modifier=Modifier.heightIn(min=48.dp)) {
                Text(stringResource(R.string.motion_replace))
            }
            TextButton(onClick=remove,enabled=editingPose,modifier=Modifier.heightIn(min=48.dp)) {
                Text(stringResource(R.string.motion_delete))
            }
        }
        Text(stringResource(R.string.motion_hold),style=MaterialTheme.typography.labelMedium)
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            for (us in listOf(0L,500_000L,1_000_000L,2_000_000L,5_000_000L)) {
                FilterChip(selected=selected.holdUs==us,enabled=enabled,
                    onClick={update(us,selected.transitionUs,selected.ease)},
                    label={Text(stringResource(R.string.motion_seconds,us/1_000_000.0))})
            }
        }
        if (index<keys.lastIndex) {
            Text(stringResource(R.string.motion_transition),style=MaterialTheme.typography.labelMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                for (us in listOf(0L,500_000L,1_000_000L,2_000_000L,5_000_000L)) {
                    FilterChip(selected=selected.transitionUs==us,enabled=enabled,
                        onClick={update(selected.holdUs,us,selected.ease)},
                        label={Text(if(us==0L) stringResource(R.string.motion_cut) else stringResource(R.string.motion_seconds,us/1_000_000.0))})
                }
            }
            val easingOptions = listOf(MotionEase.LINEAR to R.string.motion_linear,MotionEase.SMOOTH to R.string.motion_smooth,
                MotionEase.EASE_IN to R.string.motion_ease_in,MotionEase.EASE_OUT to R.string.motion_ease_out)
            if (easingOptions.none { (ease,_) -> ease==selected.ease }) {
                Text(stringResource(R.string.motion_custom_ease),style=MaterialTheme.typography.labelMedium)
            }
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                easingOptions.forEach { (ease,label) ->
                    FilterChip(selected=selected.ease==ease,enabled=enabled,
                        onClick={update(selected.holdUs,selected.transitionUs,ease)},label={Text(stringResource(label))})
                }
            }
        }
    }
    if(timeline!=null) MotionStarters(preset,enabled && organizeReady && !playing && time==null)
    OutlinedButton(onClick=reuseMotion,enabled=enabled && organizeReady && !playing,modifier=Modifier.heightIn(min=48.dp)) {
        Text(stringResource(R.string.motion_reuse_action))
    }
    if (error) Text(stringResource(R.string.motion_error),color=MaterialTheme.colorScheme.error)
    Text(stringResource(R.string.motion_help),style=MaterialTheme.typography.bodySmall)
}

@Composable private fun MotionStarters(preset:(StudioMotionPreset)->Unit,enabled:Boolean,fullWidth:Boolean=false) {
    val controls: @Composable (Modifier)->Unit = { button ->
        OutlinedButton(onClick={preset(StudioMotionPreset.ORBIT_REVEAL)},enabled=enabled,
            modifier=button.studioActionId(StudioActionId.ORBIT_REVEAL)) { Text(stringResource(R.string.motion_orbit)) }
        OutlinedButton(onClick={preset(StudioMotionPreset.PUSH_IN)},enabled=enabled,
            modifier=button) { Text(stringResource(R.string.motion_push)) }
    }
    if (fullWidth) Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        controls(Modifier.fillMaxWidth().heightIn(min=48.dp))
    } else FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        controls(Modifier.heightIn(min=48.dp))
    }
}

@Composable private fun MotionSeek(timeline: MotionTimeline,cursor: Long,enabled: Boolean,seek:(MotionTimeline,Long)->Unit) {
    var source by remember(timeline,enabled) { mutableStateOf<MotionTimeline?>(null) }
    OutlinedButton(onClick={source=timeline},enabled=enabled,modifier=Modifier.heightIn(min=48.dp)) {
        Text(stringResource(R.string.motion_seek))
    }
    val expected=source ?: return
    if (expected !== timeline || !enabled) return
    val duration=expected.durationUs
    var frames by remember(expected) { mutableStateOf(false) }
    var secondsText by remember(expected) { mutableStateOf(MotionSeconds.format(cursor)) }
    var frameText by remember(expected) { mutableStateOf(TimelineLayout.frameNumberAt(duration,cursor)?.toString().orEmpty()) }
    val destination=if (frames) TimelineLayout.seekFrame(duration,frameText) else TimelineLayout.seekSeconds(duration,secondsText)
    val requestPreview: ()->Unit = { destination?.let { seek(expected,it); source=null } }
    AlertDialog(onDismissRequest={source=null},title={Text(stringResource(R.string.motion_seek))},
        text={Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
            FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                FilterChip(selected=!frames,onClick={frames=false},modifier=Modifier.heightIn(min=48.dp),
                    label={Text(stringResource(R.string.motion_seek_seconds))})
                FilterChip(selected=frames,onClick={frames=true},modifier=Modifier.heightIn(min=48.dp),
                    label={Text(stringResource(R.string.motion_seek_frame))})
            }
            val input=if(frames) frameText else secondsText
            OutlinedTextField(input,{ if(it.length<=12) { if(frames) frameText=it else secondsText=it } },
                modifier=Modifier.fillMaxWidth(),singleLine=true,isError=input.isNotBlank() && destination==null,
                keyboardOptions=KeyboardOptions(keyboardType=if(frames) KeyboardType.Number else KeyboardType.Decimal,imeAction=ImeAction.Done),
                keyboardActions=KeyboardActions(onDone={requestPreview()}),
                label={Text(stringResource(if(frames) R.string.motion_seek_target_frame else R.string.motion_seek_target_time))},supportingText={
                    if (destination!=null) Text(stringResource(R.string.motion_seek_preview,MotionSeconds.format(destination)))
                    else if (frames) Text(stringResource(R.string.motion_seek_frame_range,TimelineLayout.frameCount(duration)))
                    else Text(stringResource(R.string.motion_seek_time_range,MotionSeconds.format(duration)))
                })
            Text(stringResource(R.string.motion_seek_no_edit),style=MaterialTheme.typography.bodySmall)
        }},confirmButton={TextButton(onClick=requestPreview,enabled=destination!=null) {
            Text(stringResource(R.string.motion_seek_preview_action))
        }},dismissButton={TextButton(onClick={source=null}) { Text(stringResource(android.R.string.cancel)) }})
}

@Composable private fun MotionDuration(timeline: MotionTimeline,enabled: Boolean,apply:(MotionTimeline,Long)->Unit) {
    val minimum = remember(timeline) { MotionRetiming.minimumDurationUs(timeline) } ?: return
    var requested by remember(timeline,enabled) { mutableStateOf<MotionTimeline?>(null) }
    TextButton(onClick={requested=timeline},enabled=enabled,modifier=Modifier.heightIn(min=48.dp)) {
        Text(stringResource(R.string.motion_set_duration))
    }
    val source = requested ?: return
    if (source !== timeline || !enabled) return
    var input by remember(source) { mutableStateOf(MotionSeconds.format(source.durationUs)) }
    val target = MotionSeconds.parse(input)?.takeIf { it >= minimum }
    AlertDialog(onDismissRequest={requested=null},title={Text(stringResource(R.string.motion_set_duration))},
        text={Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.motion_duration_help))
            OutlinedTextField(input,{if(it.length<=12) input=it},modifier=Modifier.fillMaxWidth(),
                singleLine=true,isError=target==null,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),
                label={Text(stringResource(R.string.motion_duration_seconds))},supportingText={
                    if (target==null) Text(stringResource(R.string.motion_duration_range,MotionSeconds.format(minimum)))
                    else {
                        val samples=TimelineLayout.frameCount(target).toInt()
                        Text(pluralStringResource(R.plurals.motion_duration_grid,samples,samples,TimelineLayout.EDITOR_FPS))
                    }
                })
        }},confirmButton={TextButton(onClick={target?.let { apply(source,it); requested=null }},
            enabled=target!=null && target!=source.durationUs) { Text(stringResource(R.string.motion_duration_apply)) }},
        dismissButton={TextButton(onClick={requested=null}) { Text(stringResource(android.R.string.cancel)) }})
}

@Composable private fun MotionReviewControls(timeline:MotionTimeline,review:MotionReviewOptions,window:MotionPreviewWindow?,
    hasSelectedRange:Boolean,index:Int,enabled:Boolean) {
    val configured=review.custom?.forTimeline(timeline)
    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        FilterChip(selected=review.scope==MotionReviewScope.WHOLE,onClick={review.chooseScope(MotionReviewScope.WHOLE)},enabled=enabled,
            modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.motion_review_all))})
        FilterChip(selected=review.scope==MotionReviewScope.SELECTED,onClick={review.chooseScope(MotionReviewScope.SELECTED)},enabled=enabled && hasSelectedRange,
            modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.motion_review_selected))})
        if (configured!=null) FilterChip(selected=review.scope==MotionReviewScope.CUSTOM,
            onClick={review.chooseScope(MotionReviewScope.CUSTOM)},enabled=enabled,modifier=Modifier.heightIn(min=48.dp),
            label={Text(stringResource(R.string.motion_review_custom))})
        FilterChip(selected=review.repeat,onClick={review.chooseRepeat(!review.repeat)},enabled=enabled,
            modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.motion_review_repeat))})
    }
    when (review.scope) {
        MotionReviewScope.WHOLE -> Unit
        MotionReviewScope.SELECTED -> {
            val text = if (window==null) stringResource(R.string.motion_review_no_duration)
            else stringResource(R.string.motion_review_limits,stringResource(R.string.motion_pose,index+1),
                MotionSeconds.format(window.startUs),MotionSeconds.format(window.endUs))
            Text(text,style=MaterialTheme.typography.bodySmall)
        }
        MotionReviewScope.CUSTOM -> if (window!=null) {
            Text(stringResource(R.string.motion_review_custom_limits,MotionSeconds.format(window.startUs),MotionSeconds.format(window.endUs)),
                style=MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable private fun TrimReviewedMotion(timeline: MotionTimeline,range: MotionReviewRange,window: MotionPreviewWindow,
    poseScope:MotionPoseEditScope?,apply:(MotionReviewRange)->Unit,copy:(MotionReviewRange)->Unit) {
    if (window.startUs==0L && window.endUs==timeline.durationUs) return
    val result=remember(timeline,range) { MotionTrim.keep(timeline,window.startUs,window.endUs) }
    val enabled=poseScope!=null
    var confirm by remember(timeline,range,poseScope) { mutableStateOf(false) }
    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick={confirm=true},enabled=enabled && result!=null,
            modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.OPEN_TRIM)) {
            Text(stringResource(R.string.motion_review_trim_action))
        }
        TextButton(onClick={copy(range)},enabled=enabled && result!=null,
            modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.OPEN_COPY_RANGE)) {
            Text(stringResource(R.string.motion_review_copy_action))
        }
    }
    if (result==null) {
        Text(stringResource(R.string.motion_trim_unsupported),style=MaterialTheme.typography.bodySmall)
        return
    }
    if (confirm && enabled) AlertDialog(
        onDismissRequest={confirm=false},
        title={Text(stringResource(R.string.motion_trim_review))},
        text={Text(stringResource(R.string.motion_trim_confirm,MotionSeconds.format(window.startUs),
            MotionSeconds.format(window.endUs),MotionSeconds.format(result.durationUs)))},
        dismissButton={TextButton(onClick={confirm=false},modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.CANCEL_TRIM)) {
            Text(stringResource(android.R.string.cancel))
        }},
        confirmButton={TextButton(onClick={confirm=false; apply(range)},modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.CONFIRM_TRIM)) {
            Text(stringResource(R.string.motion_trim_apply))
        }},
    )
}

@Composable private fun ReviewRangeDialog(timeline:MotionTimeline,cursor:Long?,previous:MotionPreviewWindow?,
    close:()->Unit,apply:(MotionPreviewWindow)->Unit) {
    var startText by remember(timeline) { mutableStateOf(MotionSeconds.format(previous?.startUs ?: 0L)) }
    var endText by remember(timeline) { mutableStateOf(MotionSeconds.format(previous?.endUs ?: timeline.durationUs)) }
    val start=MotionSeconds.parse(startText)
    val end=MotionSeconds.parse(endText)
    val valid=if(start!=null && end!=null) MotionPreviewWindow.between(timeline,start,end) else null
    val playhead=cursor?.takeIf { it in 0..timeline.durationUs }
    AlertDialog(onDismissRequest=close,title={Text(stringResource(R.string.motion_review_set_range))},
        text={Column(Modifier.heightIn(max=320.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.motion_review_range_help))
            OutlinedTextField(startText,{if(it.length<=12) startText=it},modifier=Modifier.fillMaxWidth(),singleLine=true,
                isError=start==null || start>timeline.durationUs,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),
                label={Text(stringResource(R.string.motion_review_in_seconds))})
            if (playhead!=null) TextButton(onClick={ startText=MotionSeconds.format(playhead) },modifier=Modifier.heightIn(min=48.dp)) {
                Text(stringResource(R.string.motion_review_in_playhead))
            }
            OutlinedTextField(endText,{if(it.length<=12) endText=it},modifier=Modifier.fillMaxWidth(),singleLine=true,
                isError=end==null || end>timeline.durationUs,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),
                label={Text(stringResource(R.string.motion_review_out_seconds))})
            if (playhead!=null) TextButton(onClick={ endText=MotionSeconds.format(playhead) },modifier=Modifier.heightIn(min=48.dp)) {
                Text(stringResource(R.string.motion_review_out_playhead))
            }
            if (valid==null) Text(stringResource(R.string.motion_review_range_invalid,MotionSeconds.format(timeline.durationUs)),
                color=MaterialTheme.colorScheme.error)
        }},confirmButton={TextButton(onClick={valid?.let(apply)},enabled=valid!=null) { Text(stringResource(R.string.motion_review_range_apply)) }},
        dismissButton={TextButton(onClick=close,modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.CANCEL_REVIEW_RANGE)) {
            Text(stringResource(android.R.string.cancel))
        }})
}

@Composable private fun PoseStoryboard(timeline: MotionTimeline,index: Int,enabled: Boolean,
    act: (MotionStoryboard.Command)->Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick={open=!open},modifier=Modifier.heightIn(min=48.dp)) {
        Text(stringResource(if(open) R.string.motion_hide_storyboard else R.string.motion_show_storyboard))
    }
    if (!open) return
    val start = remember(timeline,index) { TimelineLayout.starts(timeline)[index] }
    val available = remember(timeline,index) {
        MotionStoryboard.Command.entries.filter { MotionStoryboard.edit(timeline,index,it)!=null }.toSet()
    }
    Text(stringResource(R.string.motion_storyboard_position,index+1,timeline.keyframes.size,MotionSeconds.format(start)),
        style=MaterialTheme.typography.titleSmall)
    Text(stringResource(if(enabled) R.string.motion_storyboard_help else R.string.motion_storyboard_unavailable),
        style=MaterialTheme.typography.bodySmall)
    val commands = listOf(
        MotionStoryboard.Command.MOVE_EARLIER to R.string.motion_move_earlier,
        MotionStoryboard.Command.MOVE_LATER to R.string.motion_move_later,
        MotionStoryboard.Command.DUPLICATE to R.string.motion_duplicate_pose,
        MotionStoryboard.Command.REVERSE to R.string.motion_reverse_sequence,
    )
    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),
        verticalArrangement=Arrangement.spacedBy(4.dp)) {
        commands.forEach { (command,label) ->
            OutlinedButton(onClick={act(command)},enabled=enabled && command in available,
                modifier=Modifier.heightIn(min=48.dp)) { Text(stringResource(label)) }
        }
    }
    if (enabled && MotionStoryboard.Command.DUPLICATE !in available) {
        Text(stringResource(R.string.motion_duplicate_limit),style=MaterialTheme.typography.bodySmall)
    }
}

@Composable private fun PreciseTiming(timeline: MotionTimeline,index: Int,key: MotionKeyframe,enabled: Boolean,
    update: (Long,Long,MotionEase)->Unit) {
    var open by remember(index) { mutableStateOf(false) }
    TextButton(onClick={open=true},enabled=enabled,
        modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.MOTION_TIMING_OPEN)) {
        Text(stringResource(R.string.motion_show_precision))
    }
    if (!open || !enabled) return
    var holdText by remember(index,key) { mutableStateOf(MotionSeconds.format(key.holdUs)) }
    var moveText by remember(index,key) { mutableStateOf(MotionSeconds.format(key.transitionUs)) }
    var curveText by remember(index,key) { mutableStateOf(SegmentTimingDraft.format(key.ease)) }
    val terminal = index == timeline.keyframes.lastIndex
    val hold = MotionSeconds.parse(holdText)
    val move = if (terminal) key.transitionUs else MotionSeconds.parse(moveText)
    val validTotal = hold != null && move != null &&
        timeline.durationUs-key.holdUs+hold+(if(terminal) 0L else move-key.transitionUs) <= MotionTimeline.MAX_DURATION_US
    val draft=SegmentTimingDraft.resolve(timeline,index,holdText,moveText,curveText)
    val changed=draft!=null && (draft.holdUs!=key.holdUs || draft.transitionUs!=key.transitionUs || draft.ease!=key.ease)
    AlertDialog(onDismissRequest={open=false},title={Text(stringResource(R.string.motion_show_precision))},
        text={Column(Modifier.heightIn(max=320.dp).verticalScroll(rememberScrollState()),
            verticalArrangement=Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value=holdText,onValueChange={if(it.length<=12) holdText=it},
                modifier=Modifier.fillMaxWidth(),singleLine=true,isError=hold==null,
                keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),
                label={Text(stringResource(R.string.motion_exact_hold))})
            if (!terminal) {
                OutlinedTextField(value=moveText,onValueChange={if(it.length<=12) moveText=it},
                    modifier=Modifier.fillMaxWidth(),singleLine=true,isError=move==null,
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),
                    label={Text(stringResource(R.string.motion_exact_transition))})
            }
            if(!terminal && move!=null && move>0L) {
                OutlinedTextField(value=curveText,onValueChange={if(it.length<=SegmentTimingDraft.MAX_CURVE_CHARS) curveText=it},
                    modifier=Modifier.fillMaxWidth().studioActionId(StudioActionId.MOTION_CURVE),singleLine=true,
                    isError=SegmentTimingDraft.curve(curveText)==null,
                    label={Text(stringResource(R.string.motion_curve_handles))},
                    supportingText={Text(stringResource(R.string.motion_curve_handles_help))})
            }
            if (!validTotal) Text(stringResource(R.string.motion_exact_limit),color=MaterialTheme.colorScheme.error)
        }},
        confirmButton={TextButton(onClick={
            if(changed && draft!=null) { open=false; update(draft.holdUs,draft.transitionUs,draft.ease) }
        },enabled=changed,modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.MOTION_TIMING_APPLY)) {
            Text(stringResource(R.string.motion_apply_timing))
        }},
        dismissButton={TextButton(onClick={open=false},
            modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.MOTION_TIMING_CANCEL)) {
            Text(stringResource(android.R.string.cancel))
        }})
}

/** Proportional track, separate accessible pose buttons remain below for overlapping keys. */
@Composable private fun TimelineTrack(timeline:MotionTimeline,time:Long,selected:Int,enabled:Boolean,dragEnabled:Boolean,
    select:(Int)->Unit,move:(Int,Long)->Unit,review:MotionPreviewWindow?,poseScope:MotionPoseEditScope?) {
    val keys=timeline.keyframes;val starts=TimelineLayout.starts(timeline);val duration=timeline.durationUs.coerceAtLeast(1L)
    BoxWithConstraints(Modifier.fillMaxWidth().height(64.dp).background(StudioSurround,RoundedCornerShape(8.dp))) {
        val usable=(maxWidth-48.dp).coerceAtLeast(1.dp)
        val widthPx=with(LocalDensity.current){usable.toPx()}
        Canvas(Modifier.fillMaxSize()) {
            val margin=24.dp.toPx();val span=(size.width-margin*2).coerceAtLeast(1f)
            fun x(t:Long)=margin+span*(t.toDouble()/duration).toFloat()
            review?.let { window ->
                val start=x(window.startUs)
                drawRect(StudioAccent.copy(alpha=.20f),Offset(start,size.height/2-12.dp.toPx()),
                    Size(x(window.endUs)-start,24.dp.toPx()))
            }
            drawRect(StudioStroke,Offset(margin,size.height/2-2.dp.toPx()),Size(span,4.dp.toPx()))
            keys.forEachIndexed { i,key ->
                val start=x(starts[i]);val end=x((starts[i]+key.holdUs).coerceAtMost(duration))
                if(end>start)drawRect(StudioMuted.copy(alpha=.65f),Offset(start,size.height/2-4.dp.toPx()),Size(end-start,8.dp.toPx()))
            }
            drawLine(StudioAccent,Offset(x(time.coerceIn(0,duration)),4.dp.toPx()),Offset(x(time.coerceIn(0,duration)),size.height-4.dp.toPx()),1.5.dp.toPx())
        }
        keys.forEachIndexed { i,_ ->
            var delta by remember(timeline,poseScope,i) { mutableFloatStateOf(0f) }
            val fraction=(starts[i].toDouble()/duration).toFloat()
            val shift=with(LocalDensity.current){delta.toDp()}
            val label=stringResource(R.string.motion_pose,i+1)
            Box(Modifier.offset(x=(usable*fraction+shift).coerceIn(0.dp,usable),y=8.dp).size(48.dp)
                .semantics { contentDescription=label }.clickable(enabled=enabled){select(i)}
                .pointerInput(timeline,poseScope,i,dragEnabled,widthPx) {
                    if(dragEnabled && i>0 && widthPx>0) detectDragGestures(onDragStart={delta=0f},onDragCancel={delta=0f},onDragEnd={
                        val target=(starts[i]+(delta/widthPx*duration).toLong()).coerceIn(0L,MotionTimeline.MAX_DURATION_US)
                        delta=0f;move(i,TimelineLayout.snap(target,MotionTimeline.MAX_DURATION_US))
                    }) { change,amount -> change.consume();delta+=amount.x }
                },contentAlignment=Alignment.Center) {
                Box(Modifier.size(12.dp).rotate(45f).background(if(selected==i)StudioAccent else StudioMuted,RoundedCornerShape(2.dp)))
            }
        }
    }
}
