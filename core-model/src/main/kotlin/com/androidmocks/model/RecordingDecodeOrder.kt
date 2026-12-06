package com.androidmocks.model

/** Decoder emits presentation order; reject drops, duplicates and reorder.
 * The source index is built independently by the container inspector.
 */
class RecordingDecodeOrder(private val timeline: RecordingTimeline) {
    var count = 0
        private set

    fun accept(ptsUs: Long): Int {
        check(count < timeline.sampleCount) { "Unexpected extra decoded frame" }
        check(ptsUs == timeline.sourcePtsUs(count)) {
            "Decoded frame $count: expected ${timeline.sourcePtsUs(count)}, got $ptsUs"
        }
        return count++
    }

    fun finish() {
        check(count == timeline.sampleCount) { "Missing decoded frames: $count/${timeline.sampleCount}" }
    }
}

/** One sequential decoded source frame can satisfy zero or more output frames.
 * No decoded-frame cache, nearest-frame approximation, or implicit retiming.
 * A consumer must finish each returned range before releasing its source frame.
 */
class RecordingOutputSchedule(private val trim: RecordingTrim, private val rate: VideoRate) {
    val frameCount = rate.frameCount(trim.durationUs)
    private var next = 0L
    private var lastSource = -1L

    fun accept(sourcePtsUs: Long): LongRange {
        check(sourcePtsUs >= 0 && sourcePtsUs > lastSource) { "Nonmonotone decoded source" }
        lastSource = sourcePtsUs
        val start = next
        while (next < frameCount) {
            val expected = trim.sourcePtsAt(rate.frameTimeUs(next, trim.durationUs))
            check(expected >= sourcePtsUs) { "Missing required decoded source frame" }
            if (expected != sourcePtsUs) break
            next++
        }
        return start until next
    }

    fun finish() {
        check(next == frameCount) { "Missing output assignments: $next/$frameCount" }
    }
}
