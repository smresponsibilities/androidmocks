package com.androidmocks.app

import com.androidmocks.model.StudioDevice
import com.androidmocks.model.StillAspect
import com.androidmocks.model.StillSize
import com.androidmocks.model.StagePanoramaSlides
import org.junit.Assert.*
import org.junit.Test

class FixedStagePreviewTest {
    @Test fun framePresetsActuallyChangeTheRenderViewportAndKeepBothDevicesInFront() {
        assertEquals(StillSize(640,400),FixedStagePreview.frameSize(StillAspect.MATCH))
        assertEquals(StillSize(640,640),FixedStagePreview.frameSize(StillAspect.SQUARE))
        assertEquals(StillSize(360,640),FixedStagePreview.frameSize(StillAspect.STORY))
        assertEquals(StillSize(640,360),FixedStagePreview.frameSize(StillAspect.LANDSCAPE))
        val pair=FixedStagePlacement.of(StudioDevice.TABLET,StudioDevice.TABLET)
        val tall=FixedStagePreview.frameSize(StillAspect.STORY)
        val wide=FixedStagePreview.frameSize(StillAspect.LANDSCAPE)
        val portrait=pair.frontRig(tall.width.toDouble()/tall.height).distanceMeters
        assertTrue(portrait>pair.frontRig(wide.width.toDouble()/wide.height).distanceMeters)
        assertTrue(portrait<StudioDevice.MAX_DISTANCE)
    }

    @Test fun everyDevicePairHasSeparateConservativeBoundsAndUsableFrontFraming() {
        for(left in StudioDevice.entries) for(right in StudioDevice.entries) {
            val plan=FixedStagePlacement.of(left,right)
            assertTrue(plan.offset*2 > left.boundingRadius+right.boundingRadius)
            assertTrue(plan.extent >= plan.offset+maxOf(left.boundingRadius,right.boundingRadius))
            assertTrue(plan.frontRig(0.65).distanceMeters>plan.frontRig(1.6).distanceMeters)
            assertTrue(plan.frontRig(1.6).distanceMeters>plan.extent)
        }
        assertTrue(runCatching { FixedStagePlacement.of(StudioDevice.PHONE,StudioDevice.TABLET).frontRig(0.0) }.isFailure)
    }
    @Test fun everyTrioKeepsSeparateScreensAndFitsEveryGalleryFrame() {
        for(left in StudioDevice.entries) for(right in StudioDevice.entries) for(third in StudioDevice.entries) {
            val plan=FixedStagePlacement.of(left,right,third)
            assertTrue(plan.offset*2>left.boundingRadius+right.boundingRadius)
            assertTrue(plan.upperY-plan.thirdY>maxOf(left.boundingRadius,right.boundingRadius)+third.boundingRadius)
            assertTrue(plan.extent>=kotlin.math.hypot(plan.offset.toDouble(),plan.upperY.toDouble())+
                maxOf(left.boundingRadius,right.boundingRadius))
            assertTrue(plan.extent>=-plan.thirdY+third.boundingRadius)
            val bounds=checkNotNull(plan.trio)
            val sizes=FixedStageStillFrame.entries.map { it.size }.distinct()+StagePanoramaSlides.CAPTURE_SIZE
            for(frame in sizes) {
                val aspect=frame.width.toDouble()/frame.height
                val rig=plan.frontRig(aspect)
                val halfHeight=(rig.distanceMeters-bounds.depth)*kotlin.math.tan(Math.toRadians(rig.verticalFovDegrees/2))
                assertTrue("$frame clips vertically",halfHeight>bounds.vertical)
                assertTrue("$frame clips horizontally",halfHeight*aspect>bounds.horizontal)
                assertTrue(rig.distanceMeters<StudioDevice.MAX_DISTANCE)
            }
        }
    }
}
