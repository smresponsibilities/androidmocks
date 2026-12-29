package com.androidmocks.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.androidmocks.model.MotionSeconds
import com.androidmocks.model.MotionTimeline
import com.androidmocks.model.Scene

/** Read-only snapshot of authored camera keys. No media handle, settings or full project. */
internal data class SavedMotion(val projectId: String,val timeline: MotionTimeline)

internal class MotionReuseTarget(private val writer: ProjectEditorSession,scene: Scene) {
    val projectId=writer.projectId
    private val original=scene.motion
    private val device=scene.device

    fun plan(source: SavedMotion): MotionReusePlan? {
        if (source.projectId==projectId) return null
        val motion=source.timeline.forDevice(device)
        val limited=source.timeline.keyframes.zip(motion.keyframes).count { (before,after) ->
            before.rig.distanceMeters!=after.rig.distanceMeters
        }
        return MotionReusePlan(this,motion,limited)
    }

    /** A confirmation from another Activity/project/device or an edited timeline must not apply. */
    fun apply(plan: MotionReusePlan,activeWriter: ProjectEditorSession?,scene: Scene): Scene? =
        if (plan.target===this && writer===activeWriter && original===scene.motion && device==scene.device) scene.copy(motion=plan.motion)
        else null
}

internal class MotionReusePlan(internal val target: MotionReuseTarget,val motion: MotionTimeline,val distanceLimitedCount: Int)

internal enum class MotionReuseStage { LISTING,CHOOSE,READING,NO_MOTION,REVIEW,ERROR }

internal data class MotionReuseUi(val target: MotionReuseTarget,val stage: MotionReuseStage=MotionReuseStage.LISTING,
    val names: List<String> = emptyList(),val source: SavedMotion? = null,val plan: MotionReusePlan? = null)

@Composable
internal fun MotionReuseDialog(ui:MotionReuseUi,close:()->Unit,choose:(String)->Unit,back:()->Unit,apply:()->Unit) {
    val review=ui.plan
    AlertDialog(onDismissRequest=close,title={Text(stringResource(R.string.motion_reuse_action))},
        text={
            if (ui.stage==MotionReuseStage.CHOOSE) LazyColumn(Modifier.heightIn(max=310.dp),
                verticalArrangement=Arrangement.spacedBy(8.dp)) {
                item { Text(stringResource(R.string.motion_reuse_choose)) }
                if(ui.names.isEmpty()) item { Text(stringResource(R.string.motion_reuse_empty)) }
                items(ui.names,key={it}) { name ->
                    TextButton(onClick={choose(name)},modifier=Modifier.heightIn(min=48.dp)) { Text(name) }
                }
            } else Column(Modifier.heightIn(max=310.dp).verticalScroll(rememberScrollState()),
                verticalArrangement=Arrangement.spacedBy(8.dp)) {
                when(ui.stage) {
                MotionReuseStage.LISTING,MotionReuseStage.READING -> {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.motion_reuse_loading))
                }
                MotionReuseStage.CHOOSE -> Unit // handled by the bounded, lazy project list
                MotionReuseStage.NO_MOTION -> Text(stringResource(R.string.motion_reuse_no_motion))
                MotionReuseStage.ERROR -> Text(stringResource(R.string.motion_reuse_error))
                MotionReuseStage.REVIEW -> if (review!=null && ui.source!=null) {
                    Text(ui.source.projectId,style=MaterialTheme.typography.titleMedium)
                    val count=review.motion.keyframes.size
                    Text(pluralStringResource(R.plurals.motion_reuse_summary,count,count,MotionSeconds.format(review.motion.durationUs)))
                    if (review.distanceLimitedCount>0) {
                        val limited=review.distanceLimitedCount
                        Text(pluralStringResource(R.plurals.motion_reuse_distance,limited,limited))
                    }
                    Text(stringResource(R.string.motion_reuse_confirm))
                }
                }
            }
        },confirmButton={
            if (review!=null && ui.stage==MotionReuseStage.REVIEW)
                TextButton(onClick=apply) { Text(stringResource(R.string.motion_reuse_apply)) }
            else if(ui.names.isNotEmpty() && ui.stage in setOf(MotionReuseStage.NO_MOTION,MotionReuseStage.ERROR))
                TextButton(onClick=back) { Text(stringResource(R.string.motion_reuse_choose_another)) }
        },dismissButton={TextButton(onClick=close) { Text(stringResource(android.R.string.cancel)) }})
}
