package com.androidmocks.app

import org.junit.Assert.*
import org.junit.Test

class ProjectDialogDismissalTest {
    @Test fun oneOwnedCancelClosesBeforeItReleasesKeyboard() {
        val order=mutableListOf<String>()
        var open=true
        val cancel={
            finishProjectDialogDismissal(
                request={
                    canCloseProjectDialog(open,false,9,9).also { accepted ->
                        if(accepted) { open=false; order+="closed" }
                    }
                },
                releaseInput={ assertFalse(open); order+="input released" },
            )
        }
        assertTrue(cancel())
        assertFalse(cancel())
        assertEquals(listOf("closed","input released"),order)
    }

    @Test fun staleOrBusyDismissalCannotReleaseAnyKeyboard() {
        for((open,busy,current,requested) in listOf(
            listOf(0L,0L,9L,9L),listOf(1L,1L,9L,9L),listOf(1L,0L,10L,9L))) {
            assertFalse(finishProjectDialogDismissal(
                { canCloseProjectDialog(open==1L,busy==1L,current,requested) },
                { fail("A rejected dialog must not modify input focus") },
            ))
        }
    }
}
