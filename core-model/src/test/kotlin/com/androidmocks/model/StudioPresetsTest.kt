package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class StudioPresetsTest {
    @Test fun compositionsAreDistinctAndWithinDeviceBounds() {
        for (device in StudioDevice.entries) {
            val rigs = StudioComposition.entries.map { it.rig(device) }
            assertEquals(4,rigs.toSet().size)
            assertEquals(device.homeRig(),StudioComposition.FRONT.rig(device))
            assertTrue(rigs.all { it.distanceMeters in device.minDistance..2.0 })
        }
    }

    @Test fun lightingAndBackgroundPresetsAreBounded() {
        for (light in StudioLighting.entries) {
            assertTrue(light.lux in 1f..150_000f)
            assertTrue(listOf(light.red,light.green,light.blue).all { it in 0f..1f })
            assertTrue(light.x*light.x + light.y*light.y + light.z*light.z > 0f)
        }
        assertEquals(6,StudioBackground.entries.count { !it.gradient })
        assertEquals(3,StudioBackground.entries.count { it.gradient })
        for (bg in StudioBackground.entries) assertTrue(listOf(bg.red,bg.green,bg.blue).all { it in 0f..1f })
    }

    @Test fun contactShadowEditIsUndoableAndIndependentOfBackground() {
        val original = Scene(background = StudioBackground.GRADIENT_AMBER)
        assertFalse(original.contactShadows)
        val changed = original.copy(contactShadows = true)
        val state = EditorState.create(original).reduce(EditorAction.Edit(changed))
        assertTrue(state.scene.contactShadows)
        assertEquals(original.background,state.scene.background)
        val undone = state.reduce(EditorAction.Undo)
        assertEquals(original,undone.scene)
        assertEquals(changed,undone.reduce(EditorAction.Redo).scene)
    }

    @Test fun lightingIsUndoableAndRedoable() {
        val original = Scene()
        val changed = original.copy(lighting = StudioLighting.WARM)
        val state = EditorState.create(original).reduce(EditorAction.Edit(changed))
        assertEquals(changed,state.scene)
        val undone = state.reduce(EditorAction.Undo)
        assertEquals(original,undone.scene)
        assertEquals(changed,undone.reduce(EditorAction.Redo).scene)
    }
}
