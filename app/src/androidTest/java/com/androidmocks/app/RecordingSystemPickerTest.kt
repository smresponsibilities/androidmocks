package com.androidmocks.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.androidmocks.model.MotionSeconds
import com.androidmocks.model.StillPixels
import com.androidmocks.model.StillSize
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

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
        val exportEvidence=File(context.cacheDir,"compact-still-export-receipt.txt")
        val pngEvidence=File(context.cacheDir,"compact-still-gallery.png")
        val failureEvidence=File(context.cacheDir,"compact-still-failure.png")
        listOf(evidence,exportEvidence,pngEvidence,failureEvidence).forEach { if(it.exists()) check(it.delete()) }
        val id="test-video-picker-"+UUID.randomUUID()
        val store=ProjectStore.get(context)
        val resolver=context.contentResolver
        val previousFlags=ui.serviceInfo.flags
        val application=context.applicationContext as Application
        val creations=AtomicInteger()
        val steps=LinkedHashMap<String,Long>()
        var exportJourney:String?=null
        var originalFixtureRemoved=false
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
                // Close the independently proven import receipt before testing the next
                // UI. Removing the provider fixture also proves the committed project
                // screen can stand on its private pixels for the following export.
                assertEquals(1,resolver.delete(row,null,null))
                originalFixtureRemoved=true
                assertEquals(4,steps.size)
                evidence.writeText("realPickerOwnerVerified=true\nrecreatedStudio=true\nconfirmedSyntheticFrameAt80ms=true\n" +
                    "accessibleEntryWithoutScroll=true\nuserActions=4\n" +
                    steps.entries.joinToString(separator="\n",postfix="\n") { (key,value) -> "$key=$value" })
                try {
                    exportJourney=verifyCompactMotionStill(scenario,store,persisted,pngEvidence)
                } catch(failure:Throwable) {
                    // Record only the active synthetic Studio on the disposable guest.
                    if(ui.rootInActiveWindow?.packageName?.toString()==studioPackage) runCatching {
                        ui.takeScreenshot()?.let { frame ->
                            try { failureEvidence.outputStream().use { frame.compress(Bitmap.CompressFormat.PNG,100,it) } }
                            finally { frame.recycle() }
                        }
                    }
                    throw failure
                }
            }
        } finally {
            application.unregisterActivityLifecycleCallbacks(lifecycle)
            ui.serviceInfo=ui.serviceInfo.apply { flags=previousFlags }
            store.delete(id).get(15,TimeUnit.SECONDS)
            if(!originalFixtureRemoved) assertEquals(1,resolver.delete(row,null,null))
        }
        exportEvidence.writeText(checkNotNull(exportJourney))
    }

    /** Five real UI actions. Direct renderer readbacks are reference
     * oracles only and never trigger an export, change editor state or share a URI. */
    @androidx.annotation.RequiresApi(29)
    private fun verifyCompactMotionStill(scenario:ActivityScenario<MainActivity>,store:ProjectStore,
        imported:ProjectDocument,pngEvidence:File):String {
        val steps=LinkedHashMap<String,Long>()
        val motionTag=studioInspectorTabTag(R.string.studio_motion)
        val deviceTag=studioInspectorTabTag(R.string.studio_device)
        // Query current Android semantics, not an accessibility-client cache
        // entry left from the action or Android's preceding picker window.
        // Selected Tab need not expose ACTION_CLICK: only the actual inactive
        // target pressed by the user must prove that action and its 48dp bounds.
        fun tabState(node:AccessibilityNodeInfo,tag:String,selected:Boolean):Boolean =
            node.viewIdResourceName?.substringAfterLast('/')==tag && node.refresh() &&
                node.viewIdResourceName?.substringAfterLast('/')==tag && node.isVisibleToUser &&
                node.isEnabled && node.isSelected==selected
        // The actual Device tab must start selected, then lose selection;
        // visible Motion content alone previously missed a stale indicator.
        awaitStudio("initial selected Device tab",foregroundOnly=true) { tabState(it,deviceTag,true) }
        val motionAt=tapCompactControl(R.string.studio_motion,motionTag)
        if(Build.VERSION.SDK_INT>=33) ui.clearCache()
        awaitStudio("selected foreground Motion tab",foregroundOnly=true) { tabState(it,motionTag,true) }
        awaitStudio("previous Device tab cleared",foregroundOnly=true) { tabState(it,deviceTag,false) }
        val authorAt=tapCompactControl(R.string.motion_orbit,StudioActionId.ORBIT_REVEAL)
        steps["motionTabToOrbitMs"]=authorAt-motionAt
        lateinit var authored:ProjectDocument
        scenario.onActivity { authored=checkNotNull(it.activeDocument) }
        val timeline=checkNotNull(authored.scene.motion)
        assertEquals(2,timeline.keyframes.size)
        assertNotEquals(timeline.keyframes.first().rig,timeline.keyframes.last().rig)
        assertEquals(0,authored.motionIndex)
        assertEquals(timeline.keyframes.first().rig,authored.scene.studioRig)
        scenario.onActivity {
            assertEquals(authored.scene.studioRig,checkNotNull(it.studioViewport).displayedStudioRig)
            // Enter the production Replace action without a camera gesture.
            // The subsequent actual End touch and Gallery pixel oracle must
            // still reach the distinct authored destination, not a flat clip.
            it.replaceMotionPose()
            assertEquals("An untouched Replace must not flatten the just-authored orbit",authored,it.activeDocument)
        }
        assertEquals(imported.screenMedia,authored.screenMedia)
        assertEquals(StillExportRecipe(),authored.stillExport)
        val initial=referenceMask(scenario,authored.stillExport.longEdge)
        val endAt=tapCompactControl(R.string.motion_end_frame,StudioActionId.END_POSE)
        val position=MotionSeconds.format(timeline.durationUs)
        val timelineText=context.getString(R.string.motion_time,position,position)
        VerifiedStudioTouch(ui,context).awaitVisibleLabel(StudioActionId.DISPLAYED_PLAYHEAD,timelineText)
        steps["endToPlayheadMs"]=SystemClock.elapsedRealtime()-endAt
        scenario.onActivity { activity ->
            assertEquals("Reviewing the endpoint must not write the authoring camera",authored,activity.activeDocument)
            assertEquals(timeline.evaluate(timeline.durationUs),checkNotNull(activity.studioViewport).displayedStudioRig)
        }
        val selected=referenceMask(scenario,authored.stillExport.longEdge)
        val baselineDistance=initial.distance(selected)
        assertTrue("The last pose must visibly differ from the initial camera",baselineDistance>=12)
        assertTrue("Selected scene must contain its green recording frame",selected.mask.count { it==2 }>=12)

        val before=ownedGalleryPngs()
        val sheetAt=tapCompactControl(R.string.studio_export,StudioActionId.EXPORT)
        val sheetPosition=context.getString(R.string.motion_export_frame,position)
        VerifiedStudioTouch(ui,context).awaitVisibleLabel(StudioActionId.EXPORT_PLAYHEAD,sheetPosition)
        val exportControls=VerifiedStudioTouch(ui,context)
        val saveTap=exportControls.tapInWindow(R.string.still_gallery,StudioActionId.SAVE_GALLERY)
        val publishAt=saveTap.atMs
        steps["exportToGalleryActionMs"]=publishAt-sheetAt
        val savedMessage=context.getString(R.string.still_saved)
        var output:Uri?=null
        try {
            VerifiedStudioTouch(ui,context).awaitVisibleLabel(StudioActionId.EXPORT_STATUS,savedMessage)
            val added=ownedGalleryPngs()-before
            assertEquals("Expected exactly one new app-created Gallery image",1,added.size)
            val item=added.single().also { output=it }
            steps["saveToConfirmedGalleryMs"]=SystemClock.elapsedRealtime()-publishAt
            assertTrue(StillPng.canConfirmGalleryVisibility(context.contentResolver,item))
            checkNotNull(context.contentResolver.openInputStream(item)).use { input ->
                pngEvidence.outputStream().use { written -> input.copyTo(written) }
            }
            val bitmap=checkNotNull(BitmapFactory.decodeFile(pngEvidence.absolutePath))
            val actual=try { CaptureMask(StillSize(bitmap.width,bitmap.height),sampleMask(bitmap.width,bitmap.height,bitmap::getPixel)) }
                finally { bitmap.recycle() }
            assertEquals(selected.size,actual.size)
            assertEquals(1440,maxOf(actual.size.width,actual.size.height))
            val exportedDistance=actual.distance(selected)
            val defaultDistance=actual.distance(initial)
            assertTrue("Gallery output must match displayed motion pose, not the default camera: " +
                "selected=$exportedDistance initial=$defaultDistance separation=$baselineDistance",
                exportedDistance<=maxOf(4,baselineDistance/4) && defaultDistance>=baselineDistance/2)
            scenario.onActivity { assertEquals(authored,it.activeDocument) }
            store.flush(authored.projectId).get(10,TimeUnit.SECONDS).getOrThrow()
            val persisted=(store.load(authored.projectId).get(10,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found).value
            assertEquals(authored,persisted)

            // A sixth, optional action reviews the provider bytes in Studio.
            // The original five-action save is timed independently.
            val reviewTap=exportControls.tapInWindow(
                R.string.still_gallery_review,StudioActionId.REVIEW_GALLERY,saveTap.windowId)
            val exactDimensions=context.getString(R.string.still_gallery_review_size,actual.size.width,actual.size.height)
            val description=context.getString(R.string.still_gallery_review_preview)
            exportControls.awaitVisibleLabel(StudioActionId.REVIEW_IMAGE,description,reviewTap.windowId)
            exportControls.awaitVisibleLabel(StudioActionId.REVIEW_DIMENSIONS,exactDimensions,reviewTap.windowId)
            steps["reviewToVerifiedPreviewMs"]=SystemClock.elapsedRealtime()-reviewTap.atMs
            steps["shareToChooserRequestMs"]=shareReviewedGalleryStill(item,pngEvidence.readBytes(),reviewTap.windowId)
            exportControls.tapInWindow(R.string.still_gallery_review_close,StudioActionId.CLOSE_REVIEW,reviewTap.windowId)
            // An explicit cancellation leaves the earlier receipt reachable
            // in this same Studio. Keep the encoder worker occupied so Stop
            // wins deterministically before any provider destination opens.
            val enteredDrain=CountDownLatch(1)
            val releaseDrain=CountDownLatch(1)
            val holderField=MainActivity::class.java.getDeclaredField("exportHolder").apply { isAccessible=true }
            scenario.onActivity { activity ->
                (holderField.get(activity) as StillExportRetainer).worker.execute {
                    enteredDrain.countDown()
                    releaseDrain.await(45,TimeUnit.SECONDS)
                }
            }
            try {
                assertTrue("The next Gallery encoder must remain queued",enteredDrain.await(8,TimeUnit.SECONDS))
                exportControls.tap(R.string.studio_export,StudioActionId.EXPORT)
                val second=exportControls.tapInWindow(R.string.still_gallery,StudioActionId.SAVE_GALLERY)
                exportControls.assertActionable(R.string.still_cancel_preparation,StudioActionId.CANCEL_EXPORT)
                exportControls.assertAbsent(StudioActionId.REVIEW_GALLERY)
                exportControls.tapInWindow(R.string.still_cancel_preparation,StudioActionId.CANCEL_EXPORT,second.windowId)
            } finally {
                releaseDrain.countDown()
            }
            exportControls.awaitVisibleLabel(StudioActionId.EXPORT_STATUS,context.getString(R.string.still_cancelled))
            assertEquals("Cancelling may not create another visible image",setOf(item),ownedGalleryPngs()-before)
            val previousTap=exportControls.tapInWindow(R.string.still_gallery_check_previous,StudioActionId.REVIEW_GALLERY)
            exportControls.awaitVisibleLabel(StudioActionId.REVIEW_IMAGE,description,previousTap.windowId)
            exportControls.awaitVisibleLabel(StudioActionId.REVIEW_DIMENSIONS,exactDimensions,previousTap.windowId)
            exportControls.tapInWindow(R.string.still_gallery_review_close,StudioActionId.CLOSE_REVIEW,previousTap.windowId)
            assertEquals(setOf(item),ownedGalleryPngs()-before)
            assertArrayEquals(pngEvidence.readBytes(),checkNotNull(context.contentResolver.openInputStream(item)).use { it.readBytes() })
            scenario.onActivity { assertEquals(authored,it.activeDocument) }
        } finally {
            // One app-owned fresh row at most, on a disposable CI guest. Never
            // select or remove a pre-existing row or an ambiguous candidate.
            val item=output ?: (ownedGalleryPngs()-before).singleOrNull()
            item?.let { assertEquals(1,context.contentResolver.delete(it,null,null)) }
        }
        assertTrue("Test-owned Gallery image should be removed",(ownedGalleryPngs()-before).isEmpty())
        return "motionExportUserActions=5\ncompactNoScroll=true\nexactVisiblePlayheadPng=true\n" +
            "originalSceneUnchanged=true\nsyntheticImageRemoved=true\nexactGalleryReviewUserActions=1\n" +
            "compactInput=foreground-tagged-touch\ncompactMinimumTargetDp=48\n" +
            "compactUiState=foreground-tagged-fresh\n" +
            "exactGalleryShareUserActions=1\nexactGalleryShare=read-only-private-copy\n" +
            "galleryShareRecipientStarted=false\ngalleryReviewKeepsExportWindow=true\n" +
            "cancelledCopyKeepsPreviousCheckInSameStudio=true\ncancelledCopyAddedNoGalleryImage=true\n" +
            steps.entries.joinToString(separator="\n",postfix="\n") { (key,value) -> "$key=$value" }
    }

    @Suppress("DEPRECATION")
    private fun shareReviewedGalleryStill(galleryItem:Uri,bytes:ByteArray,windowId:Int):Long {
        val invoked=CountDownLatch(1)
        val outgoing=AtomicReference<Intent>()
        val monitor=object:Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent:Intent):Instrumentation.ActivityResult? {
                if(intent.action!=Intent.ACTION_CHOOSER) return null
                outgoing.set(Intent(intent))
                invoked.countDown()
                // Exercise Studio's actual startActivity call. Do not open a
                // target app, grant anyone access or send this fixture.
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED,null)
            }
        }
        var staged:File?=null
        instrument.addMonitor(monitor)
        try {
            val tapped=VerifiedStudioTouch(ui,context).tapInWindow(
                R.string.still_gallery_share,StudioActionId.SHARE_REVIEW,windowId)
            assertTrue("One real Share touch must request the Android chooser",invoked.await(10,TimeUnit.SECONDS))
            val elapsed=SystemClock.elapsedRealtime()-tapped.atMs
            instrument.waitForIdleSync()
            assertEquals(1,monitor.hits)
            val chooser=checkNotNull(outgoing.get())
            val send=checkNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
            assertEquals(Intent.ACTION_SEND,send.action)
            assertEquals("image/png",send.type)
            val uri=checkNotNull(send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            assertNotEquals(galleryItem,uri)
            assertEquals("content",uri.scheme)
            assertEquals("${context.packageName}.still-shares",uri.authority)
            val filename=checkNotNull(uri.lastPathSegment)
            assertTrue(StillShareCache.isSharedFile(filename))
            staged=File(context.cacheDir,"${StillShareCache.READY_DIR}/$filename")
            for(intent in listOf(chooser,send)) {
                assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION,intent.flags)
                assertEquals(1,intent.clipData?.itemCount)
                assertEquals(uri,intent.clipData?.getItemAt(0)?.uri)
            }
            val resolver=context.contentResolver
            assertArrayEquals(bytes,checkNotNull(resolver.openInputStream(uri)).use { it.readBytes() })
            assertThrows(SecurityException::class.java) { resolver.openFileDescriptor(uri,"rw")?.close() }
            assertArrayEquals(bytes,checkNotNull(resolver.openInputStream(galleryItem)).use { it.readBytes() })
            return elapsed
        } finally {
            instrument.removeMonitor(monitor)
            staged?.let { StillShareCache(context.cacheDir).discard(it) }
        }
    }

    @androidx.annotation.RequiresApi(29)
    private fun ownedGalleryPngs():Set<Uri> {
        val media=MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val id=MediaStore.Images.Media._ID
        val owner=MediaStore.Images.Media.OWNER_PACKAGE_NAME
        val path=MediaStore.Images.Media.RELATIVE_PATH
        val mime=MediaStore.Images.Media.MIME_TYPE
        val name=MediaStore.Images.Media.DISPLAY_NAME
        return checkNotNull(context.contentResolver.query(media,arrayOf(id),"$owner=? AND $path=? AND $mime=? AND $name LIKE ?",
            arrayOf(studioPackage,"Pictures/AndroidMocks/","image/png","AndroidMocks-%.png"),null)).use { rows ->
            buildSet { while(rows.moveToNext()) add(ContentUris.withAppendedId(media,rows.getLong(0))) }
        }
    }

    private data class CaptureMask(val size:StillSize,val mask:IntArray) {
        fun distance(other:CaptureMask):Int {
            require(size==other.size)
            return mask.indices.count { mask[it]!=other.mask[it] }
        }
    }

    private fun referenceMask(scenario:ActivityScenario<MainActivity>,edge:Int):CaptureMask {
        val done=CountDownLatch(1)
        val result=AtomicReference<CaptureMask>()
        scenario.onActivity {
            assertTrue(checkNotNull(it.studioViewport).captureStill(true,edge) { size,rgba ->
                try {
                    val row=IntArray(size.width)
                    var priorY = -1
                    result.set(CaptureMask(size,sampleMask(size.width,size.height) { x,y ->
                        if(y!=priorY) { StillPixels.rowToStraightArgb(rgba,size,y,row); priorY=y }
                        row[x]
                    }))
                } finally { done.countDown() }
            })
        }
        assertTrue("Studio reference readback timed out",done.await(20,TimeUnit.SECONDS))
        return checkNotNull(result.get())
    }

    private fun sampleMask(width:Int,height:Int,pixel:(Int,Int)->Int):IntArray {
        val grid=64
        return IntArray(grid*grid) { i ->
            val x=(2*(i%grid)+1)*width/(2*grid)
            val y=(2*(i/grid)+1)*height/(2*grid)
            val color=pixel(x,y)
            when {
                Color.alpha(color)<128 -> 0
                Color.green(color)>120 && Color.green(color)>Color.red(color)*1.5 &&
                    Color.green(color)>Color.blue(color)*1.5 -> 2
                else -> 1
            }
        }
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

    private fun labelMatches(node:AccessibilityNodeInfo,label:String):Boolean =
        node.text?.toString()==label || node.contentDescription?.toString()==label

    private fun tapCompactControl(id:Int,tag:String):Long =
        VerifiedStudioTouch(ui,context).tap(id,tag)

    private fun pressStudio(id:Int):Long {
        val label=context.getString(id)
        // A recording dialog and its editor share the same package. Never
        // send a click to a matching background node while the dialog closes.
        val found=awaitStudio("foreground Studio action '$label'",foregroundOnly=true) {
            labelMatches(it,label) && clickable(it)!=null
        }
        val target=checkNotNull(clickable(found))
        assertEquals(studioPackage,target.packageName?.toString())
        assertTrue("Could not verify real foreground window for $label",
            foregroundStudioRoots().any { it.windowId==target.windowId })
        val activatedAt=SystemClock.elapsedRealtime()
        assertTrue("Could not activate Studio control: $label",target.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        return activatedAt
    }

    private fun awaitStudio(description:String="Studio recording review control",foregroundOnly:Boolean=false,
        predicate:(AccessibilityNodeInfo)->Boolean):AccessibilityNodeInfo {
        var match:AccessibilityNodeInfo?=null
        waitFor(description,22_000) {
            val current=if(foregroundOnly) nodesIn(foregroundStudioRoots()) else nodes { it==studioPackage }
            match=current.firstOrNull(predicate)
            match!=null
        }
        return checkNotNull(match)
    }

    private fun foregroundStudioRoots():List<AccessibilityNodeInfo> {
        val active=ui.rootInActiveWindow
        if(active!=null) return listOf(active).filter { it.packageName?.toString()==studioPackage }
        return ui.windows.filter { it.isActive || it.isFocused }.mapNotNull { it.root }.filter {
            it.packageName?.toString()==studioPackage
        }.distinctBy { it.windowId }.takeIf { it.size==1 }.orEmpty()
    }

    private fun nodes(packageAllowed:(String)->Boolean):List<AccessibilityNodeInfo> =
        nodesIn((listOfNotNull(ui.rootInActiveWindow)+ui.windows.mapNotNull { it.root })
            .filter { packageAllowed(it.packageName?.toString().orEmpty()) })

    private fun nodesIn(roots:List<AccessibilityNodeInfo>):List<AccessibilityNodeInfo> {
        val pending=ArrayDeque<AccessibilityNodeInfo>()
        roots.distinctBy { it.windowId }.forEach(pending::add)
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
        val tabs=nodesIn(foregroundStudioRoots()).mapNotNull { node ->
            val tag=node.viewIdResourceName?.substringAfterLast('/')?.takeIf { it.startsWith("studio_inspector_tab_") }
                ?: return@mapNotNull null
            val cached=node.isSelected
            val refreshed=node.refresh()
            "$tag(selectedBeforeRefresh=$cached,refreshed=$refreshed,selected=${node.isSelected}," +
                "visible=${node.isVisibleToUser},clickAction=${node.actionList.any { it.id==AccessibilityNodeInfo.ACTION_CLICK }})"
        }.take(5)
        throw AssertionError("Timed out waiting for $stage; foreground=$foreground pickerResourceIds=$pickerIds " +
            "videoSemanticNodes=$videoLike visibleClickableNodes=$clickableCount studioTabs=$tabs")
    }
}
