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
import java.io.File
import android.os.Build
import androidx.test.filters.SdkSuppress

/** Production path, not the 320x320 diagnostic. Unsupported requested output
 * fails explicitly; do not silently substitute dimensions or skip the test.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion=29)
class RouteAVideoEncoderTest {
    private fun plan(quality: VideoQuality, framing: VideoFraming): VideoExportPlan {
        val device = StudioDevice.PHONE
        val motion = MotionTimeline(listOf(
            MotionKeyframe(device.homeRig(), transitionUs = 200_000),
            MotionKeyframe(device.homeRig().orbit(20.0, 0.0), holdUs = 100_000)
        ))
        return VideoExportPlan(Scene(device = device, motion = motion), VideoOutput(quality, framing))
    }

    @Test fun syntheticDiagnosticVideoRetiresPrivateStage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun stages() = context.cacheDir.listFiles()!!.filter { it.name.startsWith("video-export-") }.map { it.name }.toSet()
        val before = stages()
        val still = HardwareStillDiagnostics.run(context, { false }, batchCount = 1)
        assertTrue(still.transparent && still.playRgb)
        assertEquals(1, still.batchVerified)
        assertTrue(still.resources.contains("resource_samples=5,"))
        assertTrue(still.timings.contains("timed_stills=3,"))
        assertTrue(still.timings.contains("readback_p95_ms="))
        assertTrue(still.timings.contains("publish_cleanup_p95_ms="))
        assertTrue(still.resources.contains("fd_class_delta="))
        assertFalse(still.resources.contains("/dev/"))
        assertFalse(still.resources.contains("/data/"))
        val result = DeviceDiagnostics.checkSyntheticVideo(context, { false })
        assertEquals(9L, result.frames)
        assertTrue(result.bytes > 0)
        assertTrue(result.galleryVerified)
        assertTrue(result.samples > 0)
        assertTrue(result.sampledPeakPssKiB > 0)
        assertTrue(result.encodeMillis >= 0)
        assertTrue(result.publishCleanupMillis >= 0)
        assertTrue(result.resources.contains("fd_class_delta="))
        assertTrue(result.resources.contains("thermal_sampled_max="))
        assertFalse(result.resources.contains("/data/"))
        assertFalse(result.resources.contains("/dev/"))
        assertEquals(before, stages())
    }

    @Test fun hdPortraitProductionStage() = verify(VideoQuality.HD, VideoFraming.PORTRAIT)
    @Test fun fullHdLandscapeProductionStage() = verify(VideoQuality.FULL_HD, VideoFraming.LANDSCAPE)

    private fun verify(quality: VideoQuality, framing: VideoFraming) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val plan = plan(quality, framing)
        // Retain a reason for every rejected advertised codec in instrumentation logs.
        for (q in VideoQuality.entries) for (f in VideoFraming.entries) {
            val output=VideoOutput(q,f)
            val candidates=AvcExportCapabilities.candidates(output) {
                android.util.Log.i("ProductionVideoCapabilities",it)
            }
            android.util.Log.i("ProductionVideoCapabilities",
                "profile=$q framing=$f admitted=${candidates.joinToString { it.name }}")
        }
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
            val evidence=File(context.cacheDir,"production-video-evidence").apply { mkdirs() }
            val name=if(quality==VideoQuality.HD) "hd-portrait.mp4" else "fhd-landscape.mp4"
            file.copyTo(File(evidence,name),overwrite=true)
            assertEquals(it.report.identity,VerifiedVideoBytes.identify(File(evidence,name)))
        }
        assertFalse(file.exists())
        assertFalse(file.parentFile!!.exists())
    }

    @Test fun cancelledAfterFirstFrameRemovesStage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun stages() = context.cacheDir.listFiles()!!.filter { it.name.startsWith("video-export-") }.map { it.name }.toSet()
        val before = stages()
        var cancel = false
        val failure = runCatching {
            RouteAVideoEncoder.encode(context,plan(VideoQuality.HD,VideoFraming.PORTRAIT),null,
                cancelled={cancel},progress={if(it.submitted==1L) cancel=true})
        }.exceptionOrNull()
        assertTrue("Expected clean cancellation, got $failure",failure is InterruptedIOException)
        assertTrue(requireNotNull(failure).suppressed.isEmpty())
        assertEquals(before,stages())
    }

    @SdkSuppress(minSdkVersion=29)
    @Test fun verifiedGalleryPublicationRoundTrip() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val resolver=context.contentResolver
        val plan=plan(VideoQuality.HD,VideoFraming.PORTRAIT)
        RouteAVideoEncoder.encode(context,plan,null).use { stage ->
            val uri=GalleryVideoPublication.publish(context,stage.file,stage.report.identity,
                "AndroidMocks-test-${java.util.UUID.randomUUID()}.mp4")
            try {
                val pending=android.provider.MediaStore.MediaColumns.IS_PENDING
                resolver.query(uri,arrayOf(pending),null,null,null).use { cursor ->
                    assertTrue(requireNotNull(cursor).moveToFirst())
                    assertEquals(0,cursor!!.getInt(0))
                }
                val copy=File.createTempFile("gallery-video-",".mp4",context.cacheDir)
                try {
                    requireNotNull(resolver.openInputStream(uri)).use { input ->
                        copy.outputStream().use { output -> input.copyTo(output,64*1024) }
                    }
                    assertEquals(stage.report.identity,VerifiedVideoBytes.identify(copy))
                } finally { assertTrue(copy.delete()) }
            } finally { assertEquals(1,resolver.delete(uri,null,null)) }
        }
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

    @Test fun muxStorageFailuresDiscardPartialStageAndAllowRetry() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val plan=plan(VideoQuality.HD,VideoFraming.PORTRAIT)
        assertTrue(plan.frameCount>3)
        fun stages()=context.cacheDir.listFiles()!!.filter {
            it.name.startsWith("video-export-")
        }.map { it.name }.toSet()
        val before=stages()
        for(failAtFinalize in listOf(false,true)) {
            val error=java.io.IOException("Injected mux write ENOSPC",
                android.system.ErrnoException("write",android.system.OsConstants.ENOSPC))
            val samples=java.util.concurrent.atomic.AtomicLong(0)
            val finalized=java.util.concurrent.atomic.AtomicBoolean(false)
            val states=mutableListOf<VideoStage>()
            val result=runCatching {
                RouteAVideoEncoder.encodeWithMuxProbe(context,plan,
                    beforeSampleWrite={ index,_ ->
                        check(index==samples.get())
                        if(!failAtFinalize && index==2L) throw error
                        samples.incrementAndGet()
                    },
                    beforeFinalize={
                        finalized.set(true)
                        if(failAtFinalize) throw error
                    },
                    progress={ states.add(it.stage) }).close()
            }.exceptionOrNull()
            if(result is Error || result is VideoNativeOwnershipFailure || result is NativeCleanupFailure)
                throw result
            assertSame(error,result)
            assertEquals(if(failAtFinalize) plan.frameCount else 2L,samples.get())
            assertEquals(failAtFinalize,finalized.get())
            assertTrue("Failed mux must never become publishable",VideoStage.READY_TO_PUBLISH !in states)
            assertEquals(before,stages())
            // A subsequent real encode must still work after native retirement.
            RouteAVideoEncoder.encode(context,plan,null).use { retry ->
                assertEquals(VideoStage.READY_TO_PUBLISH,retry.state.stage)
                assertEquals(plan.frameCount,retry.report.frameCount)
                assertEquals(retry.report.identity,VerifiedVideoBytes.identify(retry.file))
            }
            assertEquals(before,stages())
        }
    }
}
