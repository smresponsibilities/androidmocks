package com.androidmocks.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/** Run each method in its own instrumentation process. Never included in the six-test pilot. */
@RunWith(AndroidJUnit4::class)
class NativeStageProbeTest {
    @Test fun engineOnly() = FirstFramePixelCopyTest().probeNativeStage(false)
    @Test fun swapchainOnly() = FirstFramePixelCopyTest().probeNativeStage(true)
}
