package com.androidmocks.app

/** Serializes the final publication boundary with cancellation. A successful
 * cancel request cannot race a later Gallery commit. Cancellation is cooperative.
 */
internal class VideoCommitGate {
    private enum class State { ACTIVE, CANCELLED, COMMITTING, FINISHED }
    private var state = State.ACTIVE
    @Synchronized fun cancel(): Boolean {
        if (state != State.ACTIVE) return false
        state = State.CANCELLED
        return true
    }
    @Synchronized fun isCancelled(): Boolean = state == State.CANCELLED
    @Synchronized fun beginPublication(): Boolean {
        if (state != State.ACTIVE) return false
        state = State.COMMITTING
        return true
    }
    @Synchronized fun finish() { state = State.FINISHED }
}
