package com.androidmocks.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.androidmocks.model.StillAspect

/** The editor canvas is independent of tools, warnings and the export sheet. */
@Composable internal fun StudioChrome(tab: Int, changeTab: (Int)->Unit, aspect: StillAspect, dragging: Boolean,
    status: Int, canUndo: Boolean, canRedo: Boolean, undo:()->Unit, redo:()->Unit,
    projects:()->Unit, enabled:Boolean, export:()->Unit, viewport:()->FixtureViewport, longEdge:Int,
    saveFailed:Boolean,recovered:Boolean,missing:Boolean,actionFailed:Boolean,retry:()->Unit,
    videoAvailable:Boolean,videoMode:Boolean,changeMode:(Boolean)->Unit,
    tools:@Composable ColumnScope.(Int)->Unit) {
    val tabs=listOf(R.string.studio_device,R.string.studio_camera,R.string.studio_lighting,R.string.studio_background,R.string.studio_motion)
    val aspectLabel=stringResource(AspectLabels[aspect.ordinal])
    val largeText=LocalDensity.current.fontScale>=1.5f
    var actionsOpen by remember { mutableStateOf(false) }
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
                            .verticalScroll(rememberScrollState()).padding(14.dp),
                            verticalArrangement=Arrangement.spacedBy(10.dp)) { tools(visibleTab) }
                    }
                }
                HorizontalDivider(color=StudioStroke)
                Row(Modifier.fillMaxWidth().heightIn(min=56.dp).horizontalScroll(rememberScrollState()),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    tabs.forEachIndexed { index,label ->
                        AnimatedVisibility(index!=4 || (videoAvailable && videoMode),
                            enter=fadeIn(spring(stiffness=Spring.StiffnessMediumLow)),
                            exit=fadeOut(spring(stiffness=Spring.StiffnessMediumLow))) {
                            val name=stringResource(label)
                            FilterChip(selected=tab==index,onClick={changeTab(index)},
                                modifier=Modifier.heightIn(min=48.dp).semantics { contentDescription=name },
                                label={Text(name,maxLines=1)})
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
            Row(Modifier.zIndex(1f).background(StudioSurround).fillMaxWidth().heightIn(min=48.dp).padding(horizontal=8.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                if(largeText) {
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
                                onClick={actionsOpen=false;export()},modifier=Modifier.heightIn(min=48.dp))
                        }
                    }
                } else Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                if(videoAvailable) {
                    FilterChip(!videoMode,onClick={changeMode(false)},enabled=enabled,modifier=Modifier.heightIn(min=48.dp),
                        label={Text(stringResource(R.string.studio_mode_photo))})
                    FilterChip(videoMode,onClick={changeMode(true)},enabled=enabled,modifier=Modifier.heightIn(min=48.dp),
                        label={Text(stringResource(R.string.studio_mode_video))})
                }
                TextButton(onClick=projects,enabled=enabled,modifier=Modifier.heightIn(min=48.dp)){Text(stringResource(R.string.project_list))}
                TextButton(onClick=undo,enabled=canUndo,modifier=Modifier.heightIn(min=48.dp)){Text(stringResource(R.string.studio_undo))}
                TextButton(onClick=redo,enabled=canRedo,modifier=Modifier.heightIn(min=48.dp)){Text(stringResource(R.string.studio_redo))}
                OutlinedButton(onClick=export,modifier=Modifier.heightIn(min=48.dp)){Text(aspectLabel,maxLines=1)}
                }
                val exportLabel=stringResource(R.string.studio_export)
                Button(onClick=export,enabled=enabled,modifier=Modifier.heightIn(min=48.dp)
                    .semantics { contentDescription=exportLabel }){Text(exportLabel)}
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
                    val dockHeight=minOf(248.dp,maxHeight*.46f)
                    Column(Modifier.fillMaxSize()) {
                        preview(Modifier.weight(1f).fillMaxWidth())
                        dock(Modifier.fillMaxWidth().height(dockHeight))
                    }
                }
            }
        }
    }
}
