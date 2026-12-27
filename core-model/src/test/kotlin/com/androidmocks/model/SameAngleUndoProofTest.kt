package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class SameAngleUndoProofTest {
    @Test fun duplicateUndoMustNotLeaveTimingBoundToTheFollowingSameAnglePose() {
        val rig=StudioDevice.PHONE.homeRig()
        val first=MotionKeyframe(rig,700_000,200_000,MotionEase.EASE_IN)
        val second=MotionKeyframe(rig,1_800_000,300_000,MotionEase.EASE_OUT)
        val source=Scene(motion=MotionTimeline(listOf(first,second))).withStudioRig(rig)
        val duplicate=checkNotNull(MotionStoryboard.edit(source.motion!!,0,MotionStoryboard.Command.DUPLICATE))
        val selection=MotionSelectionChange(0,duplicate.selectedIndex)
        val duplicated=EditorState.create(source).reduce(EditorAction.Edit(duplicate.applyTo(source),selection))
        val undid=duplicated.reduce(EditorAction.Undo)
        assertEquals(source,undid.scene)
        val redo=undid.reduce(EditorAction.Redo)
        assertEquals(duplicated.scene,redo.scene)
        assertEquals(1,redo.restoredMotionIndex)
        val selected=checkNotNull(undid.restoredMotionIndex)
        val timeline=undid.scene.motion!!
        val applied=timeline.replace(selected,timeline.keyframes[selected].copy(holdUs=990_000))
        assertEquals(listOf(990_000L,1_800_000L),applied.keyframes.map { it.holdUs })
        assertEquals(second,applied.keyframes[1])
        val changed=undid.reduce(EditorAction.Edit(source.copy(motion=applied),MotionSelectionChange(selected,selected)))
        assertFalse(changed.canRedo)
        assertEquals(0,changed.reduce(EditorAction.Undo).restoredMotionIndex)
    }

    @Test fun aNonTimelineEditCannotTransferSelectionMetadataIntoAnotherStep() {
        val rig=StudioDevice.PHONE.homeRig()
        val original=Scene(motion=MotionTimeline(listOf(MotionKeyframe(rig,700_000)))).withStudioRig(rig)
        val duplicate=checkNotNull(MotionStoryboard.edit(original.motion!!,0,MotionStoryboard.Command.DUPLICATE))
        val duplicated=EditorState.create(original).reduce(EditorAction.Edit(duplicate.applyTo(original),MotionSelectionChange(0,1)))
        val lit=duplicated.reduce(EditorAction.Edit(duplicated.scene.copy(lighting=StudioLighting.EDGE),MotionSelectionChange(0,1)))
        val restored=lit.reduce(EditorAction.Undo)
        assertEquals(duplicated.scene,restored.scene)
        assertNull(restored.restoredMotionIndex)
        val back=restored.reduce(EditorAction.Undo)
        assertEquals(original,back.scene)
        assertEquals(0,back.restoredMotionIndex)
        val advanced=back.reduce(EditorAction.Redo)
        assertEquals(1,advanced.restoredMotionIndex)
        assertNull(advanced.reduce(EditorAction.Redo).restoredMotionIndex)
    }
}
