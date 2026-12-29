package com.androidmocks.app

import com.androidmocks.app.SaveCopyImeRequest.Decision
import org.junit.Assert.assertEquals
import org.junit.Test

class SaveCopyImeRequestTest {
    private fun SaveCopyImeRequest.frame(ms:Long,owns:Boolean=true,served:Boolean=true,visible:Boolean=false)=
        nextFrame(ms*1_000_000L,owns,served,visible)

    @Test fun requestsOnceOnlyAfterTheServedEditorRemainsHidden() {
        val request=SaveCopyImeRequest()
        assertEquals(Decision.WAIT,request.frame(0,served=false))
        assertEquals(Decision.WAIT,request.frame(100))
        assertEquals(Decision.WAIT,request.frame(1099))
        assertEquals(Decision.SHOW,request.frame(1100))
        assertEquals(Decision.DONE,request.frame(1200))
    }

    @Test fun normalVisibilityNeverReopensAKeyboard() {
        val request=SaveCopyImeRequest()
        assertEquals(Decision.WAIT,request.frame(0))
        assertEquals(Decision.DONE,request.frame(700,visible=true))
        assertEquals(Decision.DONE,request.frame(1300))
    }

    @Test fun aDismissedOrReplacedWindowCannotShowItsIme() {
        val outgoing=SaveCopyImeRequest()
        assertEquals(Decision.WAIT,outgoing.frame(0))
        assertEquals(Decision.DONE,outgoing.frame(1000,owns=false))
        assertEquals(Decision.DONE,outgoing.frame(1300))
        val incoming=SaveCopyImeRequest()
        assertEquals(Decision.WAIT,incoming.frame(1300))
        assertEquals(Decision.SHOW,incoming.frame(2300))
    }

    @Test fun lostInputConnectionResetsGraceAndCannotOutliveTheBudget() {
        val request=SaveCopyImeRequest()
        assertEquals(Decision.WAIT,request.frame(0))
        assertEquals(Decision.WAIT,request.frame(800,served=false))
        assertEquals(Decision.WAIT,request.frame(1100))
        assertEquals(Decision.DONE,request.frame(2000))
        assertEquals(Decision.DONE,request.frame(2300))
    }
}
