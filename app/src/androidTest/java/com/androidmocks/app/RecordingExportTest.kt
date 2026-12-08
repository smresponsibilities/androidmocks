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
    @Test fun rejectedRealRecordingsLeaveNoStagedOrPromotedMedia() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val store=ProjectStore.get(context)
        store.listIds().get(30,TimeUnit.SECONDS)
        val folder=File(context.cacheDir,"recording-vfr-evidence")
        val media=File(context.filesDir,"studio/media")
        val staging=File(media,".staging")
        fun names(directory:File)=requireNotNull(directory.listFiles()).map {it.name}.toSet()
        val cases=mapOf(
            "main10-sdr.mp4" to setOf("HEVC requires a verified 8-bit Main profile"),
            "hlg-main.mp4" to setOf("Non-SDR transfer unsupported","BT.2020 recordings are unsupported","HDR recordings are unsupported"),
            "multiple-video.mp4" to setOf("Exactly one video track required")
        )
        for((name,reasons) in cases) {
            val file=File(folder,name)
            assertTrue("Missing host-verified fixture $name",file.isFile)
            val direct=assertThrows(IllegalArgumentException::class.java) {RecordingImport.inspect(file)}
            assertTrue("$name: unexpected rejection reason ${direct.message}",direct.message in reasons)
            val before=names(media)
            val stagedBefore=names(staging)
            val rejected=assertThrows(java.util.concurrent.ExecutionException::class.java) {
                store.importRecordingStream {file.inputStream()}.get(30,TimeUnit.SECONDS).close()
            }
            val cause=requireNotNull(rejected.cause)
            assertTrue(cause is IllegalArgumentException)
            assertEquals(direct.message,cause.message)
            assertTrue("Rejected recording promoted media", (names(media)-before).isEmpty())
            assertEquals("Rejected recording left staging residue",stagedBefore,names(staging))
        }
    }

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
        // Independent profile and transfer guards, including Main10 mislabeled SDR.
        val hevc=android.media.MediaFormat.createVideoFormat("video/hevc",1080,1920)
        val profile=android.media.MediaFormat.KEY_PROFILE
        val transfer=android.media.MediaFormat.KEY_COLOR_TRANSFER
        hevc.setInteger(profile,android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain)
        hevc.setInteger(transfer,android.media.MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        assertEquals("video/hevc",RecordingImport.validateSdrFormat(hevc))
        hevc.setInteger(profile,android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10)
        assertThrows(IllegalArgumentException::class.java){RecordingImport.validateSdrFormat(hevc)}
        hevc.setInteger(profile,android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain)
        hevc.setInteger(transfer,android.media.MediaFormat.COLOR_TRANSFER_ST2084)
        assertThrows(IllegalArgumentException::class.java){RecordingImport.validateSdrFormat(hevc)}
        hevc.setInteger(transfer,android.media.MediaFormat.COLOR_TRANSFER_HLG)
        assertThrows(IllegalArgumentException::class.java){RecordingImport.validateSdrFormat(hevc)}
        // Raw negotiated output may omit profile, unlike compressed HEVC input.
        // Contradictory output metadata must never reach the frame consumer.
        val raw=android.media.MediaFormat.createVideoFormat("video/raw",1080,1920)
        RecordingImport.validateDecodedSdrFormat("video/hevc",raw)
        raw.setInteger(profile,android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain)
        RecordingImport.validateDecodedSdrFormat("video/hevc",raw)
        raw.setInteger(profile,android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10)
        assertThrows(IllegalArgumentException::class.java) {
            RecordingImport.validateDecodedSdrFormat("video/hevc",raw)
        }
        raw.setInteger(profile,android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain)
        for(value in listOf(android.media.MediaFormat.COLOR_TRANSFER_ST2084,
            android.media.MediaFormat.COLOR_TRANSFER_HLG)) {
            raw.setInteger(transfer,value)
            assertThrows(IllegalArgumentException::class.java) {
                RecordingImport.validateDecodedSdrFormat("video/hevc",raw)
            }
        }
        raw.setInteger(transfer,android.media.MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        raw.setByteBuffer(android.media.MediaFormat.KEY_HDR10_PLUS_INFO,java.nio.ByteBuffer.allocate(4))
        assertThrows(IllegalArgumentException::class.java) {
            RecordingImport.validateDecodedSdrFormat("video/hevc",raw)
        }
        val bt2020=android.media.MediaFormat.createVideoFormat("video/raw",1080,1920)
        bt2020.setInteger(android.media.MediaFormat.KEY_COLOR_STANDARD,android.media.MediaFormat.COLOR_STANDARD_BT2020)
        assertThrows(IllegalArgumentException::class.java) {
            RecordingImport.validateDecodedSdrFormat("video/avc",bt2020)
        }
        val avc=android.media.MediaFormat.createVideoFormat("video/raw",1080,1920)
        avc.setInteger(profile,android.media.MediaCodecInfo.CodecProfileLevel.AVCProfileHigh10)
        assertThrows(IllegalArgumentException::class.java) {
            RecordingImport.validateDecodedSdrFormat("video/avc",avc)
        }
        val staticHdr=android.media.MediaFormat.createVideoFormat("video/raw",1080,1920)
        staticHdr.setByteBuffer(android.media.MediaFormat.KEY_HDR_STATIC_INFO,java.nio.ByteBuffer.allocate(25))
        assertThrows(IllegalArgumentException::class.java) {
            RecordingImport.validateDecodedSdrFormat("video/avc",staticHdr)
        }
        val hdr=File(folder,"pattern-hdr.mp4")
        assertTrue(hdr.isFile)
        assertThrows(IllegalArgumentException::class.java){RecordingImport.inspect(hdr)}
    }

    @Test fun trimmedPreviewAndThumbnailCacheRetireBeforeNextDecoder() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val store=ProjectStore.get(context)
        val file=File(context.cacheDir,"recording-vfr-evidence/source.mp4")
        store.importRecordingStream {file.inputStream()}.get(60,TimeUnit.SECONDS).use { imported ->
            lateinit var controller:RecordingPreviewController
            val thumbnails=java.util.concurrent.atomic.AtomicReference<List<RecordingThumbnail>>()
            val failed=java.util.concurrent.atomic.AtomicBoolean(false)
            val ready=java.util.concurrent.CountDownLatch(1)
            instrumentation.runOnMainSync {
                controller=RecordingPreviewController()
                controller.thumbnails(store,imported.media,{thumbnails.set(it);ready.countDown()},
                    {failed.set(true);ready.countDown()})
            }
            try {
                assertTrue(ready.await(30,TimeUnit.SECONDS))
                assertFalse(failed.get())
                val cached=requireNotNull(thumbnails.get())
                assertEquals(listOf(0L,40_000L,140_000L,210_000L),cached.map {it.timeUs})
                assertTrue(cached.all {maxOf(it.bitmap.width,it.bitmap.height)<=96})
                val observed=java.util.Collections.synchronizedList(mutableListOf<Int>())
                val completed=java.util.concurrent.CountDownLatch(1)
                val trim=imported.media.copy(trimStartUs=20_000,trimEndUs=200_000)
                instrumentation.runOnMainSync {
                    controller.play(store,trim,StudioDevice.PHONE,ScreenFit.COVER,{ pixels ->
                        val offset=(pixels.height/2*pixels.width+pixels.width/2)*4
                        val r=pixels.rgba.get(offset).toInt() and 255
                        val g=pixels.rgba.get(offset+1).toInt() and 255
                        val b=pixels.rgba.get(offset+2).toInt() and 255
                        observed.add(when {
                            r>g+60 && r>b+60 -> 0
                            g>r+60 && g>b+60 -> 1
                            b>r+60 && b>g+60 -> 2
                            else -> -1
                        })
                    },{completed.countDown()},{failed.set(true);completed.countDown()})
                }
                assertTrue(completed.await(30,TimeUnit.SECONDS))
                assertFalse(failed.get());assertEquals(listOf(0,1,2),observed.toList())
                val barrier=java.util.concurrent.CountDownLatch(1)
                instrumentation.runOnMainSync {controller.stop {barrier.countDown()}}
                assertTrue(barrier.await(10,TimeUnit.SECONDS))
                store.pinRecording(trim).get(60,TimeUnit.SECONDS).use {source ->
                    var count=0
                    RecordingDecoder.decode(source) {count++}
                    assertEquals(4,count)
                }
            } finally {
                instrumentation.runOnMainSync {controller.close()}
                thumbnails.get()?.forEach {it.bitmap.recycle()}
            }
        }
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
            fun pendingVideoRows():Set<Long> {
                val uri=android.provider.MediaStore.Video.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
                @Suppress("DEPRECATION")
                val includingPending=android.provider.MediaStore.setIncludePending(uri)
                val result=mutableSetOf<Long>()
                context.contentResolver.query(includingPending,arrayOf(android.provider.MediaStore.MediaColumns._ID),
                    "${android.provider.MediaStore.MediaColumns.IS_PENDING}=1",null,null).use { cursor ->
                    requireNotNull(cursor)
                    while(cursor.moveToNext()) result.add(cursor.getLong(0))
                }
                return result
            }
            val pendingBefore=pendingVideoRows()
            val injected=android.system.ErrnoException("writeSampleData",android.system.OsConstants.ENOSPC)
            val failureStart=java.util.concurrent.atomic.AtomicLong(-1)
            val diskFailure=runCatching {
                RouteAVideoEncoder.encodeRecording(context,plan,source,beforeSampleWrite={_,_->failureStart.set(android.os.SystemClock.elapsedRealtime());throw injected}).close()
            }.exceptionOrNull()
            assertSame(injected,diskFailure)
            assertTrue("Cooperative drain abort exceeded 2 s",failureStart.get()>=0 && android.os.SystemClock.elapsedRealtime()-failureStart.get()<2000L)
            assertEquals(before,context.cacheDir.listFiles()?.filter {it.name.startsWith("video-export-")}?.map {it.name}?.toSet().orEmpty())
            assertEquals(pendingBefore,pendingVideoRows())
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
