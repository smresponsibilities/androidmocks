package com.androidmocks.studio.model

/**
 * Pure integer-microsecond trim timeline for one screen recording. All times are microseconds on
 * the source's own timeline; export sampling derives deterministic, monotonically increasing frame
 * presentation times at a fixed frame rate. No decoder, codec or renderer dependency, so sampling
 * is testable without Android.
 */
data class VideoTrimTimeline(
    val sourceDurationUs: Long,
    val startUs: Long = 0L,
    val endUs: Long = sourceDurationUs,
    val exportFps: Int = DEFAULT_EXPORT_FPS,
) {
    init {
        require(sourceDurationUs > 0L) { "The recording duration must be positive." }
        require(exportFps in 1..MAX_EXPORT_FPS) { "Export frame rate must be between 1 and $MAX_EXPORT_FPS fps." }
        require(startUs >= 0L && endUs <= sourceDurationUs) {
            "The trim range must stay inside the recording."
        }
        require(endUs - startUs >= MIN_TRIM_DURATION_US) {
            "The trimmed recording must be at least ${MIN_TRIM_DURATION_US / 1_000L} ms long."
        }
        require(endUs - startUs <= MAX_TRIM_DURATION_US) {
            "The trimmed recording cannot exceed ${MAX_TRIM_DURATION_US / 1_000_000L} seconds."
        }
    }

    val trimmedDurationUs: Long
        get() = endUs - startUs

    /** Whole frames exported at [exportFps]; the last frame time always stays before [endUs]. */
    fun frameCount(): Int = ((trimmedDurationUs * exportFps + 999_999L) / 1_000_000L).toInt()

    /** Deterministic presentation time of frame [index] on the source timeline, in microseconds. */
    fun frameTimeUs(index: Int): Long {
        require(index in 0 until frameCount()) { "Frame index is outside the trimmed timeline." }
        return startUs + index * 1_000_000L / exportFps
    }

    fun withTrim(requestedStartUs: Long, requestedEndUs: Long): VideoTrimTimeline {
        val start = requestedStartUs.coerceIn(0L, sourceDurationUs - MIN_TRIM_DURATION_US)
        val end = requestedEndUs.coerceIn(start + MIN_TRIM_DURATION_US, sourceDurationUs)
        return copy(startUs = start, endUs = end)
    }

    companion object {
        const val DEFAULT_EXPORT_FPS = 30
        const val MAX_EXPORT_FPS = 60
        const val MIN_TRIM_DURATION_US = 100_000L
        const val MAX_TRIM_DURATION_US = 60_000_000L
    }
}
