package com.androidmocks.studio.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoClipAnalysisTest {
    @Test
    fun classifiesAConstantFrameRateRecording() {
        val timestamps = (0 until 90).map { it * 33_333L }

        val facts = VideoClipAnalysis.analyze(timestamps)

        assertEquals(0L, facts.firstTimestampUs)
        assertEquals(89 * 33_333L, facts.lastTimestampUs)
        assertEquals(89 * 33_333L, facts.durationUs)
        assertTrue(facts.constantFrameRate)
        assertEquals(90, facts.sampleCount)
    }

    @Test
    fun classifiesAVariableFrameRateRecording() {
        val timestamps = listOf(0L, 33_333L, 66_666L, 200_000L, 233_333L, 466_666L)

        val facts = VideoClipAnalysis.analyze(timestamps)

        assertEquals(466_666L, facts.durationUs)
        assertFalse(facts.constantFrameRate)
    }

    @Test
    fun rejectsEmptySingleNonMonotonicAndNegativeSamples() {
        assertThrows(IllegalArgumentException::class.java) {
            VideoClipAnalysis.analyze(emptyList())
        }
        assertThrows(IllegalArgumentException::class.java) {
            VideoClipAnalysis.analyze(listOf(0L))
        }
        assertThrows(IllegalArgumentException::class.java) {
            VideoClipAnalysis.analyze(listOf(10L, 10L))
        }
        assertThrows(IllegalArgumentException::class.java) {
            VideoClipAnalysis.analyze(listOf(10L, 5L))
        }
        assertThrows(IllegalArgumentException::class.java) {
            VideoClipAnalysis.analyze(listOf(-1L, 10L))
        }
        assertThrows(IllegalArgumentException::class.java) {
            VideoClipAnalysis.analyze(List(VideoClipAnalysis.MAX_SAMPLES + 1) { it * 33_333L })
        }
    }
}
