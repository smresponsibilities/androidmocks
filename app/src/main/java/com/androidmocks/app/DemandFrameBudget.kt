package com.androidmocks.app

/**
 * Finite redraw budget for the static fixture. Four accepted frames are a
 * conservative experiment, not a general temporal-AA convergence guarantee.
 * All operations run on the viewport owner thread.
 */
internal class DemandFrameBudget(
    private val acceptedPerChange: Int = 4,
    private val maxAttempts: Int = 120,
) {
    init {
        require(acceptedPerChange > 0 && maxAttempts >= acceptedPerChange)
    }

    private var remaining = 0
    private var attempts = 0
    val pending: Boolean get() = remaining > 0

    fun invalidate() {
        remaining = acceptedPerChange
        attempts = 0
    }

    fun clear() {
        remaining = 0
        attempts = 0
    }

    fun record(accepted: Boolean) {
        check(pending) { "No redraw requested" }
        attempts++
        if (accepted) remaining--
        check(!pending || attempts < maxAttempts) {
            "Static fixture did not finish redraw within $maxAttempts frame attempts"
        }
    }
}
