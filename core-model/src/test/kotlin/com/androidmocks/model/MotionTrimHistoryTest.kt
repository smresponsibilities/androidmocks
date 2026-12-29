package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class MotionTrimHistoryTest {
    private val home=StudioDevice.PHONE.homeRig()
    private val side=home.orbit(62.0,12.0).pan(.02,-.01)
    private val motion=MotionTimeline(listOf(MotionKeyframe(home,100_000,1_200_000,MotionEase.LINEAR),
        MotionKeyframe(side,900_000,0)))
    private val scene=Scene(motion=motion).withStudioRig(side)
    private val inUs=230_011L
    private val outUs=1_080_049L
    private val cursor=810_023L
    private val selected=checkNotNull(MotionReviewRange.create(motion,inUs,outUs))

    @Test fun trimAndHistoryKeepTheExactPausedCameraAndRestoreTheOriginalRange() {
        val edit=EditorState.create(scene).reduce(EditorAction.TrimMotionReview(selected,cursor,1))
        assertEquals(1,edit.undoCount)
        assertEquals(MotionTrimReview(null,cursor-inUs),edit.restoredTrimReview)
        val clip=checkNotNull(edit.scene.motion)
        assertEquals(outUs-inUs,clip.durationUs)
        val exact=motion.evaluate(cursor)
        val local=clip.evaluate(cursor-inUs)
        assertEquals(exact.target.x,local.target.x,1e-9)
        assertEquals(exact.orientation.y,local.orientation.y,1e-9)
        assertEquals(scene.copy(motion=clip),edit.scene)
        val undo=edit.reduce(EditorAction.Undo)
        assertSame(motion,undo.scene.motion)
        assertEquals(1,undo.restoredMotionIndex)
        val restored=checkNotNull(undo.restoredTrimReview)
        assertEquals(cursor,restored.timeUs)
        assertNotSame("Undo must not rearm the old range confirmation",selected,restored.range)
        val bounds=checkNotNull(restored.range?.forTimeline(undo.scene.motion))
        assertEquals(inUs,bounds.startUs)
        assertEquals(outUs,bounds.endUs)
        assertNull(restored.range?.forTimeline(MotionTimeline(motion.keyframes)))
        val redo=undo.reduce(EditorAction.Redo)
        assertSame(clip,redo.scene.motion)
        assertEquals(0,redo.restoredMotionIndex)
        assertEquals(edit.restoredTrimReview,redo.restoredTrimReview)
    }

    @Test fun trimsKeepTheExactEndpointButDoNotReuseOtherProjectHistoryOrDiscardedRedo() {
        val editor=EditorState.create(scene)
        assertSame(editor,editor.reduce(EditorAction.TrimMotionReview(selected,motion.durationUs+1,0)))
        assertSame(editor,editor.reduce(EditorAction.TrimMotionReview(selected,cursor,-1)))
        val twin=EditorState.create(scene.copy(motion=MotionTimeline(motion.keyframes)))
        assertSame(twin,twin.reduce(EditorAction.TrimMotionReview(selected,cursor,1)))
        val trimmed=editor.reduce(EditorAction.TrimMotionReview(selected,50_000L,1))
        assertEquals(0L,trimmed.restoredTrimReview?.timeUs)
        assertEquals(50_000L,trimmed.reduce(EditorAction.Undo).restoredTrimReview?.timeUs)
        val fromPane=editor.reduce(EditorAction.TrimMotionReview(selected,null,1))
        assertNull(fromPane.reduce(EditorAction.Undo).restoredTrimReview?.timeUs)
        val atEnd=editor.reduce(EditorAction.TrimMotionReview(selected,outUs,1))
        assertEquals(outUs-inUs,atEnd.restoredTrimReview?.timeUs)
        val past=atEnd.reduce(EditorAction.Undo)
        val differentlyEdited=past.reduce(EditorAction.Edit(past.scene.copy(lighting=StudioLighting.WARM)))
        assertFalse(differentlyEdited.canRedo)
        assertNull(differentlyEdited.restoredTrimReview)
        assertNull(differentlyEdited.reduce(EditorAction.Undo).restoredTrimReview)
    }
}
