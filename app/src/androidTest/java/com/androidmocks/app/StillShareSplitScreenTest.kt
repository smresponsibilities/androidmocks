package com.androidmocks.app

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Point
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StillShareSplitScreenTest {
    @Suppress("DEPRECATION")
    @Test fun splitTaskFocusLossRevokesReadyShareWithoutReplayingIt() {
        assertTrue("Launch-adjacent from fullscreen requires API 32+",Build.VERSION.SDK_INT>=Build.VERSION_CODES.S_V2)
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val app=context.applicationContext as StudioApplication
        val id="test-adjacent-share-"+UUID.randomUUID()
        val nonce=UUID.randomUUID().toString()
        val holderField=MainActivity::class.java.getDeclaredField("exportHolder").apply { isAccessible=true }
        val topResumed=MainActivity::class.java.getDeclaredField("topResumed").apply { isAccessible=true }
        val calls=CopyOnWriteArrayList<Intent>()
        val monitor=object:Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent:Intent):Instrumentation.ActivityResult? {
                if(intent.action!=Intent.ACTION_CHOOSER) return null
                calls.add(intent)
                // Observe the real platform request; select no recipient or other app.
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED,null)
            }
        }
        var adjacent:ShareAdjacentProbeActivity?=null
        val callbacks=object:Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity:Activity,savedInstanceState:Bundle?) {
                if(activity is ShareAdjacentProbeActivity && activity.intent.getStringExtra("nonce")==nonce) adjacent=activity
            }
            override fun onActivityDestroyed(activity:Activity) { if(adjacent===activity) adjacent=null }
            override fun onActivityStarted(activity:Activity)=Unit
            override fun onActivityResumed(activity:Activity)=Unit
            override fun onActivityPaused(activity:Activity)=Unit
            override fun onActivityStopped(activity:Activity)=Unit
            override fun onActivitySaveInstanceState(activity:Activity,outState:Bundle)=Unit
        }
        val preSplit=app.stillShares.prepare(StillFormat.PNG,png(Color.GREEN))
        val abandoned=app.stillShares.prepare(StillFormat.PNG,png(Color.RED))
        val expected=png(Color.BLUE)
        val fresh=app.stillShares.prepare(StillFormat.PNG,expected)
        instrumentation.addMonitor(monitor)
        app.registerActivityLifecycleCallbacks(callbacks)
        try {
            ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java)
                .putExtra("studio_test_project",id)).use { scenario ->
                await(scenario,"Studio never became the focused fullscreen source") {
                    it.activeDocument?.projectId==id && !it.isInMultiWindowMode && it.hasWindowFocus()
                }
                scenario.onActivity { studio ->
                    val holder=holderField.get(studio) as StillExportRetainer
                    val token=holder.beginAlternate(checkNotNull(studio.activeDocument),"fullscreen.png",StillFormat.PNG,StillDestination.SHARE,
                        directShareMultiWindow=studio.isInMultiWindowMode)
                    assertTrue(holder.session.captured(token))
                    assertTrue(holder.session.readyShare(token,preSplit))
                    // Arm a real private copy without posting its launch notification,
                    // then enter two-task Android split-screen with the request pending.
                    studio.startActivity(Intent(studio,ShareAdjacentProbeActivity::class.java)
                        .putExtra("nonce",nonce)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                            Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT))
                }
                fun split(studio:MainActivity, other:ShareAdjacentProbeActivity):Boolean {
                    val first=visibleBounds(studio.window.decorView)
                    val second=visibleBounds(other.window.decorView)
                    return studio.taskId!=other.taskId && studio.isInMultiWindowMode && other.isInMultiWindowMode &&
                        studio.lifecycle.currentState==Lifecycle.State.RESUMED && other.resumedForTest &&
                        first.width()>0 && first.height()>0 && second.width()>0 && second.height()>0 &&
                        !Rect.intersects(first,second)
                }
                // Archived Android 36 executions first reported valid panes and then
                // relaunched both Activities with the final split configuration. Do not
                // pin the test to transient instances or move the pointer in that interval.
                data class PanePair(val studio:MainActivity,val other:ShareAdjacentProbeActivity,
                    val studioRect:Rect,val otherRect:Rect)
                var previous:PanePair?=null
                var steadySince=0L
                await(scenario,"Android never settled into two stable resumed split-screen tasks") { studio ->
                    val other=adjacent
                    val pair=if(other!=null && split(studio,other) && other.topResumedForTest &&
                        !topResumed.getBoolean(studio) && other.hasWindowFocus() && studio.activeDocument?.projectId==id)
                        PanePair(studio,other,visibleBounds(studio.window.decorView),visibleBounds(other.window.decorView))
                        else null
                    val now=SystemClock.elapsedRealtime()
                    if(pair!=previous) {
                        previous=pair
                        steadySince=now
                    }
                    pair!=null && now-steadySince>=2_250L
                }
                assertTrue("Entering split-screen must retire the old full-window copy",!preSplit.file.exists())
                assertTrue("Changing window modes must not launch the previous Share",calls.isEmpty())
                lateinit var boundStudio:MainActivity
                lateinit var boundOther:ShareAdjacentProbeActivity
                lateinit var studioProbe:View
                var studioClicks=0
                val proof=JSONObject()
                fun bounds(view:View):JSONArray=visibleBounds(view).let { r ->
                    JSONArray(listOf(r.left,r.top,r.right,r.bottom))
                }
                scenario.onActivity { studio ->
                    boundStudio=studio
                    boundOther=checkNotNull(adjacent)
                    studioProbe=View(studio).apply { setOnClickListener { studioClicks++ } }
                    // This little test-only touch target belongs to the same actual
                    // Studio window; touching it cannot edit the scene behind it.
                    studio.addContentView(studioProbe,FrameLayout.LayoutParams(64,64,Gravity.CENTER))
                }
                instrumentation.waitForIdleSync()
                // Android may consume the first touch in an inactive pane for
                // task focus itself. Require actual top/window focus, not a
                // synthetic click receipt; neither pane may fire extra clicks.
                fun focusStudio(expectedClicks:Int) {
                    lateinit var point:Point
                    scenario.onActivity { studio ->
                        assertSame(boundStudio,studio)
                        assertSame(boundOther,adjacent)
                        assertTrue(split(studio,boundOther))
                        point=tapPoint(studioProbe,visibleBounds(studio.window.decorView))
                    }
                    tap(instrumentation,point)
                    await(scenario,"Real tap did not give the original split task focus") {
                        it===boundStudio && adjacent===boundOther && split(it,boundOther) &&
                            topResumed.getBoolean(it) && !boundOther.topResumedForTest &&
                            it.hasWindowFocus() && !boundOther.hasWindowFocus() && studioClicks<=expectedClicks
                    }
                }
                focusStudio(1)
                lateinit var holder:StillExportRetainer
                lateinit var otherTouch:Point
                scenario.onActivity { studio ->
                    assertEquals(id,studio.activeDocument?.projectId)
                    holder=holderField.get(studio) as StillExportRetainer
                    val token=holder.beginAlternate(checkNotNull(studio.activeDocument),"mockup.png",StillFormat.PNG,StillDestination.SHARE,
                        directShareMultiWindow=studio.isInMultiWindowMode)
                    assertTrue(holder.session.captured(token))
                    assertTrue(holder.session.readyShare(token,abandoned))
                    assertEquals(StillExportSession.Stage.READY,holder.session.stage)
                    // Hold the main-thread notification at the exact handoff
                    // boundary until Android's real competing task takes focus.
                    otherTouch=tapPoint(boundOther.probe,visibleBounds(boundOther.window.decorView))
                }
                tap(instrumentation,otherTouch)
                await(scenario,"Competing task did not revoke the ready Share while both tasks stayed resumed") {
                    it===boundStudio && adjacent===boundOther && split(it,boundOther) &&
                        !topResumed.getBoolean(it) && boundOther.topResumedForTest &&
                        !it.hasWindowFocus() && boundOther.hasWindowFocus() && boundOther.probeClicks<=1 &&
                        holder.session.stage==StillExportSession.Stage.IDLE &&
                        holder.message==R.string.still_share_focus_required && !abandoned.file.exists()
                }
                assertTrue("Nothing may reach the Sharesheet in the inactive pane",calls.isEmpty())
                val afterLoss=calls.size
                scenario.onActivity { studio ->
                    assertTrue(split(studio,boundOther))
                    proof.put("studioTask",studio.taskId).put("adjacentTask",boundOther.taskId)
                        .put("studioBounds",bounds(studio.window.decorView))
                        .put("adjacentBounds",bounds(boundOther.window.decorView))
                        .put("bothResumedOnLoss",studio.lifecycle.currentState==Lifecycle.State.RESUMED && boundOther.resumedForTest)
                        .put("inactiveCopyRemoved",!abandoned.file.exists())
                }
                focusStudio(2)
                instrumentation.waitForIdleSync()
                assertTrue("The original action must not replay on refocus",calls.isEmpty())
                val afterRefocus=calls.size
                scenario.onActivity { studio ->
                    assertEquals(id,studio.activeDocument?.projectId)
                    val token=holder.beginAlternate(checkNotNull(studio.activeDocument),"mockup.png",StillFormat.PNG,StillDestination.SHARE,
                        directShareMultiWindow=studio.isInMultiWindowMode)
                    assertTrue(holder.session.captured(token))
                    assertTrue(holder.session.readyShare(token,fresh))
                    holder.changed() // Actual Studio recomposition drives launchReadyExport.
                }
                await(scenario,"A new exact source-project Share did not reach the actual chooser boundary") {
                    calls.size==1 && holder.session.stage==StillExportSession.Stage.IDLE
                }
                val chooser=calls.single()
                val send=checkNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
                val uri=checkNotNull(send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
                assertEquals(Intent.ACTION_SEND,send.action)
                assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION,send.flags)
                assertEquals("${context.packageName}.still-shares",uri.authority)
                assertEquals(fresh.file.name,uri.lastPathSegment)
                val read=checkNotNull(context.contentResolver.openInputStream(uri)).use { it.readBytes() }
                assertArrayEquals(expected,read)
                proof.put("chooserCounts",JSONArray(listOf(afterLoss,afterRefocus,calls.size)))
                    .put("sameProject",true).put("preSplitCopyRemoved",!preSplit.file.exists())
                    .put("abandonedSha256",digest(png(Color.RED))).put("expectedSha256",digest(expected))
                    .put("readbackSha256",digest(read)).put("bytes",read.size)
                File(context.cacheDir,"split-screen-share-receipt.json").writeText(proof.toString())
            }
        } finally {
            instrumentation.runOnMainSync { adjacent?.finishAndRemoveTask() }
            app.unregisterActivityLifecycleCallbacks(callbacks)
            instrumentation.removeMonitor(monitor)
            preSplit.discard()
            abandoned.discard()
            fresh.discard()
            app.projectStore.delete(id).get(15,TimeUnit.SECONDS)
        }
    }

    private fun await(scenario:ActivityScenario<MainActivity>,message:String,test:(MainActivity)->Boolean) {
        val deadline=SystemClock.elapsedRealtime()+20_000L
        do {
            var accepted=false
            scenario.onActivity { accepted=test(it) }
            if(accepted) return
            SystemClock.sleep(40L)
        } while(SystemClock.elapsedRealtime()<deadline)
        fail(message)
    }

    private fun visibleBounds(view:View):Rect {
        val at=IntArray(2).also(view::getLocationOnScreen)
        return Rect(at[0],at[1],at[0]+view.width,at[1]+view.height)
    }

    private fun tapPoint(view:View,pane:Rect):Point {
        val bounds=visibleBounds(view)
        assertTrue(bounds.height()>0 && bounds.width()>0 && pane.contains(bounds))
        return Point(bounds.centerX(),bounds.centerY())
    }

    private fun tap(instrumentation:Instrumentation,point:Point) {
        val down=SystemClock.uptimeMillis()
        for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)) {
            val event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,point.x.toFloat(),point.y.toFloat(),0)
            try {
                event.source=InputDevice.SOURCE_TOUCHSCREEN
                assertTrue("UiAutomation could not deliver a physical-style tap",instrumentation.uiAutomation.injectInputEvent(event,true))
            } finally { event.recycle() }
        }
    }

    private fun digest(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun png(color:Int):ByteArray {
        val bitmap=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888)
        return try {
            bitmap.eraseColor(color)
            ByteArrayOutputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
                it.toByteArray()
            }
        } finally { bitmap.recycle() }
    }
}
