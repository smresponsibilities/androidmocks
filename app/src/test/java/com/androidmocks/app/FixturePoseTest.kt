package com.androidmocks.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FixturePoseTest {
    @Test fun activePointerSurvivesIndexChangeAndHandoff() {
        val drag = FixtureDrag()
        drag.begin(FixturePointer(7, 10f, 10f))
        val initial = FixturePose.DEFAULT
        val moved = drag.move(listOf(FixturePointer(19, 200f, 300f),
            FixturePointer(7, 20f, 10f)), initial)
        assertEquals(-0.08, moved.yaw, 1e-12)
        drag.lift(7, listOf(FixturePointer(19, 200f, 300f)))
        assertEquals(moved, drag.move(listOf(FixturePointer(19, 200f, 300f)), moved))
        val next = drag.move(listOf(FixturePointer(19, 210f, 300f)), moved)
        assertEquals(-0.16, next.yaw, 1e-12)
    }

    @Test fun nonActiveLiftAndCancellationDoNotJump() {
        val drag = FixtureDrag()
        val pose = FixturePose.DEFAULT
        drag.begin(FixturePointer(3, 10f, 10f))
        drag.lift(4, listOf(FixturePointer(3, 10f, 10f)))
        assertEquals(-0.08, drag.move(listOf(FixturePointer(3, 20f, 10f)), pose).yaw, 1e-12)
        drag.cancel()
        assertEquals(pose, drag.move(listOf(FixturePointer(3, 99f, 10f)), pose))
    }

    @Test fun missingPointerDoesNotAdoptUnrelatedPointer() {
        val drag = FixtureDrag()
        val pose = FixturePose.DEFAULT
        drag.begin(FixturePointer(3, 10f, 10f))
        repeat(2) { assertEquals(pose, drag.move(listOf(FixturePointer(4, 200f, 90f)), pose)) }
    }

    @Test fun finiteBoundsAndSavedValues() {
        val pose = FixturePose.DEFAULT.orbit(20.0, 10000.0).zoom(0.0001)
        assertEquals(1.25, pose.pitch, 0.0)
        assertEquals(0.18, pose.distance, 0.0)
        assertEquals(pose, FixturePose.restore(pose.savedValues()))
        assertEquals(pose, pose.zoom(Double.NaN))
        assertEquals(pose, pose.orbit(Double.POSITIVE_INFINITY, 1.0))
        assertTrue(pose.orbit(Double.MAX_VALUE, -Double.MAX_VALUE).yaw.isFinite())
        assertEquals(FixturePose.DEFAULT, FixturePose.restore(doubleArrayOf(Double.NaN, 0.0, 0.3)))
        assertEquals(FixturePose.DEFAULT, FixturePose.restore(doubleArrayOf(0.0)))
        assertEquals(FixturePose.DEFAULT, FixturePose.restore(null))
    }
}
