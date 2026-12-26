package com.androidmocks.app

import android.content.Context
import android.media.MediaCodec
import android.media.MediaMuxer
import android.view.Surface
import android.os.Looper
import android.util.Log
import com.androidmocks.model.CameraRig
import com.androidmocks.model.VideoExportPlan
import com.androidmocks.model.VideoSampleOrder
import com.google.android.filament.Filament
import com.google.android.filament.gltfio.Gltfio
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal fun fingerprintScreen(screen: ScreenPixels): String =
    MessageDigest.getInstance("SHA-256").apply {
        update(ByteBuffer.allocate(8).putInt(screen.width).putInt(screen.height).array())
        update(screen.rgba.asReadOnlyBuffer())
    }
        .digest().joinToString("") { "%02x".format(it.toInt() and 255) }

/** Dormant app-owned Route A. No public entry point, destination access or codec fallback. */
internal class StudioMotionEncoder(
    private val context: Context,
    private val file: File,
    private val plan: VideoExportPlan,
    private val checkpoint: () -> Unit,
    private val screen: ScreenPixels?,
    private val retireTimeoutMillis:Long=25_000L,
    private val beforeDequeue:()->Unit={},
) : StagedMotionExport.Encoder {
    private val size = plan.output.size
    // Filament interprets a zero presentation timestamp as "unspecified".
    private val originUs = 1L
    private val abortDrain = AtomicBoolean()
    private val samplesWritten = AtomicLong()
    internal val encodedSamples: Long get() = samplesWritten.get()
    private val owner = Thread.currentThread()
    private val retirement=MotionDrainRetirement(encoderSlot())
    private var muxer:MediaMuxer?=null
    private var rendererCleanupFailed=false
    private var codec: MediaCodec? = null
    private var input: Surface? = null
    private var native: RenderSession? = null
    private var draining: Future<Long>? = null
    private var started = false
    private var finished = false
    private var closed = false

    init {
        try {
            require(retireTimeoutMillis in 1L..25_000L)
            checkpoint()
            require(plan.screenSha256 == screen?.let(::fingerprintScreen)) { "Studio screen bytes changed after snapshot" }
            // Diagnostic chooses the first advertised candidate by existing capability order.
            // If it fails, report failure; do not silently change codec, dimensions, or frame rate.
            val choice = AvcExportCapabilities.candidates(plan.output).firstOrNull()
                ?: error("No AVC encoder reported for ${size.width}×${size.height} at 30 fps")
            val format=AvcExportCapabilities.format(plan.output)
            Log.i("StudioMotionNative","codec=${choice.name} acceleration=${choice.acceleration} format=$format")
            val encoder = MediaCodec.createByCodecName(choice.name).also { codec = it }
            encoder.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = encoder.createInputSurface().also { input = it }
            encoder.start()
            started = true
            // The worker never opens a staged pathname. After a timeout the
            // stage's name may be removed while this writer closes its held FD.
            val ownedMuxer=RandomAccessFile(file,"rw").use {
                MediaMuxer(it.fd,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { created -> muxer=created }
            }
            draining=retirement.drain { drain(encoder,ownedMuxer) }
            checkpoint()

            Filament.init()
            Gltfio.init()
            val scene = plan.scene
            val model = context.assets.open(scene.device.assetName).use { it.readBytes() }
            val probe = context.assets.open("studio-reflections.amibl").use { it.readBytes() }
            val render = RenderSession.open(ByteBuffer.wrap(model), probe).also { native = it }
            render.studioDevice = scene.device
            render.background(scene.background, scene.customBackgroundRgb)
            render.lighting(scene.lighting)
            render.contactShadows(scene.contactShadows)
            render.finish(scene.finish)
            render.glare(scene.glare)
            render.focus(scene.focus)
            screen?.let { render.setScreen(it.copy(rgba=it.rgba.duplicate())) }
            render.attach(surface)
        } catch (failure:Throwable) {
            try { close() } catch (cleanup:Throwable) { failure.addSuppressed(cleanup) }
            throw failure
        }
    }

    override fun frame(index: Long, ptsUs: Long, rig: CameraRig) {
        check(Thread.currentThread() === owner && !closed && !finished)
        checkpoint()
        val drain = checkNotNull(draining)
        if (drain.isDone) {
            // Throw the real worker failure; completion before EOS is itself a fault.
            drain.get()
            error("AVC drain stopped before end of input")
        }
        val ptsNs = Math.multiplyExact(Math.addExact(ptsUs, originUs), 1_000L)
        check(checkNotNull(native).renderEncoderProbe(rig, size.width, size.height, ptsNs)) {
            "Renderer rejected motion frame $index"
        }
        checkpoint()
    }

    override fun finish() {
        check(Thread.currentThread() === owner && !closed && !finished)
        checkpoint()
        closeRenderer()
        checkNotNull(codec).signalEndOfInputStream()
        // Timed waits keep owner-side cancellation responsive while the muxer drains.
        val drain = checkNotNull(draining)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (!drain.isDone) {
            checkpoint()
            check(System.nanoTime() - deadline < 0) { "AVC end-of-stream timed out" }
            try { drain.get(50, TimeUnit.MILLISECONDS) } catch (_: java.util.concurrent.TimeoutException) {}
        }
        check(drain.get() == plan.frameCount)
        finished = true
    }

    private fun closeRenderer() {
        val render=native ?: return
        native=null
        try { render.close() } catch(error:Throwable) {
            rendererCleanupFailed=true
            throw error
        }
    }

    override fun close() {
        check(Thread.currentThread()===owner)
        if(closed) return
        closed=true
        // Retire Filament on its own thread while codec drain is still available.
        // If detach fails, neither release its codec/Surface nor allow a second job.
        // finish() may already have thrown the renderer failure. Only attach
        // a new close-time cause; referencing finish's throwable from close()
        // would create a cycle when use() adds this failure as suppressed.
        val directRenderFailure=runCatching(::closeRenderer).exceptionOrNull()
        val renderCleanupFailed=rendererCleanupFailed
        abortDrain.set(true)
        val encoder=codec
        val surface=input
        val writer=muxer
        val wasStarted=started
        val drain=draining
        codec=null; input=null; muxer=null; draining=null
        retirement.retire {
            var releaseFailure:Throwable?=null
            fun release(action:()->Unit) {
                try { action() } catch(error:Throwable) {
                    val first=releaseFailure
                    if(first==null) releaseFailure=error else if(first!==error) first.addSuppressed(error)
                }
            }
            writer?.let { release(it::release) }
            if(renderCleanupFailed) {
                release { throw IllegalStateException("Motion renderer detach was not confirmed",directRenderFailure) }
            } else {
                // A codec stop failure does not excuse release of the component or Surface.
                if(wasStarted && encoder!=null) release(encoder::stop)
                encoder?.let { release(it::release) }
                surface?.let { release(it::release) }
            }
            releaseFailure?.let { throw it }
        }
        awaitRetirement(retireTimeoutMillis)
        if(drain!=null) try {
            drain.get()
        } catch (failure:ExecutionException) {
            // Keep the wrapper distinct from any failure already reported by finish.
            throw IllegalStateException("AVC worker failed",failure)
        }
    }

    internal fun awaitRetirement(timeoutMillis: Long) = retirement.awaitRetired(timeoutMillis)

    private fun drain(encoder:MediaCodec,muxer:MediaMuxer):Long {
        val order = VideoSampleOrder(plan.durationUs, plan.output.rate, originUs)
        var muxing = false
        var track = -1
        val info = MediaCodec.BufferInfo()
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        try {
            while (!abortDrain.get()) {
                beforeDequeue()
                if(abortDrain.get()) break
                check(System.nanoTime() - deadline < 0) { "No AVC output for 20 seconds" }
                when (val buffer = encoder.dequeueOutputBuffer(info, 10_000L)) {
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        check(!muxing)
                        track = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        muxing = true
                        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
                    }
                    else -> {
                        check(buffer >= 0) { "Unexpected AVC buffer status $buffer" }
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        try {
                            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                check(muxing)
                                order.accept(info.presentationTimeUs)
                                val bytes = checkNotNull(encoder.getOutputBuffer(buffer))
                                val media = MediaCodec.BufferInfo().apply {
                                    set(info.offset, info.size, info.presentationTimeUs - originUs,
                                        info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv())
                                }
                                muxer.writeSampleData(track, bytes, media)
                                samplesWritten.incrementAndGet()
                                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
                            }
                        } finally {
                            encoder.releaseOutputBuffer(buffer, false)
                        }
                        if (eos) {
                            order.finish()
                            check(muxing)
                            muxing = false
                            muxer.stop()
                            return order.count
                        }
                    }
                }
            }
            return order.count
        } finally {
            // An incomplete file may not contain a track/sample. Never publish during this path.
            if(muxing && order.count>0L) muxer.stop()
        }
    }
    private companion object {
        val processSlot=MotionEncoderSlot()
        fun encoderSlot():MotionEncoderSlot {
            check(Thread.currentThread()!==Looper.getMainLooper().thread)
            return processSlot
        }
    }
}
