package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class RecordingSamplesTest {
    @Test fun presentationOrderAndSeekingIgnoreDecodeOrderAndNominalFps() {
        val input = mutableListOf(80_000L,720_000L,120_000L,410_001L,410_001L)
        val index = RecordingSamples(input)
        input.clear()
        assertEquals(listOf(80_000L,120_000L,410_001L,720_000L),List(index.count,index::decoderTimeAt))
        assertEquals(listOf(0L,40_000L,330_001L,640_000L),List(index.count,index::timeAt))
        val cases = mapOf(Long.MIN_VALUE to 0,0L to 0,20_000L to 0,40_000L to 1,
            330_000L to 1,330_001L to 2,639_999L to 2,640_000L to 3,Long.MAX_VALUE to 3)
        cases.forEach { (time,expected) -> assertEquals(expected,index.indexAt(time)) }
    }

    @Test fun nativeBFrameEditListOffsetDoesNotShiftTheEditingClock() {
        val host = listOf(0L,80_000L,440_000L,720_000L,1_040_000L)
        val android26 = host.map { it+440_000L }
        val index = RecordingSamples(android26.reversed())
        assertEquals(host,List(index.count,index::timeAt))
        assertEquals(android26,List(index.count,index::decoderTimeAt))
        assertEquals(2,index.indexAt(600_000))
    }

    @Test fun sampleIndexRejectsExcessAndIllegalTimesWithoutRounding() {
        for(value in listOf(emptyList(),listOf(-1L),listOf(Long.MAX_VALUE),listOf(0L,60_000_001L),List(7201){0L})) {
            assertThrows(IllegalArgumentException::class.java) { RecordingSamples(value) }
        }
        val bound = RecordingSamples(listOf(0L,RecordingSamples.MAX_US))
        assertEquals(1,bound.indexAt(RecordingSamples.MAX_US))
        assertEquals(0,bound.indexAt(RecordingSamples.MAX_US-1))
    }
}
