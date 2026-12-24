package com.androidmocks.studio.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportFrameTest {
    @Test
    fun exportFramesProvideDistinctSocialSizesWithinTheBoundedRenderBudget() {
        val frames = ExportFrame.values().toList()

        assertEquals(5, frames.size)
        assertEquals(frames.size, frames.map { it.label }.toSet().size)
        assertEquals(ExportFrame.PORTRAIT_9_16, frames.first())
        frames.forEach { frame ->
            assertTrue(frame.width > 0 && frame.height > 0)
            assertTrue(maxOf(frame.width, frame.height) in 1080..1920)
            assertTrue(frame.width.toLong() * frame.height <= 1920L * 1080L)
            assertEquals(frame.width.toFloat() / frame.height, frame.aspectRatio, 0.0001f)
            assertEquals("${frame.width} × ${frame.height}", frame.dimensionsLabel)
        }
    }
}
