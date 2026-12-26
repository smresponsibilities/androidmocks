package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class FramingHistoryTest {
    @Test fun sourceFramingKeepsTheWholeImageOrPinsTheOverflowAxisWithoutStretching() {
        assertEquals(ScreenFit.Placement(20f,0f,80f,100f),ScreenFit.CONTAIN.placement(60,100,100,100))
        assertEquals(ScreenFit.Placement(0f,0f,100f,200f),ScreenFit.COVER_START.placement(50,100,100,100))
        assertEquals(ScreenFit.Placement(0f,-50f,100f,150f),ScreenFit.COVER.placement(50,100,100,100))
        assertEquals(ScreenFit.Placement(0f,-100f,100f,100f),ScreenFit.COVER_END.placement(50,100,100,100))
        assertEquals(ScreenFit.Placement(0f,0f,200f,100f),ScreenFit.COVER_START.placement(100,50,100,100))
        assertEquals(ScreenFit.Placement(-100f,0f,100f,100f),ScreenFit.COVER_END.placement(100,50,100,100))
        assertEquals(ScreenFit.Placement(0f,0f,100f,100f),ScreenFit.COVER_END.placement(100,100,100,100))
    }

    @Test fun inputCropAndStillRecipeUndoInEditOrderWithoutReauthoringTheCameraTrack() {
        val rig=StudioDevice.PHONE.homeRig()
        val motion=MotionTimeline(listOf(MotionKeyframe(rig),MotionKeyframe(rig.orbit(25.0,0.0))))
        val original=Scene(motion=motion).withStudioRig(rig)
        val a=original.copy(screenFit=ScreenFit.COVER_START)
        val b=a.copy(stillExport=StillExportRecipe(StillAspect.STORY,2048,StillFormat.JPEG,false))
        val c=b.copy(screenFit=ScreenFit.COVER_END)
        val editing=EditorState.create(original)
            .reduce(EditorAction.Edit(a)).reduce(EditorAction.Edit(b)).reduce(EditorAction.Edit(c))
        assertEquals(3,editing.undoCount)
        val one=editing.reduce(EditorAction.Undo)
        val two=one.reduce(EditorAction.Undo)
        assertEquals(b,one.scene)
        assertEquals(a,two.scene)
        assertEquals(original,two.reduce(EditorAction.Undo).scene)
        assertEquals(c,two.reduce(EditorAction.Redo).reduce(EditorAction.Redo).scene)
        assertSame(motion,one.scene.motion)
        assertSame(motion,two.scene.motion)
        assertEquals(rig,two.scene.studioRig)
    }
}
