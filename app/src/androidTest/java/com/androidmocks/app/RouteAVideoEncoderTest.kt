package com.androidmocks.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.androidmocks.model.MotionKeyframe
import com.androidmocks.model.MotionTimeline
import com.androidmocks.model.Scene
import com.androidmocks.model.StudioDevice
import com.androidmocks.model.VideoExportPlan
import com.androidmocks.model.VideoFraming
import com.androidmocks.model.VideoOutput
import com.androidmocks.model.VideoQuality
import com.androidmocks.model.VideoStage
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.InterruptedIOException

/** Production path, not the 320x320 diagnostic. Unsupported requested output
 * fails explicitly; do not silently substitute dimensions or skip the test.
 */
@RunWith(AndroidJUnit4::class)
class RouteAVideoEncoderTest {
    private fun plan(quality: VideoQuality, framing: VideoFraming): VideoExportPlan {
        val device = StudioDevice.PHONE
        val motion = MotionTimeline(listOf(
            MotionKeyframe(device.homeRig(), transitionUs = 200_000),
            MotionKeyframe(device.homeRig().orbit(20.0, 0.0), holdUs = 100_000)
        ))
        return VideoExportPlan(Scene(device = device, motion = motion), VideoOutput(quality, framing))
    }

    @Test fun hdPortraitProductionStage() = verify(VideoQuality.HD, VideoFraming.PORTRAIT)
    @Test fun fullHdLandscapeProductionStage() = verify(VideoQuality.FULL_HD, VideoFraming.LANDSCAPE)

    private fun verify(quality: VideoQuality, framing: VideoFraming) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val plan = plan(quality, framing)
        val stages = mutableListOf<VideoStage>()
        val result = RouteAVideoEncoder.encode(context, plan, null,
            progress = { stages.add(it.stage) })
        val file = result.file
        result.use {
            assertEquals(VideoStage.READY_TO_PUBLISH, it.state.stage)
            assertEquals(plan.frameCount, it.report.frameCount)
            assertEquals(it.report.identity, VerifiedVideoBytes.identify(file))
            assertEquals(VideoStage.PREPARING, stages.first())
            assertEquals(VideoStage.READY_TO_PUBLISH, stages.last())
        }
        assertFalse(file.exists())
        assertFalse(file.parentFile!!.exists())
    }

    @Test fun cancelledBeforeStartCreatesNoStage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun stages() = context.cacheDir.listFiles()!!.filter { it.name.startsWith("video-export-") }.map { it.name }.toSet()
        val before = stages()
        val failure = runCatching {
            RouteAVideoEncoder.encode(context, plan(VideoQuality.HD, VideoFraming.PORTRAIT), null,
                cancelled = { true })
        }.exceptionOrNull()
        assertTrue(failure is InterruptedIOException)
        assertEquals(before, stages())
    }
}
