package com.androidmocks.app

import com.androidmocks.model.VideoFraming
import com.androidmocks.model.VideoOutput
import com.androidmocks.model.VideoQuality
import org.junit.Assert.*
import org.junit.Test

class VideoProfileAvailabilityTest {
    @Test fun enumeratesEveryExactProfileOnce() {
        val visited=mutableListOf<VideoOutput>()
        val all=VideoProfileAvailability.advertised { visited.add(it); true }
        assertEquals(6,visited.size)
        assertEquals(6,all.size)
        assertEquals(visited.toSet(),all)
    }

    @Test fun rejectsPortraitWithoutSubstitutingResolutionOrOrientation() {
        val hdPortrait=VideoOutput(VideoQuality.HD,VideoFraming.PORTRAIT)
        val fhdLandscape=VideoOutput(VideoQuality.FULL_HD,VideoFraming.LANDSCAPE)
        val admitted=VideoProfileAvailability.advertised { it==fhdLandscape }
        assertEquals(setOf(fhdLandscape),admitted)
        assertFalse(hdPortrait in admitted)
    }

    @Test fun noAdvertisedEncoderMeansNoSelectableProfile() {
        assertTrue(VideoProfileAvailability.advertised { false }.isEmpty())
    }
}
