package com.androidmocks.model

/** Pose organization on the integer timeline without playback, media or renderer state. */
object MotionStoryboard {
    enum class Command { MOVE_EARLIER, MOVE_LATER, DUPLICATE, REVERSE }

    data class Edit(val timeline: MotionTimeline, val selectedIndex: Int) {
        fun applyTo(scene: Scene): Scene = scene.withStudioRig(timeline.keyframes[selectedIndex].rig)
            .copy(motion=timeline)
    }

    /** A drag arms the moved pose for editing, even if another pose was visible before it. */
    fun movePoseStart(timeline:MotionTimeline,index:Int,timeUs:Long):Edit? {
        if(index !in 1..timeline.keyframes.lastIndex) return null
        val moved=TimelineLayout.move(timeline,index,timeUs)
        return if(moved==timeline) null else Edit(moved,index)
    }

    data class Removal(val scene:Scene,val selectedIndex:Int)

    /** Delete and rebind the visible editable camera as one undoable edit.
     * Preserve the next slot, or step back when the terminal pose was deleted.
     * The only remaining pose may be removed without changing the still view. */
    fun removePose(scene:Scene,index:Int):Removal? {
        val timeline=scene.motion ?: return null
        if(index !in timeline.keyframes.indices) return null
        val remaining=timeline.remove(index) ?: return Removal(scene.copy(motion=null),0)
        val selected=index.coerceAtMost(remaining.keyframes.lastIndex)
        return Removal(scene.withStudioRig(remaining.keyframes[selected].rig).copy(motion=remaining),selected)
    }

    /** A scene snapshot restores its own camera after Undo/Redo. Prefer its
     * matching pose to a numeric slot that may now refer to a different view. */
    fun restoredPoseIndex(scene:Scene,preferred:Int):Int {
        val poses=scene.motion?.keyframes ?: return 0
        val fallback=preferred.coerceIn(poses.indices)
        val rig=scene.studioRig ?: return fallback
        return poses.indices.filter { poses[it].rig==rig }
            .minByOrNull { kotlin.math.abs(it-fallback) } ?: fallback
    }

    /** A reorder can move the visible view between slots without moving the camera.
     * Restore it when it was bound to the selection (or history itself moved the camera).
     * An independently edited camera keeps its separate selected motion slot. */
    fun restoreHistorySelection(previous:Scene,restored:Scene,preferred:Int):Int {
        val rig=previous.studioRig
        val wasBound=rig!=null && previous.motion?.keyframes?.getOrNull(preferred)?.rig==rig
        return if(wasBound || rig!=restored.studioRig) restoredPoseIndex(restored,preferred)
            else preferred.coerceIn(0,restored.motion?.keyframes?.lastIndex ?: 0)
    }

    /** A command that is unavailable, out of bounds or makes no change produces no history entry. */
    fun edit(timeline: MotionTimeline,index: Int,command: Command): Edit? {
        val keys = timeline.keyframes
        if (index !in keys.indices) return null
        val next = keys.toMutableList()
        val selected = keys[index]
        val selection = when (command) {
            Command.MOVE_EARLIER, Command.MOVE_LATER -> {
                val neighbor = index + if (command == Command.MOVE_EARLIER) -1 else 1
                if (neighbor !in keys.indices) return null
                val adjacent = keys[neighbor]
                // The selected view and its dwell travel together. Outgoing moves keep
                // their durations/curves in sequence order, including the dormant last slot.
                next[index] = selected.copy(rig=adjacent.rig,holdUs=adjacent.holdUs)
                next[neighbor] = adjacent.copy(rig=selected.rig,holdUs=selected.holdUs)
                neighbor
            }
            Command.DUPLICATE -> {
                if (keys.size >= MotionTimeline.MAX_KEYFRAMES ||
                    timeline.durationUs > MotionTimeline.MAX_DURATION_US-DUPLICATE_HOLD_US) return null
                // Duplicate after the original dwell. A same-view cut adds no visible
                // jump; the original outgoing move now follows the duplicate's dwell.
                next[index] = selected.copy(transitionUs=0)
                next.add(index+1,selected.copy(holdUs=DUPLICATE_HOLD_US))
                index+1
            }
            Command.REVERSE -> {
                if (keys.size < 2) return null
                for (i in keys.indices) {
                    val original = keys.lastIndex-i
                    val pose = keys[original]
                    val outgoing = if (original == 0) keys.last() else keys[original-1]
                    next[i] = pose.copy(transitionUs=outgoing.transitionUs,
                        ease=if (original == 0 || outgoing.transitionUs == 0L) outgoing.ease else outgoing.ease.reversed())
                }
                keys.lastIndex-index
            }
        }
        if (next == keys) return null
        return Edit(MotionTimeline(next),selection)
    }

    private fun MotionEase.reversed(): MotionEase = when (this) {
        // Preserve canonical presets and their human-friendly names in the UI.
        MotionEase.LINEAR, MotionEase.SMOOTH -> this
        MotionEase.EASE_IN -> MotionEase.EASE_OUT
        MotionEase.EASE_OUT -> MotionEase.EASE_IN
        else -> MotionEase(1-x2,1-y2,1-x1,1-y1)
    }

    private const val DUPLICATE_HOLD_US = 250_000L
}
