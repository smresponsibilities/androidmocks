package com.androidmocks.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real AndroidX request-code/Android Bundle round trip. No external app or owner media. */
@RunWith(AndroidJUnit4::class)
class ScreenshotRegistryContractTest {
    @Test fun restoredAndFreshPhotoResultsAreDispatchedToTheirOwnKey() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val document=ProjectDocument.empty("synthetic")
            val owner=ProjectEditorSession(document.projectId,0)
            val old=ScreenshotPickerSession()
            val abandoned=checkNotNull(old.begin(owner,document))
            val before=ProbeRegistry()
            val oldLauncher=before.register(abandoned.key,ActivityResultContracts.PickVisualMedia()) {
                error("Retired Activity must not receive this URI")
            }
            oldLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            val oldCode=before.requestCode
            val state=Bundle().apply { before.onSaveInstanceState(this) }
            val after=ProbeRegistry()
            after.onRestoreInstanceState(state)
            val retired=mutableListOf<Uri?>()
            val accepted=mutableListOf<Uri?>()
            val oldReader=after.register(abandoned.key,ActivityResultContracts.PickVisualMedia()) { retired.add(it) }
            val newSession=ScreenshotPickerSession()
            val next=checkNotNull(newSession.begin(owner,document))
            val newLauncher=after.register(next.key,ActivityResultContracts.PickVisualMedia()) { accepted.add(it) }
            newLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            val newCode=after.requestCode
            assertNotEquals(oldCode,newCode)
            val fromOld=Uri.parse("content://fixture/retired")
            val fromNew=Uri.parse("content://fixture/current")
            assertTrue(after.dispatchResult(oldCode,Activity.RESULT_OK,Intent().setData(fromOld)))
            assertTrue(accepted.isEmpty())
            assertTrue(after.dispatchResult(newCode,Activity.RESULT_OK,Intent().setData(fromNew)))
            assertEquals(listOf(fromOld),retired)
            assertEquals(listOf(fromNew),accepted)
            oldReader.unregister()
            newLauncher.unregister()
            oldLauncher.unregister()
        }
    }

    private class ProbeRegistry : ActivityResultRegistry() {
        var requestCode=0
            private set
        override fun <I,O> onLaunch(requestCode:Int,contract:ActivityResultContract<I,O>,input:I,options:ActivityOptionsCompat?) {
            this.requestCode=requestCode
        }
    }
}
