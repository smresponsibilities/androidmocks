package com.androidmocks.app

import com.androidmocks.app.ScreenshotPickerSession.Outcome
import org.junit.Assert.*
import org.junit.Test

class ScreenshotPickerSessionTest {
    private val original=ProjectDocument.empty("source")
    private val writer=ProjectEditorSession("source",0)
    private val changedImage=ProjectMedia("b".repeat(64),"image/png",320,640,1_024)

    @Test fun delayedResultCannotSelectMediaForADifferentProjectOrReopenedSameName() {
        val other=ProjectDocument.empty("other")
        val otherWriter=ProjectEditorSession("other",0)
        val state=ScreenshotPickerSession()
        val first=requireNotNull(state.begin(writer,original))
        assertNull(state.begin(otherWriter,other))
        assertEquals(Outcome.REJECTED,state.accept(first,otherWriter,other,"content",false))
        val reopened=ProjectEditorSession("source",0)
        val second=requireNotNull(state.begin(writer,original))
        assertEquals(Outcome.REJECTED,state.accept(second,reopened,original,"content",false))
        assertFalse(state.finish(second,reopened,original))
        assertNull(state.waitingKey)
    }

    @Test fun aDestroyedActivityResultCannotBeReinterpretedAsANewerLaunch() {
        val old=ScreenshotPickerSession()
        val abandoned=requireNotNull(old.begin(writer,original))
        val keys=ScreenshotPickerSession.restorableKeys(listOf("content://private/photo",abandoned.key),abandoned.key)
        assertEquals(listOf(abandoned.key),keys)
        old.invalidate()
        val next=ScreenshotPickerSession()
        val reopened=ProjectEditorSession("source",0)
        val fresh=requireNotNull(next.begin(reopened,original))
        assertNotEquals(abandoned.key,fresh.key)
        assertEquals(Outcome.UNKNOWN,next.accept(abandoned,reopened,original,"content",false))
        assertEquals(fresh.key,next.waitingKey)
        assertEquals(Outcome.DECODE,next.accept(fresh,reopened,original,"content",false))
        assertTrue(next.finish(fresh,reopened,original))
    }

    @Test fun badSchemeDoesNotReproduceSynchronousImportCrashAndCancelDoesNotDecode() {
        val state=ScreenshotPickerSession()
        for (scheme in listOf("file","https","android.resource","")) {
            val attempt=requireNotNull(state.begin(writer,original))
            assertEquals(Outcome.REJECTED,state.accept(attempt,writer,original,scheme,false))
            assertFalse(state.finish(attempt,writer,original))
        }
        val blocked=requireNotNull(state.begin(writer,original))
        assertEquals(Outcome.REJECTED,state.accept(blocked,writer,original,"content",true))
        val cancelled=requireNotNull(state.begin(writer,original))
        assertEquals(Outcome.CANCELLED,state.accept(cancelled,writer,original,null,false))
        assertNull(state.waitingKey)
    }

    @Test fun delayedDecodeCannotReplaceAMoreRecentImageOrCompleteTwice() {
        val state=ScreenshotPickerSession()
        val attempt=requireNotNull(state.begin(writer,original))
        assertEquals(Outcome.DECODE,state.accept(attempt,writer,original,"content",false))
        assertNull(state.begin(writer,original))
        assertEquals(Outcome.UNKNOWN,state.accept(attempt,writer,original,"content",false))
        assertFalse(state.finish(attempt,writer,original.edit(screenMedia=changedImage)))
        val next=requireNotNull(state.begin(writer,original))
        assertFalse(state.finish(attempt,writer,original))
        assertEquals(Outcome.DECODE,state.accept(next,writer,original,"content",false))
        // Non-image scene edits do not switch the destination.
        assertTrue(state.finish(next,writer,original.edit(screenFit="COVER")))
        assertFalse(state.finish(next,writer,original))
    }

    @Test fun failedLaunchAndRotationKeepOnlyBoundedOpaqueKeysWithoutResumingWork() {
        val state=ScreenshotPickerSession()
        val attempts=List(10) {
            requireNotNull(state.begin(writer,original)).also(state::failLaunch)
        }
        val current=requireNotNull(state.begin(writer,original))
        assertNull(state.begin(writer,original))
        val restored=ScreenshotPickerSession.restorableKeys(attempts.map { it.key },current.key)
        assertEquals(8,restored.size)
        assertEquals(current.key,restored.last())
        assertEquals(restored,restored.distinct())
        state.invalidate()
        assertNull(state.waitingKey)
        assertFalse(state.finish(current,writer,original))
    }
}
