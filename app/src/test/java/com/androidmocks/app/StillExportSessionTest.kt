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
    @Test fun readyShareCanOnlyBeConsumedOnceAndNeverOpensADocumentPicker() {
        val state=StillExportSession()
        val token=state.begin("image.jpg",StillFormat.JPEG,StillDestination.SHARE)
        assertTrue(state.captured(token))
        assertFalse(state.ready(token,byteArrayOf(2)))
        var discarded=0
        val file=java.io.File("fixture.jpg")
        val prepared=PreparedStillShare(file,StillFormat.JPEG,1_000) { discarded++ }
        assertFalse(state.readyShare(token-1,prepared))
        assertTrue(state.readyShare(token,prepared))
        assertFalse(state.cancelCapture()) // retained on recreation
        assertFalse(state.launchPicker())
        assertNull(state.documentBytes(StillFormat.JPEG))
        assertSame(prepared,state.takeShare())
        assertNull(state.takeShare())
        assertTrue(state.finish(token))
        assertEquals(0,discarded) // Published ticket belongs to the receiving application.
        assertEquals(StillDestination.DOCUMENT,state.destination)
    }

    @Test fun abandoningReadyShareDiscardsItAndGalleryCannotTakeIt() {
        val state=StillExportSession()
        val token=state.begin("image.png",StillFormat.PNG,StillDestination.SHARE)
        assertTrue(state.captured(token))
        val wrong=PreparedStillShare(java.io.File("wrong.jpg"),StillFormat.JPEG,1_000) {}
        assertFalse(state.readyShare(token,wrong))
        var discarded=0
        val ticket=PreparedStillShare(java.io.File("fixture.png"),StillFormat.PNG,1_000) { discarded++ }
        assertTrue(ticket.availableAt(1_000))
        assertFalse(ticket.availableAt(999))
        assertFalse(ticket.availableAt(1_000+StillShareCache.TTL_MS))
        assertTrue(state.readyShare(token,ticket))
        assertFalse(state.finish(token-1))
        assertTrue(state.finish(token))
        assertFalse(state.finish(token))
        assertEquals(1,discarded)
        val gallery=state.begin("next.png",StillFormat.PNG,StillDestination.GALLERY)
        assertTrue(state.captured(gallery))
        assertFalse(state.readyShare(gallery,ticket))
        assertFalse(state.launchPicker())
        assertNull(state.takeShare())
        assertEquals(1,discarded)
    }
}
