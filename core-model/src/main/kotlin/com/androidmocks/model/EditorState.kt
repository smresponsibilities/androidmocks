package com.androidmocks.model

/**
 * Platform-free editing history for the existing fixed-size Scene contract.
 * All operations return new state. Only committed edits enter history.
 * Gesture tokens are monotonically increasing within this editor session.
 */
class EditorState private constructor(
    val scene: Scene,
    private val past: List<Snapshot>,
    private val future: List<Snapshot>,
    private val gesture: Gesture?,
    private val lastGestureId: Long,
    val historyLimit: Int,
    /** Set only when Undo/Redo crosses an edit with recorded motion selection. */
    val restoredMotionIndex: Int?,
) {
    private data class Snapshot(val scene:Scene,val selection:MotionSelectionChange?)
    private data class Gesture(val id: Long, val original: Scene)
    val undoCount: Int get() = past.size
    val redoCount: Int get() = future.size
    val activeGestureId: Long? get() = gesture?.id
    val canUndo: Boolean get() = gesture == null && past.isNotEmpty()
    val canRedo: Boolean get() = gesture == null && future.isNotEmpty()

    companion object {
        fun create(scene: Scene = Scene(), historyLimit: Int = 64): EditorState {
            require(historyLimit in 1..128)
            return EditorState(scene, emptyList(), emptyList(), null, 0, historyLimit, null)
        }
    }

    private fun next(
        scene: Scene = this.scene,
        past: List<Snapshot> = this.past,
        future: List<Snapshot> = this.future,
        gesture: Gesture? = this.gesture,
        lastGestureId: Long = this.lastGestureId,
        restoredMotionIndex: Int? = null,
    ) = EditorState(scene, past, future, gesture, lastGestureId, historyLimit, restoredMotionIndex)

    private fun committed(original: Scene, edited: Scene, selection:MotionSelectionChange?=null,
        selectingAuthoredPose:Boolean=false): EditorState {
        if(original==edited) return next(scene=original,gesture=null)
        val scoped=selection?.let {
            MotionSelectionChange(it.before.coerceIn(0,original.motion?.keyframes?.lastIndex ?: 0),
                it.after.coerceIn(0,edited.motion?.keyframes?.lastIndex ?: 0))
        }?.takeIf { original.motion!=edited.motion || (selectingAuthoredPose && it.before!=it.after) }
        return next(scene=edited,past=(past+Snapshot(original,scoped)).takeLast(historyLimit),
            future=emptyList(),gesture=null)
    }

    fun reduce(action: EditorAction): EditorState = when (action) {
        is EditorAction.Edit -> {
            if (gesture != null || scene == action.scene) this
            else committed(scene,action.scene,action.motionSelection)
        }
        is EditorAction.SelectMotionPose -> {
            val keys=scene.motion?.keyframes
            val selected=keys?.getOrNull(action.index)
            if(gesture!=null || selected==null || keys?.getOrNull(action.before)==null) this
            else {
                val chosen=scene.withStudioRig(selected.rig)
                if(chosen==scene) this
                else committed(scene,chosen,MotionSelectionChange(action.before,action.index),selectingAuthoredPose=true)
            }
        }
        is EditorAction.BeginGesture -> {
            if (gesture != null || action.id <= lastGestureId) this
            else next(gesture = Gesture(action.id, scene), lastGestureId = action.id)
        }
        is EditorAction.PreviewCamera -> {
            if (gesture?.id != action.id || (scene.camera == action.camera && scene.studioRig == action.rig)) this
            else next(scene = scene.copy(camera = action.camera, studioRig = action.rig))
        }
        is EditorAction.CommitGesture -> {
            if (gesture?.id != action.id) this
            else committed(gesture.original, scene)
        }
        is EditorAction.CancelGesture -> {
            if (gesture?.id != action.id) this
            else next(scene = gesture.original, gesture = null)
        }
        EditorAction.Undo -> {
            if (!canUndo) this
            else {
                val target=past.last()
                next(scene=target.scene,past=past.dropLast(1),future=future+Snapshot(scene,target.selection),
                    restoredMotionIndex=target.selection?.before)
            }
        }
        EditorAction.Redo -> {
            if (!canRedo) this
            else {
                val target=future.last()
                next(scene=target.scene,past=(past+Snapshot(scene,target.selection)).takeLast(historyLimit),
                    future=future.dropLast(1),restoredMotionIndex=target.selection?.after)
            }
        }
    }
}

/** Timeline slots scoped to the two exact Scene snapshots of an edit. */
data class MotionSelectionChange(val before:Int,val after:Int)

/** Gesture IDs are session-local, never native resource IDs. */
sealed interface EditorAction {
    data class Edit(val scene: Scene,val motionSelection:MotionSelectionChange?=null) : EditorAction
    data class SelectMotionPose(val before:Int,val index:Int) : EditorAction
    data class BeginGesture(val id: Long) : EditorAction
    data class PreviewCamera(val id: Long, val camera: Camera, val rig: CameraRig? = null) : EditorAction
    data class CommitGesture(val id: Long) : EditorAction
    data class CancelGesture(val id: Long) : EditorAction
    data object Undo : EditorAction
    data object Redo : EditorAction
}
