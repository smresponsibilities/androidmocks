package com.androidmocks.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Separate API 36 KVM acceptance. This is an isolated renderer/codec lane, not the production exporter. */
@RunWith(AndroidJUnit4::class)
class Encoder720pProbeTest {
    @Test fun cancelAfterNativeOutputAndRetryTheExact720pMarkerSequence() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val cancelDir="encoder-720-cancel"
        val drain=DirectEncoderProbe.encode(1280,720,true,cancelDir,cancelAfter=12)
        assertTrue("Cancellation must interrupt real encoded output",drain in 1L..12L)
        val cancelled=File(context.cacheDir,cancelDir)
        assertFalse("Cancelled probe left a staged MP4",File(cancelled,"route-a.mp4").exists())
        val retry=DirectEncoderProbe.encode(1280,720,true,"encoder-720-markers")
        assertEquals(30L,retry)
        File(cancelled,"cancellation.txt").writeText(
            "drainedBeforeStop=$drain\npartialOutputAbsent=true\nretryFrames=$retry\n"
        )
    }
}
