package com.androidmocks.app

import com.androidmocks.model.MotionKeyframe
import com.androidmocks.model.MotionReviewRange
import com.androidmocks.model.MotionTimeline
import org.junit.Assert.*
import org.junit.Test

class MotionRangeDialogOwnerTest {
    @Test fun unchangedMotionKeepsItsOwnerButChangingWriterRangeOrEligibilityDoesNot() {
        val blank=ProjectDocument.empty("source")
        val rig=checkNotNull(blank.scene.studioRig)
        val timeline=MotionTimeline(listOf(MotionKeyframe(rig,holdUs=700_000L),MotionKeyframe(rig,holdUs=700_000L)))
        val source=blank.edit(scene=blank.scene.copy(motion=timeline))
        val writer=ProjectEditorSession(source.projectId,source.revision)
        val edit=checkNotNull(MotionPoseEditScope.capture(writer,source,source.scene,0))
        val owner=checkNotNull(MotionRangeDialogOwner.of(timeline,edit,null,true))
        assertEquals(owner,MotionRangeDialogOwner.of(timeline,edit,null,true))
        assertNull(MotionRangeDialogOwner.of(timeline,edit,null,false))
        assertNull(MotionRangeDialogOwner.of(timeline,null,null,true))
        val differentWriter=ProjectEditorSession(source.projectId,source.revision)
        val differentEdit=checkNotNull(MotionPoseEditScope.capture(differentWriter,source,source.scene,0))
        assertNotEquals(owner,MotionRangeDialogOwner.of(timeline,differentEdit,null,true))
        val saved=checkNotNull(MotionReviewRange.create(timeline,0,200_000L))
        assertNotEquals(owner,MotionRangeDialogOwner.of(timeline,edit,saved,true))
    }
}
