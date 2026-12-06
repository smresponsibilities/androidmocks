package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class StudioGlareTest {
    @Test fun boundedAndUndoable() {
        assertFalse(StudioGlare.OFF.visible)
        assertTrue(StudioGlare.SUBTLE.visible)
        assertTrue(StudioGlare.CRISP.visible)
        assertTrue(StudioGlare.CRISP.roughness<StudioGlare.SUBTLE.roughness)
        for(mode in StudioGlare.entries) {
            assertTrue(mode.roughness in 0f..1f)
            assertTrue(mode.alpha in 0f..1f)
        }
        val original=Scene()
        val changed=original.copy(glare=StudioGlare.CRISP)
        val state=EditorState.create(original).reduce(EditorAction.Edit(changed))
        assertEquals(changed,state.scene)
        val undone=state.reduce(EditorAction.Undo)
        assertEquals(original,undone.scene)
        assertEquals(changed,undone.reduce(EditorAction.Redo).scene)
    }
}
