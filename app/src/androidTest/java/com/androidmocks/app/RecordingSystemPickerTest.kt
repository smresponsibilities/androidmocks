package com.androidmocks.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Actual application Activity, OS video picker and accessible Compose review.
 * Runs only on the isolated API 36 guest with one disposable synthetic video.
 */
@RunWith(AndroidJUnit4::class)
class RecordingSystemPickerTest {
    private val instrument=InstrumentationRegistry.getInstrumentation()
    private val context=instrument.targetContext
    private val ui get()=instrument.uiAutomation
    private val pickerPackage=Regex("com(\\.google)?\\.android\\.providers\\.media(\\.module)?")
    private val studioPackage get()=context.packageName

    @Test fun heldVideoSelectionSurvivesRecreateAndOnlyReviewedFrameIsSaved() {
        if (Build.VERSION.SDK_INT<36) throw AssertionError("This gate requires an actual API 36+ picker")
        val id="test-video-picker-"+UUID.randomUUID()
        val store=ProjectStore.get(context)
        val resolver=context.contentResolver
        val previousFlags=ui.serviceInfo.flags
        val row=checkNotNull(resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME,"androidmocks-picker-${UUID.randomUUID()}.mp4")
                put(MediaStore.Video.Media.MIME_TYPE,"video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH,"Movies/AndroidMocksTest")
                put(MediaStore.Video.Media.IS_PENDING,1)
            }))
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
                var before:MainActivity?=null
                var authored:ProjectDocument?=null
                waitFor("Studio viewport",25_000) {
                    scenario.onActivity {
                        val doc=it.activeDocument
                        if(doc?.projectId==id && (it.studioViewport?.submittedFrameCount ?: 0L)>0L) {
                            authored=doc
                            before=it
                        }
                    }
                    before!=null
                }
                assertNull(authored?.screenMedia)
                scenario.onActivity { it.pickRecording() }
                awaitSystemVideo()
                scenario.onActivity {
                    assertSame(before,it)
                    it.recreate()
                }
                // ActivityScenario tracks the recreated Studio while Android retains
                // the real picker. Do not use a fabricated Activity result.
                waitFor("recreated Studio Activity",20_000) {
                    var replaced=false
                    scenario.onActivity { replaced=it!==before }
                    replaced
                }
                val selected=awaitSystemVideo()
                assertTrue("Could not select the sole synthetic OS video",checkNotNull(clickable(selected)).performAction(
                    AccessibilityNodeInfo.ACTION_CLICK))
                val initial=context.getString(R.string.recording_time,0.0,1,5)
                awaitStudio { it.text?.toString()==initial && it.isVisibleToUser }
                pressStudio(R.string.motion_next_frame)
                val reviewed=context.getString(R.string.recording_time,.08,2,5)
                awaitStudio { it.text?.toString()==reviewed && it.isVisibleToUser }
                assertNull((store.load(id).get(10,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value.screenMedia)
                pressStudio(R.string.recording_use_frame)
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
                val saved=store.decodePhoto(checkNotNull(persisted.screenMedia)).get(10,TimeUnit.SECONDS)
                try {
                    assertEquals(320,saved.height)
                    val color=saved.getPixel(saved.width/2,saved.height/2)
                    assertTrue("Confirmed stage must contain the 80ms green marker",
                        Color.green(color)>180 && Color.red(color)<100 && Color.blue(color)<100)
                } finally { saved.recycle() }
            }
        } finally {
            ui.serviceInfo=ui.serviceInfo.apply { flags=previousFlags }
            store.delete(id).get(15,TimeUnit.SECONDS)
            assertEquals(1,resolver.delete(row,null,null))
        }
    }

    private fun awaitSystemVideo():AccessibilityNodeInfo {
        var known:AccessibilityNodeInfo?=null
        waitFor("one video from real OS photo picker",25_000) {
            val nodes=nodes { pkg -> pickerPackage.matches(pkg) }.filter {
                it.viewIdResourceName?.substringAfterLast('/')=="icon_thumbnail" && it.isVisibleToUser && clickable(it)!=null
            }
            assertTrue("Unexpected additional system picker videos; no selection made",nodes.size<=1)
            known=nodes.singleOrNull()
            known!=null
        }
        return checkNotNull(known)
    }

    private fun pressStudio(id:Int) {
        val label=context.getString(id)
        val found=awaitStudio {
            (it.text?.toString()==label || it.contentDescription?.toString()==label) && clickable(it)!=null
        }
        assertTrue("Could not activate Studio control: $label",checkNotNull(clickable(found)).performAction(
            AccessibilityNodeInfo.ACTION_CLICK))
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
        val pickerIds=nodes { pickerPackage.matches(it) }.mapNotNull { it.viewIdResourceName }
            .distinct().take(24)
        throw AssertionError("Timed out waiting for $stage; foreground=$foreground pickerResourceIds=$pickerIds")
    }
}
