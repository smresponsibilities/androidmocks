package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class StudioScreenHitTest {
    @Test fun screenProjectionRespectsPoseAndRoundedEdges() {
        val canvas=CanvasSize(320,400)
        for(device in StudioDevice.entries) {
            val rig=device.homeRig()
            assertTrue(StudioScreenHit.contains(rig,device,canvas,160.0,200.0))
            assertFalse(StudioScreenHit.contains(rig,device,canvas,0.0,0.0))
            assertFalse(StudioScreenHit.contains(rig.orbit(180.0,0.0),device,canvas,160.0,200.0))
            assertTrue(StudioScreenHit.contains(rig.orbit(22.0,-8.0).roll(35.0),device,canvas,160.0,200.0))
        }
        assertFalse(StudioScreenHit.contains(StudioDevice.PHONE.homeRig().pan(.2,0.0),StudioDevice.PHONE,canvas,160.0,200.0))
    }
    @Test fun singleShortTapOnly() {
        val tap=ScreenImportTap(8.0)
        tap.down(10.0,10.0,0,true);assertTrue(tap.up(11.0,10.0,219,true))
        tap.down(10.0,10.0,0,true);assertFalse(tap.up(10.0,10.0,220,true))
        tap.down(10.0,10.0,0,true);assertFalse(tap.move(18.0,10.0,10));assertFalse(tap.up(10.0,10.0,30,true))
        tap.down(10.0,10.0,0,true);tap.cancel();assertFalse(tap.up(10.0,10.0,30,true))
        tap.down(10.0,10.0,0,false);assertFalse(tap.up(10.0,10.0,30,true))
        tap.down(10.0,10.0,0,true);assertFalse(tap.up(10.0,10.0,30,false))
    }
}
