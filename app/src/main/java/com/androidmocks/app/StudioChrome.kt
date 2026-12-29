package com.androidmocks.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.androidmocks.model.StillAspect

internal const val STUDIO_INSPECTOR_TAB_STRIP="studio_inspector_tab_strip"
internal const val STUDIO_INSPECTOR_CONTENT="studio_inspector_content"
internal fun studioInspectorTabTag(label:Int)="studio_inspector_tab_$label"

/** The editor canvas is independent of tools, warnings and the export sheet. */
@Composable internal fun StudioChrome(tab: IntState, changeTab: (Int)->Unit, aspect: StillAspect, dragging: Boolean,
    status: Int, canUndo: Boolean, canRedo: Boolean, undo:()->Unit, redo:()->Unit,
    projects:()->Unit, enabled:Boolean, export:()->Unit, viewport:()->FixtureViewport, longEdge:Int,
    saveFailed:Boolean,recovered:Boolean,missing:Boolean,actionFailed:Boolean,retry:()->Unit,recoveryCopy:()->Unit,priorFailedCopy:(()->Unit)?,
    reviewSavedRecovery:(()->Unit)?,retryRenderer:(()->Unit)?,primaryTools:@Composable (Boolean)->Unit,tools:@Composable ColumnScope.()->Unit) {
    val tabs=listOf(R.string.studio_device,R.string.studio_camera,R.string.studio_lighting,R.string.studio_background,R.string.studio_motion)
    val aspectLabel=stringResource(AspectLabels[aspect.ordinal])
    val fontScale=LocalDensity.current.fontScale
    val largeText=fontScale>=1.5f
    var actionsOpen by remember { mutableStateOf(false) }
    // Insets and font scale can reparent the controls between the pinned dock and
    // its scroll body. Move their composition instead of mounting new semantic
    // identities for the same physical actions.
    val currentPrimaryTools=rememberUpdatedState(primaryTools)
    val transport=remember {
        movableContentOf<Boolean> { pinned -> currentPrimaryTools.value(pinned) }
    }
    val dock: @Composable (Modifier)->Unit = { modifier ->
        Surface(modifier.alpha(if(dragging) .2f else 1f),color=StudioDock) {
            Column(Modifier.fillMaxSize()) {
                val scroll=key(tab.intValue) { rememberScrollState() }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    // Keep the transport independent of inspector scroll on compact phones.
                    // At very short or enlarged-text sizes, keep every action scrollable.
                    val pinned=maxHeight >= (if(largeText) 260.dp else 160.dp)
                    Column(Modifier.fillMaxSize()) {
                        if(pinned) transport(true)
                        Column(Modifier.weight(1f).fillMaxWidth()
                            .semantics { testTagsAsResourceId=true }.testTag(STUDIO_INSPECTOR_CONTENT)
                            .verticalScroll(scroll).padding(14.dp),
                            verticalArrangement=Arrangement.spacedBy(10.dp)) {
                            if(!pinned) transport(false)
                            tools()
                        }
                    }
                }
                HorizontalDivider(color=StudioStroke)
                BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min=56.dp)) {
                    // Keep all five mode switches visible at ordinary text size on 320dp
                    // phones; use a scrollable strip rather than shrinking enlarged text.
                    val compact=maxWidth in 300.dp..399.dp && fontScale<=1.1f
                    val strip=Modifier.fillMaxWidth().heightIn(min=56.dp).selectableGroup()
                        .semantics { testTagsAsResourceId=true }.testTag(STUDIO_INSPECTOR_TAB_STRIP)
                    Row(if (compact) strip else strip.horizontalScroll(rememberScrollState()),
                        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                        // Read the same observable selection from inside this
                        // constraints subcomposition, not a captured scalar. The
                        // visible tool pane must never disagree with its tab.
                        val selectedIndex=tab.intValue
                        tabs.forEachIndexed { index,label ->
                            val name=stringResource(label)
                            val selected=selectedIndex==index
                            val identity=Modifier.testTag(studioInspectorTabTag(label))
                                .semantics { contentDescription=name; testTagsAsResourceId=true }
                            if (compact) {
                                Tab(selected=selected,onClick={changeTab(index)},
                                    modifier=Modifier.weight(1f).heightIn(min=48.dp).then(identity)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else StudioDock),
                                    selectedContentColor=MaterialTheme.colorScheme.onSecondaryContainer,
                                    unselectedContentColor=MaterialTheme.colorScheme.onSurface) {
                                    Box(Modifier.padding(horizontal=2.dp),contentAlignment=Alignment.Center) {
                                        Text(name,maxLines=1,overflow=TextOverflow.Ellipsis,
                                            style=MaterialTheme.typography.labelMedium)
                                    }
                                }
                            } else FilterChip(selected=selected,onClick={changeTab(index)},
                                modifier=Modifier.heightIn(min=48.dp).then(identity).semantics { role=Role.Tab },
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
            if(status!=R.string.fixture_ready || saveFailed || priorFailedCopy!=null || recovered || missing || actionFailed) {
                Surface(Modifier.align(Alignment.TopCenter).padding(8.dp).fillMaxWidth(.95f).heightIn(max=140.dp),
                    shape=RoundedCornerShape(10.dp),color=StudioDock.copy(alpha=.94f)) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(10.dp)) {
                        if(status!=R.string.fixture_ready) Text(stringResource(status),style=MaterialTheme.typography.bodySmall)
                        retryRenderer?.let { retryPreview ->
                            TextButton(onClick=retryPreview,enabled=enabled && !dragging,
                                modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.RETRY_RENDERER)) {
                                Text(stringResource(R.string.fixture_retry_renderer))
                            }
                        }
                        if(saveFailed) {
                            Text(stringResource(R.string.project_save_failed))
                            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick=retry,modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.RETRY_PROJECT_SAVE)) {
                                    Text(stringResource(R.string.project_retry))
                                }
                                RecoveryActionButton(reviewSavedRecovery, recoveryCopy, enabled && !dragging)
                            }
                        }
                        if(!saveFailed && priorFailedCopy!=null) {
                            Text(stringResource(R.string.project_prior_failed_edit))
                            RecoveryActionButton(null, priorFailedCopy, enabled && !dragging)
                        }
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
                            DropdownMenuItem(text={Text(stringResource(R.string.project_list))},enabled=enabled,
                                onClick={actionsOpen=false;projects()},modifier=Modifier.heightIn(min=48.dp))
                            DropdownMenuItem(text={Text(stringResource(R.string.studio_undo))},enabled=canUndo,
                                onClick={actionsOpen=false;undo()},modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.UNDO_SCENE))
                            DropdownMenuItem(text={Text(stringResource(R.string.studio_redo))},enabled=canRedo,
                                onClick={actionsOpen=false;redo()},modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.REDO_SCENE))
                            DropdownMenuItem(text={Text(aspectLabel)},enabled=enabled,
                                onClick={actionsOpen=false;export()},modifier=Modifier.heightIn(min=48.dp))
                        }
                    }
                } else Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                TextButton(onClick=projects,enabled=enabled,modifier=Modifier.heightIn(min=48.dp)){Text(stringResource(R.string.project_list))}
                TextButton(onClick=undo,enabled=canUndo,modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.UNDO_SCENE)){Text(stringResource(R.string.studio_undo))}
                TextButton(onClick=redo,enabled=canRedo,modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.REDO_SCENE)){Text(stringResource(R.string.studio_redo))}
                OutlinedButton(onClick=export,modifier=Modifier.heightIn(min=48.dp)){Text(aspectLabel,maxLines=1)}
                }
                val exportLabel=stringResource(R.string.studio_export)
                Button(onClick=export,enabled=enabled,modifier=Modifier.heightIn(min=48.dp)
                    .studioActionId(StudioActionId.EXPORT).semantics { contentDescription=exportLabel }){Text(exportLabel)}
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

/** Material can expose a button's painted Text as a separate accessibility node.
 * Bind the name and callback to the same receipt on the actionable, tagged node.
 * Do not replace its native role, enabled state or click action. */
@Composable
private fun RecoveryActionButton(review:(()->Unit)?,save:()->Unit,enabled:Boolean) {
    val name=stringResource(if(review==null) R.string.project_recovery_copy else R.string.project_review_saved_copy)
    TextButton(onClick=review ?: save,enabled=enabled,
        modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.PROJECT_RECOVERY_COPY)
            .semantics { contentDescription=name }) {
        Text(name)
    }
}
