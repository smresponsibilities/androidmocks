package com.androidmocks.studio.media

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UvFixtureTest {
    @Test
    fun labeledQuadrantsHaveExpectedCornerColors() {
        val bitmap = UvFixture.create()
        try {
            val left = UvFixture.WIDTH / 10
            val right = UvFixture.WIDTH * 9 / 10
            val top = UvFixture.HEIGHT / 10
            val bottom = UvFixture.HEIGHT * 9 / 10
            assertEquals(0xFFDB6A52.toInt(), bitmap.getPixel(left, top))
            assertEquals(0xFF326D9A.toInt(), bitmap.getPixel(right, top))
            assertEquals(0xFF347A68.toInt(), bitmap.getPixel(left, bottom))
            assertEquals(0xFF7352A0.toInt(), bitmap.getPixel(right, bottom))
        } finally {
            bitmap.recycle()
        }
    }
}
