package com.androidmocks.app

import org.junit.Assert.*
import org.junit.Test

class FixedStagePresentationTest {
    @Test fun lateFrameCannotRestorePreviewAfterReplacementOrClose() {
        val presentation=FixedStagePresentation<String>()
        val initial=String(charArrayOf('a'))
        val replacement=String(charArrayOf('b'))
        val placementAfterScroll=String(charArrayOf('b'))
        presentation.target(initial)
        presentation.commit(initial)
        assertSame(initial,presentation.committed)
        presentation.target(replacement)
        presentation.commit(initial)
        assertNull(presentation.committed)
        presentation.commit(replacement)
        assertSame(replacement,presentation.committed)
        presentation.target(placementAfterScroll)
        presentation.commit(replacement)
        assertNull(presentation.committed)
        presentation.commit(placementAfterScroll)
        assertSame(placementAfterScroll,presentation.committed)
        presentation.target(null)
        presentation.commit(placementAfterScroll)
        assertNull(presentation.committed)
    }
}
