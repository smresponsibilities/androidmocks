package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class StillBackdropTest {
    private val rig = StudioDevice.PHONE.homeRig()
    private val motion = MotionTimeline(listOf(MotionKeyframe(rig,800_000,600_000),
        MotionKeyframe(rig.orbit(62.0,10.0),500_000)))
    private val original = Scene(background=StudioBackground.IVORY,motion=motion,
        stillExport=StillExportRecipe(StillAspect.SQUARE,2048,StillFormat.PNG,true)).withStudioRig(rig)

    @Test fun choosingAnOpaqueBackdropRestoresTransparencyAndColorInOneUndo() {
        val next=original.chooseStillBackdrop(StudioBackground.CHARCOAL)
        val changed=EditorState.create(original).reduce(EditorAction.Edit(next))
        assertEquals(1,changed.undoCount)
        assertEquals(StudioBackground.CHARCOAL,changed.scene.background)
        assertEquals(original.stillExport.copy(transparent=false),changed.scene.stillExport)
        assertEquals(original,changed.reduce(EditorAction.Undo).scene)
        assertEquals(next,changed.reduce(EditorAction.Undo).reduce(EditorAction.Redo).scene)
        val cursor=1_209_357L
        assertSame(motion,next.motion)
        assertEquals(rig,next.studioRig)
        assertEquals(cursor,MotionPreviewCamera.afterSceneEdit(original,next,cursor))
    }

    @Test fun opaquePaletteSelectionKeepsTheRecipeAndAPresetClearsOnlyTheCustomColor() {
        val jpeg=original.copy(stillExport=original.stillExport.chooseFormat(StillFormat.JPEG))
        val palette=jpeg.chooseStillBackdrop(StudioBackground.CHARCOAL,0x795633)
        assertEquals(0x795633,palette.customBackgroundRgb)
        assertEquals(jpeg.stillExport,palette.stillExport)
        val preset=palette.chooseStillBackdrop(StudioBackground.GRADIENT_AMBER)
        assertNull(preset.customBackgroundRgb)
        assertEquals(StudioBackground.GRADIENT_AMBER,preset.background)
        assertEquals(jpeg.stillExport,preset.stillExport)
        assertEquals(preset,preset.chooseStillBackdrop(StudioBackground.GRADIENT_AMBER))
        assertThrows(IllegalArgumentException::class.java) {
            jpeg.chooseStillBackdrop(StudioBackground.CHARCOAL,0x1000000)
        }
    }
}
