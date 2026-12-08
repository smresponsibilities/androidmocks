package com.androidmocks.app

/** One serial worker publishes; cancellation may race that worker. An already
 * admitted publication must retire before the next item can be admitted.
 * No retry of a committed or ambiguously failed item is permitted.
 */
internal class BatchCommitGate(val total: Int) {
    init { require(total in 1..10) }
    private var committed = 0
    private var publishing: Int? = null
    private var cancelled = false
    private var terminal = false

    @Synchronized fun beginPublication(index: Int): Boolean {
        check(!terminal && publishing == null && index == committed && index < total)
        if (cancelled) return false
        publishing = index
        return true
    }

    @Synchronized fun completePublication(index: Int): Int {
        check(!terminal && publishing == index)
        publishing = null
        return ++committed
    }

    @Synchronized fun failPublication(index: Int) {
        check(!terminal && publishing == index)
        publishing = null
        terminal = true
    }

    @Synchronized fun cancel(): Boolean {
        if (terminal || cancelled || committed == total) return false
        cancelled = true
        return true
    }

    @Synchronized fun isCancelled(): Boolean = cancelled

    @Synchronized fun finish(): Int {
        check(publishing == null)
        terminal = true
        return committed
    }
}
