package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class MotionAuthoringTest {
    private val a = StudioDevice.PHONE.homeRig()
    private val b = a.orbit(65.0,-18.0).pan(.02,-.035).dolly(.82)

    @Test fun untouchedReplaceCannotFlattenEitherFreshStarter() {
        val original=Scene(lighting=StudioLighting.REAR,customBackgroundRgb=0x53391E).withStudioRig(b)
        for(preset in StudioMotionPreset.entries) {
            val edit=checkNotNull(preset.appendTo(original))
            val scene=edit.applyTo(original)
            val keys=edit.timeline.keyframes
            assertEquals(0,edit.selectedIndex)
            assertEquals(b,scene.studioRig)
            assertEquals(b,keys[edit.selectedIndex].rig)
            assertNotEquals(b,keys.last().rig)
            assertEquals(edit.timeline,edit.timeline.replace(edit.selectedIndex,
                keys[edit.selectedIndex].copy(rig=checkNotNull(scene.studioRig))))
            assertEquals(original.copy(motion=edit.timeline),scene)
        }
    }

    @Test fun appendingStartsAtTheOldTerminalViewWithoutChangingAnyAuthoredSample() {
        val timeline=MotionTimeline(listOf(MotionKeyframe(a,71_000,900_000,MotionEase.EASE_IN),
            MotionKeyframe(b,411_500,333_000,MotionEase.EASE_OUT)))
        // The standalone still view and the terminal motion view may differ.
        val original=Scene(motion=timeline,lighting=StudioLighting.REAR).withStudioRig(a)
        val edit=checkNotNull(StudioMotionPreset.ORBIT_REVEAL.appendTo(original))
        val scene=edit.applyTo(original)
        assertEquals(1,edit.selectedIndex)
        assertEquals(b,scene.studioRig)
        assertEquals(timeline.keyframes.first(),edit.timeline.keyframes.first())
        assertEquals(timeline.keyframes.last().holdUs,edit.timeline.keyframes[1].holdUs)
        assertNotEquals(b,edit.timeline.keyframes.last().rig)
        for(time in (0L..timeline.durationUs step 4_793L)+timeline.durationUs)
            assertEquals(timeline.evaluate(time),edit.timeline.evaluate(time))
        val state=EditorState.create(original).reduce(EditorAction.Edit(scene))
        assertEquals(original,state.reduce(EditorAction.Undo).scene)
        assertEquals(scene,state.reduce(EditorAction.Undo).reduce(EditorAction.Redo).scene)
    }

    @Test fun overLimitStarterNeverReturnsAPartialTimelineEdit() {
        val maximum=MotionTimeline(List(MotionTimeline.MAX_KEYFRAMES) { MotionKeyframe(a,0,0) })
        val almostFullDuration=MotionTimeline(listOf(MotionKeyframe(a,MotionTimeline.MAX_DURATION_US-10L)))
        for(timeline in listOf(maximum,almostFullDuration)) {
            val original=Scene(motion=timeline).withStudioRig(b)
            for(preset in StudioMotionPreset.entries) {
                assertNull(preset.appendTo(original))
                assertEquals(timeline,original.motion)
                assertEquals(b,original.studioRig)
            }
        }
    }

    @Test fun frameStepVisitsEveryExportTimestampAndOneTerminalPreview() {
        val rate = VideoRate(30)
        for (duration in listOf(1L,33_333L,33_334L,66_666L,66_667L,1_001_001L,MotionTimeline.MAX_DURATION_US)) {
            val count = rate.frameCount(duration)
            var time = 0L
            for (i in 0 until count) {
                assertEquals(rate.frameTimeUs(i,duration),time)
                assertEquals(time,TimelineLayout.snap(time,duration))
                time = TimelineLayout.step(time,duration,forward=true)
            }
            assertEquals(duration,time)
            assertEquals(duration,TimelineLayout.step(duration,duration,forward=true))
            for (i in count-1 downTo 0L) {
                time = TimelineLayout.step(time,duration,forward=false)
                assertEquals(rate.frameTimeUs(i,duration),time)
            }
            assertEquals(0L,TimelineLayout.step(0,duration,forward=false))
        }
        assertEquals(0L,TimelineLayout.step(0,0,forward=true))
        assertEquals(33_333L,TimelineLayout.step(40_000,80_000,forward=false))
        assertEquals(66_666L,TimelineLayout.step(40_000,80_000,forward=true))
        assertEquals(0L,TimelineLayout.step(-44,80_000,forward=false))
        assertEquals(66_666L,TimelineLayout.step(Long.MAX_VALUE,80_000,forward=false))
    }

    @Test fun insertionPreservesEverySampleOfAuthoredEasingAndTotalDuration() {
        for (ease in listOf(MotionEase.LINEAR,MotionEase.SMOOTH,MotionEase.EASE_IN,MotionEase.EASE_OUT,
            MotionEase(.21,.37,.61,.75))) {
            val old = MotionTimeline(listOf(MotionKeyframe(a,18_001,1_020_123,ease),MotionKeyframe(b,79_123,0)))
            for (at in listOf(18_002L,33_333L,248_123L,500_000L,953_111L,1_038_123L)) {
                val result = requireNotNull(TimelineLayout.insertPose(old,at))
                assertTrue(TimelineLayout.canInsert(old,at))
                assertEquals(1,result.index)
                assertEquals(old.evaluate(at),result.rig)
                val keyed = result.timeline
                assertEquals(old.durationUs,keyed.durationUs)
                assertEquals(listOf(0L,at,1_038_124L),TimelineLayout.starts(keyed))
                assertEquals(old.keyframes.last(),keyed.keyframes.last())
                assertEquals(keyed,MotionTimeline.decode(keyed.encode()))
                for (t in 0L..old.durationUs step 979L) {
                    val before = old.evaluate(t)
                    val after = keyed.evaluate(t)
                    assertEquals(before.distanceMeters,after.distanceMeters,5e-9)
                    assertEquals(before.target.x,after.target.x,5e-9)
                    assertEquals(before.target.y,after.target.y,5e-9)
                    assertEquals(before.target.z,after.target.z,5e-9)
                    val p = before.orientation
                    val q = after.orientation
                    assertEquals(1.0,abs(p.x*q.x+p.y*q.y+p.z*q.z+p.w*q.w),1e-8)
                }
            }
        }
    }

    @Test fun insertionSplitsHoldsAndOneUndoRestoresExistingSceneAndCurve() {
        val old = MotionTimeline(listOf(MotionKeyframe(a,91,31,MotionEase.SMOOTH),MotionKeyframe(b,300,0)))
        val scene = Scene(motion=old).withStudioRig(b)
        for (at in listOf(8L,90L,91L,200L,421L)) {
            val insertion = requireNotNull(TimelineLayout.insertPose(old,at))
            val changed = scene.withStudioRig(insertion.rig).copy(motion=insertion.timeline)
            val edit = EditorState.create(scene).reduce(EditorAction.Edit(changed))
            assertEquals(scene,edit.reduce(EditorAction.Undo).scene)
            assertEquals(changed,edit.reduce(EditorAction.Undo).reduce(EditorAction.Redo).scene)
            for (time in 0..old.durationUs) assertEquals(old.evaluate(time),insertion.timeline.evaluate(time))
        }
        val one = MotionTimeline(listOf(MotionKeyframe(a,1_000_000)))
        val inserted = requireNotNull(TimelineLayout.insertPose(one,600_000)).timeline
        assertEquals(one.durationUs,inserted.durationUs)
        assertEquals(a,inserted.evaluate(800_000))
    }

    @Test fun insertionRefusesExistingCutsCapacityAndNonrepresentableImportedCurves() {
        val cut = MotionTimeline(listOf(MotionKeyframe(a,91,0),MotionKeyframe(b,300,0)))
        for (at in listOf(-1L,0L,91L,391L,392L)) {
            assertFalse(TimelineLayout.canInsert(cut,at))
            assertNull(TimelineLayout.insertPose(cut,at))
        }
        val full = MotionTimeline(List(MotionTimeline.MAX_KEYFRAMES) { MotionKeyframe(a,20,10) })
        assertNull(TimelineLayout.insertPose(full,5))
        val reversed = MotionTimeline(listOf(MotionKeyframe(a,0,1000,MotionEase(.25,1.0,.75,0.0)),
            MotionKeyframe(b,100,0)))
        assertFalse(TimelineLayout.canInsert(reversed,750))
        assertNull(TimelineLayout.insertPose(reversed,750))
    }

    @Test fun exactEditorTimingParsesCommonDecimalKeysAndNeverRoundsMicroseconds() {
        for ((text,value) in mapOf("0" to 0L,".25" to 250_000L,"0,05" to 50_000L,
            ",000001" to 1L," 01.337004 " to 1_337_004L,"299.999999" to 299_999_999L,"300" to 300_000_000L)) {
            assertEquals(value,MotionSeconds.parse(text))
        }
        for (text in listOf(""," ","0.","-0.1","+5","1,2.3","1e2","Inf","NaN","300.000001","301","0.0000001",
            "1_000","1000","9999999999999999999","5 s")) assertNull(text,MotionSeconds.parse(text))
        for (t in 0L..300_000_000L step 79_119L) assertEquals(t,MotionSeconds.parse(MotionSeconds.format(t)))
        assertEquals("300",MotionSeconds.format(300_000_000L))
    }
}
