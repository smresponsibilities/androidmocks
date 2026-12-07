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
    @Test fun patternedAvcAndHevcSdrWithHdrRejection() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val folder=File(context.cacheDir,"recording-vfr-evidence")
        val store=ProjectStore.get(context)
        for(name in listOf("pattern.mp4","pattern-hevc.mp4")) {
            val file=File(folder,name)
            assertTrue(file.isFile)
            store.importRecordingStream { file.inputStream() }.get(60,TimeUnit.SECONDS).use { imported ->
                assertEquals(1080,imported.media.width);assertEquals(1920,imported.media.height)
                store.pinRecording(imported.media).get(60,TimeUnit.SECONDS).use { source ->
                    var count=0
                    RecordingDecoder.decode(source) { frame ->
                        assertEquals(1080,frame.width);assertEquals(1920,frame.height)
                        val converter=RecordingColor.Converter(RecordingColor.Range.LIMITED)
                        fun marker(x:Int,y:Int):Int {
                            val rgb=converter.argb(frame.luma(x,y),frame.chromaU(x/2,y/2),frame.chromaV(x/2,y/2))
                            val r=rgb ushr 16 and 255;val g=rgb ushr 8 and 255;val b=rgb and 255
                            return when {
                                r>g+60 && r>b+60 -> 0
                                g>r+60 && g>b+60 -> 1
                                b>r+60 && b>g+60 -> 2
                                r>b+60 && g>b+60 -> 3
                                else -> error("Ambiguous pattern")
                            }
                        }
                        for(q in 0..3) assertEquals((q+count)%4,marker(if(q%2==0)270 else 810,if(q/2==0)480 else 1440))
                        val payload=ByteArray(8)
                        for(bit in 0 until 64) {
                            val y=frame.luma(60+bit*12+6,72)
                            assertTrue("Ambiguous barcode",y<=70 || y>=185)
                            if(y>=185) payload[bit/8]=(payload[bit/8].toInt() or (1 shl (7-bit%8))).toByte()
                        }
                        val bytes=java.nio.ByteBuffer.wrap(payload)
                        assertEquals(count,bytes.int)
                        val crc=java.util.zip.CRC32()
                        crc.update(java.nio.ByteBuffer.allocate(8).putInt(count).putInt(frame.ptsUs.toInt()).array())
                        assertEquals(crc.value,bytes.int.toLong() and 0xffffffffL)
                        count++
                    }
                    assertEquals(4,count)
                }
            }
        }
        val hdr=File(folder,"pattern-hdr.mp4")
        assertTrue(hdr.isFile)
        assertThrows(IllegalArgumentException::class.java){RecordingImport.inspect(hdr)}
    }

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
            val before=context.cacheDir.listFiles()?.filter {it.name.startsWith("video-export-")}?.map {it.name}?.toSet().orEmpty()
            val injected=android.system.ErrnoException("writeSampleData",android.system.OsConstants.ENOSPC)
            val failureStart=android.os.SystemClock.elapsedRealtime()
            val diskFailure=runCatching {
                RouteAVideoEncoder.encodeRecording(context,plan,source,sampleWritten={_,_->throw injected}).close()
            }.exceptionOrNull()
            assertSame(injected,diskFailure)
            assertTrue("Cooperative drain abort exceeded 2 s",android.os.SystemClock.elapsedRealtime()-failureStart<2000L)
            assertEquals(before,context.cacheDir.listFiles()?.filter {it.name.startsWith("video-export-")}?.map {it.name}?.toSet().orEmpty())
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
