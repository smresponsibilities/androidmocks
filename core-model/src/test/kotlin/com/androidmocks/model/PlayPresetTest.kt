package com.androidmocks.model

import org.junit.Assert.*
import org.junit.Test

class PlayPresetTest {
    @Test fun exactBoundedStoreFrames() {
        assertEquals(listOf(StillSize(1080,1920),StillSize(1920,1080),StillSize(1024,500),
            StillSize(1440,1440),StillSize(1920,1440),StillSize(1440,1920),
            StillSize(1200,1920),StillSize(1920,1200)),PlayPreset.entries.map { it.size })
        for(preset in PlayPreset.entries.filter { it.name.startsWith("FOLD_") }) {
            assertTrue(minOf(preset.size.width,preset.size.height)>=960)
        }
    }
}
