package com.androidmocks.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.androidmocks.model.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Positive still-only product policy test, not a successful legacy video encode. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion=26,maxSdkVersion=28)
class LegacyVideoScopeTest {
    @Test fun productVideoRejectedBeforeStageForEveryProfile() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        fun stages()=context.cacheDir.listFiles()!!.filter { it.name.startsWith("video-export-") }.map { it.name }.toSet()
        val before=stages()
        val device=StudioDevice.PHONE
        val scene=Scene(device=device,motion=MotionTimeline(listOf(
            MotionKeyframe(device.homeRig(),holdUs=100_000))))
        for(output in VideoProfileAvailability.outputs) {
            // Diagnostic capability evidence remains visible, even for landscape.
            AvcExportCapabilities.candidates(output) {
                android.util.Log.i("LegacyVideoCapabilities",it)
            }
            var progress=false
            val failure=runCatching {
                RouteAVideoEncoder.encode(context,VideoExportPlan(scene,output),null,
                    progress={progress=true})
            }.exceptionOrNull()
            assertTrue(failure is IllegalStateException)
            assertEquals("Video export requires Android 10 or later",failure?.message)
            assertFalse(progress)
            assertEquals(before,stages())
        }
    }
}
