package com.androidmocks.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TiledPanoramaFrustumTest {
    @Test fun adjacentPortraitSlidesShareExactlyTheSameBoundaryRay() {
        val size = StillSize(1080, 1920)
        for (count in 2..5) {
            val slices = List(count) { TiledPanoramaFrustum.slice(it, count, size, 45.0, 0.08, 9.0) }
            assertEquals(-slices.first().left, slices.last().right, 0.0)
            slices.zipWithNext().forEach { (a, b) -> assertEquals(a.right, b.left, 0.0) }
            slices.forEach { slice ->
                assertEquals(1080.0 / 1920, (slice.right - slice.left) / (slice.top - slice.bottom), 1e-12)
                assertEquals(0.08, slice.near, 0.0)
                assertEquals(9.0, slice.far, 0.0)
            }
        }
    }

    @Test fun rejectsInvalidIndexAndNonFiniteOptics() {
        val size = StillSize(1080, 1920)
        assertThrows(IllegalArgumentException::class.java) { TiledPanoramaFrustum.slice(5, 5, size, 45.0, 0.05, 20.0) }
        assertThrows(IllegalArgumentException::class.java) { TiledPanoramaFrustum.slice(0, 5, size, 45.0, 0.05, Double.POSITIVE_INFINITY) }
        assertThrows(IllegalArgumentException::class.java) { TiledPanoramaFrustum.slice(0, 5, size, Double.NaN, 0.05, 20.0) }
    }
}
