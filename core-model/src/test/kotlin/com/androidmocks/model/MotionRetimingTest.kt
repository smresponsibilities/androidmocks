package com.androidmocks.model

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class MotionRetimingTest {
    private val a=StudioDevice.PHONE.homeRig()
    private val b=a.orbit(42.0,-17.0).pan(.018,-.027).dolly(.8)
    private val c=a.orbit(-53.0,32.0).pan(-.013,.041).dolly(1.2)
    private val asymmetric=MotionEase(.21,.63,.74,.81)

    @Test fun doublingLengthKeepsTheExactCameraPathHoldsCutsAndUnusedLastMove() {
        val source=MotionTimeline(listOf(MotionKeyframe(a,120_001,700_012,asymmetric),
            MotionKeyframe(b,310_111,0,MotionEase.EASE_IN),MotionKeyframe(c,210_005,430_010,MotionEase.EASE_OUT)))
        val edited=checkNotNull(MotionRetiming.rescale(source,source.durationUs*2))
        assertEquals(source.durationUs*2,edited.durationUs)
        assertEquals(source.keyframes.map { it.rig to it.ease },edited.keyframes.map { it.rig to it.ease })
        assertEquals(listOf(240_002L,620_222L,420_010L),edited.keyframes.map { it.holdUs })
        assertEquals(listOf(1_400_024L,0L,430_010L),edited.keyframes.map { it.transitionUs })
        val cut=TimelineLayout.starts(edited)[2]
        assertEquals(b,edited.evaluate(cut-1))
        assertEquals(c,edited.evaluate(cut))
        for(t in (0L..source.durationUs step 943L)+listOf(source.durationUs)) {
            assertEquals(source.evaluate(t),edited.evaluate(t*2))
        }
    }

    @Test fun cumulativeRoundingHitsExactTargetAndRetainsSubsampleSegments() {
        val source=MotionTimeline(listOf(MotionKeyframe(a,1,998),MotionKeyframe(b,1,0),MotionKeyframe(c,1,77)))
        assertEquals(4L,MotionRetiming.minimumDurationUs(source))
        assertNull(MotionRetiming.rescale(source,3))
        val shortest=checkNotNull(MotionRetiming.rescale(source,4))
        assertEquals(listOf(1L,1L,1L),shortest.keyframes.map { it.holdUs })
        assertEquals(listOf(1L,0L,77L),shortest.keyframes.map { it.transitionUs })
        val oneThirds=MotionTimeline(listOf(MotionKeyframe(a,2,2),MotionKeyframe(b,2,81)))
        val seven=checkNotNull(MotionRetiming.rescale(oneThirds,7))
        assertEquals(listOf(2L,3L,2L),listOf(seven.keyframes[0].holdUs,seven.keyframes[0].transitionUs,seven.keyframes[1].holdUs))
        assertEquals(7L,seven.durationUs)
    }

    @Test fun handlesTheFiveMinuteBoundaryAndRetainsEveryTimedPieceIn128Poses() {
        val source=MotionTimeline(List(128) { i -> MotionKeyframe(a,1_000_000,1_000_000+i.toLong()) })
        val fast=checkNotNull(MotionRetiming.rescale(source,255))
        assertEquals(255L,fast.durationUs)
        assertTrue(fast.keyframes.all { it.holdUs==1L })
        assertTrue(fast.keyframes.dropLast(1).all { it.transitionUs==1L })
        val max=checkNotNull(MotionRetiming.rescale(source,300_000_000))
        assertEquals(300_000_000L,max.durationUs)
        assertEquals(9000L,TimelineLayout.frameCount(max.durationUs))
        assertTrue(max.frameTimeUs(8999,TimelineLayout.EDITOR_FPS)<max.durationUs)
        assertEquals(max.durationUs,TimelineLayout.step(max.frameTimeUs(8999,TimelineLayout.EDITOR_FPS),max.durationUs,true))
        assertNull(MotionRetiming.rescale(source,Long.MAX_VALUE))
        assertNull(MotionRetiming.rescale(source,Long.MIN_VALUE))
        assertNull(MotionRetiming.rescale(source,300_000_001))
    }

    @Test fun randomizedFiniteTimelinePreservesFieldsAndRoundTripsWithoutChangingSchema() {
        val random=Random(2601)
        repeat(240) {
            val source=MotionTimeline(List(random.nextInt(1,24)) { i ->
                MotionKeyframe(if(i%2==0) a else b,if(i>0 && i%5==0) 0 else random.nextLong(1,300_000),
                    if(i%4==0) 0 else random.nextLong(500_000),asymmetric)
            })
            val minimum=checkNotNull(MotionRetiming.minimumDurationUs(source))
            val target=random.nextLong(minimum,300_000_001L).let { if(it!=source.durationUs) it else it+1 }
            val result=checkNotNull(MotionRetiming.rescale(source,target))
            assertEquals(target,result.durationUs)
            assertEquals(result,MotionTimeline.decode(result.encode()))
            for(i in source.keyframes.indices) {
                val before=source.keyframes[i];val after=result.keyframes[i]
                assertEquals(before.rig,after.rig)
                assertEquals(before.ease,after.ease)
                assertEquals(before.holdUs==0L,after.holdUs==0L)
                assertEquals(before.transitionUs==0L,after.transitionUs==0L)
                if(i==source.keyframes.lastIndex) assertEquals(before.transitionUs,after.transitionUs)
            }
        }
    }

    @Test fun oneUndoableSceneEditRejectsStaleIdentityAndNoOpTargets() {
        val source=MotionTimeline(listOf(MotionKeyframe(a,200_000,110_000),MotionKeyframe(b,100_000,40_000)))
        val original=Scene(motion=source,lighting=StudioLighting.EDGE,customBackgroundRgb=0x53391e).withStudioRig(c)
        val replacement=MotionTimeline(source.keyframes)
        assertNull(MotionRetiming.edit(original,replacement,900_000))
        assertNull(MotionRetiming.edit(original,source,source.durationUs))
        val changed=checkNotNull(MotionRetiming.edit(original,source,900_000))
        assertEquals(original.copy(motion=changed.motion),changed)
        val editor=EditorState.create(original).reduce(EditorAction.Edit(changed))
        assertEquals(1,editor.undoCount)
        assertEquals(original,editor.reduce(EditorAction.Undo).scene)
        assertEquals(changed,editor.reduce(EditorAction.Undo).reduce(EditorAction.Redo).scene)
        val zero=MotionTimeline(listOf(MotionKeyframe(a,0,100_000)))
        assertNull(MotionRetiming.minimumDurationUs(zero))
        assertNull(MotionRetiming.rescale(zero,100_000))
    }
}
