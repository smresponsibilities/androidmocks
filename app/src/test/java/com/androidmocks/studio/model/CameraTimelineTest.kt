package com.androidmocks.studio.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraTimelineTest {
    @Test
    fun samplesEndpointsAndClampsOutsideTheTimeline() {
        val first = CameraState.DEFAULT.withYaw(-40f).withZoom(0.2f)
        val last = CameraState.DEFAULT.withYaw(80f).withPitch(20f).withZoom(0.8f)
        val timeline = CameraTimeline.of(
            listOf(CameraKeyframe(1_000_000L, first), CameraKeyframe(3_000_000L, last)),
        )

        assertEquals(first, timeline.sampleAt(0L))
        assertEquals(first, timeline.sampleAt(1_000_000L))
        assertEquals(last, timeline.sampleAt(3_000_000L))
        assertEquals(last, timeline.sampleAt(CameraTimeline.MAX_DURATION_US))
    }

    @Test
    fun interpolationTakesShortestYawPathAcrossTheWraparound() {
        val timeline = CameraTimeline.of(
            listOf(
                CameraKeyframe(0L, CameraState.DEFAULT.withYaw(170f).withPitch(0f)),
                CameraKeyframe(2_000_000L, CameraState.DEFAULT.withYaw(-170f).withPitch(0f)),
            ),
        )

        assertEquals(-180f, timeline.sampleAt(1_000_000L).yawDegrees, 0.001f)
        assertEquals(0f, timeline.sampleAt(1_000_000L).pitchDegrees, 0.001f)
    }

    @Test
    fun duplicateTimestampIsExplicitlyUpdatedAndInputIsSorted() {
        val initial = CameraTimeline.of(
            listOf(CameraKeyframe(2L, CameraState.DEFAULT), CameraKeyframe(1L, CameraState.DEFAULT.withYaw(10f))),
        )
        val updated = initial.upsert(2L, CameraState.DEFAULT.withYaw(45f))

        assertEquals(listOf(1L, 2L), updated.keyframes.map { it.timeUs })
        assertEquals(45f, updated.keyframes.last().camera.yawDegrees, 0f)
        assertEquals(CameraState.DEFAULT, initial.keyframes.last().camera)
        assertThrows(IllegalArgumentException::class.java) {
            CameraTimeline.of(listOf(CameraKeyframe(5L, CameraState.DEFAULT), CameraKeyframe(5L, CameraState.DEFAULT)))
        }
    }

    @Test
    fun keyframesCannotBeMutatedThroughTheReadOnlyListView() {
        val timeline = CameraTimeline.of(
            listOf(
                CameraKeyframe(0L, CameraState.DEFAULT),
                CameraKeyframe(1_000_000L, CameraState.DEFAULT.withYaw(45f)),
            ),
        )
        val exposedMutableList = timeline.keyframes as MutableList<*>

        assertThrows(UnsupportedOperationException::class.java) { exposedMutableList.clear() }
        assertEquals(2, timeline.keyframes.size)
    }

    @Test
    fun repeatedIntegerTimeSamplingIsDeterministicAcrossThreeHundredFrames() {
        val timeline = CameraTimeline.of(
            listOf(
                CameraKeyframe(0L, CameraState.DEFAULT.withYaw(170f).withPitch(-20f)),
                CameraKeyframe(30_000_000L, CameraState.DEFAULT.withYaw(-160f).withPitch(24f).withZoom(0.75f)),
                CameraKeyframe(60_000_000L, CameraState.DEFAULT.withYaw(40f).withPitch(-8f).withZoom(0.2f)),
            ),
        )
        val firstPass = (0..299).map { frame -> timeline.sampleAt(frame * 200_000L) }
        val secondPass = (0..299).map { frame -> timeline.sampleAt(frame * 200_000L) }

        assertEquals(firstPass, secondPass)
        assertEquals(300, firstPass.size)
        assertTrue(firstPass.all { it.yawDegrees.isFinite() && it.pitchDegrees.isFinite() && it.distance.isFinite() })
    }

    @Test
    fun emptyTimelineUsesDefaultAndOneKeyframeHasZeroDuration() {
        assertEquals(CameraState.DEFAULT, CameraTimeline.EMPTY.sampleAt(10L))
        val single = CameraTimeline.EMPTY.upsert(4L, CameraState.DEFAULT.withYaw(12f))
        assertEquals(single.keyframes.single().camera, single.sampleAt(0L))
        assertEquals(single.keyframes.single().camera, single.sampleAt(4L))
        assertNotEquals(CameraState.DEFAULT, single.sampleAt(0L))
    }

    @Test
    fun rejectsOutOfRangeTimesAndTheKeyframeCap() {
        assertThrows(IllegalArgumentException::class.java) {
            CameraKeyframe(-1L, CameraState.DEFAULT)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CameraKeyframe(CameraTimeline.MAX_DURATION_US + 1L, CameraState.DEFAULT)
        }
        var timeline = CameraTimeline.EMPTY
        for (index in 0 until CameraTimeline.MAX_KEYFRAMES) {
            timeline = timeline.upsert(index * 100_000L, CameraState.DEFAULT.withYaw(index / 2f))
        }
        assertEquals(CameraTimeline.MAX_KEYFRAMES, timeline.keyframes.size)
        assertEquals(
            CameraTimeline.MAX_KEYFRAMES,
            timeline.upsert(0L, CameraState.DEFAULT).keyframes.size,
        )
        assertThrows(IllegalArgumentException::class.java) {
            timeline.upsert(CameraTimeline.MAX_KEYFRAMES * 100_000L, CameraState.DEFAULT)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CameraTimeline.of(
                (0..CameraTimeline.MAX_KEYFRAMES).map {
                    CameraKeyframe(it * 100_000L, CameraState.DEFAULT)
                },
            )
        }
    }
}
