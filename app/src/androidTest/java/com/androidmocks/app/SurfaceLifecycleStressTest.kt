package com.androidmocks.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/** Explicitly selected after the short resource pilot is reviewed; not part of the six-test smoke. */
@RunWith(AndroidJUnit4::class)
class SurfaceLifecycleStressTest {
    @Test fun hundredSurfaceRecreations() {
        FirstFramePixelCopyTest().runSurfaceLifecycleStress()
    }
}
