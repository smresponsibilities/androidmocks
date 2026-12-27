package com.androidmocks.app

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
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
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Real AndroidX request-code and result-state routing; no document provider or owner files. */
@RunWith(AndroidJUnit4::class)
class StillFilesRegistryTest {
    private val source="original-project"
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
                assertNull(holder.takeDocument("different",false))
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
        for(destination in listOf(StillDestination.DOCUMENT,StillDestination.SHARE)) for(same in listOf(true,false)) {
            val suffix=UUID.randomUUID().toString()
            val origin="test-origin-$suffix"
            val other="test-other-$suffix"
            val blockerId="test-hold-$suffix"
            val target=if(same) origin else other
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
                    if(!same && activity is MainActivity && activity.intent.getStringExtra("studio_test_project")==origin)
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
                    scenario.onActivity { original ->
                        retained=holder(original)
                        original.lifecycle.addObserver(LifecycleEventObserver { _,event ->
                            if(event==Lifecycle.Event.ON_PAUSE && !staged) {
                                val token=retained.beginAlternate(origin,"mockup.png",StillFormat.PNG,destination)
                                assertTrue(retained.session.captured(token))
                                if(copy!=null) assertTrue(retained.session.readyShare(token,copy))
                                else assertTrue(retained.session.ready(token,png))
                                staged=true
                            }
                        })
                    }
                    store.enqueueSave(blocker.editorSession,edit) { result ->
                        result.getOrThrow()
                        entered.countDown()
                        release.await(30,TimeUnit.SECONDS)
                    }
                    val flush=store.flush(blockerId)
                    try {
                        assertTrue("Project restore lane was not held",entered.await(10,TimeUnit.SECONDS))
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
                    if(same) {
                        val action=if(destination==StillDestination.DOCUMENT) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_CHOOSER
                        assertEquals(listOf(action),calls.toList())
                    } else {
                        assertTrue("A different restored project must not hand off the old still",calls.isEmpty())
                        scenario.onActivity { assertEquals(R.string.still_original_project,retained.message) }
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

    private fun prepared(value: Byte): Pair<StillExportSession,StillFilesRequest> {
        val session=StillExportSession()
        val token=session.begin("mockup.png",sourceProjectId=source)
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
