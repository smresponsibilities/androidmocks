package com.androidmocks.app

import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import com.androidmocks.model.StagePanoramaSlides
import com.androidmocks.model.StillSize
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Stills only. Rendering, encoding and provider IO run on the Stage batch's owner thread.
 * Filament posts each readback on the main looper; never block that looper waiting for it. */
@RequiresApi(Build.VERSION_CODES.Q)
internal class FixedStageGalleryRun(
    private val context:Context,
    private val batch:FixedStageStillBatch,
    private val load:()->FixedStageSnapshot,
    private val activeFrame:(Int)->Unit,
    private val completed:(FixedStageBatchProgress.State<GalleryStillIdentity>,Boolean)->Unit,
) {
    private val progress=FixedStageBatchProgress<GalleryStillIdentity>(batch)

    fun cancel()=progress.cancel()

    fun start() {
        Thread(::run,"FixedStageStills").start()
    }

    private fun run() {
        var owned:RenderSession?=null
        var active:PendingGalleryWrite?=null
        var poisoned=false
        var slideSource=batch.retainedSlides
        try {
            var snapshot:FixedStageSnapshot?=null
            for((index,frame) in batch.frames.withIndex()) {
                val attempt=progress.next(frame) ?: break
                active=attempt
                activeFrame(index+1)
                val image=snapshot ?: load().also {
                    check(FixedStageRevision.of(it.document)==batch.revision)
                    snapshot=it
                }
                attempt.checkPending()
                fun capture(size:StillSize,tileIndex:Int?=null):ByteBuffer {
                    val session=owned ?: FixedStagePreview.open(context,image,batch.cinemaPercent).also { owned=it }
                    val data=CompletableFuture<ByteBuffer>()
                    if(tileIndex==null) FixedStagePreview.capture(session,image,size) { data.complete(it) }
                    else FixedStagePreview.capturePanoramaTile(session,image,size,tileIndex,
                        FixedStageStillFrame.tileChoices.size) { data.complete(it) }
                    return data.get(15,TimeUnit.SECONDS)
                }
                val rgba=frame.slideIndex?.let { index ->
                    val source=slideSource ?: FixedStageSlideSource(batch.revision,batch.cinemaPercent,
                        StagePanoramaSlides.capture(capture(StagePanoramaSlides.CAPTURE_SIZE))).also { slideSource=it }
                    source.image.slide(index)
                } ?: capture(frame.size,frame.tileIndex)
                attempt.checkPending()
                val png=StillPng.encode(frame.size,rgba)
                val written=try {
                    StillPng.writeGallery(context,batch.name(frame),png,attempt=attempt,prepareCheckpoint={ still ->
                        if(frame.tileIndex==null) null else (context.applicationContext as StudioApplication)
                            .galleryStillCheckpoint.stage(GalleryStillCheckpoint.Entry(batch.revision.id,
                                still.uri.toString(),still.name,still.format,still.proof))
                    })
                } catch (_:Exception) {
                    progress.stop(attempt,FixedStageBatchProgress.Stop.UNCONFIRMED)
                    active=null
                    break
                } finally { png.fill(0) }
                when(written.result) {
                    StillPublication.Result.VERIFIED -> progress.verified(attempt,checkNotNull(written.image))
                    StillPublication.Result.CANCELLED -> progress.stop(attempt,FixedStageBatchProgress.Stop.CANCELLED)
                    StillPublication.Result.FAILED -> progress.stop(attempt,FixedStageBatchProgress.Stop.FAILED)
                    else -> progress.stop(attempt,FixedStageBatchProgress.Stop.UNCONFIRMED)
                }
                active=null
                if(written.result!=StillPublication.Result.VERIFIED) break
            }
        } catch (_:NativeCleanupFailure) {
            // No more native ownership calls once the renderer cannot confirm cleanup.
            poisoned=true
            progress.stop(active,FixedStageBatchProgress.Stop.FAILED)
        } catch (_:Exception) {
            progress.stop(active,if(active?.cancellationRequested==true) FixedStageBatchProgress.Stop.CANCELLED
                else FixedStageBatchProgress.Stop.FAILED)
        } finally {
            if(!poisoned) try { owned?.close() } catch (_:RuntimeException) { poisoned=true }
            val state=progress.state()
            completed(state.copy(retainedSlides=slideSource?.takeIf { _ ->
                !poisoned && state.retry.any { it.slideIndex!=null }
            },retainedTiles=FixedStageTileReview(batch.revision,batch.cinemaPercent).takeIf {
                !poisoned && state.retry.any { it.tileIndex!=null }
            }),poisoned)
        }
    }
}
