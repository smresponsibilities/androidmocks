package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.sqrt

class LightAimTest {
    @Test fun normalizedDirectionsAndBoundaries() {
        assertEquals(Vec3(-0.0,-0.0,-1.0),LightAim(0,0).ray())
        val side=LightAim(90,0).ray()
        assertEquals(-1.0,side.x,1e-12)
        assertEquals(0.0,side.z,1e-12)
        for(p in StudioLighting.entries) {
            val ray=LightAim.fromPreset(p).ray()
            val n=sqrt((p.x*p.x+p.y*p.y+p.z*p.z).toDouble())
            assertEquals(p.x/n,ray.x,.02)
            assertEquals(p.y/n,ray.y,.02)
            assertEquals(p.z/n,ray.z,.02)
        }
        assertEquals(0,LightAim(359,10).withAzimuth(360).azimuth)
        assertThrows(IllegalArgumentException::class.java) { LightAim(360,0) }
        assertThrows(IllegalArgumentException::class.java) { LightAim(0,76) }
    }
    @Test fun previewCommitCancelAndStaleTokens() {
        val initial=EditorState.create()
        var state=initial.reduce(EditorAction.BeginGesture(1))
        repeat(100) { state=state.reduce(EditorAction.PreviewLight(1,LightAim(it,25))) }
        assertEquals(0,state.undoCount)
        assertEquals(LightAim(99,25),state.scene.lightAim)
        assertSame(state,state.reduce(EditorAction.PreviewLight(2,LightAim(2,2))))
        state=state.reduce(EditorAction.CommitGesture(1))
        assertEquals(1,state.undoCount)
        assertEquals(initial.scene,state.reduce(EditorAction.Undo).scene)
        assertEquals(state.scene,state.reduce(EditorAction.BeginGesture(2))
            .reduce(EditorAction.PreviewLight(2,LightAim(0,0)))
            .reduce(EditorAction.CancelGesture(2)).scene)
    }
}
