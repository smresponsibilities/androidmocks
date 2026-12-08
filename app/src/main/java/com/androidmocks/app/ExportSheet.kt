package com.androidmocks.app

import android.os.Build
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.androidmocks.model.StillAspect
import com.androidmocks.model.StudioFocus
import com.androidmocks.model.StillSize
import com.androidmocks.model.PlayPreset

internal val AspectLabels=listOf(R.string.still_match,R.string.ratio_square,R.string.ratio_portrait,
    R.string.ratio_classic,R.string.ratio_story,R.string.ratio_landscape,R.string.ratio_classic_landscape,R.string.ratio_wide_portrait,
    R.string.ratio_feature,R.string.ratio_fold_outer,R.string.ratio_fold_outer_landscape)

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun ExportSheet(aspect:StillAspect,longEdge:Int,transparent:Boolean,format:StillFormat,busy:Boolean,status:Int,
    motionTime:Long?,focus:StudioFocus,message:Int,chooseAspect:(StillAspect)->Unit,chooseEdge:(Int)->Unit,
    chooseTransparent:(Boolean)->Unit,chooseFormat:(StillFormat)->Unit,dismiss:()->Unit,save:(Boolean)->Unit,
    play:PlayPreset?,choosePlay:(PlayPreset)->Unit,previewWidth:Int,previewHeight:Int,
    videoAvailable:Boolean,pickBatch:()->Unit,openVideo:(()->Unit)?) {
    ModalBottomSheet(onDismissRequest=dismiss,containerColor=StudioDock,
        sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=8.dp),
            verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f,fill=false).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.studio_current_frame),style=MaterialTheme.typography.headlineSmall,
                    modifier=Modifier.weight(1f))
                if(videoAvailable) OutlinedButton(onClick={openVideo?.invoke()},enabled=!busy && openVideo!=null,
                    modifier=Modifier.heightIn(min=48.dp)) {Text(stringResource(R.string.studio_full_video))}
            }
            Text(stringResource(R.string.still_aspect),style=MaterialTheme.typography.labelMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                StillAspect.entries.forEachIndexed { index,candidate ->
                    val name=stringResource(AspectLabels[index])
                    FilterChip(selected=aspect==candidate,enabled=!busy,onClick={chooseAspect(candidate)},
                        modifier=Modifier.heightIn(min=48.dp).semantics { contentDescription=name },label={Text(name)})
                }
            }
            if(motionTime!=null) Text(stringResource(R.string.motion_export_frame,motionTime/1_000_000.0))
            Text(stringResource(R.string.still_resolution),style=MaterialTheme.typography.labelMedium)
            fun dimensions(edge:Int):StillSize? = aspect.size(edge) ?: if(previewWidth>0 && previewHeight>0)
                StillSize.fromViewport(previewWidth,previewHeight,edge) else null
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                val baseEdge=if(aspect==StillAspect.FEATURE) 512 else 640
                for((index,edge) in listOf(baseEdge,baseEdge*2,baseEdge*3).withIndex()) {
                    val actual=dimensions(edge)
                    val label=if(actual!=null) stringResource(R.string.still_scale_label,index+1,actual.width,actual.height)
                        else stringResource(R.string.still_edge,edge)
                    FilterChip(selected=play==null && longEdge==edge,enabled=!busy && play==null,onClick={chooseEdge(edge)},
                        modifier=Modifier.heightIn(min=48.dp),label={Text(label)})
                }
                for(edge in listOf(1080,1440,2048)) FilterChip(selected=play==null && longEdge==edge,enabled=!busy && play==null,onClick={chooseEdge(edge)},
                    modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.still_edge,edge))})
            }
            dimensions(longEdge)?.let { Text(stringResource(R.string.canvas_dimensions,it.width,it.height)) }
            Text(stringResource(R.string.still_play_presets),style=MaterialTheme.typography.labelMedium)
            val playLabels=listOf(R.string.play_phone,R.string.play_landscape,R.string.play_feature,R.string.play_fold_square,
                R.string.play_fold_inner_landscape,R.string.play_fold_inner_portrait,R.string.play_fold_outer_portrait,R.string.play_fold_outer_landscape)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                PlayPreset.entries.forEachIndexed { index,preset ->
                    FilterChip(selected=play==preset,enabled=!busy,onClick={choosePlay(preset)},
                        modifier=Modifier.heightIn(min=48.dp),label={
                            Column {Text(stringResource(playLabels[index]));Text("${preset.size.width} × ${preset.size.height}",
                                style=MaterialTheme.typography.labelSmall)}
                        })
                }
            }
            if(play!=null) Text(stringResource(R.string.still_play_opaque),style=MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.still_format),style=MaterialTheme.typography.labelMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                FilterChip(selected=format==StillFormat.PNG,enabled=!busy,onClick={chooseFormat(StillFormat.PNG)},
                    modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.still_format_png))})
                FilterChip(selected=format==StillFormat.JPEG,enabled=!busy,onClick={chooseFormat(StillFormat.JPEG)},
                    modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.still_format_jpeg))})
            }
            if(format==StillFormat.JPEG) Text(stringResource(R.string.still_jpeg_background_note),style=MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                FilterChip(selected=transparent,enabled=!busy && play==null && format==StillFormat.PNG,onClick={chooseTransparent(true)},modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.still_transparent))})
                FilterChip(selected=!transparent,enabled=!busy,onClick={chooseTransparent(false)},modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.still_background))})
            }
            if(transparent && focus!=StudioFocus.OFF) Text(stringResource(R.string.focus_transparent_export_note),style=MaterialTheme.typography.bodySmall)
            if(Build.VERSION.SDK_INT>=29) OutlinedButton(onClick=pickBatch,enabled=!busy && status==R.string.fixture_ready,
                modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) {Text(stringResource(R.string.batch_still_export))}
        }
        HorizontalDivider(color=StudioStroke)
        // Primary actions stay outside the settings scroll region.
        val saveEnabled=!busy && status==R.string.fixture_ready
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),
            verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
            Button(onClick={save(false)},enabled=saveEnabled,modifier=Modifier.weight(1f).heightIn(min=48.dp)) {
                Text(stringResource(if(format==StillFormat.PNG) R.string.still_save else R.string.still_save_jpeg))
            }
            if(Build.VERSION.SDK_INT>=29) OutlinedButton(onClick={save(true)},enabled=saveEnabled,
                modifier=Modifier.weight(1f).heightIn(min=48.dp)) {Text(stringResource(R.string.still_gallery))}
        }
        if(message!=0) Text(stringResource(message),modifier=Modifier.heightIn(max=72.dp).verticalScroll(rememberScrollState()))
        }
    }
}
