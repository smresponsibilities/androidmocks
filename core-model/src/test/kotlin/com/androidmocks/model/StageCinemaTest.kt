package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class StageCinemaTest {
    @Test fun authoredAzimuthCrossesTheSeamOnTheShortArc() {
        val source=SceneLightDirection(170f,60f)
        val target=SceneLightDirection(-170f,20f)
        val midpoint=source.interpolate(target,0.5)
        assertEquals(180f,kotlin.math.abs(midpoint.azimuthDeg),1e-5f)
        assertEquals(40f,midpoint.elevationDeg,1e-5f)
        val track=StageCinemaTrack(StageCinemaKeyframe(StudioLighting.NEUTRAL,0,source),
            StageCinemaKeyframe(StudioLighting.NEUTRAL,0,target))
        val vector=midpoint.vector()
        val sample=track.sampleAtPercent(50)
        assertEquals(vector[0],sample.directionX,1e-5f)
        assertEquals(vector[1],sample.directionY,1e-5f)
        assertEquals(vector[2],sample.directionZ,1e-5f)
    }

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

    @Test fun tempoPresetsKeepAuthoredFramesAndAnInstantCutNeverInterpolates() {
        val source=StageCinemaTrack(StageCinemaKeyframe(StudioLighting.WARM,35),
            StageCinemaKeyframe(StudioLighting.EDGE,100))
        for(preset in StageCinemaMotionPreset.entries) {
            val applied=source.withPreset(preset)
            assertEquals(source.start,applied.start)
            assertEquals(source.end,applied.end)
            assertEquals(source.sampleAt(0),applied.sampleAtPercent(0))
            assertEquals(source.sampleAt(source.durationMs),applied.sampleAtPercent(100))
        }
        val cut=source.withPreset(StageCinemaMotionPreset.HARD_CUT)
        assertTrue(cut.hardCut)
        assertEquals(0,cut.durationMs)
        assertEquals(0,cut.previewMark(49))
        assertEquals(100,cut.previewMark(50))
        assertEquals(cut.sampleAtPercent(0),cut.sampleAtPercent(49))
        assertEquals(cut.sampleAtPercent(100),cut.sampleAtPercent(50))
        assertEquals(cut.sampleAtPercent(100),cut.sampleAt(0))
        assertNotEquals(cut.sampleAtPercent(49),cut.sampleAtPercent(50))
        assertThrows(IllegalArgumentException::class.java) { cut.sampleAt(-1) }
        assertThrows(IllegalArgumentException::class.java) { cut.sampleAt(1) }
        assertThrows(IllegalArgumentException::class.java) { cut.sampleAtPercent(101) }
        val restored=cut.withPreset(StageCinemaMotionPreset.SLOW_ARRIVAL)
        assertNotEquals(restored.sampleAtPercent(49),restored.sampleAtPercent(50))
        assertEquals(restored.sampleAt(1_000),restored.sampleAtPercent(25))
    }

    @Test fun rejectAmbiguousZeroDurationAndUnboundedCameraIndependentSamples() {
        val track=StageCinemaTrack.from(StudioLighting.NEUTRAL)
        assertThrows(IllegalArgumentException::class.java) { track.copy(durationMs=0) }
        assertThrows(IllegalArgumentException::class.java) { track.copy(durationMs=30_001) }
        assertThrows(IllegalArgumentException::class.java) { track.sampleAt(-1) }
        assertThrows(IllegalArgumentException::class.java) { track.sampleAt(2_001) }
        assertThrows(IllegalArgumentException::class.java) { StageCinemaKeyframe(StudioLighting.WARM,101) }
        assertEquals(track.sampleAt(0),track.sampleAt(2_000))
    }
}
