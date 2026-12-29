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

    @Test fun trimmedLoopHoldsIrregularFramesAndNeverPresentsTheOutFrame() {
        val samples = RecordingSamples(listOf(440_000L,880_000L,520_000L,1_480_000L,1_160_000L),1_080_000L)
        val loop = samples.loop(1,4)
        assertEquals(80_000L,loop.startUs)
        assertEquals(1_040_000L,loop.endUs)
        assertEquals(960_000L,loop.durationUs)
        assertEquals(3,loop.count)
        assertTrue(loop.canPreview)
        val cases = mapOf(-10L to 0,0L to 0,359_999L to 0,360_000L to 1,639_999L to 1,
            640_000L to 2,959_999L to 2,960_000L to 0,1_320_000L to 1,1_600_000L to 2)
        cases.forEach { (time,expected) -> assertEquals(expected,loop.offsetAt(time)) }
        assertEquals(listOf(520_000L,880_000L,1_160_000L),loop.indices.map(samples::decoderTimeAt))
    }

    @Test fun naturalEndKeepsLastSampleAndRejectsInvalidOrUnboundedLoops() {
        val samples = RecordingSamples(listOf(44_000L,95_000L),82_000L)
        assertEquals(82_000L,samples.loop(0,2).endUs)
        assertEquals(1,samples.loop(0,2).offsetAt(81_999L))
        assertEquals(0,samples.loop(0,2).offsetAt(82_000L))
        assertFalse(samples.loop(1,2).canPreview)
        assertEquals(51_001L,RecordingSamples(listOf(44_000L,95_000L),49_000L).loop(0,2).endUs)
        assertThrows(IllegalArgumentException::class.java) { samples.loop(1,1) }
        assertThrows(IllegalArgumentException::class.java) { samples.loop(0,3) }
        assertFalse(RecordingSamples(List(241){it*12_500L}).loop(0,241).canPreview)
        assertFalse(RecordingSamples(listOf(0L,5_001_000L)).loop(0,2).canPreview)
        assertTrue(RecordingSamples(listOf(0L,1_000_000L),4_000_000L).loop(0,2).canPreview)
    }

    @Test fun previewCachesFourSecondsAtSixtyFpsUnderTheOldMemoryCeiling() {
        val times = List(240) { it*1_000_000L/60 }
        val loop = RecordingSamples(times,4_000_000L).loop(0,times.size)
        assertTrue(loop.canPreview)
        assertEquals(239,loop.offsetAt(3_999_999))
        assertEquals(0,loop.offsetAt(4_000_000))
        for (count in 2..240) {
            for ((w,h) in listOf(4096 to 4096,1080 to 1920,1920 to 1080,1 to 4096,4096 to 1,144 to 256)) {
                val size = RecordingPreviewBudget.size(w,h,count)
                assertTrue(size.width in 1..minOf(w,384))
                assertTrue(size.height in 1..minOf(h,384))
                assertTrue(4L*size.width*size.height*count <= RecordingPreviewBudget.MAX_BYTES)
                assertEquals(size.width,RecordingPreviewBudget.size(h,w,count).height)
                assertEquals(size.height,RecordingPreviewBudget.size(h,w,count).width)
            }
        }
        assertEquals(CanvasSize(384,384),RecordingPreviewBudget.size(1024,1024,48))
        assertEquals(CanvasSize(171,171),RecordingPreviewBudget.size(1024,1024,240))
        assertEquals(CanvasSize(128,128),RecordingPreviewBudget.size(128,128,240))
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
