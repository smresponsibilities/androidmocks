package com.androidmocks.app

import com.androidmocks.model.StillAspect
import org.junit.Assert.*
import org.junit.Test

class StillExportRecipeTest {
    @Test fun defaultsAndFormatChangesMatchTheExistingExportBehavior() {
        val initial = StillExportRecipe()
        assertEquals(StillAspect.MATCH,initial.aspect)
        assertEquals(1440,initial.longEdge)
        assertEquals(StillFormat.PNG,initial.format)
        assertTrue(initial.transparent)
        val jpeg = initial.chooseFormat(StillFormat.JPEG)
        assertFalse(jpeg.transparent)
        assertFalse(jpeg.chooseFormat(StillFormat.PNG).transparent)
        assertEquals(initial,jpeg.chooseTransparency())
        assertThrows(IllegalArgumentException::class.java) { jpeg.copy(transparent=true) }
        assertThrows(IllegalArgumentException::class.java) { initial.copy(longEdge=1081) }
    }

    @Test fun editAndForkRetainOutputSettingsWithoutAlteringSceneGeometryOrMedia() {
        val base = ProjectDocument.empty("source")
        val studio = base.stillExport.copy(aspect=StillAspect.STORY,longEdge=2048).chooseFormat(StillFormat.JPEG)
        val saved = base.edit(stillExport=studio)
        assertEquals(1L,saved.revision)
        assertSame(saved,saved.edit(stillExport=studio))
        assertEquals(base.scene.copy(stillExport=studio),saved.scene)
        assertSame(base.scene.camera,saved.scene.camera)
        assertSame(base.scene.studioRig,saved.scene.studioRig)
        assertNull(saved.screenMedia)
        val copy = saved.fork("copy",includeImage=false)
        assertEquals(studio,copy.stillExport)
        assertEquals(0L,copy.revision)
        assertEquals(StillExportRecipe(),ProjectDocument.empty("another").stillExport)
    }
}
