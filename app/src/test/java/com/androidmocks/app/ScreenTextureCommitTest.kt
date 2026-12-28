package com.androidmocks.app

import org.junit.Assert.*
import org.junit.Test

class ScreenTextureCommitTest {
    @Test fun failedPreparationRetiresOldPixelsAndRetryBindsExactNewTextureBeforeReady() {
        val old=Any()
        val current=Any()
        var displayed:Any?=old
        val prepareFailure=ScreenTextureCommit.finish<Any>(null,{ fail("must not bind") },{ displayed=null })
        assertNull(displayed)
        assertEquals(StillScreenPreparation.FAILED,prepareFailure)
        val retry=ScreenTextureCommit.finish(current,{ candidate ->
            assertSame(current,candidate)
            assertNull("The failed image preparation cannot leave previous pixels behind",displayed)
            displayed=candidate
        },{ fail("must not clear a successfully prepared retry") })
        assertEquals(StillScreenPreparation.READY,retry)
        assertSame(current,displayed)
    }

    @Test fun unsuccessfulNativeBindOrClearCannotReportReady() {
        val fault=IllegalStateException("native callback fault")
        assertSame(fault,assertThrows(IllegalStateException::class.java) {
            ScreenTextureCommit.finish("new",{ throw fault },{ fail("not a preparation failure") })
        })
        assertSame(fault,assertThrows(IllegalStateException::class.java) {
            ScreenTextureCommit.finish<String>(null,{ fail("not prepared") },{ throw fault })
        })
    }
}
