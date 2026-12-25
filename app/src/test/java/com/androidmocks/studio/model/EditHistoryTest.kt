package com.androidmocks.studio.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditHistoryTest {
    @Test
    fun undoAndRedoRestoreCommittedStates() {
        val history = EditHistory<String>()

        assertFalse(history.canUndo)
        assertFalse(history.canRedo)
        assertNull(history.undo("c"))

        history.pushUndo("a")
        history.pushUndo("b")
        assertTrue(history.canUndo)

        assertEquals("b", history.undo("c"))
        assertTrue(history.canRedo)
        assertEquals("a", history.undo("b"))
        assertEquals("b", history.redo("a"))
        assertEquals("c", history.redo("b"))
        assertFalse(history.canRedo)
        assertNull(history.redo("c"))
    }

    @Test
    fun pushesClearTheRedoStackAndBoundTheUndoDepth() {
        val history = EditHistory<String>(limit = 3)

        listOf("a", "b", "c", "d").forEach { history.pushUndo(it) }

        // "a" was evicted at the limit, so undoing stops at "b".
        assertEquals("d", history.undo("e"))
        assertEquals("c", history.undo("d"))
        assertEquals("b", history.undo("c"))
        assertNull(history.undo("b"))
        assertTrue(history.canRedo)

        assertEquals("c", history.redo("b"))
        assertEquals("d", history.redo("c"))
        assertEquals("e", history.redo("d"))
        assertFalse(history.canRedo)

        history.pushUndo("f")
        assertFalse(history.canRedo)
        assertNull(history.redo("e"))
    }

    @Test
    fun clearDropsBothStacks() {
        val history = EditHistory<String>()
        history.pushUndo("a")
        history.undo("b")

        history.clear()

        assertFalse(history.canUndo)
        assertFalse(history.canRedo)
    }
}
