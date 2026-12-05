package com.androidmocks.app
import org.junit.Assert.*
import org.junit.Test
class StillExportSessionTest {
    @Test fun configurationChangeCancelsOnlyNativeCapture() {
        val state=StillExportSession()
        val old=state.begin("old.png")
        assertTrue(state.cancelCapture()); assertFalse(state.captured(old))
        val token=state.begin("new.png")
        assertTrue(state.captured(token)); assertFalse(state.cancelCapture())
        assertTrue(state.ready(token,byteArrayOf(1,2,3))); assertFalse(state.cancelCapture())
        assertTrue(state.launchPicker()); assertFalse(state.launchPicker()); assertFalse(state.cancelCapture())
        assertArrayEquals(byteArrayOf(1,2,3),state.documentBytes()); assertNull(state.documentBytes())
        assertFalse(state.finish(old)); assertTrue(state.finish(token)); assertEquals(StillExportSession.Stage.IDLE,state.stage)
    }
}
