package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class VideoExportPlanTest {
    private val home=StudioDevice.PHONE.homeRig()
    private val motion=MotionTimeline(listOf(MotionKeyframe(home,0,1_000_000,MotionEase.LINEAR),
        MotionKeyframe(home.orbit(40.0,0.0),0,0)))
    private val scene=Scene(motion=motion)
    @Test fun exactSizesDoNotSilentlyChangeAspectOrRate() {
        assertEquals(CanvasSize(1080,1920),VideoOutput(VideoQuality.FULL_HD,VideoFraming.PORTRAIT).size)
        assertEquals(CanvasSize(1920,1080),VideoOutput(VideoQuality.FULL_HD,VideoFraming.LANDSCAPE).size)
        assertEquals(CanvasSize(1080,1080),VideoOutput(VideoQuality.FULL_HD,VideoFraming.SQUARE).size)
        assertEquals(CanvasSize(1280,720),VideoOutput(VideoQuality.HD,VideoFraming.LANDSCAPE).size)
        for(q in VideoQuality.entries) for(f in VideoFraming.entries) {
            val out=VideoOutput(q,f)
            assertEquals(0,out.size.width%2)
            assertEquals(0,out.size.height%2)
            assertEquals(VideoRate(30),out.rate)
        }
    }
    @Test fun immutableSnapshotUsesHalfOpenTimeline() {
        val plan=VideoExportPlan(scene,VideoOutput(VideoQuality.FULL_HD,VideoFraming.PORTRAIT),"a".repeat(64))
        assertEquals(30L,plan.frameCount)
        assertEquals(966666L,plan.timestampUs(29))
        assertEquals(motion.evaluate(966666),plan.rigAt(29))
        assertEquals(1_000_000L,plan.estimatedPayloadBytes)
        val changed=scene.copy(motion=motion.replace(0,MotionKeyframe(home,2_000_000,0)))
        assertNotEquals(changed.motion,plan.motion)
        assertThrows(IllegalArgumentException::class.java) { plan.rigAt(30) }
    }
    @Test fun malformedOrEmptySnapshotsAreRejected() {
        val out=VideoOutput(VideoQuality.HD,VideoFraming.SQUARE)
        assertThrows(IllegalArgumentException::class.java) { VideoExportPlan(Scene(),out) }
        assertThrows(IllegalArgumentException::class.java) { VideoExportPlan(scene,out,"URI") }
        assertThrows(IllegalArgumentException::class.java) { VideoExportPlan(Scene(motion=MotionTimeline(listOf(MotionKeyframe(home,0,0)))),out) }
        assertThrows(IllegalArgumentException::class.java) { VideoExportPlan(scene.copy(device=StudioDevice.TABLET,motion=MotionTimeline(listOf(MotionKeyframe(home.copy(distanceMeters=.2),1,0)))),out) }
    }
    @Test fun onlyCompleteVerifiedJobsCanPublish() {
        val start=VideoJobState.create(2)
        assertThrows(IllegalStateException::class.java) { start.publish() }
        val encoding=start.start()
        assertThrows(IllegalStateException::class.java) { encoding.submittedFrame(1) }
        assertThrows(IllegalStateException::class.java) { encoding.encoded() }
        val verify=encoding.submittedFrame(0).submittedFrame(1).encoded()
        assertThrows(IllegalStateException::class.java) { verify.verified(1) }
        val ready=verify.verified(2)
        assertThrows(IllegalStateException::class.java) { ready.publish() }
        val pending=ready.writePending()
        assertTrue(pending.canCancel)
        assertEquals(VideoStage.CANCELLED,pending.cancel().stage)
        val publishing=pending.publish()
        assertEquals(VideoStage.PUBLICATION_UNCONFIRMED,publishing.publicationUnconfirmed().stage)
        assertTrue(publishing.publicationUnconfirmed().terminal)
        assertFalse(publishing.canCancel)
        val success=publishing.published()
        assertTrue(success.terminal)
        assertThrows(IllegalStateException::class.java) { success.fail() }
        for(s in listOf(start,encoding,verify,ready)) {
            val cancelled=s.cancel()
            assertTrue(cancelled.terminal)
            assertThrows(IllegalStateException::class.java) { cancelled.publish() }
        }
    }
}
