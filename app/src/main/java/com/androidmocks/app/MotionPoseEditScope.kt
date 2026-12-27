package com.androidmocks.app

import com.androidmocks.model.MotionEase
import com.androidmocks.model.MotionStoryboard
import com.androidmocks.model.Scene
import com.androidmocks.model.StudioMotionPreset

/** In-memory authority for authoring controls already rendered for one Studio snapshot. */
internal class MotionPoseEditScope private constructor(
    private val writer:ProjectEditorSession,
    private val source:ProjectDocument,
    private val selected:Int,
) {
    fun allows(currentWriter:ProjectEditorSession?,current:ProjectDocument?,scene:Scene,index:Int):Boolean =
        currentWriter===writer && current===source && index==selected && sameScene(source,scene,index)

    companion object {
        fun capture(writer:ProjectEditorSession?,source:ProjectDocument?,scene:Scene,index:Int):MotionPoseEditScope? {
            if(writer==null || source==null || writer.projectId!=source.projectId || !sameScene(source,scene,index))
                return null
            return MotionPoseEditScope(writer,source,index)
        }

        private fun sameScene(source:ProjectDocument,scene:Scene,index:Int):Boolean =
            source.motionIndex==index && source.scene.motion===scene.motion && source.scene==scene
    }
}

/** Keep delayed actions from choosing their target again when they finally arrive. */
internal sealed interface MotionPoseUiAction {
    data object Add:MotionPoseUiAction
    data object Replace:MotionPoseUiAction
    data object Remove:MotionPoseUiAction
    data class Insert(val displayedTimeUs:Long?):MotionPoseUiAction
    data class Select(val index:Int):MotionPoseUiAction
    data class Move(val index:Int,val timeUs:Long):MotionPoseUiAction
    data class Timing(val holdUs:Long,val transitionUs:Long,val ease:MotionEase):MotionPoseUiAction
    data class Preset(val preset:StudioMotionPreset):MotionPoseUiAction
    data class Organize(val command:MotionStoryboard.Command):MotionPoseUiAction
}
