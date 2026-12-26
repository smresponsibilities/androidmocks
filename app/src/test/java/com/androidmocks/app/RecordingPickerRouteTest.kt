package com.androidmocks.app

import org.junit.Assert.*
import org.junit.Test

class RecordingPickerRouteTest {
    private val original=ProjectDocument.empty("original")

    @Test fun retainedLaunchCanWaitForOriginalEditorAndConsumeOnlyOnce() {
        val route=RecordingPickerRoute<String>()
        val attempt=checkNotNull(route.begin(original))
        assertNull(route.begin(original))
        assertTrue(route.result(attempt,"selected"))
        assertFalse(route.result(attempt,"duplicate"))
        assertNull(route.resolve(null,loading=true,busy=false))
        assertEquals(RecordingPickerRoute.Delivery.Open(original.projectId,"selected"),route.resolve(original,false,false))
        assertFalse(route.unresolved)
        assertNull(route.resolve(original,false,false))
    }

    @Test fun staleAndColdResultsCannotClaimAFreshLaunchInTheSameProject() {
        val old=RecordingPickerRoute<String>()
        val attempt=checkNotNull(old.begin(original))
        val record=RecordingPickerRoute.restorableKeys(listOf("content://untrusted/video"),attempt.key)
        assertEquals(listOf(attempt.key),record)
        val cold=RecordingPickerRoute<String>()
        val fresh=checkNotNull(cold.begin(original))
        assertNotEquals(attempt.key,fresh.key)
        assertFalse(cold.result(attempt,"old"))
        assertTrue(cold.result(fresh,"fresh"))
        assertEquals(RecordingPickerRoute.Delivery.Open(original.projectId,"fresh"),cold.resolve(original,false,false))
    }

    @Test fun originalScopeAndCancellationAreCheckedBeforeDecode() {
        val route=RecordingPickerRoute<String>()
        assertNull(route.begin(null))
        assertTrue(route.result(checkNotNull(route.begin(original)),null))
        assertFalse(route.unresolved)
        assertTrue(route.result(checkNotNull(route.begin(original)),"selection"))
        assertEquals(RecordingPickerRoute.Delivery.RetiredProject,route.resolve(ProjectDocument.empty("different"),false,false))
        assertTrue(route.result(checkNotNull(route.begin(original)),"selection"))
        val changed=original.edit(screenMedia=ProjectMedia("a".repeat(64),"image/png",2,2,12))
        assertEquals(RecordingPickerRoute.Delivery.RetiredProject,route.resolve(changed,false,false))
        assertTrue(route.result(checkNotNull(route.begin(original)),"selection"))
        assertEquals(RecordingPickerRoute.Delivery.Busy,route.resolve(original,false,true))
        assertFalse(route.unresolved)
    }
}
