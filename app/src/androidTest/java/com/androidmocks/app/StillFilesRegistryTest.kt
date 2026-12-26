package com.androidmocks.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real AndroidX request-code and result-state routing; no document provider or owner files. */
@RunWith(AndroidJUnit4::class)
class StillFilesRegistryTest {
    @Test fun delayedRetiredSelectionCannotClaimTheNewSameFormatBytes() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val before=ProbeRegistry()
            val (_,old)=prepared(1)
            val oldLauncher=before.register(old.key,ActivityResultContracts.CreateDocument(old.format.mimeType)) {
                error("Old Activity should not receive the retired destination")
            }
            oldLauncher.launch(old.name)
            val oldCode=before.code
            val saved=Bundle().apply { before.onSaveInstanceState(this) }
            val after=ProbeRegistry()
            after.onRestoreInstanceState(saved)
            val (session,fresh)=prepared(2)
            val newTargets=mutableListOf<Uri>()
            val freshLauncher=after.register(fresh.key,ActivityResultContracts.CreateDocument(fresh.format.mimeType)) { uri ->
                newTargets.add(checkNotNull(uri))
                assertArrayEquals(byteArrayOf(2),session.documentBytes(fresh))
            }
            freshLauncher.launch(fresh.name)
            val newCode=after.code
            assertNotEquals(oldCode,newCode)
            val oldDestination=Uri.parse("content://fixture/old")
            val newDestination=Uri.parse("content://fixture/new")
            assertTrue(after.dispatchResult(oldCode,Activity.RESULT_OK,Intent().setData(oldDestination)))
            assertTrue(newTargets.isEmpty())
            val retired=mutableListOf<Uri?>()
            val retire=after.register(old.key,ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
                retired.add(uri)
                assertNull(session.documentBytes(old))
            }
            assertEquals(listOf(oldDestination),retired)
            assertTrue(session.ownsDocument(fresh))
            assertTrue(after.dispatchResult(newCode,Activity.RESULT_OK,Intent().setData(newDestination)))
            assertEquals(listOf(newDestination),newTargets)
            retire.unregister(); freshLauncher.unregister(); oldLauncher.unregister()
        }
    }

    private fun prepared(value: Byte): Pair<StillExportSession,StillFilesRequest> {
        val session=StillExportSession()
        val token=session.begin("mockup.png")
        check(session.captured(token))
        check(session.ready(token,byteArrayOf(value)))
        return session to checkNotNull(session.launchPicker())
    }

    private class ProbeRegistry : ActivityResultRegistry() {
        var code=0
            private set
        override fun <I,O> onLaunch(requestCode:Int,contract:ActivityResultContract<I,O>,input:I,options:ActivityOptionsCompat?) {
            code=requestCode
        }
    }
}
