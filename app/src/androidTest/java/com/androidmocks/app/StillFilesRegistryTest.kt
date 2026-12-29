package com.androidmocks.app

import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.widget.TextView
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Real AndroidX request-code and result-state routing; no document provider or owner files. */
@RunWith(AndroidJUnit4::class)
class StillFilesRegistryTest {
    private val source=ProjectDocument.empty("original-project")
    private enum class Reopen { SAME, DIFFERENT_PROJECT, EDITED_SAME_NAME }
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
                assertArrayEquals(byteArrayOf(2),session.documentBytes(fresh,source,false))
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
                assertNull(session.documentBytes(old,source,false))
            }
            assertEquals(listOf(oldDestination),retired)
            assertTrue(session.ownsDocument(fresh))
            assertTrue(after.dispatchResult(newCode,Activity.RESULT_OK,Intent().setData(newDestination)))
            assertEquals(listOf(newDestination),newTargets)
            retire.unregister(); freshLauncher.unregister(); oldLauncher.unregister()
        }
    }

    @Test fun earlyReturnedFilesGrantWaitsAndCannotPublishIntoAnotherStudio() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val holder=StillExportRetainer()
            try {
                fun prepare(value:Byte):StillFilesRequest {
                    val token=holder.beginAlternate(source,"mockup.png",StillFormat.PNG,StillDestination.DOCUMENT)
                    assertTrue(holder.session.captured(token))
                    assertTrue(holder.session.ready(token,byteArrayOf(value)))
                    return checkNotNull(holder.session.launchPicker(source,false))
                }
                val first=prepare(1)
                val uri=Uri.parse("content://fixture/owned")
                assertTrue(holder.holdDocument(first,uri))
                assertFalse(holder.holdDocument(first,Uri.parse("content://fixture/second")))
                assertNull(holder.takeDocument(source,true))
                assertNull(holder.takeDocument(ProjectDocument.empty("different"),false))
                holder.retireAlternate()
                assertNull(holder.takeDocument(source,false))
                val fresh=prepare(2)
                assertFalse(holder.holdDocument(first,uri))
                val accepted=Uri.parse("content://fixture/fresh")
                assertTrue(holder.holdDocument(fresh,accepted))
                assertNull(holder.takeDocument(null,true))
                val grant=checkNotNull(holder.takeDocument(source,false))
                assertSame(fresh,grant.first)
                assertEquals(accepted,grant.second)
                assertArrayEquals(byteArrayOf(2),grant.third)
                assertNull(holder.takeDocument(source,false))
            } finally { holder.dispose() }
        }
    }

    @Suppress("DEPRECATION")
    @Test fun recreatedStudioBlocksFilesAndShareUntilTheBoundProjectActuallyLoads() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val app=context.applicationContext as StudioApplication
        val store=app.projectStore
        val field=MainActivity::class.java.getDeclaredField("exportHolder").apply { isAccessible=true }
        fun holder(activity:MainActivity)=field.get(activity) as StillExportRetainer
        fun await(scenario:ActivityScenario<MainActivity>,message:String,predicate:(MainActivity)->Boolean) {
            val deadline=SystemClock.elapsedRealtime()+20_000L
            do {
                var ready=false
                scenario.onActivity { ready=predicate(it) }
                if(ready) return
                SystemClock.sleep(40)
            } while(SystemClock.elapsedRealtime()<deadline)
            fail(message)
        }
        val png=byteArrayOf(1,2,3,4) // transport only; no consumer app may open it.
        for(destination in listOf(StillDestination.DOCUMENT,StillDestination.SHARE)) for(reopen in Reopen.entries) {
            val suffix=UUID.randomUUID().toString()
            val origin="test-origin-$suffix"
            val other="test-other-$suffix"
            val blockerId="test-hold-$suffix"
            val target=if(reopen==Reopen.DIFFERENT_PROJECT) other else origin
            val blocker=store.open(ProjectOpenRequest.DebugFixture(blockerId)).get(15,TimeUnit.SECONDS)
            val edit=checkNotNull(blocker.editorSession.edit(blocker.document) { it.edit(screenFit=ScreenFit.COVER.name) })
            val copy=if(destination==StillDestination.SHARE) app.stillShares.prepare(StillFormat.PNG,png) else null
            val calls=CopyOnWriteArrayList<String>()
            val entered=CountDownLatch(1)
            val release=CountDownLatch(1)
            val monitor=object:Instrumentation.ActivityMonitor() {
                override fun onStartActivity(intent:Intent):Instrumentation.ActivityResult? {
                    val action=intent.action
                    if(action!=Intent.ACTION_CHOOSER && action!=Intent.ACTION_CREATE_DOCUMENT) return null
                    calls.add(checkNotNull(action))
                    // Exercise the real Android launch; select no recipient or URI.
                    return Instrumentation.ActivityResult(Activity.RESULT_CANCELED,null)
                }
            }
            val change=object:Application.ActivityLifecycleCallbacks {
                override fun onActivitySaveInstanceState(activity:Activity,outState:Bundle) {
                    if(reopen==Reopen.DIFFERENT_PROJECT && activity is MainActivity &&
                        activity.intent.getStringExtra("studio_test_project")==origin)
                        outState.putString("studio.projectId",other)
                }
                override fun onActivityCreated(activity:Activity,state:Bundle?)=Unit
                override fun onActivityStarted(activity:Activity)=Unit
                override fun onActivityResumed(activity:Activity)=Unit
                override fun onActivityPaused(activity:Activity)=Unit
                override fun onActivityStopped(activity:Activity)=Unit
                override fun onActivityDestroyed(activity:Activity)=Unit
            }
            instrumentation.addMonitor(monitor)
            app.registerActivityLifecycleCallbacks(change)
            try {
                ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java)
                    .putExtra("studio_test_project",origin)).use { scenario ->
                    await(scenario,"Original project failed to open") { it.activeDocument?.projectId==origin }
                    var staged=false
                    lateinit var retained:StillExportRetainer
                    lateinit var captured:ProjectDocument
                    scenario.onActivity { original ->
                        captured=checkNotNull(original.activeDocument)
                        retained=holder(original)
                        original.lifecycle.addObserver(LifecycleEventObserver { _,event ->
                            if(event==Lifecycle.Event.ON_PAUSE && !staged) {
                                val token=retained.beginAlternate(checkNotNull(original.activeDocument),"mockup.png",StillFormat.PNG,destination)
                                assertTrue(retained.session.captured(token))
                                if(copy!=null) assertTrue(retained.session.readyShare(token,copy))
                                else assertTrue(retained.session.ready(token,png))
                                staged=true
                            }
                        })
                    }
                    val otherWriter=if(reopen==Reopen.EDITED_SAME_NAME)
                        store.open(ProjectOpenRequest.Existing(origin)).get(15,TimeUnit.SECONDS) else null
                    val edited=otherWriter?.let { active ->
                        checkNotNull(active.editorSession.edit(active.document) { it.edit(screenFit=ScreenFit.COVER.name) })
                    }
                    store.enqueueSave(blocker.editorSession,edit) { result ->
                        result.getOrThrow()
                        entered.countDown()
                        release.await(30,TimeUnit.SECONDS)
                    }
                    val flush=store.flush(blockerId)
                    try {
                        assertTrue("Project restore lane was not held",entered.await(10,TimeUnit.SECONDS))
                        if(otherWriter!=null) store.enqueueSave(otherWriter.editorSession,checkNotNull(edited))
                        scenario.recreate()
                        scenario.onActivity { recreated ->
                            assertTrue("The old Activity paused with a retained export",staged)
                            assertSame(retained,holder(recreated))
                            assertNull(recreated.activeDocument)
                            assertEquals(StillExportSession.Stage.READY,retained.session.stage)
                        }
                        assertTrue("No destination handoff while the project is unresolved",calls.isEmpty())
                    } finally { release.countDown() }
                    flush.get(15,TimeUnit.SECONDS).getOrThrow()
                    await(scenario,"The restored project did not resolve the export") {
                        it.activeDocument?.projectId==target && retained.session.stage==StillExportSession.Stage.IDLE
                    }
                    if(reopen==Reopen.SAME) {
                        scenario.onActivity { assertEquals(captured,it.activeDocument) }
                        val action=if(destination==StillDestination.DOCUMENT) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_CHOOSER
                        assertEquals(listOf(action),calls.toList())
                    } else {
                        assertTrue("A different restored scene must not hand off the old still",calls.isEmpty())
                        scenario.onActivity {
                            if(reopen==Reopen.EDITED_SAME_NAME) {
                                assertEquals(captured.projectId,it.activeDocument?.projectId)
                                assertEquals(edited,it.activeDocument)
                                assertNotEquals(captured,it.activeDocument)
                            }
                            assertEquals(R.string.still_original_project,retained.message)
                        }
                        if(copy!=null) await(scenario,"A retired private Share copy must be removed by the janitor") {
                            !copy.file.exists()
                        }
                    }
                }
            } finally {
                release.countDown()
                app.unregisterActivityLifecycleCallbacks(change)
                instrumentation.removeMonitor(monitor)
                copy?.discard()
                for(id in listOf(origin,other,blockerId)) store.delete(id).get(15,TimeUnit.SECONDS)
            }
        }
    }

    @Suppress("DEPRECATION")
    @Test fun directShareWaitsForTopResumedAndRevokedCopyCannotLaunch() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val app=context.applicationContext as StudioApplication
        val id="test-share-focus-"+UUID.randomUUID()
        val holderField=MainActivity::class.java.getDeclaredField("exportHolder").apply { isAccessible=true }
        val launch=MainActivity::class.java.getDeclaredMethod("launchReadyExport").apply { isAccessible=true }
        val calls=CopyOnWriteArrayList<Intent>()
        val monitor=object:Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent:Intent):Instrumentation.ActivityResult? {
                if(intent.action!=Intent.ACTION_CHOOSER) return null
                calls.add(intent)
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED,null)
            }
        }
        fun png(color:Int):ByteArray {
            val bitmap=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888)
            return try {
                bitmap.eraseColor(color)
                ByteArrayOutputStream().use {
                    assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
                    it.toByteArray()
                }
            } finally { bitmap.recycle() }
        }
        val old=app.stillShares.prepare(StillFormat.PNG,png(Color.RED))
        val expected=png(Color.BLUE)
        val fresh=app.stillShares.prepare(StillFormat.PNG,expected)
        instrumentation.addMonitor(monitor)
        try {
            ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java)
                .putExtra("studio_test_project",id)).use { scenario ->
                fun await(message:String,condition:(MainActivity)->Boolean) {
                    val deadline=SystemClock.elapsedRealtime()+20_000L
                    do {
                        var accepted=false
                        scenario.onActivity { accepted=condition(it) }
                        if(accepted) return
                        SystemClock.sleep(40L)
                    } while(SystemClock.elapsedRealtime()<deadline)
                    fail(message)
                }
                await("Studio source project did not open") {
                    it.activeDocument?.projectId==id && it.hasWindowFocus()
                }
                var modal:Dialog?=null
                fun stage(holder:StillExportRetainer,source:ProjectDocument,share:PreparedStillShare) {
                    val token=holder.beginAlternate(source,"mockup.png",StillFormat.PNG,StillDestination.SHARE)
                    assertTrue(holder.session.captured(token))
                    assertTrue(holder.session.readyShare(token,share))
                }
                try {
                    scenario.onActivity {
                        modal=Dialog(it).apply { setContentView(TextView(it).apply { text="Studio modal probe" }); show() }
                    }
                    await("Real Studio-owned modal never received window focus") {
                        !it.hasWindowFocus() && modal?.window?.decorView?.hasWindowFocus()==true
                    }
                    scenario.onActivity { activity ->
                        val holder=holderField.get(activity) as StillExportRetainer
                        assertEquals(Lifecycle.State.RESUMED,activity.lifecycle.currentState)
                        if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.Q) {
                            // Inject only the platform lifecycle edge; this test does not
                            // drive SystemUI to place a second task in split-screen.
                            activity.onTopResumedActivityChanged(false)
                            stage(holder,checkNotNull(activity.activeDocument),old)
                            launch.invoke(activity)
                            assertTrue("A resumed pane that is not top must not open a chooser",calls.isEmpty())
                            assertEquals(StillExportSession.Stage.READY,holder.session.stage)
                            // Exercise the exact transaction revocation used on a real
                            // split-screen focus loss, then regain Activity authority.
                            holder.revokeDirectShareFocus()
                            assertEquals(R.string.still_share_focus_required,holder.message)
                            activity.onTopResumedActivityChanged(true)
                            assertTrue("Refocus must not replay the revoked user action",calls.isEmpty())
                            assertEquals(StillExportSession.Stage.IDLE,holder.session.stage)
                        }
                        assertFalse("An app-owned modal must not be mistaken for another Activity",activity.hasWindowFocus())
                        stage(holder,checkNotNull(activity.activeDocument),fresh)
                        launch.invoke(activity)
                        assertEquals(1,calls.size)
                        assertEquals(StillExportSession.Stage.IDLE,holder.session.stage)
                        launch.invoke(activity)
                        assertEquals(1,calls.size)
                    }
                    val chooser=calls.single()
                    val send=checkNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
                    val uri=checkNotNull(send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
                    assertEquals(Intent.ACTION_SEND,send.action)
                    assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION,send.flags)
                    assertEquals("${context.packageName}.still-shares",uri.authority)
                    assertEquals(fresh.file.name,uri.lastPathSegment)
                    assertArrayEquals(expected,checkNotNull(context.contentResolver.openInputStream(uri)).use { it.readBytes() })
                    if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.Q)
                        await("Revoked private sharing copy still exists") { !old.file.exists() }
                } finally { scenario.onActivity { modal?.dismiss() } }
            }
        } finally {
            instrumentation.removeMonitor(monitor)
            old.discard()
            fresh.discard()
            app.projectStore.delete(id).get(15,TimeUnit.SECONDS)
        }
    }

    @Suppress("DEPRECATION")
    @Test fun stoppingStudioRetiresShareButKeepsExplicitFilesHandoff() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val app=context.applicationContext as StudioApplication
        val id="test-share-return-"+UUID.randomUUID()
        val holderField=MainActivity::class.java.getDeclaredField("exportHolder").apply { isAccessible=true }
        fun png(color:Int):ByteArray {
            val bitmap=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888)
            return try {
                bitmap.eraseColor(color)
                ByteArrayOutputStream().use {
                    assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
                    it.toByteArray()
                }
            } finally { bitmap.recycle() }
        }
        val abandoned=app.stillShares.prepare(StillFormat.PNG,png(Color.RED))
        val expected=png(Color.BLUE)
        val fresh=app.stillShares.prepare(StillFormat.PNG,expected)
        val calls=CopyOnWriteArrayList<Intent>()
        val monitor=object:Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent:Intent):Instrumentation.ActivityResult? {
                if(intent.action!=Intent.ACTION_CHOOSER && intent.action!=Intent.ACTION_CREATE_DOCUMENT) return null
                calls.add(intent)
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED,null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java)
                .putExtra("studio_test_project",id)).use { scenario ->
                fun await(message:String,condition:(MainActivity)->Boolean) {
                    val deadline=SystemClock.elapsedRealtime()+20_000L
                    do {
                        var accepted=false
                        scenario.onActivity { accepted=condition(it) }
                        if(accepted) return
                        SystemClock.sleep(40L)
                    } while(SystemClock.elapsedRealtime()<deadline)
                    fail(message)
                }
                await("Original Studio did not start") { it.activeDocument?.projectId==id && it.hasWindowFocus() }
                lateinit var holder:StillExportRetainer
                lateinit var original:MainActivity
                var oldToken=0L
                scenario.onActivity {
                    original=it
                    holder=holderField.get(it) as StillExportRetainer
                    oldToken=holder.beginAlternate(checkNotNull(it.activeDocument),"old.png",StillFormat.PNG,StillDestination.SHARE)
                    assertTrue(holder.session.captured(oldToken))
                    holder.changed()
                }
                // ActivityScenario's CREATED transition takes the real Android
                // stop path without destroying this Activity instance.
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.onActivity {
                    assertSame(original,it)
                    assertEquals(Lifecycle.State.CREATED,it.lifecycle.currentState)
                    assertFalse(it.isChangingConfigurations)
                    assertEquals(StillExportSession.Stage.ENCODING,holder.session.stage)
                    assertTrue("A real stop must revoke before a later worker result",holder.session.cancellationPending)
                    assertFalse("Late encoding must not restore chooser authority",holder.session.readyShare(oldToken,abandoned))
                    abandoned.discard()
                    holder.finish(oldToken,R.string.still_share_error)
                }
                await("The stopped Studio did not clean up its late Share copy") {
                    it===original && it.lifecycle.currentState==Lifecycle.State.CREATED &&
                        holder.session.stage==StillExportSession.Stage.IDLE &&
                        holder.message==R.string.still_share_focus_required && !abandoned.file.exists()
                }
                assertTrue("Backgrounded Studio cannot launch a chooser",calls.isEmpty())
                scenario.moveToState(Lifecycle.State.RESUMED)
                await("The exact original scene was not preserved after backgrounding") {
                    it===original && it.activeDocument?.projectId==id && it.hasWindowFocus()
                }
                assertTrue("Returning must not replay the previous Share",calls.isEmpty())
                scenario.onActivity {
                    val token=holder.beginAlternate(checkNotNull(it.activeDocument),"fresh.png",StillFormat.PNG,StillDestination.SHARE)
                    assertTrue(holder.session.captured(token))
                    assertTrue(holder.session.readyShare(token,fresh))
                    holder.changed()
                }
                await("Fresh user Share did not reach the chooser") {
                    calls.size==1 && holder.session.stage==StillExportSession.Stage.IDLE
                }
                val send=checkNotNull(calls[0].getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
                val uri=checkNotNull(send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
                assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION,send.flags)
                assertEquals(fresh.file.name,uri.lastPathSegment)
                assertArrayEquals(expected,checkNotNull(context.contentResolver.openInputStream(uri)).use { it.readBytes() })

                var filesToken=0L
                scenario.onActivity {
                    assertSame(original,it)
                    filesToken=holder.beginAlternate(checkNotNull(it.activeDocument),"files.png",StillFormat.PNG,StillDestination.DOCUMENT)
                    assertTrue(holder.session.captured(filesToken))
                }
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.onActivity {
                    assertSame(original,it)
                    assertTrue(holder.session.ready(filesToken,expected))
                    holder.changed()
                }
                instrumentation.waitForIdleSync()
                assertEquals(listOf(Intent.ACTION_CHOOSER),calls.map { it.action })
                scenario.moveToState(Lifecycle.State.RESUMED)
                await("Explicit save to Files should still resume and accept picker cancellation") {
                    it===original && it.activeDocument?.projectId==id &&
                        holder.session.stage==StillExportSession.Stage.IDLE && holder.message==R.string.still_files_cancelled
                }
                assertEquals(listOf(Intent.ACTION_CHOOSER,Intent.ACTION_CREATE_DOCUMENT),calls.map { it.action })
            }
        } finally {
            instrumentation.removeMonitor(monitor)
            abandoned.discard()
            fresh.discard()
            app.projectStore.delete(id).get(15,TimeUnit.SECONDS)
        }
    }

    private fun prepared(value: Byte): Pair<StillExportSession,StillFilesRequest> {
        val session=StillExportSession()
        val token=session.begin("mockup.png",source=source)
        check(session.captured(token))
        check(session.ready(token,byteArrayOf(value)))
        return session to checkNotNull(session.launchPicker(source,false))
    }

    private class ProbeRegistry : ActivityResultRegistry() {
        var code=0
            private set
        override fun <I,O> onLaunch(requestCode:Int,contract:ActivityResultContract<I,O>,input:I,options:ActivityOptionsCompat?) {
            code=requestCode
        }
    }
}
