package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class RecordingDecodeOrderTest {
    private fun source() = RecordingTimeline.fromSamples(longArrayOf(1000,21000,81000),100000)

    @Test fun exactPresentationOrder() {
        val order=RecordingDecodeOrder(source())
        assertEquals(0,order.accept(1000))
        assertEquals(1,order.accept(21000))
        assertEquals(2,order.accept(81000))
        order.finish()
        assertTrue(runCatching { order.accept(100000) }.isFailure)
    }

    @Test fun rejectsMissingDuplicateAndReorderedOutput() {
        val order=RecordingDecodeOrder(source())
        assertTrue(runCatching { order.accept(21000) }.isFailure)
        order.accept(1000)
        assertTrue(runCatching { order.accept(1000) }.isFailure)
        assertTrue(runCatching { order.accept(81000) }.isFailure)
        assertTrue(runCatching { order.finish() }.isFailure)
    }

    @Test fun variableRateCanReuseOrSkipDecodedFrames() {
        val schedule=RecordingOutputSchedule(source().trim(0,100000),VideoRate(30))
        assertEquals(listOf(0L),schedule.accept(1000).toList())
        assertEquals(listOf(1L,2L),schedule.accept(21000).toList())
        assertTrue(schedule.accept(81000).isEmpty())
        schedule.finish()
    }

    @Test fun trimPrerollAndMissingRequiredSource() {
        val trim=source().trim(10000,100000)
        val schedule=RecordingOutputSchedule(trim,VideoRate(30))
        assertEquals(listOf(0L),schedule.accept(1000).toList())
        assertEquals(listOf(1L,2L),schedule.accept(21000).toList())
        assertTrue(schedule.accept(81000).isEmpty())
        schedule.finish()
        val missing=RecordingOutputSchedule(trim,VideoRate(30))
        assertTrue(runCatching { missing.accept(21000) }.isFailure)
        assertTrue(runCatching { missing.finish() }.isFailure)
    }

    @Test fun rejectsRepeatedSourceClock() {
        val schedule=RecordingOutputSchedule(source().trim(0,100000),VideoRate(30))
        schedule.accept(1000)
        assertTrue(runCatching { schedule.accept(1000) }.isFailure)
    }
}
