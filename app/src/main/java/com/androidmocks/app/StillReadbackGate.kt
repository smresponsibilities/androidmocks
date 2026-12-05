package com.androidmocks.app

/** Owner-thread token, independent of native buffer lifetime. No stale callback may unlock a newer capture. */
internal class StillReadbackGate {
    private var generation = 0L
    var active: Long? = null
        private set
    fun begin(): Long {
        check(active == null)
        generation = Math.addExact(generation,1L)
        active = generation
        return generation
    }
    fun finish(token: Long): Boolean {
        if (active != token) return false
        active = null
        return true
    }
}
