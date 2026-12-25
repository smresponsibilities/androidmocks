package com.androidmocks.model

/** Bounded presentation timestamps, independently of decode order or reported FPS.
 * The editing clock starts at zero. Keep Android's raw decoder clock separately:
 * older extractors can expose an MP4 edit-list offset on every sample. */
class RecordingSamples(timestamps: List<Long>) {
    init {
        require(timestamps.size in 1..MAX_SAMPLES && timestamps.all { it in 0..MAX_DECODER_US })
    }
    private val times = timestamps.distinct().sorted().toLongArray()
    private val origin = times.first()
    val count get() = times.size
    val firstUs get() = 0L
    val lastUs get() = times.last()-origin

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

    companion object {
        const val MAX_US = 60_000_000L
        const val MAX_DECODER_US = 65_000_000L
        const val MAX_SAMPLES = 7_200
    }
}
