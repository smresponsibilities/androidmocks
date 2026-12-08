package com.androidmocks.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.androidmocks.model.StillAspect

/** The editor canvas is independent of tools, warnings and the export sheet. */
@Composable internal fun StudioChrome(tab: Int, changeTab: (Int)->Unit, aspect: StillAspect, chooseAspect:(StillAspect)->Unit, dragging: Boolean,
    status: Int, canUndo: Boolean, canRedo: Boolean, undo:()->Unit, redo:()->Unit,
    projects:()->Unit, enabled:Boolean, export:()->Unit, viewport:()->FixtureViewport, longEdge:Int,
    saveFailed:Boolean,recovered:Boolean,missing:Boolean,actionFailed:Boolean,retry:()->Unit,
    videoAvailable:Boolean,videoMode:Boolean,changeMode:(Boolean)->Unit,
    tools:@Composable ColumnScope.(Int)->Unit) {
    val tabs=listOf(R.string.studio_device,R.string.studio_camera,R.string.studio_lighting,R.string.studio_background,R.string.studio_motion)
    val aspectLabel=stringResource(AspectLabels[aspect.ordinal])
    val largeText=LocalDensity.current.fontScale>=1.3f
    var actionsOpen by remember { mutableStateOf(false) }
    var aspectOpen by remember { mutableStateOf(false) }
    val dockAlpha by animateFloatAsState(if(dragging) .15f else 1f,
        spring(dampingRatio=.82f,stiffness=Spring.StiffnessMediumLow),label="dock alpha")
    val dock: @Composable (Modifier)->Unit = { modifier ->
        Surface(modifier.alpha(dockAlpha),color=StudioDock) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AnimatedContent(targetState=tab,modifier=Modifier.fillMaxSize(),transitionSpec={
                        fadeIn(spring(dampingRatio=.82f,stiffness=Spring.StiffnessMediumLow)) togetherWith
                            fadeOut(spring(dampingRatio=.82f,stiffness=Spring.StiffnessMediumLow))
                    },label="inspector") { visibleTab ->
                        Column(Modifier.fillMaxSize().then(if(visibleTab!=tab) Modifier.clearAndSetSemantics {} else Modifier)
                            .verticalScroll(rememberScrollState()).padding(8.dp),
                            verticalArrangement=Arrangement.spacedBy(6.dp)) { tools(visibleTab) }
                    }
                }
                if(largeText) {
                    Row(Modifier.fillMaxWidth().heightIn(min=56.dp).horizontalScroll(rememberScrollState()),
                        verticalAlignment=Alignment.CenterVertically) {
                        tabs.forEachIndexed { index,label ->
                            if(index!=4 || (videoAvailable && videoMode)) {
                                val name=stringResource(label)
                                FilterChip(selected=tab==index,onClick={changeTab(index)},
                                    modifier=Modifier.heightIn(min=48.dp).semantics { contentDescription=name },
                                    label={Text(name,maxLines=1)})
                            }
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth().height(56.dp).background(StudioDock),
                        verticalAlignment=Alignment.CenterVertically) {
                        tabs.forEachIndexed { index,label ->
                            if(index!=4 || (videoAvailable && videoMode)) {
                                val name=stringResource(label)
                                val tint=if(tab==index) StudioAccent else StudioMuted
                                Column(Modifier.weight(1f).fillMaxHeight()
                                    .selectable(tab==index,onClick={changeTab(index)},role=Role.Tab)
                                    .semantics { contentDescription=name },
                                    horizontalAlignment=Alignment.CenterHorizontally,
                                    verticalArrangement=Arrangement.Center) {
                                    StudioGlyph(index,tint)
                                    Text(name,fontSize=11.sp,color=tint,maxLines=1)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    val preview: @Composable (Modifier)->Unit = { modifier ->
        Box(modifier.background(StudioSurround),contentAlignment=Alignment.Center) {
            AndroidView(factory={viewport()},modifier=Modifier.fillMaxSize())
            StudioCropOverlay(aspect,longEdge,Modifier.fillMaxSize())
            if(status!=R.string.fixture_ready || saveFailed || recovered || missing || actionFailed) {
                Surface(Modifier.align(Alignment.TopCenter).padding(8.dp).fillMaxWidth(.95f).heightIn(max=140.dp),
                    shape=RoundedCornerShape(10.dp),color=StudioDock.copy(alpha=.94f)) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(10.dp)) {
                        if(status!=R.string.fixture_ready) Text(stringResource(status),style=MaterialTheme.typography.bodySmall)
                        if(saveFailed) { Text(stringResource(R.string.project_save_failed));TextButton(onClick=retry){Text(stringResource(R.string.project_retry))} }
                        if(actionFailed) Text(stringResource(R.string.project_action_failed))
                        if(recovered) Text(stringResource(R.string.project_recovered))
                        if(missing) Text(stringResource(R.string.project_media_missing))
                    }
                }
            }
        }
    }
    Surface(color=StudioSurround,modifier=Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().fillMaxSize()) {
            // Paint the opaque toolbar after the preview on older SurfaceView compositors.
            BoxWithConstraints(Modifier.fillMaxWidth().zIndex(1f)) {
            val narrowActions=largeText || maxWidth<360.dp
            val fullModes=maxWidth>=376.dp
            val aspectWidth=if(maxWidth>=328.dp) 56.dp else 48.dp
            Row(Modifier.background(StudioSurround).fillMaxWidth().heightIn(min=48.dp).padding(horizontal=4.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(0.dp)) {
                if(narrowActions) {
                    // Keep both primary affordances visible instead of clipping a long
                    // action strip. Secondary controls retain their actual callbacks.
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(onClick={actionsOpen=true},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) {
                            Text(stringResource(R.string.studio_actions))
                        }
                        DropdownMenu(expanded=actionsOpen,onDismissRequest={actionsOpen=false}) {
                            if(videoAvailable) {
                                DropdownMenuItem(text={Text(stringResource(R.string.studio_mode_photo))},enabled=enabled,
                                    onClick={actionsOpen=false;changeMode(false)},modifier=Modifier.heightIn(min=48.dp))
                                DropdownMenuItem(text={Text(stringResource(R.string.studio_mode_video))},enabled=enabled,
                                    onClick={actionsOpen=false;changeMode(true)},modifier=Modifier.heightIn(min=48.dp))
                            }
                            DropdownMenuItem(text={Text(stringResource(R.string.project_list))},enabled=enabled,
                                onClick={actionsOpen=false;projects()},modifier=Modifier.heightIn(min=48.dp))
                            DropdownMenuItem(text={Text(stringResource(R.string.studio_undo))},enabled=canUndo,
                                onClick={actionsOpen=false;undo()},modifier=Modifier.heightIn(min=48.dp))
                            DropdownMenuItem(text={Text(stringResource(R.string.studio_redo))},enabled=canRedo,
                                onClick={actionsOpen=false;redo()},modifier=Modifier.heightIn(min=48.dp))
                            DropdownMenuItem(text={Text(aspectLabel)},enabled=enabled,
                                onClick={actionsOpen=false;aspectOpen=true},modifier=Modifier.heightIn(min=48.dp))
                        }
                    }
                } else {
                    StudioToolButton(R.string.project_list,5,enabled,projects)
                    StudioToolButton(R.string.studio_undo,6,canUndo,undo)
                    StudioToolButton(R.string.studio_redo,7,canRedo,redo)
                    if(videoAvailable) {
                        Row(Modifier.weight(1f),verticalAlignment=Alignment.CenterVertically) {
                            if(fullModes) {
                                StudioModeButton(R.string.studio_mode_photo,!videoMode,enabled,{changeMode(false)},Modifier.weight(1f))
                                StudioModeButton(R.string.studio_mode_video,videoMode,enabled,{changeMode(true)},Modifier.weight(1f))
                            } else {
                                // On 320dp keep each action at least 48dp; the
                                // compact switch exposes the destination mode.
                                StudioModeButton(if(videoMode) R.string.studio_mode_photo else R.string.studio_mode_video,
                                    true,enabled,{changeMode(!videoMode)},Modifier.weight(1f),destinationAction=true)
                            }
                        }
                    } else Spacer(Modifier.weight(1f))
                }
                val aspectTitle=stringResource(R.string.still_aspect)
                Box {
                    if(!narrowActions) Box(Modifier.width(aspectWidth).height(48.dp)
                        .clickable(enabled=enabled,role=Role.Button,onClick={aspectOpen=true})
                        .semantics {contentDescription="$aspectTitle: $aspectLabel"},contentAlignment=Alignment.Center) {
                        Box(Modifier.fillMaxWidth().height(30.dp).padding(horizontal=1.dp)
                            .background(StudioChip,RoundedCornerShape(15.dp)),contentAlignment=Alignment.Center) {
                            Text((if(aspect==StillAspect.MATCH) stringResource(R.string.aspect_fit_short) else aspectLabel)+" ▾",
                                color=StudioInk,fontSize=10.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                        }
                    }
                    DropdownMenu(expanded=aspectOpen,onDismissRequest={aspectOpen=false}) {
                        StillAspect.entries.forEachIndexed { index,item ->
                            DropdownMenuItem(text={Text(stringResource(AspectLabels[index]))},enabled=enabled,
                                onClick={aspectOpen=false;chooseAspect(item)},modifier=Modifier.heightIn(min=48.dp))
                        }
                    }
                }
                val exportLabel=stringResource(R.string.studio_export)
                if(narrowActions) Button(onClick=export,enabled=enabled,modifier=Modifier.heightIn(min=48.dp)
                    .semantics { contentDescription=exportLabel }){Text(exportLabel)}
                else Box(Modifier.width(68.dp).height(48.dp)
                    .clickable(enabled=enabled,role=Role.Button,onClick=export)
                    .semantics { contentDescription=exportLabel },contentAlignment=Alignment.Center) {
                    Box(Modifier.fillMaxWidth().height(34.dp).padding(horizontal=2.dp)
                        .background(if(enabled) StudioAccent else StudioChip,RoundedCornerShape(17.dp)),
                        contentAlignment=Alignment.Center) {
                        Text(exportLabel,fontSize=14.sp,color=if(enabled) StudioAccentInk else StudioMuted,
                            fontWeight=androidx.compose.ui.text.font.FontWeight.SemiBold,maxLines=1)
                    }
                }
            }
            }
            HorizontalDivider(color=StudioStroke)
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                if(maxWidth>=600.dp) {
                    val dockWidth=minOf(320.dp,maxWidth*.44f)
                    Row(Modifier.fillMaxSize()) {
                        preview(Modifier.weight(1f).fillMaxHeight())
                        dock(Modifier.width(dockWidth).fillMaxHeight().border(1.dp,StudioStroke))
                    }
                } else {
                    val dockHeight=if(largeText) minOf(304.dp,maxHeight*.58f)
                        else minOf(292.dp,maxHeight*.58f)
                    Column(Modifier.fillMaxSize()) {
                        preview(Modifier.weight(1f).fillMaxWidth())
                        dock(Modifier.fillMaxWidth().height(dockHeight))
                    }
                }
            }
        }
    }
}

/** Original thin-stroke glyphs; the outer 48 dp node owns each action. */
@Composable internal fun StudioGlyph(kind:Int,tint:Color,modifier:Modifier=Modifier) {
    Canvas(modifier.size(22.dp)) {
        val u=size.width/24f
        val stroke=1.75.dp.toPx()
        fun line(x:Float,y:Float,X:Float,Y:Float) =
            drawLine(tint,Offset(x*u,y*u),Offset(X*u,Y*u),stroke,StrokeCap.Round)
        fun frame(x:Float,y:Float,w:Float,h:Float,r:Float=2f) =
            drawRoundRect(tint,Offset(x*u,y*u),Size(w*u,h*u),CornerRadius(r*u),style=Stroke(stroke))
        when(kind) {
            0 -> {frame(6f,2f,12f,20f);line(10f,19f,14f,19f)}
            1 -> {line(12f,2f,12f,22f);line(2f,12f,22f,12f);line(9f,5f,12f,2f);line(15f,5f,12f,2f);line(19f,9f,22f,12f);line(19f,15f,22f,12f)}
            2 -> {drawCircle(tint,4*u,Offset(12*u,12*u),style=Stroke(stroke))
                for(i in 0 until 8) {val a=i*kotlin.math.PI/4;val x=kotlin.math.cos(a).toFloat();val y=kotlin.math.sin(a).toFloat()
                    line(12+7*x,12+7*y,12+10*x,12+10*y)}}
            3 -> {frame(3f,4f,18f,16f);line(3f,16f,9f,10f);line(9f,10f,14f,15f);line(14f,15f,21f,8f)}
            4 -> {frame(3f,4f,18f,16f);val p=Path().apply {moveTo(10*u,8*u);lineTo(16*u,12*u);lineTo(10*u,16*u);close()};drawPath(p,tint,style=Stroke(stroke))}
            5 -> {frame(3f,6f,18f,14f);line(3f,6f,9f,3f);line(9f,3f,15f,3f)}
            6,7 -> {
                val mirror=kind==7
                fun mx(x:Float)=if(mirror) 24f-x else x
                line(mx(9f),5f,mx(3f),11f);line(mx(3f),11f,mx(9f),17f)
                val p=Path().apply {moveTo(mx(3f)*u,11*u);lineTo(mx(14f)*u,11*u);quadraticTo(mx(21f)*u,11*u,mx(21f)*u,18*u)}
                drawPath(p,tint,style=Stroke(stroke,cap=StrokeCap.Round))
            }
            else -> {drawArc(tint,-55f,300f,false,Offset(4*u,4*u),Size(16*u,16*u),style=Stroke(stroke,cap=StrokeCap.Round));line(17f,2f,20f,6f);line(20f,6f,15f,7f)}
        }
    }
}
@Composable internal fun StudioToolButton(label:Int,glyph:Int,enabled:Boolean,onClick:()->Unit) {
    val name=stringResource(label)
    Box(Modifier.size(48.dp).clickable(enabled=enabled,role=Role.Button,onClick=onClick)
        .semantics { contentDescription=name },contentAlignment=Alignment.Center) {
        StudioGlyph(glyph,if(enabled) StudioInk else StudioMuted.copy(alpha=.45f))
    }
}
@Composable private fun StudioModeButton(label:Int,selected:Boolean,enabled:Boolean,onClick:()->Unit,modifier:Modifier,destinationAction:Boolean=false) {
    val name=stringResource(label)
    val fill by animateColorAsState(if(selected) StudioChip else Color.Transparent,
        spring(stiffness=Spring.StiffnessMediumLow),label="mode fill")
    val ink by animateColorAsState(if(selected) StudioAccent else StudioMuted,
        spring(stiffness=Spring.StiffnessMediumLow),label="mode ink")
    // A selected accessibility tab is not an actionable destination on Android.
    // The compact control is a button that switches TO the named mode.
    val action=if(destinationAction) Modifier.clickable(enabled=enabled,role=Role.Button,onClick=onClick)
        else Modifier.selectable(selected,enabled=enabled,onClick=onClick,role=Role.Tab)
    Box(modifier.height(48.dp).then(action)
        .semantics { contentDescription=name },contentAlignment=Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(30.dp).padding(horizontal=1.dp)
            .background(fill,RoundedCornerShape(15.dp)),
            contentAlignment=Alignment.Center) {
            Text(name,color=ink,fontSize=11.sp,maxLines=1)
        }
    }
}
