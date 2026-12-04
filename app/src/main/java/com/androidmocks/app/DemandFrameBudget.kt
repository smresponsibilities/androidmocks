package com.androidmocks.app

/** One submitted frame per static change; presentation is verified independently. Owner thread only. */
internal class DemandFrameBudget(
    private val maxAttempts: Int = 120,
    private val maxElapsedNanos: Long = 3_000_000_000L,
) {
    init {
        require(maxAttempts > 0 && maxElapsedNanos > 0)
    }

    var generation = 0L
        private set
    var pending = false
        private set
    private var attempts = 0
    private var accepted = 0
    private var startNanos: Long? = null
    private var lastProgressNanos: Long? = null

    fun invalidate() {
        generation++
        pending = true
        attempts = 0
        accepted = 0
        startNanos = null
        lastProgressNanos = null
    }

    fun clear() {
        pending = false
    }

    fun record(submitted: Boolean, nowNanos: Long) {
        check(pending) { "No redraw requested" }
        val start = startNanos ?: nowNanos.also { startNanos = it }
        attempts++
        if (submitted) {
            accepted++
            lastProgressNanos = nowNanos
            pending = false
        }
        check(!pending || (attempts < maxAttempts && nowNanos - start < maxElapsedNanos)) {
            "Static fixture redraw exhausted: ${diagnostics(nowNanos)}"
        }
    }

    fun diagnostics(nowNanos: Long): String {
        val elapsedMs = (nowNanos - (startNanos ?: nowNanos)) / 1_000_000
        val progress = lastProgressNanos?.let { (it - (startNanos ?: it)) / 1_000_000 }
        return "generation=$generation attempts=$attempts accepted=$accepted " +
            "skipped=${attempts - accepted} elapsedMs=$elapsedMs lastProgressMs=$progress pending=$pending"
    }
}
