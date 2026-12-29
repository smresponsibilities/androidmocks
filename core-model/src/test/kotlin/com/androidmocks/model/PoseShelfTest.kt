package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class PoseShelfTest {
    private val rig = StudioDevice.PHONE.homeRig().orbit(28.0,-6.0).roll(11.0).pan(.01,-.02)

    @Test fun namesHavePredictableIdentityAndBoundedUnicode() {
        val shelf = PoseShelf.Empty.save("  Cafe\u0301 hero  ",rig)
        assertEquals("Café hero",shelf.entries.single().name)
        assertFalse(shelf.canSave("CAFÉ HERO"))
        assertTrue(shelf.canSave("📷".repeat(32)))
        listOf("", "   ", "📷".repeat(33), "A\u202eB", "A\u0000B", "\ud800").forEach {
            assertFalse(shelf.canSave(it))
        }
        assertThrows(IllegalArgumentException::class.java) { SavedPose(" Untrimmed",rig) }
    }

    @Test fun limitAndExternalMutationCannotCorruptEditorHistory() {
        val mutable = mutableListOf(SavedPose("Original",rig))
        val original = PoseShelf.restore(mutable)
        mutable.clear()
        assertEquals(1,original.entries.size)
        assertThrows(UnsupportedOperationException::class.java) {
            @Suppress("UNCHECKED_CAST")
            (original.entries as MutableList<SavedPose>).clear()
        }
        var full = original
        repeat(7) { full = full.save("Angle $it",rig.roll(it.toDouble())) }
        assertFalse(full.canSave("Extra"))
        assertThrows(IllegalArgumentException::class.java) { full.save("Extra",rig) }
        assertThrows(IllegalArgumentException::class.java) { PoseShelf.restore(full.entries+SavedPose("Extra",rig)) }
        assertThrows(IllegalArgumentException::class.java) { PoseShelf.restore(listOf(SavedPose("A",rig),SavedPose("a",rig))) }
        assertTrue(full.remove("Angle 3").canSave("Replacement"))
        assertSame(full,full.remove("missing"))
    }

    @Test fun recallPreservesCurrentDeviceLookAndTimelineAndClampsOnlyDistance() {
        val near = rig.copy(distanceMeters=StudioDevice.PHONE.minimumFor(rig))
        val motion = MotionTimeline(listOf(MotionKeyframe(rig)))
        val scene = Scene(device=StudioDevice.TABLET,finish=StudioFinish.WARM_SAND,lighting=StudioLighting.EDGE,
            motion=motion,poses=PoseShelf.Empty.save("Hero",near)).withStudioRig(StudioDevice.TABLET.homeRig())
        val applied=scene.recallPose("Hero")
        assertEquals(scene.withStudioRig(near.copy(distanceMeters=StudioDevice.TABLET.minimumFor(near))),applied)
        assertSame(motion,applied.motion)
        assertSame(scene,scene.recallPose("Missing"))
    }

    @Test fun savesRecallsAndRemovalsAreIndependentUndoableEdits() {
        val scene=Scene().withStudioRig(rig)
        var s=EditorState.create(scene)
        s=s.reduce(EditorAction.Edit(scene.copy(poses=scene.poses.save("Detail",rig))))
        s=s.reduce(EditorAction.Edit(s.scene.withStudioRig(rig.orbit(85.0,0.0))))
        val before=s.scene
        s=s.reduce(EditorAction.Edit(s.scene.recallPose("Detail")))
        assertEquals(rig,s.scene.studioRig)
        s=s.reduce(EditorAction.Undo); assertEquals(before,s.scene)
        s=s.reduce(EditorAction.Redo)
        s=s.reduce(EditorAction.Edit(s.scene.copy(poses=s.scene.poses.remove("Detail"))))
        assertTrue(s.scene.poses.entries.isEmpty())
        s=s.reduce(EditorAction.Undo); assertEquals("Detail",s.scene.poses.entries.single().name)
        assertNull(s.scene.motion)
    }
}
