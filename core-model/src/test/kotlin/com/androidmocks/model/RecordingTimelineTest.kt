package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class RecordingTimelineTest {
    @Test fun variableRateAndNonzeroOrigin() {
        val source=RecordingTimeline.fromSamples(longArrayOf(100_000,120_000,180_000,181_000),100_000)
        assertEquals(100_000L,source.originUs)
        assertEquals(4,source.sampleCount)
        assertEquals(0,source.sampleAt(19_999))
        assertEquals(1,source.sampleAt(20_000))
        assertEquals(1,source.sampleAt(79_999))
        assertEquals(2,source.sampleAt(80_000))
        assertEquals(3,source.sampleAt(99_999))
    }

    @Test fun decodeOrderDoesNotReplacePresentationOrder() {
        val samples=longArrayOf(0,90_000,30_000,60_000)
        val source=RecordingTimeline.fromSamples(samples,120_000)
        samples[0]=999
        assertEquals(0L,source.sourcePtsUs(0))
        assertEquals(30_000L,source.sourcePtsUs(1))
        assertEquals(2,source.sampleAt(70_000))
    }

    @Test fun trimBetweenSamplesRetainsPrecedingFrame() {
        val source=RecordingTimeline.fromSamples(longArrayOf(8_000,48_000,98_000),130_000)
        val trim=source.trim(10_000,110_000)
        assertEquals(100_000L,trim.durationUs)
        assertEquals(8_000L,trim.sourcePtsAt(0))
        assertEquals(48_000L,trim.sourcePtsAt(30_000))
        assertEquals(98_000L,trim.sourcePtsAt(99_999))
        assertTrue(runCatching { trim.sourcePtsAt(100_000) }.isFailure)
        assertTrue(runCatching { source.trim(0,0) }.isFailure)
    }

    @Test fun invalidOrAmbiguousSourcesFailClosed() {
        for (pts in listOf(longArrayOf(),longArrayOf(-1),longArrayOf(0,0),
            longArrayOf(5,0),longArrayOf(0,100),longArrayOf(Long.MAX_VALUE))) {
            assertTrue("Invalid: ${pts.contentToString()}",
                runCatching { RecordingTimeline.fromSamples(pts,100) }.isFailure)
        }
    }

    @Test fun boundedDurationAndSampleCount() {
        assertTrue(runCatching { RecordingTimeline.fromSamples(longArrayOf(0),0) }.isFailure)
        assertTrue(runCatching { RecordingTimeline.fromSamples(longArrayOf(0),
            RecordingTimeline.MAX_DURATION_US+1) }.isFailure)
        assertTrue(runCatching { RecordingTimeline.fromSamples(
            LongArray(RecordingTimeline.MAX_SAMPLES+1) { it.toLong() },100_000) }.isFailure)
    }

    @Test fun halfOpenThirtyFpsMapping() {
        val source=RecordingTimeline.fromSamples(longArrayOf(50,20_050,80_050),100_000)
        val trim=source.trim(0,100_000)
        val rate=VideoRate(30)
        assertEquals(listOf(50L,20_050L,20_050L),
            (0L until rate.frameCount(trim.durationUs)).map {
                trim.sourcePtsAt(rate.frameTimeUs(it,trim.durationUs))
            })
    }
}
