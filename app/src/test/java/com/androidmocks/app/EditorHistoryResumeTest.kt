package com.androidmocks.app

import com.androidmocks.model.EditorAction
import com.androidmocks.model.EditorState
import com.androidmocks.model.MotionKeyframe
import com.androidmocks.model.MotionReviewRange
import com.androidmocks.model.MotionTimeline
import com.androidmocks.model.StudioComposition
import com.androidmocks.model.StudioDevice
import org.junit.Assert.*
import org.junit.Test

class EditorHistoryResumeTest {
    private val phone=StudioDevice.PHONE
    private val motion=MotionTimeline(listOf(
        MotionKeyframe(phone.homeRig(),holdUs=150_000,transitionUs=850_000),
        MotionKeyframe(StudioComposition.SIDE.rig(phone),holdUs=450_000),
    ))
    private val original=ProjectDocument.empty("same").edit(
        scene=ProjectDocument.empty("same").scene.copy(motion=motion),motionIndex=1)

    @Test fun recreatedTrimUndoAndRedoRebindExactScenesAndReviewBounds() {
        val range=checkNotNull(MotionReviewRange.create(motion,150_000,1_140_023))
        val trim=EditorState.create(original.scene).reduce(EditorAction.TrimMotionReview(range,710_021,1))
        val trimmed=original.edit(scene=trim.scene,motionIndex=0)
        val fresh=trimmed.copy(scene=trimmed.scene.copy(motion=MotionTimeline(checkNotNull(trimmed.scene.motion).keyframes)))
        val restored=checkNotNull(EditorHistoryResume.capture(trimmed,trim,0,0)?.restore(fresh,true)).editor
        assertSame(fresh.scene.motion,restored.scene.motion)
        assertNull(restored.restoredTrimReview)
        val undone=restored.reduce(EditorAction.Undo)
        assertEquals(original.scene,undone.scene)
        assertEquals(1,undone.restoredMotionIndex)
        assertEquals(710_021L,undone.restoredTrimReview?.timeUs)
        assertEquals(150_000L,undone.restoredTrimReview?.range?.forTimeline(undone.scene.motion)?.startUs)
        val undoDoc=trimmed.edit(scene=undone.scene,motionIndex=1)
        val loadedUndo=undoDoc.copy(scene=undoDoc.scene.copy(motion=MotionTimeline(motion.keyframes)))
        val redone=checkNotNull(EditorHistoryResume.capture(undoDoc,undone,1,0)?.restore(loadedUndo,true))
            .editor.reduce(EditorAction.Redo)
        assertEquals(trimmed.scene,redone.scene)
        assertEquals(0,redone.restoredMotionIndex)
        assertEquals(560_021L,redone.restoredTrimReview?.timeUs)
        assertNull(redone.restoredTrimReview?.range)
    }

    @Test fun sameNameIsNotEnoughAndNoIncompleteGestureEntersTheTicket() {
        val source=original
        val oldScene=source.scene.copy(screenFit=ScreenFit.COVER)
        val editor=EditorState.create(oldScene).reduce(EditorAction.Edit(source.scene))
        val captured=checkNotNull(EditorHistoryResume.capture(source,editor,1,0))
        assertNull(captured.restore(source.fork("other",false),true))
        assertNull(captured.restore(source.copy(revision=source.revision+1),true))
        assertNull(captured.restore(source.copy(scene=oldScene),true))
        assertNull(captured.restore(source.copy(motionIndex=0),true))
        assertNull(captured.restore(source.copy(screenMedia=ProjectMedia("31".repeat(32),"image/png",8,12,50)),true))
        assertNull(captured.restore(source,false))
        assertNull(EditorHistoryResume.capture(source,editor,0,0))
        assertNull(EditorHistoryResume.capture(source,editor.reduce(EditorAction.BeginGesture(1)),1,1))
    }

    @Test fun newlyStartedGesturesRemainAcceptedAfterRecreationButOldTokensDoNot() {
        val scene=original.scene
        val editor=EditorState.create(scene.copy(screenFit=ScreenFit.COVER)).reduce(EditorAction.Edit(scene))
            .reduce(EditorAction.BeginGesture(20)).reduce(EditorAction.CancelGesture(20))
        val restored=checkNotNull(EditorHistoryResume.capture(original,editor,1,20)?.restore(original,true))
        assertNull(restored.editor.reduce(EditorAction.BeginGesture(20)).activeGestureId)
        assertEquals(21L,restored.editor.reduce(EditorAction.BeginGesture(restored.gestureSerial+1)).activeGestureId)
    }
}
