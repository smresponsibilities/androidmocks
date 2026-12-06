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
    @Test fun jpegIdentitySurvivesRetainedPickerAndRejectsWrongFormat() {
        val state=StillExportSession()
        assertThrows(IllegalArgumentException::class.java) { state.begin("wrong.png",StillFormat.JPEG) }
        assertEquals(StillExportSession.Stage.IDLE,state.stage)
        val token=state.begin("image.jpg",StillFormat.JPEG)
        assertEquals(StillFormat.JPEG,state.format)
        assertTrue(state.captured(token))
        assertTrue(state.ready(token,byteArrayOf(4,5,6)))
        assertTrue(state.launchPicker())
        assertNull(state.documentBytes(StillFormat.PNG))
        assertEquals(StillExportSession.Stage.PICKER,state.stage)
        assertArrayEquals(byteArrayOf(4,5,6),state.documentBytes(StillFormat.JPEG))
        assertTrue(state.finish(token))
        assertEquals(StillFormat.PNG,state.format)
    }
    @Test fun jpegCannotRequestTransparentCapture() {
        assertFalse(StillFormat.JPEG.allowsTransparency(true))
        assertFalse(StillFormat.JPEG.allowsTransparency(false))
        assertTrue(StillFormat.PNG.allowsTransparency(true))
        assertFalse(StillFormat.PNG.allowsTransparency(false))
    }
}
