package com.androidmocks.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import org.junit.Test
import org.junit.runner.RunWith

/** Intentionally killed after the real provider makes a synthetic image visible. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion=29)
class GalleryStillProcessWriter {
    @Test fun prepareVisibleButUnacknowledged() {
        GalleryProcessFixture.requireHostPhase("writer")
        GalleryProcessFixture.prepareVisibleButUnacknowledged()
    }
}
