package com.androidmocks.app

import java.io.InterruptedIOException
import java.util.concurrent.atomic.AtomicReference

/** One export's owned MediaStore pending row can be cancelled until either the
 * worker claims publication or begins rollback. This is not Binder interruption:
 * an active provider call must return before the exact pending row can be removed.
 */
internal class PendingGalleryWrite(private val onSealed:()->Unit={}) {
    private enum class State { WRITING, CANCEL_REQUESTED, PUBLISHING, ROLLING_BACK }
    private val state=AtomicReference(State.WRITING)
    val canCancel:Boolean get()=state.get()==State.WRITING
    val cancellationRequested:Boolean get()=state.get()==State.CANCEL_REQUESTED
    val publicationClaimed:Boolean get()=state.get()==State.PUBLISHING

    fun cancel():Boolean = state.compareAndSet(State.WRITING,State.CANCEL_REQUESTED)

    fun checkPending() {
        if(cancellationRequested) throw InterruptedIOException("Gallery cancellation requested")
    }

    fun claimPublication():Boolean {
        if(!state.compareAndSet(State.WRITING,State.PUBLISHING)) return false
        runCatching(onSealed)
        return true
    }

    fun sealUnpublished():Boolean {
        var previous:State
        do {
            previous=state.get()
            check(previous==State.WRITING || previous==State.CANCEL_REQUESTED) {
                "A sealed Gallery write cannot roll back twice or after claiming visibility"
            }
        } while(!state.compareAndSet(previous,State.ROLLING_BACK))
        runCatching(onSealed)
        return previous==State.CANCEL_REQUESTED
    }
}
