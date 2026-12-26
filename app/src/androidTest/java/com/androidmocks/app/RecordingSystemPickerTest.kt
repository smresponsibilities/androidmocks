package com.androidmocks.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Actual application Activity, OS video picker and accessible Compose review.
 * Runs only on the isolated API 36 guest with one disposable synthetic video.
 */
@RunWith(AndroidJUnit4::class)
class RecordingSystemPickerTest {
    private val instrument=InstrumentationRegistry.getInstrumentation()
    private val context=instrument.targetContext
    private val ui get()=instrument.uiAutomation
    private val viewPickerPackages=Regex("com(\\.google)?\\.android\\.providers\\.media(\\.module)?")
    private val composePickerPackages=setOf("com.android.photopicker","com.google.android.photopicker")
    // AOSP Compose MediaGrid exposes the localized video content description,
    // not the legacy MediaProvider icon_thumbnail resource. This guest is en-US.
    private val videoDescription=Regex("Video taken on .+ with duration [0-9:]+")
    private fun isPicker(pkg:String)=pkg in composePickerPackages || viewPickerPackages.matches(pkg)
    private val studioPackage get()=context.packageName

    @Test fun heldVideoSelectionSurvivesRecreateAndOnlyReviewedFrameIsSaved() {
        if (Build.VERSION.SDK_INT<36) throw AssertionError("This gate requires an actual API 36+ picker")
        val evidence=File(context.cacheDir,"recording-picker-receipt.txt")
        if(evidence.exists()) check(evidence.delete())
        val id="test-video-picker-"+UUID.randomUUID()
        val store=ProjectStore.get(context)
        val resolver=context.contentResolver
        val previousFlags=ui.serviceInfo.flags
        val application=context.applicationContext as Application
        val creations=AtomicInteger()
        val steps=LinkedHashMap<String,Long>()
        val lifecycle=object:Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(a:Activity,state:Bundle?) {
                if(a is MainActivity && a.intent.getStringExtra("studio_test_project")==id) creations.incrementAndGet()
            }
            override fun onActivityStarted(a:Activity) = Unit
            override fun onActivityResumed(a:Activity) = Unit
            override fun onActivityPaused(a:Activity) = Unit
            override fun onActivityStopped(a:Activity) = Unit
            override fun onActivitySaveInstanceState(a:Activity,state:Bundle) = Unit
            override fun onActivityDestroyed(a:Activity) = Unit
        }
        val row=checkNotNull(resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME,"androidmocks-picker-${UUID.randomUUID()}.mp4")
                put(MediaStore.Video.Media.MIME_TYPE,"video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH,"Movies/AndroidMocksTest")
                put(MediaStore.Video.Media.IS_PENDING,1)
            }))
        application.registerActivityLifecycleCallbacks(lifecycle)
        try {
            checkNotNull(resolver.openOutputStream(row,"wt")).use { dest ->
                instrument.context.assets.open("recording-vfr.mp4").use { it.copyTo(dest) }
            }
            assertEquals(1,resolver.update(row,ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING,0) },null,null))
            ui.serviceInfo=ui.serviceInfo.apply {
                flags=previousFlags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            val launch=Intent(context,MainActivity::class.java).putExtra("studio_test_project",id)
            ActivityScenario.launch<MainActivity>(launch).use { scenario ->
                var authored:ProjectDocument?=null
                waitFor("Studio viewport",25_000) {
                    scenario.onActivity {
                        val doc=it.activeDocument
                        if(doc?.projectId==id && (it.studioViewport?.submittedFrameCount ?: 0L)>0L) authored=doc
                    }
                    authored!=null
                }
                assertNull(authored?.screenMedia)
                assertEquals(1,creations.get())
                // Use the actual, visible Studio control without a scroll or
                // a direct launcher call. The compact first-run path is the gate.
                val openedAt=pressStudio(R.string.recording_title)
                val initialVideo=awaitSystemVideo()
                steps["tapToPickerMs"]=SystemClock.elapsedRealtime()-openedAt
                val pickerOwner=checkNotNull(initialVideo.packageName?.toString())
                Log.i("AndroidMocksPickerProbe","verifiedPickerOwner=$pickerOwner")
                // Use Android's recreation, not ActivityScenario polling a destroyed
                // instance or a fabricated registry result while the OS picker owns focus.
                val recoveryAt=SystemClock.elapsedRealtime()
                scenario.onActivity { it.recreate() }
                waitFor("recreated Studio Activity",20_000) { creations.get()>=2 }
                assertEquals(2,creations.get())
                val selected=awaitSystemVideo()
                assertEquals(pickerOwner,selected.packageName?.toString())
                steps["recreateToPickerMs"]=SystemClock.elapsedRealtime()-recoveryAt
                Log.i("AndroidMocksPickerProbe","recreatedStudio=true samePickerOwner=true")
                val selectedAt=SystemClock.elapsedRealtime()
                assertTrue("Could not select the sole synthetic OS video",checkNotNull(clickable(selected)).performAction(
                    AccessibilityNodeInfo.ACTION_CLICK))
                val initial=context.getString(R.string.recording_time,0.0,1,5)
                awaitStudio { it.text?.toString()==initial && it.isVisibleToUser }
                steps["selectToReviewMs"]=SystemClock.elapsedRealtime()-selectedAt
                pressStudio(R.string.motion_next_frame)
                val reviewed=context.getString(R.string.recording_time,.08,2,5)
                awaitStudio { it.text?.toString()==reviewed && it.isVisibleToUser }
                assertNull((store.load(id).get(10,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value.screenMedia)
                val commitAt=pressStudio(R.string.recording_use_frame)
                var finished:ProjectDocument?=null
                waitFor("confirmed Studio frame",20_000) {
                    scenario.onActivity { a -> a.activeDocument?.takeIf { it.screenMedia!=null }?.let { finished=it } }
                    finished!=null
                }
                val confirmed=checkNotNull(finished)
                assertEquals(id,confirmed.projectId)
                assertEquals(authored?.scene?.motion,confirmed.scene.motion)
                store.flush(id).get(10,TimeUnit.SECONDS).getOrThrow()
                val persisted=(store.load(id).get(10,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value
                assertEquals(confirmed,persisted)
                steps["useToPersistMs"]=SystemClock.elapsedRealtime()-commitAt
                val saved=store.decodePhoto(checkNotNull(persisted.screenMedia)).get(10,TimeUnit.SECONDS)
                try {
                    assertEquals(320,saved.height)
                    val color=saved.getPixel(saved.width/2,saved.height/2)
                    assertTrue("Confirmed stage must contain the 80ms green marker",
                        Color.green(color)>180 && Color.red(color)<100 && Color.blue(color)<100)
                } finally { saved.recycle() }
                Log.i("AndroidMocksPickerProbe","confirmedSyntheticFrameAt80ms=true")
            }
        } finally {
            application.unregisterActivityLifecycleCallbacks(lifecycle)
            ui.serviceInfo=ui.serviceInfo.apply { flags=previousFlags }
            store.delete(id).get(15,TimeUnit.SECONDS)
            assertEquals(1,resolver.delete(row,null,null))
        }
        // This receipt is produced only after the restored project, the
        // exact persisted 80 ms frame, and synthetic fixture cleanup all pass.
        assertEquals(4,steps.size)
        evidence.writeText("realPickerOwnerVerified=true\nrecreatedStudio=true\nconfirmedSyntheticFrameAt80ms=true\n" +
            "accessibleEntryWithoutScroll=true\nuserActions=4\n" +
            steps.entries.joinToString(separator="\n",postfix="\n") { (key,value) -> "$key=$value" })
    }

    private fun awaitSystemVideo():AccessibilityNodeInfo {
        var known:AccessibilityNodeInfo?=null
        waitFor("one video from real OS photo picker",25_000) {
            val foreground=(ui.rootInActiveWindow?.packageName?.toString()
                ?: ui.windows.filter { it.isActive || it.isFocused }.mapNotNull { it.root?.packageName?.toString() }
                    .distinct().singleOrNull())?.takeIf(::isPicker) ?: return@waitFor false
            val nodes=nodes { it==foreground }.filter { node ->
                val isVideo=if(foreground in composePickerPackages) {
                    videoDescription.matches(node.contentDescription?.toString().orEmpty())
                } else {
                    node.viewIdResourceName?.substringAfterLast('/')=="icon_thumbnail"
                }
                isVideo && node.packageName?.toString()==foreground && node.isVisibleToUser && clickable(node)!=null
            }
            assertTrue("Unexpected additional system picker videos; no selection made",nodes.size<=1)
            known=nodes.singleOrNull()
            known!=null
        }
        return checkNotNull(known)
    }

    private fun pressStudio(id:Int):Long {
        val label=context.getString(id)
        val found=awaitStudio {
            (it.text?.toString()==label || it.contentDescription?.toString()==label) && clickable(it)!=null
        }
        val activatedAt=SystemClock.elapsedRealtime()
        assertTrue("Could not activate Studio control: $label",checkNotNull(clickable(found)).performAction(
            AccessibilityNodeInfo.ACTION_CLICK))
        return activatedAt
    }

    private fun awaitStudio(predicate:(AccessibilityNodeInfo)->Boolean):AccessibilityNodeInfo {
        var match:AccessibilityNodeInfo?=null
        waitFor("Studio recording review control",22_000) {
            match=nodes { it==studioPackage }.firstOrNull(predicate)
            match!=null
        }
        return checkNotNull(match)
    }

    private fun nodes(packageAllowed:(String)->Boolean):List<AccessibilityNodeInfo> {
        val pending=ArrayDeque<AccessibilityNodeInfo>()
        // Window ids deduplicate the active window and the windows list on API 36.
        (listOfNotNull(ui.rootInActiveWindow)+ui.windows.mapNotNull { it.root })
            .filter { packageAllowed(it.packageName?.toString().orEmpty()) }.distinctBy { it.windowId }
            .forEach(pending::add)
        val result=ArrayList<AccessibilityNodeInfo>()
        while(pending.isNotEmpty() && result.size<600) {
            val node=pending.removeFirst()
            result.add(node)
            repeat(node.childCount) { node.getChild(it)?.let(pending::add) }
        }
        return result
    }

    private fun clickable(node:AccessibilityNodeInfo):AccessibilityNodeInfo? {
        var target:AccessibilityNodeInfo?=node
        repeat(5) {
            val value=target ?: return null
            if(value.isEnabled && value.isVisibleToUser && value.isClickable) return value
            target=value.parent
        }
        return null
    }

    private fun waitFor(stage:String,timeout:Long,poll:()->Boolean) {
        val deadline=SystemClock.elapsedRealtime()+timeout
        do {
            if(poll()) return
            SystemClock.sleep(100L)
        } while(SystemClock.elapsedRealtime()<deadline)
        val foreground=ui.rootInActiveWindow?.packageName?.toString()
        val pickerNodes=nodes(::isPicker)
        val pickerIds=pickerNodes.mapNotNull { it.viewIdResourceName }.distinct().take(24)
        val videoLike=pickerNodes.count { it.contentDescription?.toString()?.startsWith("Video ")==true }
        val clickableCount=pickerNodes.count { it.isVisibleToUser && it.isClickable }
        throw AssertionError("Timed out waiting for $stage; foreground=$foreground pickerResourceIds=$pickerIds " +
            "videoSemanticNodes=$videoLike visibleClickableNodes=$clickableCount")
    }
}
