package com.androidmocks.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.androidmocks.model.LightAim
import kotlin.math.*

@Composable internal fun PanPad(enabled:Boolean,begin:()->Long?,preview:(Long,Double,Double)->Unit,
    end:(Long,Boolean)->Unit,reset:()->Unit,nudge:(Double,Double)->Unit) {
    var puck by remember { mutableStateOf(Offset(.5f,.5f)) }
    val latestBegin by rememberUpdatedState(begin)
    val latestPreview by rememberUpdatedState(preview)
    val latestEnd by rememberUpdatedState(end)
    val latestReset by rememberUpdatedState(reset)
    val label=stringResource(R.string.studio_pan_pad)
    val resetLabel=stringResource(R.string.studio_reset_pad)
    val actions=listOf(
        stringResource(R.string.studio_pan_left) to (-.05 to 0.0),
        stringResource(R.string.studio_pan_right) to (.05 to 0.0),
        stringResource(R.string.studio_pan_up) to (0.0 to .05),
        stringResource(R.string.studio_pan_down) to (0.0 to -.05))
    Column(Modifier.width(88.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(2.dp)) {
        Canvas(Modifier.size(88.dp).background(StudioChip,RoundedCornerShape(12.dp))
            .border(1.dp,StudioStroke,RoundedCornerShape(12.dp)).clearAndSetSemantics {
                contentDescription=label
                if(!enabled) disabled()
                customActions=if(enabled) actions.map { (name,delta) ->
                    CustomAccessibilityAction(name) { nudge(delta.first,delta.second);true }
                }+CustomAccessibilityAction(resetLabel){latestReset();true} else emptyList()
            }.pointerInput(enabled) {
                if(enabled) detectTapGestures(onDoubleTap={latestReset()})
            }.pointerInput(enabled) {
                if(!enabled) return@pointerInput
                var token:Long?=null
                try {
                    detectDragGestures(onDragStart={token=latestBegin()},
                        onDragEnd={token?.let { latestEnd(it,true) };token=null;puck=Offset(.5f,.5f)},
                        onDragCancel={token?.let { latestEnd(it,false) };token=null;puck=Offset(.5f,.5f)}) { _,delta ->
                        token?.let {
                            val dx=delta.x/size.width
                            val dy=delta.y/size.height
                            puck=Offset((puck.x+dx).coerceIn(.08f,.92f),(puck.y+dy).coerceIn(.08f,.92f))
                            latestPreview(it,-dx.toDouble()*.6,dy.toDouble()*.6)
                        }
                    }
                } finally {token?.let { latestEnd(it,false) };puck=Offset(.5f,.5f)}
            }) {
                val mid=Offset(size.width/2,size.height/2)
                drawLine(StudioStroke,Offset(mid.x,6.dp.toPx()),Offset(mid.x,size.height-6.dp.toPx()))
                drawLine(StudioStroke,Offset(6.dp.toPx(),mid.y),Offset(size.width-6.dp.toPx(),mid.y))
                drawCircle(StudioAccent,6.dp.toPx(),Offset(puck.x*size.width,puck.y*size.height))
            }
        Text(label,style=MaterialTheme.typography.labelLarge)
        StudioToolButton(R.string.studio_reset_pad,8,enabled,reset)
    }
}

@Composable internal fun LightAimControls(aim:LightAim,enabled:Boolean,begin:()->Long?,
    preview:(Long,LightAim)->Unit,end:(Long,Boolean)->Unit,commit:(LightAim?)->Unit) {
    val haptic=LocalHapticFeedback.current
    val current by rememberUpdatedState(aim)
    val latestBegin by rememberUpdatedState(begin)
    val latestPreview by rememberUpdatedState(preview)
    val latestEnd by rememberUpdatedState(end)
    val latestCommit by rememberUpdatedState(commit)
    val label=stringResource(R.string.studio_light_aim)
    val elevationUp=stringResource(R.string.studio_light_up)
    val elevationDown=stringResource(R.string.studio_light_down)
    Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Canvas(Modifier.size(88.dp).background(StudioChip,RoundedCornerShape(12.dp))
                .border(1.dp,StudioStroke,RoundedCornerShape(12.dp)).clearAndSetSemantics {
                    contentDescription=label
                    if(!enabled) disabled()
                    customActions=if(enabled) listOf(
                        CustomAccessibilityAction(elevationUp) {commit(current.copy(elevation=(current.elevation+5).coerceAtMost(75)));true},
                        CustomAccessibilityAction(elevationDown) {commit(current.copy(elevation=(current.elevation-5).coerceAtLeast(-15)));true}
                    ) else emptyList()
                }.pointerInput(enabled) {
                    if(enabled) detectTapGestures(onDoubleTap={latestCommit(null);haptic.performHapticFeedback(HapticFeedbackType.Confirm)})
                }.pointerInput(enabled) {
                    if(!enabled) return@pointerInput
                    var token:Long?=null
                    fun change(pos:Offset) {
                        token?.let {
                            val a=(pos.x/size.width*359).roundToInt().coerceIn(0,359)
                            val e=(75-pos.y/size.height*90).roundToInt().coerceIn(-15,75)
                            latestPreview(it,LightAim(a,e))
                        }
                    }
                    try {
                        detectDragGestures(onDragStart={token=latestBegin();change(it)},
                            onDragEnd={token?.let {latestEnd(it,true)};token=null},
                            onDragCancel={token?.let {latestEnd(it,false)};token=null}) { c,_->change(c.position) }
                    } finally {token?.let {latestEnd(it,false)}}
                }) {
                    val w=size.width;val h=size.height
                    for(i in 1..3) {
                        drawLine(StudioStroke,Offset(w*i/4,0f),Offset(w*i/4,h))
                        drawLine(StudioStroke,Offset(0f,h*i/4),Offset(w,h*i/4))
                    }
                    val pos=Offset((aim.azimuth/359f*w).coerceIn(6.dp.toPx(),w-6.dp.toPx()),
                        ((75-aim.elevation)/90f*h).coerceIn(6.dp.toPx(),h-6.dp.toPx()))
                    drawCircle(StudioAccent,6.dp.toPx(),pos)
                }
            LightAngleDial(aim,enabled,begin,preview,end,commit)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.studio_light_angles,aim.azimuth,aim.elevation),
                    style=MaterialTheme.typography.labelMedium.copy(fontFeatureSettings="tnum"))
                TextButton(onClick={commit(null)},enabled=enabled,modifier=Modifier.heightIn(min=48.dp)){
                    Text(stringResource(R.string.studio_reset_pad))
                }
            }
        }
    }
}

@Composable private fun LightAngleDial(aim:LightAim,enabled:Boolean,begin:()->Long?,
    preview:(Long,LightAim)->Unit,end:(Long,Boolean)->Unit,commit:(LightAim?)->Unit) {
    val haptic=LocalHapticFeedback.current
    val current by rememberUpdatedState(aim)
    val b by rememberUpdatedState(begin);val p by rememberUpdatedState(preview)
    val e by rememberUpdatedState(end);val c by rememberUpdatedState(commit)
    val label=stringResource(R.string.studio_light_azimuth)
    Canvas(Modifier.size(72.dp).semantics {
        contentDescription=label
        progressBarRangeInfo=ProgressBarRangeInfo(aim.azimuth.toFloat(),0f..359f)
        if(!enabled) disabled()
        setProgress {
            val accepted=accessibleProgress(enabled,it,0.0..359.0)
            if(accepted==null) false else {c(current.withAzimuth(accepted.roundToInt()));true}
        }
    }.pointerInput(enabled) {
        if(!enabled) return@pointerInput
        var token:Long?=null
        var prior=0.0;var raw=0.0;var last=0
        fun angle(pos:Offset)=Math.toDegrees(atan2((pos.y-size.height/2f).toDouble(),(pos.x-size.width/2f).toDouble()))
        try {
            detectDragGestures(onDragStart={token=b();prior=angle(it);raw=current.azimuth.toDouble();last=raw.roundToInt()/5},
                onDragEnd={token?.let {e(it,true)};token=null},
                onDragCancel={token?.let {e(it,false)};token=null}) { change,_ ->
                token?.let { id ->
                    val next=angle(change.position)
                    raw+=(next-prior+540)%360-180
                    prior=next
                    val az=Math.floorMod(raw.roundToInt(),360)
                    val tick=az/5
                    if(tick!=last) {
                        haptic.performHapticFeedback(if(az%90<=4) HapticFeedbackType.SegmentTick else HapticFeedbackType.SegmentFrequentTick)
                        last=tick
                    }
                    p(id,current.withAzimuth(az))
                }
            }
        } finally {token?.let {e(it,false)}}
    }) {
        val radius=size.minDimension/2-3.dp.toPx()
        drawCircle(StudioStroke,radius,style=Stroke(1.dp.toPx()))
        for(i in 0 until 36) {
            val a=i*PI/18
            val outer=Offset(cos(a).toFloat(),sin(a).toFloat())
            drawLine(StudioMuted,center+outer*(radius-3.dp.toPx()),center+outer*(radius-(if(i%9==0) 10.dp else 6.dp).toPx()))
        }
        val a=(aim.azimuth-90)*PI/180
        val pos=center+Offset(cos(a).toFloat(),sin(a).toFloat())*(radius-13.dp.toPx())
        drawLine(StudioAccent,center,pos,2.dp.toPx())
        drawCircle(StudioAccent,4.dp.toPx(),pos)
    }
}

/** Commit one undoable distance edit per completed slider gesture. Double tap the label to return to the screen plane. */
@Composable internal fun FocusDistanceControl(manual:Double?,auto:Double,enabled:Boolean,commit:(Double?)->Unit) {
    var draft by remember(manual,auto) {mutableFloatStateOf((manual?:auto).coerceIn(.05,3.0).toFloat())}
    val latestCommit by rememberUpdatedState(commit)
    val label=stringResource(R.string.focus_distance)
    val sliderLabel=stringResource(R.string.focus_distance_adjust)
    val reset=stringResource(R.string.focus_screen_center)
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f).heightIn(min=48.dp)
            .clearAndSetSemantics {
                contentDescription=label
                if(!enabled) disabled()
                customActions=if(enabled) listOf(CustomAccessibilityAction(reset){latestCommit(null);true}) else emptyList()
            }.pointerInput(enabled) {if(enabled) detectTapGestures(onDoubleTap={latestCommit(null)})},
            verticalArrangement=Arrangement.Center) {
            Text(label,style=MaterialTheme.typography.labelLarge)
            Text(if(manual==null) reset else stringResource(R.string.focus_distance_value,draft),
                style=MaterialTheme.typography.labelMedium,color=StudioMuted)
        }
        StudioToolButton(R.string.focus_screen_center,8,enabled){commit(null)}
    }
    Slider(draft,{draft=it},enabled=enabled,valueRange=.05f..3f,
        onValueChangeFinished={commit(draft.toDouble().coerceIn(.05,3.0))},
        modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).semantics { contentDescription=sliderLabel })
}
