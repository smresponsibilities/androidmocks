package com.androidmocks.app

import java.io.InterruptedIOException
import java.util.concurrent.atomic.AtomicReference

/** One export's owned MediaStore pending row can be cancelled until either the
 * worker claims publication or begins rollback. This is not Binder interruption:
 * an active provider call must return before the exact pending row can be removed.
 */
internal class PendingGalleryWrite(private val onSealed:()->Unit={}) {
    private enum class State { WRITING, CANCEL_REQUESTED, SEALED, PUBLISHING, ROLLING_BACK }
    private val state=AtomicReference(State.WRITING)
    val canCancel:Boolean get()=state.get()==State.WRITING
    val cancellationRequested:Boolean get()=state.get()==State.CANCEL_REQUESTED
    val publicationClaimed:Boolean get()=state.get().let { it==State.SEALED || it==State.PUBLISHING }

    fun cancel():Boolean = state.compareAndSet(State.WRITING,State.CANCEL_REQUESTED)

    fun checkPending() {
        if(cancellationRequested) throw InterruptedIOException("Gallery cancellation requested")
    }

    fun claimPublication():Boolean {
        if(!state.compareAndSet(State.WRITING,State.SEALED)) return false
        runCatching(onSealed)
        return true
    }

    // The sealing window may fail locally before a provider call. Once the
    // visibility request starts, the pending row is never eligible for rollback.
    fun markVisibilityRequested() {
        check(state.compareAndSet(State.SEALED,State.PUBLISHING))
    }

    fun sealUnpublished():Boolean {
        var previous:State
        do {
            previous=state.get()
            check(previous==State.WRITING || previous==State.CANCEL_REQUESTED || previous==State.SEALED) {
                "Gallery cannot roll back twice or after requesting visibility"
            }
        } while(!state.compareAndSet(previous,State.ROLLING_BACK))
        if(previous!=State.SEALED) runCatching(onSealed)
        return previous==State.CANCEL_REQUESTED
    }
}
