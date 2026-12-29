package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class StillAspectTest {
    @Test fun allFixedRatiosAreExactAndBounded() {
        for (edge in listOf(1080,1440,2048)) {
            for (ratio in StillAspect.entries.filter { it != StillAspect.MATCH }) {
                val size = requireNotNull(ratio.size(edge))
                assertEquals(size.width*ratio.y,size.height*ratio.x)
                assertTrue(maxOf(size.width,size.height) <= edge)
                assertTrue(edge-maxOf(size.width,size.height) < maxOf(ratio.x,ratio.y))
            }
        }
    }
    @Test fun standardOutputSizesAndMatch() {
        assertEquals(StillSize(1080,1080),StillAspect.SQUARE.size(1080))
        assertEquals(StillSize(810,1440),StillAspect.STORY.size(1440))
        assertEquals(StillSize(2048,1152),StillAspect.LANDSCAPE.size(2048))
        assertNull(StillAspect.MATCH.size(1440))
        assertThrows(IllegalArgumentException::class.java) { StillAspect.STORY.size(2049) }
    }
}
