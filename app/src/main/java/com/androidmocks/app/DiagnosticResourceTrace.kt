package com.androidmocks.app

/** Samples are observations, not proof of leak absence or absolute peak memory. */
internal data class DiagnosticResourceSample(
    val elapsedMs: Long,
    val pssKiB: Int?,
    val nativeHeapBytes: Long?,
    val fdClasses: Map<String, Int>?,
    val thermalStatus: Int?,
) {
    init {
        require(elapsedMs >= 0)
        require(pssKiB == null || pssKiB >= 0)
        require(nativeHeapBytes == null || nativeHeapBytes >= 0)
        require(fdClasses == null || fdClasses.values.all { it >= 0 })
    }
}

internal class DiagnosticResourceTrace {
    private val samples = mutableListOf<DiagnosticResourceSample>()

    fun record(sample: DiagnosticResourceSample) {
        require(samples.size < 512)
        require(samples.lastOrNull()?.elapsedMs?.let { sample.elapsedMs >= it } ?: true)
        samples.add(sample.copy(fdClasses=sample.fdClasses?.toSortedMap()))
    }

    fun report(): String {
        check(samples.size >= 2)
        val before = samples.first()
        val after = samples.last()
        val firstClasses = before.fdClasses
        val lastClasses = after.fdClasses
        val delta = if(firstClasses != null && lastClasses != null) {
            (firstClasses.keys + lastClasses.keys).sorted().joinToString(",") { name ->
                "$name=${(lastClasses[name] ?: 0) - (firstClasses[name] ?: 0)}"
            }.ifEmpty { "none" }
        } else "unavailable"
        return "resource_samples=${samples.size}, sampled_peak_pss_KiB=${samples.mapNotNull { it.pssKiB }.maxOrNull()}, " +
            "sampled_peak_native_heap_bytes=${samples.mapNotNull { it.nativeHeapBytes }.maxOrNull()}, " +
            "fd_before=${firstClasses?.values?.sum()}, fd_after=${lastClasses?.values?.sum()}, fd_class_delta=$delta, " +
            "thermal_before=${before.thermalStatus}, thermal_after=${after.thermalStatus}, " +
            "thermal_sampled_max=${samples.mapNotNull { it.thermalStatus }.maxOrNull()}, resource_window_ms=${after.elapsedMs-before.elapsedMs}"
    }
}
