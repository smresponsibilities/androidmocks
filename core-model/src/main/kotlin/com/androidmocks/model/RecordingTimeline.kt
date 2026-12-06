package com.androidmocks.model

/** Container presentation timestamps, not decoded-frame identity.
 * A recording's absolute media clock can start after zero. Normalize once,
 * preserve all unique timestamps, and never infer source FPS.
 */
class RecordingTimeline private constructor(
    val originUs: Long,
    val durationUs: Long,
    private val presentation: LongArray,
) {
    val sampleCount: Int get() = presentation.size
    fun normalizedPtsUs(index: Int): Long = presentation[index]
    fun sourcePtsUs(index: Int): Long = Math.addExact(originUs, presentation[index])

    /** Hold the last sample presented at or before the requested instant. */
    fun sampleAt(timeUs: Long): Int {
        require(timeUs in 0 until durationUs)
        val hit = presentation.binarySearch(timeUs)
        return if (hit >= 0) hit else -hit - 2
    }

    fun trim(startUs: Long, endUs: Long): RecordingTrim {
        require(startUs >= 0 && startUs < endUs && endUs <= durationUs)
        return RecordingTrim(this, startUs, endUs)
    }

    companion object {
        const val MAX_DURATION_US = 300_000_000L
        const val MAX_SAMPLES = 36_000

        /** Input order is extractor/decode order, not necessarily presentation order.
         * Refuse ambiguous duplicate PTS rather than arbitrarily choosing a frame.
         * Duration is the declared relative track duration, not an absolute end PTS.
         */
        fun fromSamples(ptsUs: LongArray, durationUs: Long): RecordingTimeline {
            require(durationUs in 1..MAX_DURATION_US)
            require(ptsUs.size in 1..MAX_SAMPLES)
            require(ptsUs.all { it >= 0 })
            val ordered = ptsUs.sortedArray()
            val origin = ordered.first()
            require(origin <= Long.MAX_VALUE-durationUs)
            require(ordered.last()-origin < durationUs) { "Sample outside declared duration" }
            for (i in 1 until ordered.size) require(ordered[i] > ordered[i-1]) {
                "Duplicate source presentation timestamp"
            }
            // A source with leading reordered frames needs explicit preroll support.
            require(ptsUs.first()==origin) { "Leading reordered frames unsupported" }
            for (i in ordered.indices) ordered[i] -= origin
            return RecordingTimeline(origin,durationUs,ordered)
        }
    }
}

/** Non-destructive half-open source trim. Source and output clocks stay distinct.
 * Export duration must match this trim; no hidden speed change or looping.
 */
class RecordingTrim internal constructor(
    private val source: RecordingTimeline,
    val startUs: Long,
    val endUs: Long,
) {
    val durationUs: Long get() = endUs-startUs
    fun sourceSampleAt(relativeUs: Long): Int {
        require(relativeUs in 0 until durationUs)
        return source.sampleAt(Math.addExact(startUs,relativeUs))
    }
    fun sourcePtsAt(relativeUs: Long): Long = source.sourcePtsUs(sourceSampleAt(relativeUs))
}
