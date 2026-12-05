package com.androidmocks.app

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.androidmocks.model.CameraRig
import com.androidmocks.model.VideoRate
import com.androidmocks.model.VideoSampleOrder
import com.google.android.filament.Filament
import com.google.android.filament.gltfio.Gltfio
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Isolated diagnostic Route A. No user export or hardware acceleration claim. */
@RunWith(AndroidJUnit4::class)
class EncoderSurfaceProbeTest {
    @Test fun directSwapchainPreservesPresentationTimes() = encode(false)

    @Test fun directSwapchainPreservesRenderedFrameIdentities() = encode(true)

    private fun encode(marked: Boolean) {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val width=320
        val height=320
        val fps=30
        val duration=1_000_000L
        val rate=VideoRate(fps)
        val count=rate.frameCount(duration)
        // Nonzero presentation request: Filament treats zero as no request.
        val originUs=1L
        val format=MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC,width,height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE,2_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE,fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1)
            setInteger(MediaFormat.KEY_PROFILE,MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
            // Legacy OMX ACodec requires a level whenever profile is explicit.
            // 320x320 @30 uses 400 macroblocks/frame, 12,000/s, 2 Mbps;
            // AVC Level 2.1 admits 792/frame, 19,800/s and 4 Mbps.
            if (Build.VERSION.SDK_INT<29) setInteger(MediaFormat.KEY_LEVEL,MediaCodecInfo.CodecProfileLevel.AVCLevel21)
            else setInteger(MediaFormat.KEY_MAX_B_FRAMES,0)
        }
        // Do not silently change dimensions, profile or rate when unsupported.
        val name=requireNotNull(MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(format))
        Log.i("EncoderSurfaceProbe","codec=$name size=${width}x$height fps=$fps")
        val dir=File(context.cacheDir,if (marked) "encoder-markers" else "encoder-probe").apply { mkdirs() }
        val output=File(dir,"route-a.mp4")
        val trace=File(dir,"samples.csv")
        val config=File(dir,"codec-config.txt")
        config.writeText("sdk=${Build.VERSION.SDK_INT}\ncodec=$name\nformat=$format\n")
        val caps=MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.first { it.name==name }
            .getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
        config.appendText("profiles=${caps.profileLevels.joinToString { "${it.profile}:${it.level}" }}\n")
        if(output.exists()) check(output.delete())
        val codec=MediaCodec.createByCodecName(name)
        var codecStarted=false
        var input: android.view.Surface?=null
        val worker=Executors.newSingleThreadExecutor()
        try {
            try {
                codec.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)
                config.appendText("configure=success\n")
            } catch (e: MediaCodec.CodecException) {
                config.appendText("configure=failed code=${e.errorCode} diagnostic=${e.diagnosticInfo} transient=${e.isTransient} recoverable=${e.isRecoverable}\n")
                throw e
            }
            val surface=codec.createInputSurface().also { input=it }
            codec.start()
            codecStarted=true
            val drain=worker.submit<Long> {
                val order=VideoSampleOrder(duration,rate,originUs)
                val muxer=MediaMuxer(output.absolutePath,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                var muxStarted=false
                var track=-1
                try {
                    val info=MediaCodec.BufferInfo()
                    val deadline=System.nanoTime()+45_000_000_000L
                    trace.bufferedWriter().use { log ->
                        log.write("frame,codec_pts_us\n")
                        while (true) {
                            check(System.nanoTime()<deadline) { "Encoder output timed out" }
                            val i=codec.dequeueOutputBuffer(info,10_000)
                            when {
                                i==MediaCodec.INFO_TRY_AGAIN_LATER -> continue
                                i==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                    check(!muxStarted)
                                    track=muxer.addTrack(codec.outputFormat)
                                    muxer.start()
                                    muxStarted=true
                                }
                                i>=0 -> {
                                    val eos=(info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0
                                    try {
                                        if(info.size>0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0) {
                                            check(muxStarted)
                                            log.write("${order.count},${info.presentationTimeUs}\n")
                                            log.flush()
                                            order.accept(info.presentationTimeUs)
                                            val bytes=requireNotNull(codec.getOutputBuffer(i))
                                            bytes.position(info.offset)
                                            bytes.limit(info.offset+info.size)
                                            // Explicit known origin, never infer from observed first sample.
                                            val adjusted=MediaCodec.BufferInfo().apply {
                                                set(info.offset,info.size,info.presentationTimeUs-originUs,info.flags)
                                            }
                                            muxer.writeSampleData(track,bytes,adjusted)
                                        }
                                    } finally { codec.releaseOutputBuffer(i,false) }
                                    if(eos) break
                                }
                            }
                        }
                    }
                    order.finish()
                    check(muxStarted)
                    muxer.stop()
                    muxStarted=false
                    order.count
                } finally {
                    try { if(muxStarted) muxer.stop() } finally { muxer.release() }
                }
            }
            // Filament session is owned by this instrumentation thread for its entire lifetime.
            Filament.init()
            Gltfio.init()
            val bytes=context.assets.open("fixture.glb").use { it.readBytes() }
            val render=RenderSession.open(ByteBuffer.wrap(bytes))
            try {
                render.attach(surface)
                for(i in 0 until count) {
                    val pts=rate.frameTimeUs(i,duration)+originUs
                    // A deliberate stall distinguishes media time from render arrival time.
                    if(i==12L) Thread.sleep(100)
                    val rig=if(marked) {
                        render.setScreen(EncoderFrameMarker.pixels(i.toInt(),rate.frameTimeUs(i,duration)))
                        CameraRig(distanceMeters=.25)
                    } else CameraRig().orbit(i.toDouble(),0.0)
                    assertTrue("Frame $i rejected",render.renderEncoderProbe(rig,width,height,pts*1_000))
                }
                render.detach()
            } finally { render.close() }
            codec.signalEndOfInputStream()
            assertEquals(count,drain.get(50,TimeUnit.SECONDS))
            verifyMuxed(output,width,height,rate,duration)
            Log.i("EncoderSurfaceProbe","PASS $count exact codec and demuxed sample timestamps")
        } finally {
            // Drain must retire before codec release; no racing native codec calls.
            worker.shutdownNow()
            check(worker.awaitTermination(50,TimeUnit.SECONDS)) { "Encoder drain ownership uncertain" }
            try { if(codecStarted) codec.stop() } finally {
                try { codec.release() } finally { input?.release() }
            }
        }
    }

    private fun verifyMuxed(file: File,width: Int,height: Int,rate: VideoRate,duration: Long) {
        val extractor=MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            assertEquals(1,extractor.trackCount)
            val format=extractor.getTrackFormat(0)
            assertEquals(MediaFormat.MIMETYPE_VIDEO_AVC,format.getString(MediaFormat.KEY_MIME))
            assertEquals(width,format.getInteger(MediaFormat.KEY_WIDTH))
            assertEquals(height,format.getInteger(MediaFormat.KEY_HEIGHT))
            extractor.selectTrack(0)
            val order=VideoSampleOrder(duration,rate)
            while(extractor.sampleTrackIndex>=0) {
                order.accept(extractor.sampleTime)
                extractor.advance()
            }
            order.finish()
        } finally { extractor.release() }
    }
}
