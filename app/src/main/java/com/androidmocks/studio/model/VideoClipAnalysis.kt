package com.androidmocks.studio.model

/**
 * Pure analysis of one video track's sampled sync-frame timestamps in microseconds. Feed it the
 * ascending sync-sample times a media extractor reports; it derives duration and classifies the
 * clip as constant or variable frame rate for the trim UI. No decoder or renderer dependency.
 */
object VideoClipAnalysis {
    const val MAX_SAMPLES = 10_000
    const val CFR_TOLERANCE_US = 1_000L

    fun analyze(syncSampleTimestampsUs: List<Long>): VideoClipFacts {
        require(syncSampleTimestampsUs.size in 2..MAX_SAMPLES) {
            "Recording needs at least two and at most $MAX_SAMPLES sampled sync frames."
        }
        syncSampleTimestampsUs.forEachIndexed { index, timestamp ->
            require(timestamp >= 0L) { "Recording contains a negative timestamp." }
            if (index > 0) {
                require(timestamp > syncSampleTimestampsUs[index - 1]) {
                    "Recording timestamps must be strictly increasing."
                }
            }
        }
        val first = syncSampleTimestampsUs.first()
        val last = syncSampleTimestampsUs.last()
        var minDelta = Long.MAX_VALUE
        var maxDelta = Long.MIN_VALUE
        for (index in 1 until syncSampleTimestampsUs.size) {
            val delta = syncSampleTimestampsUs[index] - syncSampleTimestampsUs[index - 1]
            if (delta < minDelta) minDelta = delta
            if (delta > maxDelta) maxDelta = delta
        }
        return VideoClipFacts(
            firstTimestampUs = first,
            lastTimestampUs = last,
            durationUs = last - first,
            constantFrameRate = maxDelta - minDelta <= CFR_TOLERANCE_US,
            sampleCount = syncSampleTimestampsUs.size,
        )
    }
}

data class VideoClipFacts(
    val firstTimestampUs: Long,
    val lastTimestampUs: Long,
    val durationUs: Long,
    val constantFrameRate: Boolean,
    val sampleCount: Int,
)
