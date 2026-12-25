package com.androidmocks.studio.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VideoTrimTimelineTest {
    @Test
    fun samplesDeterministicMonotonicFrameTimesAcrossTheWholeTrim() {
        val timeline = VideoTrimTimeline(
            sourceDurationUs = 60_000_000L,
            startUs = 1_000_000L,
            endUs = 31_000_000L,
        )

        assertEquals(30_000_000L, timeline.trimmedDurationUs)
        assertEquals(900, timeline.frameCount())
        assertEquals(1_000_000L, timeline.frameTimeUs(0))

        var previous = timeline.frameTimeUs(0)
        for (index in 1 until timeline.frameCount()) {
            val current = timeline.frameTimeUs(index)
            org.junit.Assert.assertTrue("Frame $index is not monotonic", current > previous)
            org.junit.Assert.assertTrue("Frame $index passed the trim end", current < timeline.endUs)
            previous = current
        }
        assertEquals(1_000_000L + 899 * 1_000_000L / 30, previous)
    }

    @Test
    fun roundsFrameCountsUpForNonDivisibleTrims() {
        val timeline = VideoTrimTimeline(sourceDurationUs = 1_000_000L, endUs = 100_001L)

        assertEquals(100_001L, timeline.trimmedDurationUs)
        assertEquals(4, timeline.frameCount())
        assertEquals(100_000L, timeline.frameTimeUs(3))

        assertThrows(IllegalArgumentException::class.java) { timeline.frameTimeUs(4) }
    }

    @Test
    fun clampsTrimRequestsToTheSourceBounds() {
        val timeline = VideoTrimTimeline(sourceDurationUs = 10_000_000L)
            .withTrim(-5_000_000L, 20_000_000L)

        assertEquals(0L, timeline.startUs)
        assertEquals(10_000_000L, timeline.endUs)
    }

    @Test
    fun enforcesMinimumAndMaximumTrimDurations() {
        assertThrows(IllegalArgumentException::class.java) {
            VideoTrimTimeline(sourceDurationUs = 1_000_000L, endUs = 99_999L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            VideoTrimTimeline(
                sourceDurationUs = 120_000_000L,
                endUs = VideoTrimTimeline.MAX_TRIM_DURATION_US + 1L,
            )
        }
    }

    @Test
    fun rejectsInvalidSourcesAndFrameRates() {
        assertThrows(IllegalArgumentException::class.java) {
            VideoTrimTimeline(sourceDurationUs = 0L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            VideoTrimTimeline(sourceDurationUs = 1_000_000L, exportFps = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            VideoTrimTimeline(sourceDurationUs = 1_000_000L, exportFps = 61)
        }
    }
}
