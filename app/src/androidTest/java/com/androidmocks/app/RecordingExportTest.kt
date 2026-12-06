package com.androidmocks.app

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.androidmocks.model.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

/** Host-generated independently verified fixture; no fallback or skipped marker.
 * Run separately from the historical S5 matrix on API29+.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion=29)
class RecordingExportTest {
    @Test fun importedVfrRecordingPreservesSelectedFrameIdentity() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val evidence=File(context.cacheDir,"recording-vfr-evidence").apply { mkdirs() }
        val input=File(evidence,"source.mp4")
        assertTrue("Install host fixture first",input.isFile)
        val store=ProjectStore.get(context)
        val imported=store.importRecordingStream { input.inputStream() }.get(60,TimeUnit.SECONDS)
        var unsafe=false
        var pinned: ProjectStore.PinnedRecording?=null
        try {
            val media=imported.media
            assertEquals(320,media.width)
            assertEquals(640,media.height)
            assertEquals(250_000L,media.durationUs)
            assertEquals(4,media.sampleCount)
            assertEquals(0L,media.originUs)
            assertEquals(0,media.rotation)
            assertEquals(VerifiedVideoBytes.identify(input).sha256,media.sha256)
            val trim=media.copy(trimStartUs=20_000,trimEndUs=250_000)
            val source=store.pinRecording(trim).get(60,TimeUnit.SECONDS)
            pinned=source
            val timeline=source.inspection.timeline
            assertEquals(listOf(0L,40_000L,140_000L,210_000L),
                (0 until timeline.sampleCount).map(timeline::sourcePtsUs))
            val colors=mutableListOf<Int>()
            RecordingDecoder.decode(source) { frame ->
                val pixels=RecordingScreenPixels.fit(frame,StudioDevice.PHONE,ScreenFit.COVER)
                val offset=(pixels.height/2*pixels.width+pixels.width/2)*4
                val r=pixels.rgba.get(offset).toInt() and 255
                val g=pixels.rgba.get(offset+1).toInt() and 255
                val b=pixels.rgba.get(offset+2).toInt() and 255
                val marker=when {
                    r>g+60 && r>b+60 -> 0
                    g>r+60 && g>b+60 -> 1
                    b>r+60 && b>g+60 -> 2
                    r>b+60 && g>b+60 -> 3
                    else -> error("Unexpected fitted RGB $r,$g,$b")
                }
                colors.add(marker)
            }
            assertEquals(listOf(0,1,2,3),colors)
            val base=ProjectDocument.empty("vfr-test")
            val device=StudioDevice.PHONE
            val rig=device.bound(device.homeRig().dolly(.72))
            val scene=base.scene.withStudioRig(rig).copy(
                motion=MotionTimeline(listOf(MotionKeyframe(rig,holdUs=trim.trimDurationUs))),
                glare=StudioGlare.OFF,focus=StudioFocus.OFF,background=StudioBackground.CHARCOAL)
            val document=base.edit(scene=scene,recording=trim,screenFit="COVER")
            val plan=RecordingExportPlan.from(document,VideoOutput(VideoQuality.HD,VideoFraming.LANDSCAPE))
            assertEquals(7L,plan.video.frameCount)
            RouteAVideoEncoder.encodeRecording(context,plan,source).use { stage ->
                assertEquals(7L,stage.report.frameCount)
                val output=File(evidence,"render.mp4")
                stage.file.copyTo(output,overwrite=true)
                assertEquals(stage.report.identity,VerifiedVideoBytes.identify(output))
            }
            var cancel=false
            val failure=runCatching {
                RouteAVideoEncoder.encodeRecording(context,plan,source,
                    cancelled={cancel},progress={if(it.submitted==1L) cancel=true})
            }.exceptionOrNull()
            if(failure is Error || failure is VideoNativeOwnershipFailure || failure is NativeCleanupFailure)
                throw failure
            assertTrue("Expected cancellation: $failure",failure is InterruptedIOException)
            assertTrue(requireNotNull(failure).suppressed.isEmpty())
        } catch(failure: Throwable) {
            unsafe=failure is Error && failure !is AssertionError ||
                failure is VideoNativeOwnershipFailure || failure is NativeCleanupFailure
            throw failure
        } finally {
            if(!unsafe) {
                try { pinned?.close() } finally { imported.close() }
            }
        }
    }
}
