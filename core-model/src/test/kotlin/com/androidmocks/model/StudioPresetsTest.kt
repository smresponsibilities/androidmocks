package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class StudioPresetsTest {
    @Test fun compositionsAreDistinctAndWithinDeviceBounds() {
        for (device in StudioDevice.entries) {
            val rigs = StudioComposition.entries.map { it.rig(device) }
            assertEquals(4,rigs.toSet().size)
            assertEquals(device.homeRig(),StudioComposition.FRONT.rig(device))
            assertTrue(rigs.all { it.distanceMeters in device.minimumFor(it)..StudioDevice.MAX_DISTANCE })
        }
    }

    @Test fun heroPresetTightensFramingWithoutChangingReset() {
        for (device in StudioDevice.entries) {
            val old = device.bound(device.homeRig().orbit(28.0,-12.0).dolly(1.05))
            val updated = StudioComposition.HERO.rig(device)
            assertTrue(updated.distanceMeters < old.distanceMeters * .85)
            assertTrue(updated.distanceMeters >= device.minimumFor(updated))
            assertEquals(device.homeRig(),StudioComposition.FRONT.rig(device))
        }
    }

    @Test fun telephotoPreservesTargetPlaneScaleAndLegacyPoses() {
        for (device in StudioDevice.entries) {
            val legacy = CameraRig(distanceMeters=device.legacyHomeDistance)
            val home = device.homeRig()
            val p = Vec3(0.02,0.05,0.0)
            val canvas = CanvasSize(1080,1920)
            val a = requireNotNull(legacy.project(p,canvas))
            val b = requireNotNull(home.project(p,canvas))
            assertEquals(a.x,b.x,1e-12)
            assertEquals(a.y,b.y,1e-12)
            val oldClose = legacy.copy(distanceMeters=device.legacyMinDistance)
            assertEquals(oldClose,device.bound(oldClose))
            assertEquals(StudioDevice.MAX_DISTANCE,device.bound(home.dolly(100.0)).distanceMeters,0.0)
            assertEquals(4f,StudioFocus.SUBTLE.scaleFor(legacy),1e-6f)
            assertTrue(StudioFocus.SUBTLE.scaleFor(home)<4f)
        }
    }

    @Test fun clippingContainsDeviceAndGradientForLegacyAndNewRigs() {
        for (device in StudioDevice.entries) for (fov in listOf(28.0,45.0)) {
            for (yaw in listOf(0.0,90.0,180.0)) {
                val rig=device.bound(device.homeRig().copy(verticalFovDegrees=fov).orbit(yaw,-12.0).pan(.1,.08))
                val depth=-rig.cameraSpace(Vec3(0.0,0.0,0.0)).z
                val (near,far)=device.clipping(rig,true)
                assertTrue(near>0.0 && near<depth-device.boundingRadius)
                assertTrue(far>depth+device.boundingRadius && far>8.0)
            }
        }
    }

    @Test fun lightingAndBackgroundPresetsAreBounded() {
        for (light in StudioLighting.entries) {
            assertTrue(light.lux in 1f..150_000f)
            assertTrue(listOf(light.red,light.green,light.blue).all { it in 0f..1f })
            assertTrue(light.x*light.x + light.y*light.y + light.z*light.z > 0f)
        }
        assertTrue(StudioLighting.REAR.z>0f)
        assertTrue(StudioLighting.entries.filter { it!=StudioLighting.REAR }.all { it.z<0f })
        assertEquals(6,StudioBackground.entries.count { !it.gradient })
        assertEquals(3,StudioBackground.entries.count { it.gradient })
        for (bg in StudioBackground.entries) assertTrue(listOf(bg.red,bg.green,bg.blue).all { it in 0f..1f })
    }

    @Test fun contactShadowEditIsUndoableAndIndependentOfBackground() {
        val original = Scene(background = StudioBackground.GRADIENT_AMBER)
        assertFalse(original.contactShadows)
        val changed = original.copy(contactShadows = true)
        val state = EditorState.create(original).reduce(EditorAction.Edit(changed))
        assertTrue(state.scene.contactShadows)
        assertEquals(original.background,state.scene.background)
        val undone = state.reduce(EditorAction.Undo)
        assertEquals(original,undone.scene)
        assertEquals(changed,undone.reduce(EditorAction.Redo).scene)
    }

    @Test fun lightingIsUndoableAndRedoable() {
        val original = Scene()
        val changed = original.copy(lighting = StudioLighting.REAR)
        val state = EditorState.create(original).reduce(EditorAction.Edit(changed))
        assertEquals(changed,state.scene)
        val undone = state.reduce(EditorAction.Undo)
        assertEquals(original,undone.scene)
        assertEquals(changed,undone.reduce(EditorAction.Redo).scene)
    }
}
