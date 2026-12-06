package com.androidmocks.app

import com.androidmocks.model.*
import org.junit.Assert.*
import org.junit.Test

class RecordingExportPlanTest {
    private val media=ProjectRecording("a".repeat(64),1024,720,1280,0,3,
        1000,200_000,6,trimStartUs=50_000,trimEndUs=150_000)
    private val output=VideoOutput(VideoQuality.HD,VideoFraming.PORTRAIT)
    private fun document(duration: Long): ProjectDocument {
        val base=ProjectDocument.empty("recording")
        val motion=MotionTimeline(listOf(MotionKeyframe(StudioDevice.PHONE.homeRig(),holdUs=duration)))
        return base.edit(scene=base.scene.copy(motion=motion),recording=media,screenFit="COVER")
    }

    @Test fun exactTrimAndCameraClock() {
        val plan=RecordingExportPlan.from(document(100_000),output)
        assertEquals(media,plan.media)
        assertEquals("COVER",plan.screenFit)
        assertEquals(100_000L,plan.video.durationUs)
        assertEquals(3L,plan.video.frameCount)
        assertNull(plan.video.screenSha256)
    }

    @Test fun rejectsMismatchedOrAbsentRecording() {
        for(duration in listOf(99_999L,100_001L))
            assertTrue(runCatching { RecordingExportPlan.from(document(duration),output) }.isFailure)
        assertTrue(runCatching {
            RecordingExportPlan.from(document(100_000).edit(recording=null),output)
        }.isFailure)
    }
}
