package com.androidmocks.app

import com.androidmocks.model.StillAspect
import com.androidmocks.model.StillSize
import com.androidmocks.model.StagePanoramaSlides
import java.util.UUID

/** Gallery output sizes, not persisted Stage authoring aspects. */
internal enum class FixedStageStillFrame(val size:StillSize,val slideIndex:Int?=null,val tileIndex:Int?=null) {
    SQUARE(checkNotNull(StillAspect.SQUARE.size(1024))),
    STORY(checkNotNull(StillAspect.STORY.size(1024))),
    LANDSCAPE(checkNotNull(StillAspect.LANDSCAPE.size(1024))),
    // Keep 21:9 exact and stay inside the native 1024-pixel capture cap.
    PANORAMA(StillSize(21*48,9*48)),
    PANORAMA_SLIDE_1(StagePanoramaSlides.SLIDE_SIZE,0),
    PANORAMA_SLIDE_2(StagePanoramaSlides.SLIDE_SIZE,1),
    PANORAMA_SLIDE_3(StagePanoramaSlides.SLIDE_SIZE,2),
    STORE_TILE_1(StillSize(1080,1920),tileIndex=0),
    STORE_TILE_2(StillSize(1080,1920),tileIndex=1),
    STORE_TILE_3(StillSize(1080,1920),tileIndex=2);

    companion object {
        val defaultSelection:List<FixedStageStillFrame> = listOf(SQUARE,STORY,LANDSCAPE)
        val stillChoices:List<FixedStageStillFrame> = entries.filter { it.slideIndex==null && it.tileIndex==null }
        val tileChoices = entries.filter { it.tileIndex!=null }
        val slideChoices:List<FixedStageStillFrame> = entries.filter { it.slideIndex!=null }
    }
}

/** Only kept while the same reviewed Gallery batch is eligible to retry. */
internal data class FixedStageSlideSource(
    val revision:FixedStageRevision,val cinemaPercent:Int,val image:StagePanoramaSlides,
)

/** One reviewed revision, independently published PNGs with no target reuse. */
internal data class FixedStageTileReview(val revision:FixedStageRevision,val cinemaPercent:Int)

internal class FixedStageStillBatch(
    val revision:FixedStageRevision,
    requested:List<FixedStageStillFrame>,
    private val token:UUID=UUID.randomUUID(),
    val cinemaPercent:Int=0,
    val retainedSlides:FixedStageSlideSource?=null,
    val retainedTiles:FixedStageTileReview?=null,
) {
    val frames=requested.toList()
    init {
        require(frames.isNotEmpty() && frames.distinct()==frames && cinemaPercent in 0..100)
        val tiles=frames.mapNotNull { it.tileIndex }
        require(tiles.isEmpty() || tiles==(tiles.first() until FixedStageStillFrame.tileChoices.size).toList())
        require(tiles.isEmpty() || tiles.first()==0 || retainedTiles!=null)
        require(retainedTiles==null || (tiles.isNotEmpty() && retainedTiles==FixedStageTileReview(revision,cinemaPercent)))
        val slides=frames.mapNotNull { it.slideIndex }
        require(slides.isEmpty() || slides==(slides.first() until StagePanoramaSlides.COUNT).toList())
        require(slides.isEmpty() || slides.first()==0 || retainedSlides!=null)
        require(retainedSlides==null || (slides.isNotEmpty() &&
            retainedSlides.revision==revision && retainedSlides.cinemaPercent==cinemaPercent))
    }

    fun name(frame:FixedStageStillFrame):String {
        require(frame in frames)
        return "AndroidMocks-Stage-$token-${frame.name.lowercase(java.util.Locale.ROOT).replace('_','-')}.png"
    }
}

/** No batch rollback: only the exact current pending row is cancellable.
 * A cancellation that races publication leaves that completed image in Gallery. */
internal class FixedStageBatchProgress<T:Any>(private val batch:FixedStageStillBatch) {
    data class Written<T>(val frame:FixedStageStillFrame,val output:T)
    data class State<T>(val verified:List<Written<T>>,val stopped:Stop?,val retry:List<FixedStageStillFrame>,
        val retainedSlides:FixedStageSlideSource?=null,val retainedTiles:FixedStageTileReview?=null)
    enum class Stop { CANCELLED, FAILED, UNCONFIRMED }

    private val verified=mutableListOf<Written<T>>()
    private var pending:PendingGalleryWrite?=null
    private var cancelled=false
    private var finished:Stop?=null

    @Synchronized fun cancel() {
        cancelled=true
        pending?.cancel()
    }

    @Synchronized fun next(frame:FixedStageStillFrame):PendingGalleryWrite? {
        check(pending==null && frame==batch.frames.getOrNull(verified.size))
        if(cancelled || finished!=null) return null
        return PendingGalleryWrite().also { pending=it }
    }

    @Synchronized fun verified(attempt:PendingGalleryWrite,output:T) {
        check(pending===attempt && attempt.publicationClaimed)
        verified.add(Written(batch.frames[verified.size],output))
        pending=null
    }

    @Synchronized fun stop(attempt:PendingGalleryWrite?,stop:Stop) {
        check(pending===attempt)
        pending=null
        finished=stop
    }

    @Synchronized fun state():State<T> {
        check(pending==null)
        val stopped=finished ?: (if(cancelled && verified.size<batch.frames.size) Stop.CANCELLED else null)
        // No automatic or one-click retry if MediaStore may have published a row.
        val retry=if(stopped==Stop.CANCELLED || stopped==Stop.FAILED) batch.frames.drop(verified.size)
            else emptyList()
        return State(verified.toList(),stopped,retry)
    }
}
