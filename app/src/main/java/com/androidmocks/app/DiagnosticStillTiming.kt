package com.androidmocks.app

/** Only complete, verified captures contribute to the summary. Durations are
 * wall-clock observations on the diagnostic owner, not GPU execution timings. */
internal class DiagnosticStillTiming {
    private data class Sample(val readback: Long, val encode: Long, val verify: Long, val publish: Long)
    private val samples = mutableListOf<Sample>()

    fun record(readbackNs: Long, encodeNs: Long, verifyNs: Long, publishNs: Long) {
        require(samples.size < 12)
        require(listOf(readbackNs, encodeNs, verifyNs, publishNs).all { it >= 0 })
        samples.add(Sample(readbackNs, encodeNs, verifyNs, publishNs))
    }

    fun report(): String {
        check(samples.isNotEmpty())
        fun stats(label: String, values: List<Long>): String {
            val sorted = values.sorted()
            val p95 = sorted[(95 * sorted.size + 99) / 100 - 1]
            return "${label}_mean_ms=${values.average() / 1_000_000.0}, ${label}_p95_ms=${p95 / 1_000_000.0}"
        }
        return "timed_stills=${samples.size}, " + stats("readback", samples.map { it.readback }) + ", " +
            stats("encode", samples.map { it.encode }) + ", " + stats("verify", samples.map { it.verify }) + ", " +
            stats("publish_cleanup", samples.map { it.publish })
    }
}
