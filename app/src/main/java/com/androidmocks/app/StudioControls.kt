package com.androidmocks.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.disabled
import kotlin.math.abs
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.androidmocks.model.*
import kotlin.math.roundToInt

@Composable internal fun DeviceCards(selected:StudioDevice,labels:List<Int>,choose:(StudioDevice)->Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        listOf(StudioDevice.PHONE,StudioDevice.SLAB,StudioDevice.TABLET).forEach { device ->
            val i=device.ordinal
            FilterChip(selected==device,onClick={choose(device)},modifier=Modifier.heightIn(min=64.dp),label={
                Column(Modifier.widthIn(min=58.dp).padding(vertical=5.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                    Canvas(Modifier.size(46.dp,38.dp)) {
                        val height=size.height-4.dp.toPx()
                        val width=height*(if(device==StudioDevice.TABLET) .72f else if(device==StudioDevice.SLAB) .54f else .46f)
                        val origin=Offset((size.width-width)/2,(size.height-height)/2)
                        val radius=CornerRadius(3.dp.toPx())
                        drawRoundRect(if(device==selected) StudioAccent else StudioMuted,origin,Size(width,height),radius,style=Stroke(1.5.dp.toPx()))
                        val inset=3.dp.toPx()
                        drawRoundRect(StudioChip,origin+Offset(inset,inset),Size(width-inset*2,height-inset*2),CornerRadius(2.dp.toPx()))
                    }
                    Text(stringResource(labels[i]))
                }
            })
        }
    }
}

@Composable internal fun LightCards(selected:StudioLighting,labels:List<Int>,choose:(StudioLighting)->Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        StudioLighting.entries.forEachIndexed { i,light ->
            FilterChip(selected==light,onClick={choose(light)},modifier=Modifier.heightIn(min=48.dp),
                label={Text(stringResource(labels[i]))},leadingIcon={
                    val tint=Color(light.red,light.green,light.blue)
                    Box(Modifier.size(26.dp).background(Brush.radialGradient(listOf(tint,StudioChip)),CircleShape))
                })
        }
    }
}

@Composable internal fun BackdropCards(selected:StudioBackground,transparent:Boolean,labels:List<Int>,clear:()->Unit,choose:(StudioBackground)->Unit,customRgb:Int?=null,autoMatch:(()->Unit)?=null) {
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        FilterChip(transparent,onClick=clear,modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.still_transparent))},leadingIcon={
            Canvas(Modifier.size(22.dp)) {
                val cell=size.width/4
                for(y in 0 until 4) for(x in 0 until 4) drawRect(if((x+y)%2==0) StudioMuted else StudioChip,Offset(x*cell,y*cell),Size(cell,cell))
            }
        })
        FilterChip(!transparent && customRgb!=null && selected.gradient,onClick={autoMatch?.invoke()},
            enabled=autoMatch!=null,modifier=Modifier.heightIn(min=48.dp),
            label={Text(stringResource(R.string.studio_auto_match))},leadingIcon={
                Box(Modifier.size(26.dp).background(Brush.radialGradient(listOf(
                    if(customRgb==null) StudioAccent else Color(customRgb or 0xff000000.toInt()),StudioSurround)),CircleShape))
            })
        StudioBackground.entries.sortedByDescending { it.gradient }.forEach { bg ->
            val i=bg.ordinal
            val tint=Color(bg.red,bg.green,bg.blue)
            FilterChip(!transparent && customRgb==null && selected==bg,onClick={choose(bg)},modifier=Modifier.heightIn(min=48.dp),
                label={Text(stringResource(labels[i]))},leadingIcon={
                    if(bg.gradient) Box(Modifier.size(26.dp).background(Brush.verticalGradient(listOf(tint,StudioSurround)),CircleShape))
                    else Box(Modifier.size(26.dp).background(tint,CircleShape))
                })
        }
    }
    if(transparent) Text(stringResource(R.string.transparent_preview_note),style=MaterialTheme.typography.bodySmall,color=StudioMuted)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun PoseRulers(rig:CameraRig,device:StudioDevice,apply:(PoseAxis,Double)->Unit,
    begin:()->Long?,preview:(Long,PoseAxis,Double)->Unit,end:(Long,Boolean)->Unit,enabled:Boolean) {
    val labels=listOf(R.string.pose_yaw,R.string.pose_pitch,R.string.pose_roll,R.string.pose_zoom)
    var numeric by remember { mutableStateOf<PoseAxis?>(null) }
    for(axis in PoseAxis.entries) {
        val label=stringResource(labels[axis.ordinal]);val range=axis.range(device,rig)
        val actual=axis.value(rig,device)
        val value=actual.coerceIn(range)
        Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
            Text(label,Modifier.widthIn(min=54.dp,max=96.dp),style=MaterialTheme.typography.labelMedium)
            TactileRulerScrubber(label,value,range,axis,enabled,Modifier.weight(1f),
                begin,{token,v->preview(token,axis,v)},end,{apply(axis,it)},
                {apply(axis,axis.value(device.homeRig(),device))})
            Text(if(axis==PoseAxis.ZOOM) stringResource(R.string.pose_percent,value.roundToInt()) else stringResource(R.string.pose_degrees,value.roundToInt()),
                Modifier.widthIn(min=60.dp).heightIn(min=48.dp).combinedClickable(enabled=enabled,onClick={numeric=axis},
                    onDoubleClick={apply(axis,axis.value(device.homeRig(),device))}).padding(10.dp),color=StudioAccent,
                style=MaterialTheme.typography.labelLarge.copy(fontFeatureSettings="tnum"))
        }
    }
    numeric?.let { axis ->
        val range=axis.range(device,rig)
        var input by remember(axis) { mutableStateOf(axis.value(rig,device).roundToInt().toString()) }
        val parsed=input.toDoubleOrNull()?.takeIf { it.isFinite() && it in range }
        AlertDialog(onDismissRequest={numeric=null},title={Text(stringResource(labels[axis.ordinal]))},
            text={OutlinedTextField(input,{input=it.take(16)},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Text),isError=parsed==null)},
            confirmButton={TextButton(onClick={parsed?.let { apply(axis,it);numeric=null }},enabled=parsed!=null){Text(stringResource(android.R.string.ok))}},
            dismissButton={TextButton(onClick={numeric=null}){Text(stringResource(android.R.string.cancel))}})
    }
}

/** Absolute accessibility progress; relative ruler drag is a single reversible edit.
 * Gesture detector keys exclude live values, so recomposition cannot restart a drag.
 */
@Composable private fun TactileRulerScrubber(label:String,value:Double,range:ClosedFloatingPointRange<Double>,
    axis:PoseAxis,enabled:Boolean,modifier:Modifier,begin:()->Long?,preview:(Long,Double)->Unit,
    end:(Long,Boolean)->Unit,apply:(Double)->Unit,reset:()->Unit) {
    val haptic=LocalHapticFeedback.current
    val current by rememberUpdatedState(value)
    val beginLatest by rememberUpdatedState(begin)
    val previewLatest by rememberUpdatedState(preview)
    val endLatest by rememberUpdatedState(end)
    val applyLatest by rememberUpdatedState(apply)
    val deltaPerDp=if(axis==PoseAxis.ZOOM) .55 else .65
    val resetLabel=stringResource(R.string.fixture_reset)
    val resetLatest by rememberUpdatedState(reset)
    Canvas(modifier.widthIn(min=48.dp).height(48.dp).clearAndSetSemantics {
        contentDescription=label
        progressBarRangeInfo=ProgressBarRangeInfo(value.toFloat(),range.start.toFloat()..range.endInclusive.toFloat())
        if(!enabled) disabled()
        customActions=if(enabled) listOf(CustomAccessibilityAction(resetLabel) {resetLatest();true}) else emptyList()
        setProgress { requested ->
            val accepted=accessibleProgress(enabled,requested,range)
            if(accepted==null) false else {applyLatest(accepted);true}
        }
    }.pointerInput(axis,range.start,range.endInclusive,enabled) {
        if(!enabled) return@pointerInput
        var token:Long?=null
        var raw=0.0
        var last=0
        try {
            detectHorizontalDragGestures(
                onDragStart={
                    token=beginLatest()
                    raw=current
                    last=raw.roundToInt()
                },
                onDragCancel={token?.let { endLatest(it,false) };token=null},
                onDragEnd={token?.let { endLatest(it,true) };token=null},
                onHorizontalDrag={_,dx->
                    token?.let { id ->
                        raw=(raw+dx/density*deltaPerDp).coerceIn(range)
                        val snap=if(axis==PoseAxis.ZOOM) listOf(100.0) else listOf(-180.0,-90.0,-45.0,0.0,45.0,90.0,180.0)
                        val nearest=snap.filter { it in range }.minByOrNull { abs(it-raw) }
                        val next=if(nearest!=null && abs(nearest-raw)<=1.5) nearest else raw
                        val step=next.roundToInt()
                        if(step!=last) {
                            haptic.performHapticFeedback(if(nearest!=null && next==nearest)
                                HapticFeedbackType.SegmentTick else HapticFeedbackType.SegmentFrequentTick)
                            last=step
                        }
                        previewLatest(id,next)
                    }
                }
            )
        } finally {
            token?.let { endLatest(it,false) }
        }
    }) {
        val spacing=6.dp.toPx()
        val major=5
        val center=size.width/2
        val first=kotlin.math.floor(value).toInt()
        val fraction=(value-first).toFloat()
        for(offset in -((size.width/spacing).toInt()/2+2)..((size.width/spacing).toInt()/2+2)) {
            val tick=first+offset
            if(tick.toDouble() !in range) continue
            val x=center+(offset-fraction)*spacing
            if(x !in 0f..size.width) continue
            val isMajor=tick%major==0
            val length=(if(isMajor) 16.dp else 8.dp).toPx()
            drawLine(if(isMajor) StudioMuted else StudioStroke,Offset(x,size.height/2-length/2),
                Offset(x,size.height/2+length/2),1.dp.toPx())
        }
        drawLine(StudioAccent,Offset(center,8.dp.toPx()),Offset(center,size.height-8.dp.toPx()),2.dp.toPx())
    }
}

@Composable internal fun PaletteCards(palette:List<Int>,selected:Int?,transparent:Boolean,enabled:Boolean,choose:(Int)->Unit) {
    if(palette.isEmpty() && selected==null) return
    Text(stringResource(R.string.photo_palette),style=MaterialTheme.typography.labelMedium)
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        val colors=(palette+listOfNotNull(selected)).distinct()
        for(rgb in colors) {
            val hex="#"+rgb.toString(16).padStart(6,'0').uppercase(java.util.Locale.ROOT)
            FilterChip(selected=!transparent && selected==rgb,enabled=enabled && rgb in palette,
                onClick={choose(rgb)},modifier=Modifier.heightIn(min=48.dp),
                label={Text(hex)},leadingIcon={Box(Modifier.size(24.dp).background(Color(rgb or 0xff000000.toInt()),CircleShape))})
        }
    }
    Text(stringResource(R.string.photo_palette_note),style=MaterialTheme.typography.bodySmall,color=StudioMuted)
}
