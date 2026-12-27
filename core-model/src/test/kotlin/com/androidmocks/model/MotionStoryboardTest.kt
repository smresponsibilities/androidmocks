package com.androidmocks.model

import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class MotionStoryboardTest {
    private val a = StudioDevice.PHONE.homeRig()
    private val b = a.orbit(42.0,-17.0).pan(.018,-.027).dolly(.8)
    private val c = a.orbit(-53.0,32.0).pan(-.013,.041).dolly(1.2)
    private val first = MotionKeyframe(a,120_001,700_012,MotionEase.EASE_IN)
    private val second = MotionKeyframe(b,310_111,411_205,MotionEase(.21,.63,.74,.81))
    private val last = MotionKeyframe(c,210_005,130_000,MotionEase.EASE_OUT)
    private val authored = MotionTimeline(listOf(first,second,last))

    @Test fun movingEndpointKeepsHoldsWithPosesAndOutgoingMovesInTheirSlots() {
        val moved = checkNotNull(MotionStoryboard.edit(authored,2,MotionStoryboard.Command.MOVE_EARLIER))
        assertEquals(1,moved.selectedIndex)
        assertEquals(listOf(a,c,b),moved.timeline.keyframes.map { it.rig })
        assertEquals(listOf(first.holdUs,last.holdUs,second.holdUs),moved.timeline.keyframes.map { it.holdUs })
        assertEquals(authored.keyframes.map { it.transitionUs to it.ease },
            moved.timeline.keyframes.map { it.transitionUs to it.ease })
        assertEquals(authored.durationUs,moved.timeline.durationUs)
        assertEquals(authored,
            checkNotNull(MotionStoryboard.edit(moved.timeline,1,MotionStoryboard.Command.MOVE_LATER)).timeline)
        assertEquals(moved.timeline,MotionTimeline.decode(moved.timeline.encode()))
    }

    @Test fun duplicateAddsOnlyAQuarterSecondHoldBeforeTheSameMoveOrTerminalPose() {
        for (index in authored.keyframes.indices) {
            val original = authored.keyframes[index]
            val holdEnds = TimelineLayout.starts(authored)[index]+original.holdUs
            val copied = checkNotNull(MotionStoryboard.edit(authored,index,MotionStoryboard.Command.DUPLICATE))
            val next = copied.timeline
            assertEquals(index+1,copied.selectedIndex)
            assertEquals(original.copy(transitionUs=0),next.keyframes[index])
            assertEquals(original.copy(holdUs=250_000),next.keyframes[index+1])
            assertEquals(authored.durationUs+250_000,next.durationUs)
            for (t in listOf(0L,holdEnds-1,holdEnds,holdEnds+250_000,next.durationUs)+
                (0L..next.durationUs step 6_181L)) {
                val expected = when {
                    t < holdEnds -> authored.evaluate(t)
                    t < holdEnds+250_000 -> original.rig
                    else -> authored.evaluate(t-250_000)
                }
                assertEquals(expected,next.evaluate(t))
            }
            assertEquals(next,MotionTimeline.decode(next.encode()))
        }
    }

    @Test fun reverseMirrorsAsymmetricEasesAndRetainsDwellAtTheOriginalAngles() {
        val edit = checkNotNull(MotionStoryboard.edit(authored,0,MotionStoryboard.Command.REVERSE))
        val reversed = edit.timeline
        assertEquals(2,edit.selectedIndex)
        assertEquals(authored.durationUs,reversed.durationUs)
        assertEquals(listOf(c,b,a),reversed.keyframes.map { it.rig })
        assertEquals(listOf(last.holdUs,second.holdUs,first.holdUs),reversed.keyframes.map { it.holdUs })
        assertEquals(MotionEase.EASE_OUT,reversed.keyframes[1].ease)
        assertEquals(last.transitionUs,reversed.keyframes.last().transitionUs)
        assertEquals(last.ease,reversed.keyframes.last().ease)
        for (t in (0L..authored.durationUs step 833L)+listOf(authored.durationUs)) {
            sameRig(authored.evaluate(authored.durationUs-t),reversed.evaluate(t))
        }
        val twice = checkNotNull(MotionStoryboard.edit(reversed,2,MotionStoryboard.Command.REVERSE))
        assertEquals(0,twice.selectedIndex)
        for (t in 0L..authored.durationUs step 811L) sameRig(authored.evaluate(t),twice.timeline.evaluate(t))
    }

    @Test fun reverseRetainsCutSemanticsAtTheExactNewBoundary() {
        val initial = MotionTimeline(listOf(MotionKeyframe(a,20,0),MotionKeyframe(b,80,0),MotionKeyframe(c,0,0)))
        val reversed = checkNotNull(MotionStoryboard.edit(initial,1,MotionStoryboard.Command.REVERSE)).timeline
        assertEquals(100,reversed.durationUs)
        assertEquals(b,reversed.evaluate(0)) // zero-hold first pose is visible as a selectable still only
        assertEquals(b,reversed.evaluate(79))
        assertEquals(a,reversed.evaluate(80)) // right-continuous; the new destination wins
        assertEquals(a,reversed.evaluate(100))
    }

    @Test fun limitsAndNoOpCommandsAreReportedWithoutAnEdit() {
        val capped = MotionTimeline(listOf(MotionKeyframe(a,MotionTimeline.MAX_DURATION_US-249_999)))
        val boundary = MotionTimeline(listOf(MotionKeyframe(a,MotionTimeline.MAX_DURATION_US-250_000)))
        assertNull(MotionStoryboard.edit(capped,0,MotionStoryboard.Command.DUPLICATE))
        assertEquals(MotionTimeline.MAX_DURATION_US,
            checkNotNull(MotionStoryboard.edit(boundary,0,MotionStoryboard.Command.DUPLICATE)).timeline.durationUs)
        assertNull(MotionStoryboard.edit(capped,0,MotionStoryboard.Command.REVERSE))
        val at128 = MotionTimeline(List(128) { MotionKeyframe(a,0,0) })
        assertNull(MotionStoryboard.edit(at128,126,MotionStoryboard.Command.DUPLICATE))
        assertNull(MotionStoryboard.edit(at128,126,MotionStoryboard.Command.REVERSE))
        assertNull(MotionStoryboard.edit(at128,126,MotionStoryboard.Command.MOVE_EARLIER))
        assertNull(MotionStoryboard.edit(authored,-1,MotionStoryboard.Command.DUPLICATE))
        assertNull(MotionStoryboard.edit(authored,3,MotionStoryboard.Command.REVERSE))
        assertNull(MotionStoryboard.edit(authored,0,MotionStoryboard.Command.MOVE_EARLIER))
        assertNull(MotionStoryboard.edit(authored,2,MotionStoryboard.Command.MOVE_LATER))
    }

    @Test fun oneSceneEditAndUndoPreserveLightingBackgroundAndSavedAngles() {
        val original = Scene(motion=authored,lighting=StudioLighting.EDGE,customBackgroundRgb=0x53391E,
            poses=PoseShelf.Empty.save("Three-quarter",b)).withStudioRig(c)
        for (command in MotionStoryboard.Command.entries) {
            val edit = checkNotNull(MotionStoryboard.edit(authored,1,command))
            val next = edit.applyTo(original)
            val state = EditorState.create(original).reduce(EditorAction.Edit(next))
            assertEquals(next,state.scene)
            assertEquals(original,state.reduce(EditorAction.Undo).scene)
            assertEquals(next,state.reduce(EditorAction.Undo).reduce(EditorAction.Redo).scene)
            assertEquals(original.copy(motion=next.motion).withStudioRig(next.studioRig!!),next)
            assertEquals(next.studioRig,edit.timeline.keyframes[edit.selectedIndex].rig)
        }
    }

    @Test fun deletingAnySlotBindsItsSurvivingNeighborToTheActualEditableView() {
        val original=Scene(motion=authored,lighting=StudioLighting.EDGE,customBackgroundRgb=0x53391E,
            poses=PoseShelf.Empty.save("Keep this named pose",b))
        for (index in authored.keyframes.indices) {
            val scene=original.withStudioRig(authored.keyframes[index].rig)
            val removed=checkNotNull(MotionStoryboard.removePose(scene,index))
            val kept=authored.keyframes.filterIndexed { position,_ -> position!=index }
            val selected=minOf(index,kept.lastIndex)
            assertEquals(selected,removed.selectedIndex)
            assertEquals(kept,removed.scene.motion?.keyframes)
            assertEquals(kept[selected].rig,removed.scene.studioRig)
            assertEquals(scene.withStudioRig(kept[selected].rig).copy(motion=MotionTimeline(kept)),removed.scene)
        }
    }

    @Test fun undoAndRedoRestoreTheSameVisibleAndSelectedTerminalPose() {
        val original=Scene(motion=authored).withStudioRig(c)
        val deleted=checkNotNull(MotionStoryboard.removePose(original,2))
        assertEquals(1,deleted.selectedIndex)
        val editor=EditorState.create(original).reduce(EditorAction.Edit(deleted.scene))
        val undo=editor.reduce(EditorAction.Undo)
        assertEquals(original,undo.scene)
        assertEquals(2,MotionStoryboard.restoredPoseIndex(undo.scene,deleted.selectedIndex))
        val redo=undo.reduce(EditorAction.Redo)
        assertEquals(deleted.scene,redo.scene)
        assertEquals(1,MotionStoryboard.restoredPoseIndex(redo.scene,2))
    }

    @Test fun removingTheOnlyPoseCannotAlterTheStandaloneCameraAndAmbiguityPrefersTheCurrentSlot() {
        val single=Scene(motion=MotionTimeline(listOf(first))).withStudioRig(c)
        assertEquals(MotionStoryboard.Removal(single.copy(motion=null),0),MotionStoryboard.removePose(single,0))
        assertNull(MotionStoryboard.removePose(single,-1))
        assertNull(MotionStoryboard.removePose(single,1))
        assertNull(MotionStoryboard.removePose(single.copy(motion=null),0))
        val duplicate=Scene(motion=MotionTimeline(listOf(first,second,first))).withStudioRig(a)
        assertEquals(2,MotionStoryboard.restoredPoseIndex(duplicate,2))
        assertEquals(1,MotionStoryboard.restoredPoseIndex(duplicate.withStudioRig(c),1))
    }

    @Test fun draggingAnotherPoseBindsItsViewWithoutChangingAnyAuthoredViewOrDwell() {
        val original=Scene(motion=authored,lighting=StudioLighting.EDGE).withStudioRig(a)
        val oldStarts=TimelineLayout.starts(authored)
        val drag=checkNotNull(MotionStoryboard.movePoseStart(authored,1,oldStarts[1]-100_000L))
        val next=drag.applyTo(original)
        assertEquals(1,drag.selectedIndex)
        assertEquals(b,next.studioRig)
        assertEquals(oldStarts[1]-100_000L,TimelineLayout.starts(drag.timeline)[1])
        assertEquals(oldStarts[2],TimelineLayout.starts(drag.timeline)[2])
        assertEquals(authored.durationUs,drag.timeline.durationUs)
        assertEquals(authored.keyframes.map { Triple(it.rig,it.holdUs,it.ease) },
            drag.timeline.keyframes.map { Triple(it.rig,it.holdUs,it.ease) })
        assertEquals(drag.timeline,drag.timeline.replace(1,drag.timeline.keyframes[1].copy(rig=next.studioRig!!)))
        assertEquals(original.copy(motion=drag.timeline).withStudioRig(b),next)
        for(index in listOf(-1,0,authored.keyframes.size)) {
            assertNull(MotionStoryboard.movePoseStart(authored,index,oldStarts[1]))
        }
        assertNull(MotionStoryboard.movePoseStart(authored,1,oldStarts[1]))
        val state=EditorState.create(original).reduce(EditorAction.Edit(next))
        val undo=state.reduce(EditorAction.Undo)
        assertEquals(0,MotionStoryboard.restoreHistorySelection(state.scene,undo.scene,1))
        assertEquals(1,MotionStoryboard.restoreHistorySelection(undo.scene,undo.reduce(EditorAction.Redo).scene,0))
    }

    @Test fun undoAndRedoRebindTheUnmovedCameraAfterReorderingPoses() {
        val original=Scene(motion=authored).withStudioRig(a)
        for(command in listOf(MotionStoryboard.Command.REVERSE,MotionStoryboard.Command.MOVE_LATER)) {
            val change=checkNotNull(MotionStoryboard.edit(authored,0,command))
            val state=EditorState.create(original).reduce(EditorAction.Edit(change.applyTo(original)))
            assertEquals(original.studioRig,state.scene.studioRig)
            val undo=state.reduce(EditorAction.Undo)
            assertEquals(0,MotionStoryboard.restoreHistorySelection(state.scene,undo.scene,change.selectedIndex))
            val redo=undo.reduce(EditorAction.Redo)
            assertEquals(change.selectedIndex,MotionStoryboard.restoreHistorySelection(undo.scene,redo.scene,0))
            assertEquals(authored,undo.scene.motion)
        }
    }

    @Test fun unchangedIndependentCameraDoesNotOverrideTheUsersSelectedSlotOnHistory() {
        val original=Scene(motion=authored).withStudioRig(b)
        val reordered=checkNotNull(MotionStoryboard.edit(authored,0,MotionStoryboard.Command.REVERSE)).timeline
        val changed=original.copy(motion=reordered)
        assertEquals(0,MotionStoryboard.restoreHistorySelection(changed,original,0))
    }

    private fun sameRig(expected: CameraRig, actual: CameraRig) {
        assertEquals(expected.target.x,actual.target.x,1e-12)
        assertEquals(expected.target.y,actual.target.y,1e-12)
        assertEquals(expected.target.z,actual.target.z,1e-12)
        assertEquals(expected.distanceMeters,actual.distanceMeters,1e-12)
        assertEquals(expected.verticalFovDegrees,actual.verticalFovDegrees,1e-12)
        val p = expected.orientation
        val q = actual.orientation
        assertEquals(1.0,abs(p.x*q.x+p.y*q.y+p.z*q.z+p.w*q.w),1e-12)
    }
}
