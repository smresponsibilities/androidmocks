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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.androidmocks.model.MotionEase
import com.androidmocks.model.MotionTimeline
import com.androidmocks.model.StudioMotionPreset
import com.androidmocks.model.TimelineLayout

@Composable
internal fun VisualTimeline(timeline: MotionTimeline?, time: Long?, playing: Boolean, index: Int,
    error: Boolean, enabled: Boolean, add: () -> Unit, select: (Int) -> Unit, replace: () -> Unit,
    remove: () -> Unit, update: (Long,Long,MotionEase) -> Unit, preset: (StudioMotionPreset) -> Unit,
    scrub: (Long) -> Unit, toggle: () -> Unit, exit: () -> Unit, move:(Int,Long)->Unit) {
    val keys = timeline?.keyframes.orEmpty()
    val selected = keys.getOrNull(index)
    val duration = timeline?.durationUs ?: 0L
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        Button(onClick=toggle,enabled=enabled && duration>0) {
            Text(stringResource(if (playing) R.string.motion_pause else R.string.motion_play))
        }
        TextButton(onClick=exit,enabled=enabled && time!=null) { Text(stringResource(R.string.motion_edit)) }
        TextButton(onClick=add,enabled=enabled && time==null && keys.size<MotionTimeline.MAX_KEYFRAMES) {
            Text(stringResource(R.string.motion_add))
        }
    }
    if (timeline!=null) {
        Text(stringResource(R.string.motion_time,(time ?: 0L)/1_000_000.0,duration/1_000_000.0))
        val native=LocalView.current
        TimelineTrack(timeline,time ?: 0L,index,enabled,select,move)
        var lastSnap by remember(timeline) { mutableLongStateOf(-1L) }
        Slider(value=(time ?: 0L).toFloat().coerceIn(0f,duration.toFloat()),
            onValueChange={
                val snapped=TimelineLayout.snap(it.toLong(),duration)
                if(snapped!=lastSnap){lastSnap=snapped;native.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);scrub(snapped)}
            },
            valueRange=0f..duration.coerceAtLeast(1).toFloat(),enabled=enabled && duration>0)
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            keys.indices.forEach { i ->
                FilterChip(selected=index==i,onClick={select(i)},enabled=enabled,
                    label={Text(stringResource(R.string.motion_pose,i+1))})
            }
        }
    }
    if (selected!=null) {
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            TextButton(onClick=replace,enabled=enabled && time==null) { Text(stringResource(R.string.motion_replace)) }
            TextButton(onClick=remove,enabled=enabled) { Text(stringResource(R.string.motion_delete)) }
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
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                listOf(MotionEase.LINEAR to R.string.motion_linear,MotionEase.SMOOTH to R.string.motion_smooth,
                    MotionEase.EASE_IN to R.string.motion_ease_in,MotionEase.EASE_OUT to R.string.motion_ease_out).forEach { (ease,label) ->
                    FilterChip(selected=selected.ease==ease,enabled=enabled,
                        onClick={update(selected.holdUs,selected.transitionUs,ease)},label={Text(stringResource(label))})
                }
            }
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick={preset(StudioMotionPreset.ORBIT_REVEAL)},enabled=enabled) { Text(stringResource(R.string.motion_orbit)) }
        OutlinedButton(onClick={preset(StudioMotionPreset.PUSH_IN)},enabled=enabled) { Text(stringResource(R.string.motion_push)) }
    }
    if (error) Text(stringResource(R.string.motion_error),color=MaterialTheme.colorScheme.error)
    Text(stringResource(R.string.motion_help),style=MaterialTheme.typography.bodySmall)
}

/** Proportional track, separate accessible pose buttons remain below for overlapping keys. */
@Composable private fun TimelineTrack(timeline:MotionTimeline,time:Long,selected:Int,enabled:Boolean,select:(Int)->Unit,move:(Int,Long)->Unit) {
    val keys=timeline.keyframes;val starts=TimelineLayout.starts(timeline);val duration=timeline.durationUs.coerceAtLeast(1L)
    BoxWithConstraints(Modifier.fillMaxWidth().height(64.dp).background(StudioSurround,RoundedCornerShape(8.dp))) {
        val usable=(maxWidth-48.dp).coerceAtLeast(1.dp)
        val widthPx=with(LocalDensity.current){usable.toPx()}
        Canvas(Modifier.fillMaxSize()) {
            val margin=24.dp.toPx();val span=(size.width-margin*2).coerceAtLeast(1f)
            fun x(t:Long)=margin+span*(t.toDouble()/duration).toFloat()
            drawRect(StudioStroke,Offset(margin,size.height/2-2.dp.toPx()),Size(span,4.dp.toPx()))
            keys.forEachIndexed { i,key ->
                val start=x(starts[i]);val end=x((starts[i]+key.holdUs).coerceAtMost(duration))
                if(end>start)drawRect(StudioMuted.copy(alpha=.65f),Offset(start,size.height/2-4.dp.toPx()),Size(end-start,8.dp.toPx()))
            }
            drawLine(StudioAccent,Offset(x(time.coerceIn(0,duration)),4.dp.toPx()),Offset(x(time.coerceIn(0,duration)),size.height-4.dp.toPx()),1.5.dp.toPx())
        }
        keys.forEachIndexed { i,_ ->
            var delta by remember(timeline,i) { mutableFloatStateOf(0f) }
            val fraction=(starts[i].toDouble()/duration).toFloat()
            val shift=with(LocalDensity.current){delta.toDp()}
            val label=stringResource(R.string.motion_pose,i+1)
            Box(Modifier.offset(x=(usable*fraction+shift).coerceIn(0.dp,usable),y=8.dp).size(48.dp)
                .semantics { contentDescription=label }.clickable(enabled=enabled){select(i)}
                .pointerInput(timeline,i,enabled,widthPx) {
                    if(enabled && i>0 && widthPx>0) detectDragGestures(onDragStart={delta=0f},onDragCancel={delta=0f},onDragEnd={
                        val target=(starts[i]+(delta/widthPx*duration).toLong()).coerceIn(0L,MotionTimeline.MAX_DURATION_US)
                        delta=0f;move(i,TimelineLayout.snap(target,MotionTimeline.MAX_DURATION_US))
                    }) { change,amount -> change.consume();delta+=amount.x }
                },contentAlignment=Alignment.Center) {
                Box(Modifier.size(12.dp).rotate(45f).background(if(selected==i)StudioAccent else StudioMuted,RoundedCornerShape(2.dp)))
            }
        }
    }
}
