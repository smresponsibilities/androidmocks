package com.androidmocks.app

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.RequiresApi
import com.androidmocks.model.StudioDevice
import java.io.InterruptedIOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal data class RecordingThumbnail(val timeUs:Long,val bitmap:Bitmap)

/** One owner queue for preview and thumbnails. The export barrier runs after
 * codec stop/release and unpin, not merely after the last displayed frame. */
internal class RecordingPreviewController {
    private val worker=Executors.newSingleThreadExecutor()
    private val main=Handler(Looper.getMainLooper())
    private var token=AtomicBoolean(true)
    private var closed=false
    private val fatal=AtomicBoolean(false)
    private fun checkOwner() {check(Looper.myLooper()==Looper.getMainLooper())}

    @RequiresApi(29)
    fun thumbnails(store:ProjectStore,media:ProjectRecording,result:(List<RecordingThumbnail>)->Unit,failed:()->Unit) {
        launch(store,media,failed) { source,cancel ->
            val timeline=source.inspection.timeline
            val selected=(0 until 6).map {timeline.sampleAt((timeline.durationUs-1)*it/5)}
                .distinct().map(timeline::sourcePtsUs).toSet()
            val images=mutableListOf<RecordingThumbnail>()
            try {
                RecordingDecoder.decode(source,cancel::get) { frame ->
                    if(frame.ptsUs in selected) images.add(RecordingThumbnail(
                        frame.ptsUs-timeline.originUs,RecordingScreenPixels.thumbnail(frame,cancel::get)))
                }
                check(images.size==selected.size)
                val owned=images.toList()
                main.post {
                    if(cancel.get() || closed) owned.forEach {it.bitmap.recycle()}
                    else result(owned)
                }
                images.clear()
            } finally {images.forEach {it.bitmap.recycle()}}
        }
    }

    @RequiresApi(29)
    fun play(store:ProjectStore,media:ProjectRecording,device:StudioDevice,fit:ScreenFit,
             frameReady:(ScreenPixels)->Unit,finished:()->Unit,failed:()->Unit) {
        val current=launch(store,media,failed) { source,cancel ->
            val timeline=source.inspection.timeline
            val trim=timeline.trim(media.trimStartUs,media.trimEndUs)
            val first=trim.sourcePtsAt(0)
            var startNs=0L
            var seen=false
            fun waitUntil(timeUs:Long) {
                while(!cancel.get()) {
                    val remaining=timeUs-(SystemClock.elapsedRealtimeNanos()-startNs)/1000
                    if(remaining<=0) return
                    Thread.sleep((remaining/1000).coerceIn(1,20))
                }
                throw InterruptedIOException("Preview cancelled")
            }
            RecordingDecoder.decode(source,cancel::get) { frame ->
                if(frame.ptsUs>=first && frame.ptsUs-timeline.originUs<media.trimEndUs) {
                    val pixels=RecordingScreenPixels.fit(frame,device,fit,cancel::get)
                    if(!seen) {startNs=SystemClock.elapsedRealtimeNanos();seen=true}
                    waitUntil((frame.ptsUs-timeline.originUs-media.trimStartUs).coerceAtLeast(0))
                    val ack=CountDownLatch(1)
                    main.post {try {if(!cancel.get() && !closed) frameReady(pixels)} finally {ack.countDown()}}
                    while(!ack.await(20,TimeUnit.MILLISECONDS)) {
                        if(cancel.get()) throw InterruptedIOException("Preview cancelled")
                    }
                } else if(seen && frame.ptsUs-timeline.originUs>=media.trimEndUs) {
                    waitUntil(trim.durationUs)
                    throw PreviewEnd()
                }
            }
            if(seen) waitUntil(trim.durationUs)
            check(seen)
        }
        worker.execute {main.post {if(!current.get() && !closed && !fatal.get()) finished()}}
    }

    private class PreviewEnd:RuntimeException()

    @RequiresApi(29)
    private fun launch(store:ProjectStore,media:ProjectRecording,failed:()->Unit,
                       action:(ProjectStore.PinnedRecording,AtomicBoolean)->Unit):AtomicBoolean {
        checkOwner();check(!closed)
        token.set(true)
        val current=AtomicBoolean(false)
        token=current
        worker.execute {
            if(current.get() || fatal.get()) return@execute
            var source:ProjectStore.PinnedRecording?=null
            var unsafe=false
            try {
                source=store.pinRecording(media).get()
                if(!current.get()) action(requireNotNull(source),current)
            } catch(failure:Throwable) {
                val cause=if(failure is java.util.concurrent.ExecutionException) failure.cause ?: failure else failure
                unsafe=cause is Error || cause is NativeCleanupFailure || cause is VideoNativeOwnershipFailure
                if(unsafe) {
                    fatal.set(true)
                    main.post {throw cause}
                } else if(!current.get() && cause !is PreviewEnd) {
                    current.set(true)
                    main.post {if(!closed && token===current) failed()}
                }
            } finally {
                if(!unsafe) try {source?.close()} catch(failure:Throwable) {
                    fatal.set(true)
                    main.post {throw failure}
                }
            }
        }
        return current
    }

    fun stop(after:(()->Unit)?=null) {
        checkOwner()
        token.set(true)
        if(after!=null && !closed) worker.execute {
            main.post {if(!closed && !fatal.get()) after()}
        }
    }

    fun close() {checkOwner();if(closed)return;closed=true;token.set(true);worker.shutdown()}
}
