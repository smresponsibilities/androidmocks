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

internal val AspectLabels=listOf(R.string.still_match,R.string.ratio_square,R.string.ratio_portrait,
    R.string.ratio_classic,R.string.ratio_story,R.string.ratio_landscape,R.string.ratio_classic_landscape,R.string.ratio_wide_portrait)

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun ExportSheet(aspect:StillAspect,longEdge:Int,transparent:Boolean,format:StillFormat,busy:Boolean,status:Int,
    motionTime:Long?,focus:StudioFocus,message:Int,chooseAspect:(StillAspect)->Unit,chooseEdge:(Int)->Unit,
    chooseTransparent:(Boolean)->Unit,chooseFormat:(StillFormat)->Unit,dismiss:()->Unit,save:(StillDestination)->Unit) {
    ModalBottomSheet(onDismissRequest=dismiss,containerColor=StudioDock,
        sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=12.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.studio_export),style=MaterialTheme.typography.headlineSmall)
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
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                for(edge in listOf(1080,1440,2048)) FilterChip(selected=longEdge==edge,enabled=!busy,onClick={chooseEdge(edge)},
                    modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.still_edge,edge))})
            }
            aspect.size(longEdge)?.let { Text(stringResource(R.string.canvas_dimensions,it.width,it.height)) }
            Text(stringResource(R.string.still_format),style=MaterialTheme.typography.labelMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                FilterChip(selected=format==StillFormat.PNG,enabled=!busy,onClick={chooseFormat(StillFormat.PNG)},
                    modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.still_format_png))})
                FilterChip(selected=format==StillFormat.JPEG,enabled=!busy,onClick={chooseFormat(StillFormat.JPEG)},
                    modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.still_format_jpeg))})
            }
            if(format==StillFormat.JPEG) Text(stringResource(R.string.still_jpeg_background_note),style=MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                FilterChip(selected=transparent,enabled=!busy && format==StillFormat.PNG,onClick={chooseTransparent(true)},modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.still_transparent))})
                FilterChip(selected=!transparent,enabled=!busy,onClick={chooseTransparent(false)},modifier=Modifier.heightIn(min=48.dp),label={Text(stringResource(R.string.still_background))})
            }
            if(transparent && focus!=StudioFocus.OFF) Text(stringResource(R.string.focus_transparent_export_note),style=MaterialTheme.typography.bodySmall)
            Button(onClick={save(StillDestination.DOCUMENT)},enabled=!busy && status==R.string.fixture_ready,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) { Text(stringResource(if(format==StillFormat.PNG) R.string.still_save else R.string.still_save_jpeg)) }
            OutlinedButton(onClick={save(StillDestination.SHARE)},enabled=!busy && status==R.string.fixture_ready,
                modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) { Text(stringResource(R.string.still_share)) }
            if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.Q) OutlinedButton(onClick={save(StillDestination.GALLERY)},enabled=!busy && status==R.string.fixture_ready,
                modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) { Text(stringResource(R.string.still_gallery)) }
            if(message!=0) Text(stringResource(message))
        }
    }
}
