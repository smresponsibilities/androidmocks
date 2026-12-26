package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class MotionPreviewCameraTest {
    private val home=StudioDevice.PHONE.homeRig()
    private val side=home.orbit(78.0,5.0).pan(.014,-.01).dolly(.9)
    private val rear=home.orbit(170.0,-12.0).dolly(1.3)
    private val timeline=MotionTimeline(listOf(MotionKeyframe(home,12_345,111_111,MotionEase(.27,.05,.67,.91)),
        MotionKeyframe(side,200_000,0),MotionKeyframe(rear,911_111,97_123)))
    private val authoredScene=Scene(motion=timeline,lighting=StudioLighting.EDGE,customBackgroundRgb=0x49351b,
        contactShadows=true,poses=PoseShelf.Empty.save("Side",side)).withStudioRig(home)

    @Test fun useExactOffGridCameraKeepsTimelineAndAllOtherSceneChoices() {
        val time=35_127L
        assertNotEquals(time,TimelineLayout.snap(time,timeline.durationUs))
        val originalTimeline=timeline.encode()
        val sampled=checkNotNull(MotionPreviewCamera.sample(authoredScene,timeline,time))
        assertEquals(timeline.evaluate(time),sampled.studioRig)
        assertNotEquals(home,sampled.studioRig)
        assertEquals(authoredScene.withStudioRig(timeline.evaluate(time)),sampled)
        assertSame(timeline,sampled.motion)
        assertEquals(authoredScene.poses,sampled.poses)
        assertArrayEquals(originalTimeline,timeline.encode(),0.0)
        val changed=EditorState.create(authoredScene).reduce(EditorAction.Edit(sampled))
        assertEquals(1,changed.undoCount)
        assertEquals(authoredScene,changed.reduce(EditorAction.Undo).scene)
        assertEquals(sampled,changed.reduce(EditorAction.Undo).reduce(EditorAction.Redo).scene)
    }

    @Test fun exactRightContinuousCutChangesTheCameraAtTheBoundary() {
        val cut=TimelineLayout.starts(timeline).last()
        assertEquals(side,MotionPreviewCamera.sample(authoredScene,timeline,cut-1)?.studioRig)
        assertEquals(rear,MotionPreviewCamera.sample(authoredScene,timeline,cut)?.studioRig)
        assertEquals(rear,MotionPreviewCamera.sample(authoredScene,timeline,timeline.durationUs)?.studioRig)
    }

    @Test fun rejectAStaleSequenceAndOutOfRangeRatherThanGuessingAnotherCamera() {
        assertNull(MotionPreviewCamera.sample(authoredScene,MotionTimeline.decode(timeline.encode()),35_127))
        val replacement=timeline.replace(1,timeline.keyframes[1].copy(holdUs=300_000))
        assertNull(MotionPreviewCamera.sample(authoredScene.copy(motion=replacement),timeline,35_127))
        assertNull(MotionPreviewCamera.sample(authoredScene.copy(motion=null),timeline,35_127))
        assertNull(MotionPreviewCamera.sample(authoredScene,timeline,-1))
        assertNull(MotionPreviewCamera.sample(authoredScene,timeline,timeline.durationUs+1))
        assertNull(MotionPreviewCamera.sample(authoredScene,timeline,Long.MAX_VALUE))
    }

    @Test fun takingAnAlreadyMatchingPoseDoesNotCreateAnUndoEntryOrChangeReviewBounds() {
        val range=checkNotNull(MotionReviewRange.create(timeline,21_000,80_000))
        val before=checkNotNull(range.forTimeline(authoredScene.motion))
        val identical=checkNotNull(MotionPreviewCamera.sample(authoredScene,timeline,1_000))
        assertSame(authoredScene,identical)
        val editor=EditorState.create(authoredScene).reduce(EditorAction.Edit(identical))
        assertFalse(editor.canUndo)
        val cameraChange=checkNotNull(MotionPreviewCamera.sample(authoredScene,timeline,55_000))
        assertSame(before,range.forTimeline(cameraChange.motion))
    }
}
