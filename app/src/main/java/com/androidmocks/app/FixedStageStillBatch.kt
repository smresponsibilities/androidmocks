package com.androidmocks.app

import com.androidmocks.model.StillAspect
import com.androidmocks.model.StillSize
import java.util.UUID

/** One reviewed revision, up to three independently published PNGs. */
internal enum class FixedStageStillFrame(val aspect:StillAspect) {
    SQUARE(StillAspect.SQUARE), STORY(StillAspect.STORY), LANDSCAPE(StillAspect.LANDSCAPE);

    val size:StillSize get()=checkNotNull(aspect.size(1024))
}

internal class FixedStageStillBatch(
    val revision:FixedStageRevision,
    requested:List<FixedStageStillFrame>,
    private val token:UUID=UUID.randomUUID(),
) {
    val frames=requested.toList()
    init { require(frames.isNotEmpty() && frames.distinct()==frames) }

    fun name(frame:FixedStageStillFrame):String {
        require(frame in frames)
        return "AndroidMocks-Stage-$token-${frame.name.lowercase(java.util.Locale.ROOT)}.png"
    }
}

/** No batch rollback: only the exact current pending row is cancellable.
 * A cancellation that races publication leaves that completed image in Gallery. */
internal class FixedStageBatchProgress<T:Any>(private val batch:FixedStageStillBatch) {
    data class Written<T>(val frame:FixedStageStillFrame,val output:T)
    data class State<T>(val verified:List<Written<T>>,val stopped:Stop?,val retry:List<FixedStageStillFrame>)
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
