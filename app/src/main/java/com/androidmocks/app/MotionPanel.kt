package com.androidmocks.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.androidmocks.model.MotionEase
import com.androidmocks.model.MotionTimeline
import com.androidmocks.model.StudioMotionPreset

@Composable
internal fun MotionPanel(timeline: MotionTimeline?, time: Long?, playing: Boolean, index: Int,
    error: Boolean, enabled: Boolean, add: () -> Unit, select: (Int) -> Unit, replace: () -> Unit,
    remove: () -> Unit, update: (Long,Long,MotionEase) -> Unit, preset: (StudioMotionPreset) -> Unit,
    scrub: (Long) -> Unit, toggle: () -> Unit, exit: () -> Unit) {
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
        Slider(value=(time ?: 0L).toFloat().coerceIn(0f,duration.toFloat()),
            onValueChange={ scrub(it.toLong().coerceIn(0,duration)) },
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
