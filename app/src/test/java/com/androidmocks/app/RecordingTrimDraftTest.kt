package com.androidmocks.app

import com.androidmocks.model.*
import org.junit.Assert.*
import org.junit.Test

class RecordingTrimDraftTest {
    private val media=ProjectRecording("a".repeat(64),1024,720,1280,0,3,0,3_000_000,90)
    private val base=ProjectDocument.empty("existing")

    @Test fun decimalSecondsAreExactAndBoundedSyntax() {
        assertEquals(1L,RecordingTrimDraft.parseUs("0.000001"))
        assertEquals(1_234_567L,RecordingTrimDraft.parseUs("1.234567"))
        assertEquals("1.234567",RecordingTrimDraft.seconds(1_234_567))
        assertEquals("300",RecordingTrimDraft.seconds(300_000_000))
        for(invalid in listOf("","-1","1e2","0.0000001","1,5","1000"," 1","1.")) {
            assertNull(RecordingTrimDraft.parseUs(invalid))
        }
    }

    @Test fun staticCameraHoldsExactTrimAndDoesNotModifyOriginal() {
        val draft=RecordingTrimDraft.build(media,base.scene,ScreenFit.CONTAIN,500_000,2_500_000,true)
        assertEquals(2_000_000L,draft.scene.motion?.durationUs)
        assertEquals(base.scene.studioRig,draft.scene.motion?.keyframes?.single()?.rig)
        assertEquals(2_000_000L,draft.recording?.trimDurationUs)
        assertNull(base.recording)
        assertNull(base.scene.motion)
    }

    @Test fun authoredCameraMustMatchAndInvalidTrimFails() {
        val motion=MotionTimeline(listOf(MotionKeyframe(StudioDevice.PHONE.homeRig(),holdUs=1_000_000)))
        val scene=base.scene.copy(motion=motion)
        assertEquals(motion,RecordingTrimDraft.build(media,scene,ScreenFit.COVER,0,1_000_000,false).scene.motion)
        for((s,e) in listOf(0L to 999_999L,0L to 1_000_001L,0L to 3_000_001L,1L to 0L)) {
            assertTrue(runCatching { RecordingTrimDraft.build(media,scene,ScreenFit.COVER,s,e,false) }.isFailure)
        }
    }
}
