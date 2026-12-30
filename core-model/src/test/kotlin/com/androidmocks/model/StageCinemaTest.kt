package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class StageCinemaTest {
    @Test fun colorLightAndOpticsUseTheSameExistingEasedTime() {
        val track=StageCinemaTrack(StageCinemaKeyframe(StudioLighting.WARM,0),
            StageCinemaKeyframe(StudioLighting.EDGE,100),4_000,StageCinemaEasing.EASE_IN)
        val start=track.sampleAt(0)
        val middle=track.sampleAt(2_000)
        val end=track.sampleAt(4_000)
        val time=MotionEase.EASE_IN.value(.5)
        assertEquals(0f,start.blur,0f)
        assertEquals(1f,end.blur,0f)
        assertEquals(time,middle.blur.toDouble(),1e-6)
        assertEquals(start.lux+(end.lux-start.lux)*time,middle.lux.toDouble(),.02)
        assertEquals(start.red+(end.red-start.red)*time,middle.red.toDouble(),1e-6)
        assertEquals(start.reflectionYawDegrees+(end.reflectionYawDegrees-start.reflectionYawDegrees)*time,
            middle.reflectionYawDegrees.toDouble(),1e-4)
        assertEquals(1f,middle.directionX*middle.directionX+middle.directionY*middle.directionY+
            middle.directionZ*middle.directionZ,1e-5f)
        assertNotEquals(track.copy(easing=StageCinemaEasing.LINEAR).sampleAt(2_000),middle)
    }

    @Test fun rejectZeroDurationAndUnboundedCameraIndependentSamples() {
        val track=StageCinemaTrack.from(StudioLighting.NEUTRAL)
        assertThrows(IllegalArgumentException::class.java) { track.copy(durationMs=0) }
        assertThrows(IllegalArgumentException::class.java) { track.copy(durationMs=30_001) }
        assertThrows(IllegalArgumentException::class.java) { track.sampleAt(-1) }
        assertThrows(IllegalArgumentException::class.java) { track.sampleAt(2_001) }
        assertThrows(IllegalArgumentException::class.java) { StageCinemaKeyframe(StudioLighting.WARM,101) }
        assertEquals(track.sampleAt(0),track.sampleAt(2_000))
    }
}
