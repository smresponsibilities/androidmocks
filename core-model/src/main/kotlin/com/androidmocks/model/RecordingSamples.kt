package com.androidmocks.model

/** Bounded presentation timestamps, independently of decode order or reported FPS.
 * The editing clock starts at zero. Keep Android's raw decoder clock separately:
 * older extractors can expose an MP4 edit-list offset on every sample. */
class RecordingSamples(timestamps: List<Long>, declaredDurationUs: Long? = null) {
    init {
        require(timestamps.size in 1..MAX_SAMPLES && timestamps.all { it in 0..MAX_DECODER_US })
    }
    private val times = timestamps.distinct().sorted().toLongArray()
    private val origin = times.first()
    val count get() = times.size
    val firstUs get() = 0L
    val lastUs get() = times.last()-origin
    // This is an exclusive bound. If the container duration does not extend
    // past the last PTS, keep that sample inspectable without inventing FPS.
    private val recordingEndUs = declaredDurationUs?.takeIf { it in (lastUs+1)..MAX_US } ?: (lastUs+1)

    init { require(lastUs <= MAX_US) }

    fun timeAt(index: Int): Long = decoderTimeAt(index)-origin
    fun decoderTimeAt(index: Int): Long = times[index]

    /** Previous presented sample, with both source endpoints inspectable. */
    fun indexAt(timeUs: Long): Int {
        if (timeUs<=0) return 0
        if (timeUs>=lastUs) return times.lastIndex
        val hit = times.binarySearch(timeUs+origin)
        return if (hit>=0) hit else -hit-2
    }

    fun loop(startIndex: Int,endIndexExclusive: Int): Loop {
        require(startIndex in 0 until count && endIndexExclusive in (startIndex+1)..count)
        return Loop(startIndex,endIndexExclusive)
    }

    inner class Loop internal constructor(start: Int,end: Int) {
        val indices = start until end
        val count get() = indices.last-indices.first+1
        val startUs = timeAt(start)
        val endUs = if (end == this@RecordingSamples.count) recordingEndUs else timeAt(end)
        val durationUs get() = endUs-startUs
        val canPreview get() = count in 2..MAX_LOOP_FRAMES && durationUs in 1..MAX_LOOP_US

        /** Advance by media time, not frame count; exactly the out time wraps. */
        fun offsetAt(elapsedUs: Long): Int =
            (indexAt(startUs+elapsedUs.coerceAtLeast(0) % durationUs)-indices.first).coerceIn(0,count-1)
    }

    companion object {
        const val MAX_LOOP_US = 4_000_000L
        const val MAX_LOOP_FRAMES = 240
        const val MAX_US = 60_000_000L
        const val MAX_DECODER_US = 65_000_000L
        const val MAX_SAMPLES = 7_200
    }
}
