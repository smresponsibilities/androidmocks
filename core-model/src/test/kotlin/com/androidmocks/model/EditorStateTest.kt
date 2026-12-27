package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class EditorStateTest {
    private fun scene(i: Int) = Scene(durationUs = i.toLong())
    private fun camera(i: Int) = Camera(position = Vec3(i.toDouble() / 100.0, 0.0, 0.4))
    private fun EditorState.apply(vararg actions: EditorAction) = actions.fold(this) { s, a -> s.reduce(a) }

    @Test fun gestureCoalescesHundredUpdatesIntoOneUndo() {
        val initial = EditorState.create()
        var s = initial.reduce(EditorAction.BeginGesture(1))
        repeat(100) { s = s.reduce(EditorAction.PreviewCamera(1, camera(it + 1))) }
        assertEquals(0, s.undoCount)
        assertFalse(s.canUndo)
        s = s.reduce(EditorAction.CommitGesture(1))
        assertEquals(1, s.undoCount)
        assertEquals(camera(100), s.scene.camera)
        assertEquals(initial.scene, s.reduce(EditorAction.Undo).scene)
        assertEquals(s.scene, s.apply(EditorAction.Undo, EditorAction.Redo).scene)
        assertEquals(Scene(), initial.scene)
    }

    @Test fun cancellationAndNoOpPreserveRedo() {
        val s = EditorState.create().apply(EditorAction.Edit(scene(1)), EditorAction.Undo)
        val cancelled = s.apply(EditorAction.BeginGesture(1), EditorAction.PreviewCamera(1, camera(3)), EditorAction.CancelGesture(1))
        assertEquals(s.scene, cancelled.scene)
        assertEquals(1, cancelled.redoCount)
        val noOp = cancelled.apply(EditorAction.BeginGesture(2), EditorAction.PreviewCamera(2, camera(4)),
            EditorAction.PreviewCamera(2, Camera()), EditorAction.CommitGesture(2))
        assertEquals(1, noOp.redoCount)
        assertEquals(scene(1), noOp.reduce(EditorAction.Redo).scene)
    }

    @Test fun staleTokensAndHistoryActionsDuringGestureAreIgnored() {
        val s = EditorState.create().apply(EditorAction.BeginGesture(5), EditorAction.CancelGesture(5),
            EditorAction.BeginGesture(6))
        for (action in listOf(EditorAction.BeginGesture(7), EditorAction.PreviewCamera(5, camera(9)),
            EditorAction.CommitGesture(5), EditorAction.CancelGesture(5), EditorAction.Edit(scene(9)),
            EditorAction.Undo, EditorAction.Redo)) assertSame(s, s.reduce(action))
        val committed = s.reduce(EditorAction.CommitGesture(6))
        assertSame(committed, committed.reduce(EditorAction.BeginGesture(6)))
        assertSame(committed, committed.reduce(EditorAction.BeginGesture(0)))
    }

    @Test fun historyBoundAndDivergentEdit() {
        var s = EditorState.create(historyLimit = 3)
        repeat(10) { s = s.reduce(EditorAction.Edit(scene(it + 1))) }
        assertEquals(3, s.undoCount)
        repeat(3) { s = s.reduce(EditorAction.Undo) }
        assertEquals(scene(7), s.scene)
        assertSame(s, s.reduce(EditorAction.Undo))
        assertEquals(3, s.redoCount)
        s = s.reduce(EditorAction.Edit(scene(99)))
        assertEquals(0, s.redoCount)
        assertEquals(scene(7), s.reduce(EditorAction.Undo).scene)
    }

    @Test fun selectingDifferentCameraRestoresItsOriginalKeyframeWithoutEditingTiming() {
        val home=StudioDevice.PHONE.homeRig()
        val side=StudioComposition.SIDE.rig(StudioDevice.PHONE)
        val timeline=MotionTimeline(listOf(MotionKeyframe(home,holdUs=700_000L),
            MotionKeyframe(side,holdUs=1_500_000L)))
        val original=Scene(motion=timeline).withStudioRig(side)
        val selected=original.withStudioRig(home)
        val editor=EditorState.create(original)
        assertSame(editor,editor.reduce(EditorAction.SelectMotionPose(1,9)))
        assertSame(editor,editor.reduce(EditorAction.SelectMotionPose(9,0)))
        val committed=editor.reduce(EditorAction.SelectMotionPose(1,0))
        assertEquals(1,committed.undoCount)
        assertSame(timeline,committed.scene.motion)

        val undone=committed.reduce(EditorAction.Undo)
        assertEquals(original,undone.scene)
        assertEquals(1,undone.restoredMotionIndex)
        assertSame("Same-camera navigation must not consume redo",undone,
            undone.reduce(EditorAction.SelectMotionPose(1,1)))
        val redone=undone.reduce(EditorAction.Redo)
        assertEquals(selected,redone.scene)
        assertEquals(0,redone.restoredMotionIndex)
        assertSame(timeline,redone.scene.motion)
    }

    @Test fun invalidHistoryLimitsRejected() {
        for (limit in listOf(0, -1, 129, Int.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { EditorState.create(historyLimit = limit) }
        }
    }

    @Test fun randomEditsUndoRedoMatchIndependentBoundedOracle() {
        val random = Random(72849)
        val limit = 12
        var s = EditorState.create(historyLimit = limit)
        val expectedPast = mutableListOf<Scene>()
        val expectedFuture = mutableListOf<Scene>()
        var current = Scene()
        repeat(10000) {
            val previous = s
            val oldScene = s.scene
            val oldUndo = s.undoCount
            val oldRedo = s.redoCount
            when (random.nextInt(4)) {
                0, 1 -> {
                    val target = scene(random.nextInt(30))
                    if (target != current) {
                        expectedPast.add(current)
                        if (expectedPast.size > limit) expectedPast.removeAt(0)
                        current = target
                        expectedFuture.clear()
                    }
                    s = s.reduce(EditorAction.Edit(target))
                }
                2 -> {
                    if (expectedPast.isNotEmpty()) {
                        expectedFuture.add(current)
                        current = expectedPast.removeAt(expectedPast.lastIndex)
                    }
                    s = s.reduce(EditorAction.Undo)
                }
                else -> {
                    if (expectedFuture.isNotEmpty()) {
                        expectedPast.add(current)
                        current = expectedFuture.removeAt(expectedFuture.lastIndex)
                    }
                    s = s.reduce(EditorAction.Redo)
                }
            }
            assertEquals(current, s.scene)
            assertEquals(expectedPast.size, s.undoCount)
            assertEquals(expectedFuture.size, s.redoCount)
            assertTrue(s.undoCount + s.redoCount <= limit)
            assertEquals(oldScene, previous.scene)
            assertEquals(oldUndo, previous.undoCount)
            assertEquals(oldRedo, previous.redoCount)
        }
    }
}
