package com.androidmocks.model

/**
 * Platform-free editing history for the existing fixed-size Scene contract.
 * All operations return new state. Only committed edits enter history.
 * Gesture tokens are monotonically increasing within this editor session.
 */
class EditorState private constructor(
    val scene: Scene,
    private val past: List<Scene>,
    private val future: List<Scene>,
    private val gesture: Gesture?,
    private val lastGestureId: Long,
    val historyLimit: Int,
) {
    private data class Gesture(val id: Long, val original: Scene)
    val undoCount: Int get() = past.size
    val redoCount: Int get() = future.size
    val activeGestureId: Long? get() = gesture?.id
    val canUndo: Boolean get() = gesture == null && past.isNotEmpty()
    val canRedo: Boolean get() = gesture == null && future.isNotEmpty()

    companion object {
        fun create(scene: Scene = Scene(), historyLimit: Int = 64): EditorState {
            require(historyLimit in 1..128)
            return EditorState(scene, emptyList(), emptyList(), null, 0, historyLimit)
        }
    }

    private fun next(
        scene: Scene = this.scene,
        past: List<Scene> = this.past,
        future: List<Scene> = this.future,
        gesture: Gesture? = this.gesture,
        lastGestureId: Long = this.lastGestureId,
    ) = EditorState(scene, past, future, gesture, lastGestureId, historyLimit)

    private fun committed(original: Scene, edited: Scene): EditorState =
        if (original == edited) next(scene = original, gesture = null)
        else next(scene = edited, past = (past + original).takeLast(historyLimit),
            future = emptyList(), gesture = null)

    fun reduce(action: EditorAction): EditorState = when (action) {
        is EditorAction.Edit -> {
            if (gesture != null || scene == action.scene) this
            else committed(scene, action.scene)
        }
        is EditorAction.BeginGesture -> {
            if (gesture != null || action.id <= lastGestureId) this
            else next(gesture = Gesture(action.id, scene), lastGestureId = action.id)
        }
        is EditorAction.PreviewCamera -> {
            if (gesture?.id != action.id || (scene.camera == action.camera && scene.studioRig == action.rig)) this
            else next(scene = scene.copy(camera = action.camera, studioRig = action.rig))
        }
        is EditorAction.PreviewLight -> {
            if(gesture?.id!=action.id || scene.lightAim==action.aim) this
            else next(scene=scene.copy(lightAim=action.aim))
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
            else next(scene = past.last(), past = past.dropLast(1), future = future + scene)
        }
        EditorAction.Redo -> {
            if (!canRedo) this
            else next(scene = future.last(), past = (past + scene).takeLast(historyLimit),
                future = future.dropLast(1))
        }
    }
}

/** Gesture IDs are session-local, never native resource IDs. */
sealed interface EditorAction {
    data class Edit(val scene: Scene) : EditorAction
    data class BeginGesture(val id: Long) : EditorAction
    data class PreviewCamera(val id: Long, val camera: Camera, val rig: CameraRig? = null) : EditorAction
    data class PreviewLight(val id:Long,val aim:LightAim?) : EditorAction
    data class CommitGesture(val id: Long) : EditorAction
    data class CancelGesture(val id: Long) : EditorAction
    data object Undo : EditorAction
    data object Redo : EditorAction
}
