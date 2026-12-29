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
    /** The paused review carried by an intentional trim, never a running clock. */
    val restoredTrimReview: MotionTrimReview?,
) {
    private data class Snapshot(val scene:Scene,val selection:MotionSelectionChange?,val trim:TrimHistory?=null)
    private data class TrimHistory(val before:MotionTrimReview,val after:MotionTrimReview)
    private data class Gesture(val id: Long, val original: Scene)
    val undoCount: Int get() = past.size
    val redoCount: Int get() = future.size
    val activeGestureId: Long? get() = gesture?.id
    val canUndo: Boolean get() = gesture == null && past.isNotEmpty()
    val canRedo: Boolean get() = gesture == null && future.isNotEmpty()

    companion object {
        fun create(scene: Scene = Scene(), historyLimit: Int = 64): EditorState {
            require(historyLimit in 1..128)
            return EditorState(scene, emptyList(), emptyList(), null, 0, historyLimit, null, null)
        }
    }

    /** Rebind to an independently reloaded scene, with the same immutable
     * history but no one-shot result from an earlier Undo/Redo. */
    fun resumeEquivalentScene(reopened:Scene):EditorState? =
        if(gesture==null && reopened==scene) next(scene=reopened) else null

    private fun next(
        scene: Scene = this.scene,
        past: List<Snapshot> = this.past,
        future: List<Snapshot> = this.future,
        gesture: Gesture? = this.gesture,
        lastGestureId: Long = this.lastGestureId,
        restoredMotionIndex: Int? = null,
        restoredTrimReview: MotionTrimReview? = null,
    ) = EditorState(scene,past,future,gesture,lastGestureId,historyLimit,restoredMotionIndex,restoredTrimReview)

    private fun committed(original: Scene, edited: Scene, selection:MotionSelectionChange?=null,
        selectingAuthoredPose:Boolean=false, trim:TrimHistory?=null): EditorState {
        if(original==edited) return next(scene=original,gesture=null)
        val scoped=selection?.let {
            MotionSelectionChange(it.before.coerceIn(0,original.motion?.keyframes?.lastIndex ?: 0),
                it.after.coerceIn(0,edited.motion?.keyframes?.lastIndex ?: 0))
        }?.takeIf { original.motion!=edited.motion || (selectingAuthoredPose && it.before!=it.after) }
        return next(scene=edited,past=(past+Snapshot(original,scoped,trim)).takeLast(historyLimit),
            future=emptyList(),gesture=null,restoredTrimReview=trim?.after)
    }

    private fun trimReview(action:EditorAction.TrimMotionReview):EditorState {
        val timeline=scene.motion ?: return this
        if (gesture!=null || action.previousIndex !in timeline.keyframes.indices ||
            action.pausedAtUs?.let { it !in 0..timeline.durationUs }==true) return this
        val bounds=action.range.forTimeline(timeline) ?: return this
        val edited=MotionTrim.edit(scene,action.range) ?: return this
        // Keep the currently displayed camera when it belongs to the new clip.
        // Otherwise start at the clip in-point; never reuse an out-of-clip time.
        val cursor=action.pausedAtUs?.takeIf { it in bounds.startUs..bounds.endUs }?.minus(bounds.startUs) ?: 0L
        return committed(scene,edited,MotionSelectionChange(action.previousIndex,0),
            trim=TrimHistory(MotionTrimReview(action.range,action.pausedAtUs),MotionTrimReview(null,cursor)))
    }

    // History restores bounds, not the old confirmation identity. An old
    // dialog callback must not become current just because Undo restored its timeline.
    private fun MotionTrimReview.rebind(scene:Scene):MotionTrimReview? {
        val previous=range ?: return this
        val timeline=scene.motion ?: return null
        val bounds=previous.forTimeline(timeline) ?: return null
        return copy(range=MotionReviewRange.create(timeline,bounds.startUs,bounds.endUs) ?: return null)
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
        is EditorAction.TrimMotionReview -> trimReview(action)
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
                next(scene=target.scene,past=past.dropLast(1),future=future+Snapshot(scene,target.selection,target.trim),
                    restoredMotionIndex=target.selection?.before,restoredTrimReview=target.trim?.before?.rebind(target.scene))
            }
        }
        EditorAction.Redo -> {
            if (!canRedo) this
            else {
                val target=future.last()
                next(scene=target.scene,past=(past+Snapshot(scene,target.selection,target.trim)).takeLast(historyLimit),
                    future=future.dropLast(1),restoredMotionIndex=target.selection?.after,restoredTrimReview=target.trim?.after?.rebind(target.scene))
            }
        }
    }
}

/** Timeline slots scoped to the two exact Scene snapshots of an edit. */
data class MotionSelectionChange(val before:Int,val after:Int)

/** A custom original range or the whole trimmed clip, with an optional paused playhead. */
data class MotionTrimReview(val range: MotionReviewRange?,val timeUs: Long?)

/** Gesture IDs are session-local, never native resource IDs. */
sealed interface EditorAction {
    data class Edit(val scene: Scene,val motionSelection:MotionSelectionChange?=null) : EditorAction
    data class SelectMotionPose(val before:Int,val index:Int) : EditorAction
    data class TrimMotionReview(val range:MotionReviewRange,val pausedAtUs:Long?,val previousIndex:Int) : EditorAction
    data class BeginGesture(val id: Long) : EditorAction
    data class PreviewCamera(val id: Long, val camera: Camera, val rig: CameraRig? = null) : EditorAction
    data class CommitGesture(val id: Long) : EditorAction
    data class CancelGesture(val id: Long) : EditorAction
    data object Undo : EditorAction
    data object Redo : EditorAction
}
