package com.androidmocks.app

import com.androidmocks.model.MotionEase
import com.androidmocks.model.MotionKeyframe
import com.androidmocks.model.MotionTimeline
import org.junit.Assert.*
import org.junit.Test

class SegmentTimingDraftTest {
    private val doc=ProjectDocument.empty("curve")
    private val a=checkNotNull(doc.scene.studioRig)
    private val initial=MotionEase(.42,.76,.27,.83)
    private val timeline=MotionTimeline(listOf(MotionKeyframe(a,100_000,500_000,initial),MotionKeyframe(a.roll(80.0),100_000,500_000,initial)))

    @Test fun customCurveChangesIntermediatePoseNotEndpointOrElapsedTimeAndSurvivesFork() {
        val edit=requireNotNull(SegmentTimingDraft.resolve(timeline,0,"0.1","0.5",".16 1 0,30 1"))
        assertEquals(MotionEase(.16,1.0,.30,1.0),edit.ease)
        val updated=MotionTimeline(listOf(timeline.keyframes[0].copy(holdUs=edit.holdUs,transitionUs=edit.transitionUs,ease=edit.ease),timeline.keyframes[1]))
        assertEquals(timeline.durationUs,updated.durationUs)
        assertEquals(timeline.evaluate(0L),updated.evaluate(0L))
        assertEquals(timeline.evaluate(600_000L),updated.evaluate(600_000L))
        assertNotEquals(timeline.evaluate(350_000L),updated.evaluate(350_000L))
        val edited=doc.edit(scene=doc.scene.copy(motion=updated))
        val recovery=edited.fork("curve-recovery",false)
        // ProjectJson stores motion using exactly this primitive codec. Full Android
        // org.json encoding is checked separately by the instrumentation test.
        val restored=MotionTimeline.decode(requireNotNull(recovery.scene.motion).encode())
        assertEquals(updated,restored)
        assertEquals(updated.evaluate(350_000L),restored.evaluate(350_000L))
    }

    @Test fun invalidDraftCannotPartiallyChangeTimingOrEscapeThePersistedSchema() {
        for(bad in listOf("",".1 .2 .3","0 0 1 1 1","0 -0.01 1 1","0 0 1 1.00000000000000000001",
            "0 NaN 1 1","0 Infinity 1 1","0 1e-999 1 1","0 0 1e999 1","0,0,1,1","0 0 1 1".padEnd(121))) {
            assertNull(bad,SegmentTimingDraft.resolve(timeline,0,"1","2",bad))
        }
        assertNull(SegmentTimingDraft.resolve(timeline,0,"300","1","0 0 1 1"))
        assertNull(SegmentTimingDraft.resolve(timeline,2,"0","0","0 0 1 1"))
        assertEquals(initial,timeline.keyframes[0].ease)
    }

    @Test fun terminalAndCutIgnoreHiddenFieldsAndUneditedControlsRoundTrip() {
        assertEquals(SegmentTimingDraft(500_000,500_000,initial),SegmentTimingDraft.resolve(timeline,1,".5","bad","bad"))
        assertEquals(SegmentTimingDraft(0,0,initial),SegmentTimingDraft.resolve(timeline,0,"0","0","bad"))
        for(curve in listOf(initial,MotionEase.LINEAR,MotionEase(Double.MIN_VALUE,0.0,.9999999999999999,1.0))) {
            assertEquals(curve,SegmentTimingDraft.curve(SegmentTimingDraft.format(curve)))
        }
    }
}
