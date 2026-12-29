package com.androidmocks.app

import com.androidmocks.model.MotionKeyframe
import com.androidmocks.model.MotionTimeline
import org.junit.Assert.*
import org.junit.Test

class MotionPoseEditScopeTest {
    @Test fun onceRenderedTheTargetCannotDriftToAnotherSelectionRevisionOrWriter() {
        val empty=ProjectDocument.empty("origin")
        val rig=checkNotNull(empty.scene.studioRig)
        val timeline=MotionTimeline(listOf(MotionKeyframe(rig,holdUs=700_000),
            MotionKeyframe(rig,holdUs=1_500_000)))
        val source=empty.edit(scene=empty.scene.copy(motion=timeline))
        val writer=ProjectEditorSession(source.projectId,source.revision)
        val displayed=checkNotNull(MotionPoseEditScope.capture(writer,source,source.scene,0))
        assertTrue(displayed.allows(writer,source,source.scene,0))
        assertFalse(displayed.allows(writer,source,source.scene,1))
        assertFalse(displayed.allows(writer,source.copy(),source.scene,0))
        assertFalse(displayed.allows(ProjectEditorSession(source.projectId,source.revision),source,source.scene,0))
        val equalTimeline=MotionTimeline(timeline.keyframes)
        assertEquals(timeline,equalTimeline)
        assertFalse(displayed.allows(writer,source,source.scene.copy(motion=equalTimeline),0))
        assertNull(MotionPoseEditScope.capture(writer,source,source.scene.copy(motion=equalTimeline),0))
        val selected=source.edit(motionIndex=1)
        assertSame(timeline,selected.scene.motion)
        assertFalse(displayed.allows(writer,selected,selected.scene,1))
        val restored=selected.edit(motionIndex=0)
        assertEquals(source.scene,restored.scene)
        assertSame(timeline,restored.scene.motion)
        assertFalse(displayed.allows(writer,restored,restored.scene,0))
        assertTrue(checkNotNull(MotionPoseEditScope.capture(writer,restored,restored.scene,0))
            .allows(writer,restored,restored.scene,0))
    }

    @Test fun anEmptyCurrentProjectCanStartMotionWithoutAcceptingAnotherProject() {
        val source=ProjectDocument.empty("new")
        val current=ProjectEditorSession(source.projectId,0)
        assertNull(MotionPoseEditScope.capture(null,source,source.scene,0))
        assertNull(MotionPoseEditScope.capture(ProjectEditorSession("other",0),source,source.scene,0))
        val draft=checkNotNull(MotionPoseEditScope.capture(current,source,source.scene,0))
        assertTrue(draft.allows(current,source,source.scene,0))
        val other=source.fork("different",includeImage=false)
        assertFalse(draft.allows(ProjectEditorSession(other.projectId,0),other,other.scene,0))
    }
}
