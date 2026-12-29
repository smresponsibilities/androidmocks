package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class MotionTimelineTest {
    private val a=CameraRig()
    private val b=a.orbit(90.0,0.0).dolly(2.0)
    private val c=b.orbit(45.0,20.0)

    @Test fun holdsAndLinearTransitionHaveExactBoundaries() {
        val motion=MotionTimeline(listOf(MotionKeyframe(a,100,200,MotionEase.LINEAR),
            MotionKeyframe(b,300,900)))
        assertEquals(600L,motion.durationUs)
        assertEquals(a,motion.evaluate(0))
        assertEquals(a,motion.evaluate(99))
        assertEquals(a,motion.evaluate(100))
        val mid=motion.evaluate(200)
        assertEquals(.6,mid.distanceMeters,1e-9)
        assertEquals(45.0,mid.verticalFovDegrees,1e-9)
        assertEquals(b,motion.evaluate(300))
        assertEquals(b,motion.evaluate(600))
    }

    @Test fun cutsAtBoundaryAndConsecutiveZeroDurationPosesAreRightContinuous() {
        val motion=MotionTimeline(listOf(MotionKeyframe(a,10,0),MotionKeyframe(b,0,0),
            MotionKeyframe(c,20,0)))
        assertEquals(a,motion.evaluate(9))
        assertEquals(c,motion.evaluate(10))
        assertEquals(c,motion.evaluate(30))
        assertEquals(c,MotionTimeline(listOf(MotionKeyframe(a,0,0),MotionKeyframe(c,0,0))).evaluate(0))
    }

    @Test fun quaternionSignAndShortestArcPreserveOrientation() {
        val q=b.orientation
        val negative=Rotation(-q.x,-q.y,-q.z,-q.w)
        val r=shortestSlerp(q,negative,.5)
        assertEquals(1.0,abs(r.x*q.x+r.y*q.y+r.z*q.z+r.w*q.w),1e-9)
        val half=interpolateRig(a,b,.5)
        assertEquals(45.0,Math.toDegrees(2*kotlin.math.acos(half.orientation.w)),1e-8)
        val turn=a.orbit(350.0,0.0)
        val short=interpolateRig(a,turn,.5)
        assertEquals(5.0,Math.toDegrees(2*kotlin.math.acos(abs(short.orientation.w))),1e-8)
    }

    @Test fun easingEndpointsAndSteepControlsAreMonotoneAndRepeatable() {
        for (curve in listOf(MotionEase.LINEAR,MotionEase.SMOOTH,MotionEase.EASE_IN,MotionEase.EASE_OUT,
            MotionEase(1.0,0.0,0.0,1.0))) {
            assertEquals(0.0,curve.value(0.0),0.0)
            assertEquals(1.0,curve.value(1.0),0.0)
            val values=(0..1000).map { curve.value(it/1000.0) }
            assertTrue(values.zipWithNext().all { (x,y)-> x<=y })
            assertEquals(values,(0..1000).map { curve.value(it/1000.0) })
        }
        assertEquals(.5,MotionEase.SMOOTH.value(.5),1e-10)
        assertTrue(MotionEase.EASE_IN.value(.5)<.5)
        assertTrue(MotionEase.EASE_OUT.value(.5)>.5)
    }

    @Test fun timingUsesIntegerFrameIndexNotAccumulatedRoundedDuration() {
        val motion=MotionTimeline(listOf(MotionKeyframe(a,1_001_000,0)))
        assertEquals(31L,motion.frameCount(30))
        assertEquals(33_333L,motion.frameTimeUs(1,30))
        assertEquals(66_666L,motion.frameTimeUs(2,30))
        assertEquals(1_000_000L,motion.frameTimeUs(30,30))
        assertThrows(IllegalArgumentException::class.java) { motion.frameTimeUs(31,30) }
        val long=MotionTimeline(listOf(MotionKeyframe(a,300_000_000,0)))
        assertEquals(36_000L,long.frameCount(120))
        assertEquals(299_991_666L,long.frameTimeUs(35_999,120))
        assertEquals(0L,MotionTimeline(listOf(MotionKeyframe(a,0,0))).frameCount(30))
    }

    @Test fun historyUsesValueEqualityAndRemovalNeverMutatesOriginal() {
        val motion = MotionTimeline(listOf(MotionKeyframe(a,10,20),MotionKeyframe(b,30,0)))
        assertEquals(motion,MotionTimeline(motion.keyframes))
        val base = Scene(motion=motion)
        val editor = EditorState.create(base)
        assertSame(editor,editor.reduce(EditorAction.Edit(base.copy(motion=MotionTimeline(motion.keyframes)))))
        val edited = motion.replace(0,motion.keyframes.first().copy(holdUs=25))
        assertEquals(60L,motion.durationUs)
        assertEquals(75L,edited.durationUs)
        val state=editor.reduce(EditorAction.Edit(base.copy(motion=edited)))
        assertEquals(base,state.reduce(EditorAction.Undo).scene)
        assertEquals(1,requireNotNull(edited.remove(0)).keyframes.size)
        assertNull(edited.remove(0)?.remove(0))
    }

    @Test fun activityTransportRoundTripsAndRejectsMalformedRecords() {
        val motion=MotionTimeline(listOf(MotionKeyframe(a,123,456,MotionEase.EASE_OUT),
            MotionKeyframe(c,789,0)))
        val data=motion.encode()
        assertEquals(motion,MotionTimeline.decode(data))
        assertThrows(IllegalArgumentException::class.java) { MotionTimeline.decode(data.copyOf(data.size-1)) }
        for ((index,value) in listOf(0 to 2.0,10 to .5,10 to Double.NaN,11 to -1.0,4 to 2.0)) {
            val bad=data.copyOf()
            bad[index]=value
            assertThrows(IllegalArgumentException::class.java) { MotionTimeline.decode(bad) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            MotionTimeline.decode(DoubleArray(1+129*15))
        }
    }

    @Test fun presetsRetainStartingPoseAndRespectDeviceZoomBounds() {
        for (device in StudioDevice.entries) for (preset in StudioMotionPreset.entries) {
            val home=device.homeRig()
            val keys=preset.keyframes(home,device)
            assertEquals(home,keys.first().rig)
            assertTrue(keys.all { it.rig.distanceMeters in device.minimumFor(it.rig)..StudioDevice.MAX_DISTANCE })
            assertTrue(MotionTimeline(keys).durationUs>0)
        }
    }

    @Test fun deviceSwitchPreservesTimingAndBoundsWithUndo() {
        val close=CameraRig(distanceMeters=.18).orbit(30.0,10.0)
        val old=MotionTimeline(listOf(MotionKeyframe(close,500_000,1_000_000,MotionEase.EASE_OUT),
            MotionKeyframe(b,250_000,0)))
        val tablet=old.forDevice(StudioDevice.TABLET)
        assertEquals(old.durationUs,tablet.durationUs)
        assertEquals(close.copy(distanceMeters=.30),tablet.keyframes.first().rig)
        assertEquals(old.keyframes.first().ease,tablet.keyframes.first().ease)
        assertEquals(old.keyframes.last(),tablet.keyframes.last())
        assertEquals(.18,old.keyframes.first().rig.distanceMeters,0.0)
        val original=Scene(device=StudioDevice.PHONE,motion=old,lighting=StudioLighting.EDGE).withStudioRig(close)
        val changed=original.changeStudioDevice(StudioDevice.TABLET,0)
        assertEquals(tablet.keyframes.first().rig,changed.studioRig)
        assertNotEquals(StudioDevice.TABLET.homeRig(),changed.studioRig)
        assertEquals(tablet,changed.motion)
        assertEquals(original.copy(device=StudioDevice.TABLET,motion=tablet)
            .withStudioRig(tablet.keyframes.first().rig),changed)
        assertEquals(tablet,tablet.replace(0,tablet.keyframes.first().copy(rig=changed.studioRig!!)))
        val state=EditorState.create(original).reduce(EditorAction.Edit(changed))
        val undo=state.reduce(EditorAction.Undo)
        assertEquals(original,undo.scene)
        assertEquals(changed,undo.reduce(EditorAction.Redo).scene)
        assertEquals(53L,VideoExportPlan(changed,VideoOutput(VideoQuality.HD,VideoFraming.SQUARE)).frameCount)
    }

    @Test fun modelSwitchDoesNotPretendAStandaloneCameraIsAnAuthoredPose() {
        val phone=StudioDevice.PHONE
        val tablet=StudioDevice.TABLET
        val angles=MotionTimeline(listOf(MotionKeyframe(a),MotionKeyframe(b)))
        val standalone=phone.homeRig().orbit(-92.0,33.0)
        val scene=Scene(device=phone,motion=angles,customBackgroundRgb=0x345678).withStudioRig(standalone)
        assertNotEquals(a,standalone)
        assertNotEquals(b,standalone)
        val expected=scene.copy(device=tablet,motion=angles.forDevice(tablet)).withStudioRig(tablet.homeRig())
        assertEquals(expected,scene.changeStudioDevice(tablet,1))
        assertEquals(expected,scene.withStudioRig(a).changeStudioDevice(tablet,1))
        assertSame(scene,scene.changeStudioDevice(phone,1))
        assertEquals(expected.copy(motion=null),scene.copy(motion=null).changeStudioDevice(tablet,0))
    }

    @Test fun inputBoundsAndImmutableCopiesRejectMalformedEdits() {
        assertThrows(IllegalArgumentException::class.java) { MotionTimeline(emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { MotionKeyframe(a,-1,0) }
        assertThrows(IllegalArgumentException::class.java) { MotionKeyframe(a,0,Long.MAX_VALUE) }
        assertThrows(IllegalArgumentException::class.java) { MotionEase(Double.NaN,0.0,1.0,1.0) }
        assertThrows(IllegalArgumentException::class.java) { MotionTimeline(List(129) { MotionKeyframe(a) }) }
        assertThrows(IllegalArgumentException::class.java) {
            MotionTimeline(listOf(MotionKeyframe(a,300_000_000,1),MotionKeyframe(b)))
        }
        val input=mutableListOf(MotionKeyframe(a,10,20))
        val original=MotionTimeline(input)
        input.clear()
        val edited=original.append(listOf(MotionKeyframe(b,30,0)))
        assertEquals(1,original.keyframes.size)
        assertEquals(10L,original.durationUs)
        assertEquals(60L,edited.durationUs)
        assertEquals(b,edited.evaluate(60))
        assertThrows(IllegalArgumentException::class.java) { original.evaluate(11) }
    }
}
