package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class StudioLookPresetTest {
    private val rig = StudioDevice.TABLET.homeRig().orbit(32.0, -8.0).roll(9.0).pan(.01, -.02)
    private val keyframes = MotionTimeline(listOf(
        MotionKeyframe(rig, 0, 600_000),
        MotionKeyframe(rig.orbit(-23.0, 8.0), 100_000, 0),
    ))
    private val bookmarks = PoseShelf.Empty.save("Cover image", rig)
    private val composed = Scene(
        device = StudioDevice.TABLET,
        canvas = CanvasSize(1200, 1600),
        durationUs = 700_000,
        motion = keyframes,
        poses = bookmarks,
        customBackgroundRgb = 0x164f25,
    ).withStudioRig(rig)

    @Test fun everyPresetReplacesExactlyTheLookAndKeepsCompositionAndMotion() {
        assertEquals(StudioLookPreset.CLASSIC, StudioLookPreset.forScene(Scene()))
        assertNull(StudioLookPreset.forScene(composed))
        val scenes = StudioLookPreset.entries.map { preset ->
            val result = preset.applyTo(composed)
            assertEquals(preset, StudioLookPreset.forScene(result))
            assertEquals(preset.background, result.background)
            assertEquals(preset.lighting, result.lighting)
            assertEquals(preset.finish, result.finish)
            assertEquals(preset.focus, result.focus)
            assertEquals(preset.glare, result.glare)
            assertEquals(preset.contactShadows, result.contactShadows)
            assertNull(result.customBackgroundRgb)
            assertSame(composed.studioRig, result.studioRig)
            assertSame(composed.camera, result.camera)
            assertEquals(composed.device, result.device)
            assertSame(bookmarks, result.poses)
            assertSame(keyframes, result.motion)
            assertSame(composed.canvas, result.canvas)
            assertEquals(composed.durationUs, result.durationUs)
            assertSame(result, preset.applyTo(result))
            result
        }
        assertEquals(StudioLookPreset.entries.size, scenes.toSet().size)
    }

    @Test fun manualOverridesDoNotDisplayAnIncorrectActivePreset() {
        val paper = StudioLookPreset.PAPER.applyTo(composed)
        for (different in listOf(
            paper.copy(background = StudioBackground.SAND),
            paper.copy(background = StudioBackground.CHARCOAL, customBackgroundRgb = 0xaaaaff),
            paper.copy(lighting = StudioLighting.WARM),
            paper.copy(finish = StudioFinish.TITANIUM),
            paper.copy(contactShadows = false),
            paper.copy(focus = StudioFocus.SUBTLE),
            paper.copy(glare = StudioGlare.SUBTLE),
        )) assertNull(StudioLookPreset.forScene(different))
        val classic = StudioLookPreset.CLASSIC.applyTo(composed)
        assertNull(StudioLookPreset.forScene(classic.copy(customBackgroundRgb = 0x111122)))
        assertEquals(StudioLookPreset.PAPER, StudioLookPreset.forScene(
            paper.withStudioRig(rig.orbit(2.0, 4.0))))
    }

    @Test fun aRecipeIsOneUndoStepAndAReselectionDoesNotPolluteHistory() {
        val state = EditorState.create(composed)
        val applied = StudioLookPreset.AMBER.applyTo(state.scene)
        val edited = state.reduce(EditorAction.Edit(applied))
        assertEquals(1, edited.undoCount)
        assertSame(edited, edited.reduce(EditorAction.Edit(StudioLookPreset.AMBER.applyTo(edited.scene))))
        val undone = edited.reduce(EditorAction.Undo)
        assertSame(composed, undone.scene)
        assertEquals(0x164f25, undone.scene.customBackgroundRgb)
        assertEquals(1, undone.redoCount)
        assertSame(applied, undone.reduce(EditorAction.Redo).scene)
        val gesture = state.reduce(EditorAction.BeginGesture(1))
        assertSame(gesture, gesture.reduce(EditorAction.Edit(applied)))
    }
}
