package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class StudioFocusTest {
    @Test fun targetDistanceTracksOrbitAndDollyWithoutChangingExposure() {
        val home = StudioDevice.PHONE.homeRig()
        for (mode in StudioFocus.entries) {
            assertEquals(home.distanceMeters.toFloat(),mode.distanceMeters(home,.029),1e-6f)
            assertEquals(home.distanceMeters.toFloat(),mode.distanceMeters(home.orbit(76.0,45.0).pan(.02,-.03),.029),1e-6f)
            assertEquals((home.distanceMeters*.5).toFloat(),mode.distanceMeters(home.dolly(.5),.029),1e-6f)
            assertTrue(mode.distanceMeters(home.dolly(.1),.2) > .2f)
        }
        assertTrue(StudioFocus.PORTRAIT.cocScale > StudioFocus.SUBTLE.cocScale)
        assertThrows(IllegalArgumentException::class.java) { StudioFocus.SUBTLE.distanceMeters(home,Double.NaN) }
    }

    @Test fun screenCenterAndManualFocusAreBoundedAndUndoable() {
        val rig=StudioDevice.PHONE.homeRig()
        val center=Vec3(0.0,0.0,.005)
        assertEquals((rig.distanceMeters-.005).toFloat(),StudioFocus.SUBTLE.screenDistanceMeters(rig,center,null,.029),1e-6f)
        assertEquals(.4f,StudioFocus.SUBTLE.screenDistanceMeters(rig,center,.4,.029),1e-6f)
        assertTrue(StudioFocus.SUBTLE.screenDistanceMeters(rig,center,.05,.2)>.2f)
        assertThrows(IllegalArgumentException::class.java) { Scene(focusDistanceMeters=Double.NaN) }
        val before=Scene()
        val after=before.copy(focusDistanceMeters=.4,shadowPlacement=ShadowPlacement.BEHIND)
        val edited=EditorState.create(before).reduce(EditorAction.Edit(after))
        assertEquals(before,edited.reduce(EditorAction.Undo).scene)
        assertEquals(after,edited.reduce(EditorAction.Undo).reduce(EditorAction.Redo).scene)
    }

    @Test fun smallFramesDisableNativeDofAndHistoryRetainsMode() {
        assertFalse(StudioFocus.OFF.enabledFor(1080,1920))
        assertFalse(StudioFocus.PORTRAIT.enabledFor(63,256))
        assertTrue(StudioFocus.SUBTLE.enabledFor(64,256))
        for (mode in StudioFocus.entries) {
            assertFalse(mode.enabledForStill(1080,1920,true))
            assertEquals(mode.enabledFor(1080,1920),mode.enabledForStill(1080,1920,false))
        }
        val original = Scene()
        val changed = original.copy(focus = StudioFocus.PORTRAIT)
        val state = EditorState.create(original).reduce(EditorAction.Edit(changed))
        val undone = state.reduce(EditorAction.Undo)
        assertEquals(original,undone.scene)
        assertEquals(changed,undone.reduce(EditorAction.Redo).scene)
    }
}
