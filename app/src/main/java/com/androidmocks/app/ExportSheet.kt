package com.androidmocks.app

import android.os.Build
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.androidmocks.model.MotionSeconds
import com.androidmocks.model.StillAspect
import com.androidmocks.model.StillSize
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import com.androidmocks.model.StudioFocus

internal val AspectLabels=listOf(R.string.still_match,R.string.ratio_square,R.string.ratio_portrait,
    R.string.ratio_classic,R.string.ratio_story,R.string.ratio_landscape,R.string.ratio_classic_landscape,R.string.ratio_wide_portrait)

internal data class GalleryExportReviewAction(val label:Int,val confirmAnother:Boolean,val open:()->Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun ExportSheet(aspect:StillAspect,longEdge:Int,transparent:Boolean,format:StillFormat,busy:Boolean,block:StillExportBlock?,dimensions:StillSize?,
    motionTime:Long?,focus:StudioFocus,message:Int,canCancel:Boolean,cancelPreparation:()->Unit,
    reviewGallery:GalleryExportReviewAction?,galleryPanel:GalleryReviewPanel?,chooseAspect:(StillAspect)->Unit,chooseEdge:(Int)->Unit,
    chooseTransparent:(Boolean)->Unit,chooseFormat:(StillFormat)->Unit,dismiss:()->Unit,showDevice:()->Unit,save:(StillDestination)->Unit) {
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var confirmAnotherGalleryImage by remember { mutableStateOf(false) }
    val uncertainGallery=reviewGallery?.confirmAnother==true
    val optionsEnabled = !busy && block!=StillExportBlock.PROJECT_UNAVAILABLE &&
        block!=StillExportBlock.MEDIA_ACTIVE && block!=StillExportBlock.CAMERA_ACTIVE
    val activeReview=rememberUpdatedState(galleryPanel)
    // Keep the state factory's callback identity unchanged across the content
    // swap. Back or swipe can animate before onDismissRequest, so revoke at
    // the start of dismissal rather than when the window finally disappears.
    val confirmSheetChange=remember {
        { next:SheetValue ->
            if(next==SheetValue.Hidden) activeReview.value?.revokeShare?.invoke()
            true
        }
    }
    val sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true,confirmValueChange=confirmSheetChange)
    ModalBottomSheet(onDismissRequest=dismiss,containerColor=StudioDock,sheetState=sheetState) {
        // Keep the same Android window while replacing export controls with
        // review. A retired window must not receive the one-shot Share touch.
        if(galleryPanel!=null) GalleryStillReviewContent(
            galleryPanel.copy(canShare=galleryPanel.canShare && sheetState.targetValue!=SheetValue.Hidden),dismiss)
        else Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=12.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.still_export_title),style=MaterialTheme.typography.headlineSmall)
            if (message!=0 && (busy || message!=block?.label))
                Text(stringResource(message),modifier=Modifier.studioActionId(StudioActionId.EXPORT_STATUS)
                    .semantics { liveRegion=LiveRegionMode.Polite })
            if (canCancel) OutlinedButton(onClick=cancelPreparation,
                modifier=Modifier.heightIn(min=48.dp).studioActionId(StudioActionId.CANCEL_EXPORT)) {
                Text(stringResource(R.string.still_cancel_preparation))
            }
            if(reviewGallery!=null) OutlinedButton(onClick=reviewGallery.open,
                modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).studioActionId(StudioActionId.REVIEW_GALLERY)) {
                Text(stringResource(reviewGallery.label))
            }
            val fileType=stringResource(if(format==StillFormat.PNG) R.string.still_format_png else R.string.still_format_jpeg)
            val background=stringResource(if(transparent) R.string.still_transparent else R.string.still_background)
            if (dimensions!=null) Text(stringResource(R.string.still_summary,fileType,dimensions.width,dimensions.height,background),
                style=MaterialTheme.typography.bodyMedium)
            else Text(stringResource(R.string.still_unknown_preview_size),style=MaterialTheme.typography.bodySmall)
            if(motionTime!=null) Text(stringResource(R.string.motion_export_frame,MotionSeconds.format(motionTime)),
                modifier=Modifier.studioActionId(StudioActionId.EXPORT_PLAYHEAD))
            if (block!=null) {
                if (!busy || message==0)
                    Text(stringResource(block.label),modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
                if (block==StillExportBlock.MISSING_MEDIA || block==StillExportBlock.SCREEN_FAILED) {
                    TextButton(onClick=showDevice,modifier=Modifier.heightIn(min=48.dp)) { Text(stringResource(R.string.still_go_to_device)) }
                }
            }
            TextButton(onClick={settingsOpen=!settingsOpen},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) {
                Text(stringResource(if(settingsOpen) R.string.still_settings_hide else R.string.still_settings_show))
            }
            if(settingsOpen) {
                Text(stringResource(R.string.still_aspect),style=MaterialTheme.typography.labelMedium)
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    StillAspect.entries.forEachIndexed { index,candidate ->
                        val name=stringResource(AspectLabels[index])
                        FilterChip(selected=aspect==candidate,enabled=optionsEnabled,onClick={chooseAspect(candidate)},
                            modifier=Modifier.heightIn(min=48.dp).semantics { contentDescription=name },label={Text(name)})
                    }
                }
                Text(stringResource(R.string.still_resolution),style=MaterialTheme.typography.labelMedium)
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    for(edge in listOf(1080,1440,2048)) FilterChip(selected=longEdge==edge,enabled=optionsEnabled,onClick={chooseEdge(edge)},
                        modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.still_edge,edge))})
                }
                Text(stringResource(R.string.still_format),style=MaterialTheme.typography.labelMedium)
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected=format==StillFormat.PNG,enabled=optionsEnabled,onClick={chooseFormat(StillFormat.PNG)},
                        modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.still_format_png))})
                    FilterChip(selected=format==StillFormat.JPEG,enabled=optionsEnabled,onClick={chooseFormat(StillFormat.JPEG)},
                        modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.still_format_jpeg))})
                }
                if(format==StillFormat.JPEG) Text(stringResource(R.string.still_jpeg_background_note),style=MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected=transparent,enabled=optionsEnabled && format==StillFormat.PNG,onClick={chooseTransparent(true)},modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.still_transparent))})
                    FilterChip(selected=!transparent,enabled=optionsEnabled,onClick={chooseTransparent(false)},modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.still_background))})
                }
                if(transparent && focus!=StudioFocus.OFF) Text(stringResource(R.string.focus_transparent_export_note),style=MaterialTheme.typography.bodySmall)
            }
            // Finish the common path before optional formatting; no scroll-to-save
            // through aspect/size/alpha controls on a compact or large-text screen.
            Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.Q) Button(
                    onClick={if(uncertainGallery) confirmAnotherGalleryImage=true else save(StillDestination.GALLERY)},enabled=block==null,
                    modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).studioActionId(StudioActionId.SAVE_GALLERY)) {
                    Text(stringResource(if(uncertainGallery) R.string.still_gallery_another_action else R.string.still_gallery))
                }
                OutlinedButton(onClick={save(StillDestination.DOCUMENT)},enabled=block==null,
                    modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).studioActionId(StudioActionId.SAVE_FILES)) {
                    Text(stringResource(R.string.still_save_to_files))
                }
                OutlinedButton(onClick={save(StillDestination.SHARE)},enabled=block==null,
                    modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) { Text(stringResource(R.string.still_share)) }
            }
        }
    }
    if(galleryPanel==null && uncertainGallery && confirmAnotherGalleryImage) {
        AlertDialog(onDismissRequest={confirmAnotherGalleryImage=false},
            title={Text(stringResource(R.string.still_gallery_another))},
            text={Text(stringResource(R.string.still_gallery_another_note))},
            confirmButton={TextButton(onClick={
                confirmAnotherGalleryImage=false
                if(block==null) save(StillDestination.GALLERY)
            },modifier=Modifier.heightIn(min=48.dp)) {Text(stringResource(R.string.still_gallery_new_copy))}},
            dismissButton={TextButton(onClick={confirmAnotherGalleryImage=false},modifier=Modifier.heightIn(min=48.dp)) {
                Text(stringResource(android.R.string.cancel))
            } })
    }
}
