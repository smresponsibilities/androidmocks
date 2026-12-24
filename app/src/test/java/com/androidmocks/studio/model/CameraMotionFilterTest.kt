package com.androidmocks.studio.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class CameraMotionFilterTest {
    @Test
    fun recenteringHoldsTheCurrentCameraPoseAndRelativeRotationMovesIt() {
        val filter = CameraMotionFilter(smoothingTimeSeconds = 0.001f)
        val baseline = CameraState.DEFAULT.withYaw(35f).withPitch(-5f)
        filter.recenter(MotionQuaternion.IDENTITY, baseline)

        val unchanged = filter.update(MotionQuaternion.IDENTITY, 1_000_000_000L)
        val moved = filter.update(yawQuaternion(25f), 2_000_000_000L)

        assertEquals(baseline, unchanged)
        assertEquals(60f, moved.yawDegrees, 0.01f)
        assertEquals(baseline.pitchDegrees, moved.pitchDegrees, 0.01f)
    }

    @Test
    fun quaternionSignEquivalenceProducesTheSamePose() {
        val filter = CameraMotionFilter(smoothingTimeSeconds = 0.001f)
        filter.recenter(MotionQuaternion.IDENTITY, CameraState.DEFAULT)
        val positive = filter.update(yawQuaternion(30f), 1_000_000_000L)
        filter.recenter(MotionQuaternion.IDENTITY, CameraState.DEFAULT)
        val negative = filter.update(
            MotionQuaternion(-cos(Math.toRadians(15.0)).toFloat(), 0f, 0f, -sin(Math.toRadians(15.0)).toFloat()),
            1_000_000_000L,
        )

        assertEquals(positive.yawDegrees, negative.yawDegrees, 0.001f)
        assertTrue(positive.yawDegrees.isFinite())
    }

    @Test
    fun smoothingUsesElapsedSensorTimeAndClampsRelativeTiltToManualCameraRanges() {
        val zeroed = CameraState.DEFAULT.withYaw(0f).withPitch(0f)
        val filter = CameraMotionFilter(smoothingTimeSeconds = 0.1f)
        filter.recenter(MotionQuaternion.IDENTITY, zeroed)
        filter.update(MotionQuaternion.IDENTITY, 1_000_000_000L)
        val first = filter.update(yawQuaternion(80f), 1_010_000_000L)
        val afterShortInterval = filter.update(yawQuaternion(80f), 1_110_000_000L)
        val settled = filter.update(yawQuaternion(80f), 3_000_000_000L)

        assertTrue(first.yawDegrees in 0f..80f)
        assertTrue(afterShortInterval.yawDegrees > first.yawDegrees)
        assertEquals(80f, settled.yawDegrees, 0.01f)
        filter.recenter(MotionQuaternion.IDENTITY, zeroed)
        filter.update(MotionQuaternion.IDENTITY, 4_000_000_000L)
        assertEquals(32f, filter.update(pitchQuaternion(80f), 5_000_000_000L).pitchDegrees, 0f)
    }

    @Test
    fun rotationMatrixConversionMatchesQuaternionOrientationAndRejectsInvalidInput() {
        val identity = MotionQuaternion.fromRotationMatrix(
            floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f),
        )
        assertEquals(1f, identity.w, 0.0001f)
        assertEquals(0f, identity.x, 0.0001f)
        assertEquals(0f, identity.y, 0.0001f)
        assertEquals(0f, identity.z, 0.0001f)

        val yawQuaternion = MotionQuaternion.fromRotationMatrix(
            floatArrayOf(0f, -1f, 0f, 1f, 0f, 0f, 0f, 0f, 1f),
        )
        assertEquals(0.70710677f, yawQuaternion.w, 0.0001f)
        assertEquals(0.70710677f, yawQuaternion.z, 0.0001f)
        val filter = CameraMotionFilter(smoothingTimeSeconds = 0.001f)
        filter.recenter(MotionQuaternion.IDENTITY, CameraState.DEFAULT)
        assertEquals(
            CameraState.DEFAULT.yawDegrees + 90f,
            filter.update(yawQuaternion, 1_000_000_000L).yawDegrees,
            0.05f,
        )

        assertThrows(IllegalArgumentException::class.java) {
            MotionQuaternion.fromRotationMatrix(floatArrayOf(1f, 0f, 0f))
        }
        assertThrows(IllegalArgumentException::class.java) {
            MotionQuaternion.fromRotationMatrix(
                floatArrayOf(Float.NaN, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f),
            )
        }
    }

    private fun yawQuaternion(degrees: Float): MotionQuaternion {
        val halfAngle = Math.toRadians(degrees / 2.0)
        return MotionQuaternion(cos(halfAngle).toFloat(), 0f, 0f, sin(halfAngle).toFloat())
    }

    private fun pitchQuaternion(degrees: Float): MotionQuaternion {
        val halfAngle = Math.toRadians(degrees / 2.0)
        return MotionQuaternion(cos(halfAngle).toFloat(), 0f, sin(halfAngle).toFloat(), 0f)
    }
}
