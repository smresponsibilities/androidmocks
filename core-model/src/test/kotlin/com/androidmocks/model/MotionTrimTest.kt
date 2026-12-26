package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class MotionTrimTest {
    private val a=StudioDevice.PHONE.homeRig()
    private val b=a.orbit(68.0,-19.0).pan(.04,-.02).dolly(1.1)
    private val c=a.orbit(-42.0,12.0).pan(-.03,.01)
    private val d=a.orbit(57.0,31.0).dolly(.8)

    @Test fun bothEndsInsideSameAsymmetricMovePreserveDenseSamplesAndNoFrameSnap() {
        for (target in listOf(b,a.orbit(3.7,-.5).pan(.006,.01),a.orbit(.00000003,0.0))) {
            val source=MotionTimeline(listOf(MotionKeyframe(a,41_007,1_770_003,MotionEase(.24,.39,.62,.84)),
                MotionKeyframe(target,69_011)))
            val start=411_013L
            val end=1_209_117L
            val trimmed=requireNotNull(MotionTrim.keep(source,start,end))
            assertEquals(798_104L,trimmed.durationUs)
            assertEquals(source.evaluate(start),trimmed.evaluate(0))
            assertEquals(source.evaluate(end),trimmed.evaluate(trimmed.durationUs))
            assertShiftedSamples(source,trimmed,start)
        }
    }

    @Test fun trimmingAgainMaintainsGeometryAndTimingWithoutAnIntermediateRoundingGrid() {
        val source=MotionTimeline(listOf(MotionKeyframe(a,10_197,410_731,MotionEase.EASE_OUT),
            MotionKeyframe(b,28_666,701_117,MotionEase.EASE_IN),MotionKeyframe(c,811_754,0)))
        val outer=requireNotNull(MotionTrim.keep(source,114_749,1_719_875))
        val inner=requireNotNull(MotionTrim.keep(outer,419_303,972_931))
        assertEquals(553_628L,inner.durationUs)
        assertShiftedSamples(source,inner,534_052)
    }

    @Test fun clipPreservesApproachToOutCutAndItsRightContinuousTerminalPose() {
        val source=MotionTimeline(listOf(MotionKeyframe(a,90,610,MotionEase.EASE_OUT),
            MotionKeyframe(b,0,0),MotionKeyframe(c,0,0),MotionKeyframe(d,300,0)))
        val kept=requireNotNull(MotionTrim.keep(source,103,700))
        assertEquals(b,kept.keyframes[1].rig)
        assertEquals(d,kept.evaluate(597))
        assertRig(source.evaluate(699),kept.evaluate(596))
        for(t in 0L..597L) assertRig(source.evaluate(t+103),kept.evaluate(t))
        val atCut=requireNotNull(MotionTrim.keep(source,700,910))
        assertEquals(listOf(MotionKeyframe(d,210,0,source.keyframes.last().ease)),atCut.keyframes)
    }

    @Test fun rangeSpanningMultipleSegmentsRetainsInternalZeroLengthPosesAndHolds() {
        val source=MotionTimeline(listOf(MotionKeyframe(a,801_001,0),MotionKeyframe(c,0,0),
            MotionKeyframe(b,50_333,456_019,MotionEase.EASE_IN),MotionKeyframe(a,301_123,0),
            MotionKeyframe(d,120_001,0)))
        val trim=requireNotNull(MotionTrim.keep(source,53_231,1_622_141))
        assertEquals(c,trim.keyframes[1].rig)
        assertEquals(0L,trim.keyframes[1].holdUs)
        assertEquals(b,trim.evaluate(801_001-53_231))
        assertEquals(747_770L,trim.keyframes.first().holdUs)
        assertShiftedSamples(source,trim,53_231)
    }

    @Test fun trimsAtCapacityAndDoesNotExposeAFormerTerminalTransition() {
        val series=List(128){ index -> MotionKeyframe(if(index%2==0) a else b,2000,1000,MotionEase.SMOOTH) }
        val source=MotionTimeline(series)
        val trim=requireNotNull(MotionTrim.keep(source,2011,source.durationUs-1))
        assertEquals(128,trim.keyframes.size)
        assertEquals(0L,trim.keyframes.last().transitionUs)
        assertShiftedSamples(source,trim,2011)
        val tiny=requireNotNull(MotionTrim.keep(source,100,101))
        assertEquals(1L,tiny.durationUs)
        assertEquals(1,tiny.keyframes.size)
        assertEquals(a,tiny.evaluate(1))
    }

    @Test fun staleOrUnrepresentableTrimIsRefusedAndSuccessfulEditHasOneUndoBoundary() {
        val source=MotionTimeline(listOf(MotionKeyframe(a,0,1000,MotionEase(.25,1.0,.75,0.0)),MotionKeyframe(b,100,0)))
        assertNull(MotionTrim.keep(source,0,source.durationUs))
        assertNull(MotionTrim.keep(source,-1,22))
        assertNull(MotionTrim.keep(source,0,1101))
        assertNull(MotionTrim.keep(source,30,30))
        assertNull(MotionTrim.keep(source,0,750)) // the first subcurve normalizes outside the v1 unit square
        val representable=requireNotNull(MotionTrim.keep(source,750,1100))
        assertShiftedSamples(source,representable,750) // the second doesn't depend on also representing the first
        val range=requireNotNull(MotionReviewRange.create(source,1000,1050))
        val scene=Scene(motion=source).withStudioRig(d)
        assertNull(MotionTrim.edit(scene.copy(motion=MotionTimeline(source.keyframes)),range))
        val edit=requireNotNull(MotionTrim.edit(scene,range))
        assertEquals(scene,edit.copy(motion=source))
        val state=EditorState.create(scene).reduce(EditorAction.Edit(edit))
        assertEquals(1,state.undoCount)
        val restored=state.reduce(EditorAction.Undo)
        assertEquals(scene,restored.scene)
        assertEquals(edit,restored.reduce(EditorAction.Redo).scene)
    }

    private fun assertShiftedSamples(source: MotionTimeline,trimmed: MotionTimeline,start: Long) {
        for (t in 0..trimmed.durationUs step 1723L) assertRig(source.evaluate(start+t),trimmed.evaluate(t))
        assertRig(source.evaluate(start+trimmed.durationUs),trimmed.evaluate(trimmed.durationUs))
        assertEquals(trimmed,MotionTimeline.decode(trimmed.encode()))
    }

    private fun assertRig(expected:CameraRig,actual:CameraRig) {
        assertEquals(expected.target.x,actual.target.x,1e-9)
        assertEquals(expected.target.y,actual.target.y,1e-9)
        assertEquals(expected.target.z,actual.target.z,1e-9)
        assertEquals(expected.verticalFovDegrees,actual.verticalFovDegrees,1e-9)
        assertEquals(expected.distanceMeters,actual.distanceMeters,1e-9)
        val p=expected.orientation
        val q=actual.orientation
        val sign=if(p.x*q.x+p.y*q.y+p.z*q.z+p.w*q.w<0) -1 else 1
        assertEquals(p.x,q.x*sign,1e-9); assertEquals(p.y,q.y*sign,1e-9)
        assertEquals(p.z,q.z*sign,1e-9); assertEquals(p.w,q.w*sign,1e-9)
    }
}
