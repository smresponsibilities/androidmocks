package com.androidmocks.app

import com.androidmocks.model.StudioDevice
import org.junit.Assert.*
import org.junit.Test

class FixedStagePreviewTest {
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
}
