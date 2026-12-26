package com.androidmocks.app

import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Process
import android.os.SystemClock
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Verification half after host am force-stop has killed the fixture writer. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion=29)
class GalleryStillProcessDeathTest {
    @Test fun freshStudioOffersOnlyItsOriginalGalleryStillAndChecksItOnDemand() {
        GalleryProcessFixture.requireHostPhase("relaunch")
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val app=context.applicationContext as StudioApplication
        val oldPid=File(context.cacheDir,GalleryProcessFixture.READY).readText().trim().toInt()
        val newPid=Process.myPid()
        assertNotEquals("The relaunch must not reuse the writer process",oldPid,newPid)
        val checkpoint=app.galleryStillCheckpoint
        val entry=checkNotNull(checkpoint.forProject(GalleryProcessFixture.PROJECT))
        // The disposable owned-media guard is required even for cleanup.
        assertTrue(entry.name.startsWith(GalleryProcessFixture.NAME_PREFIX))
        val resolver=context.contentResolver
        val identity=GalleryStillIdentity(entry.uri.toUri(),entry.name,entry.format,entry.proof)
        val ui=instrumentation.uiAutomation
        val service=requireNotNull(ui.serviceInfo)
        val flags=service.flags
        service.flags=flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
            android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        ui.serviceInfo=service
        val touch=VerifiedStudioTouch(ui,context)
        fun studio(id:String)=ActivityScenario.launch<MainActivity>(
            android.content.Intent(context,MainActivity::class.java).putExtra("studio_test_project",id))
        fun openExport(scenario:ActivityScenario<MainActivity>,id:String) {
            val deadline=SystemClock.elapsedRealtime()+20_000
            var opened=false
            do {
                scenario.onActivity { opened=it.activeDocument?.projectId==id && it.studioViewport!=null }
                if(!opened) SystemClock.sleep(60)
            } while(!opened && SystemClock.elapsedRealtime()<deadline)
            assertTrue("The correct Studio project must load",opened)
            touch.tap(R.string.studio_export,StudioActionId.EXPORT)
        }
        try {
            studio(GalleryProcessFixture.UNRELATED).use { scenario ->
                openExport(scenario,GalleryProcessFixture.UNRELATED)
                touch.assertActionable(R.string.still_gallery,StudioActionId.SAVE_GALLERY)
                touch.assertAbsent(StudioActionId.REVIEW_GALLERY)
            }
            studio(GalleryProcessFixture.PROJECT).use { scenario ->
                openExport(scenario,GalleryProcessFixture.PROJECT)
                touch.awaitVisibleLabel(StudioActionId.EXPORT_STATUS,
                    context.getString(R.string.still_gallery_recovery_available))
                touch.assertAbsent(StudioActionId.REVIEW_IMAGE)
                touch.assertActionable(R.string.still_gallery_check,StudioActionId.REVIEW_GALLERY)
                touch.tap(R.string.still_gallery_check,StudioActionId.REVIEW_GALLERY)
                touch.awaitVisibleLabel(StudioActionId.REVIEW_DIMENSIONS,context.getString(R.string.still_gallery_review_size,2,2))
                touch.awaitVisibleLabel(StudioActionId.REVIEW_IMAGE,context.getString(R.string.still_gallery_review_preview))
            }
            assertArrayEquals(GalleryProcessFixture.png(),StillPng.readPublishedGallery(resolver,identity))
            val collection=MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val name=MediaStore.Images.Media.DISPLAY_NAME
            val path=MediaStore.Images.Media.RELATIVE_PATH
            val id=MediaStore.Images.Media._ID
            checkNotNull(resolver.query(collection,arrayOf(id),"$name=? AND $path=?",
                arrayOf(entry.name,"Pictures/AndroidMocks/"),null)).use { rows ->
                assertTrue(rows.moveToFirst())
                assertEquals(android.content.ContentUris.parseId(identity.uri),rows.getLong(0))
                assertFalse("Checking must not create a duplicate",rows.moveToNext())
            }
        } finally {
            ui.serviceInfo=service.apply { this.flags=flags }
            checkpoint.forgetIfCurrent(entry)
            assertEquals(1,resolver.delete(identity.uri,null,null))
            app.projectStore.delete(GalleryProcessFixture.PROJECT).get(15,TimeUnit.SECONDS)
            app.projectStore.delete(GalleryProcessFixture.UNRELATED).get(15,TimeUnit.SECONDS)
        }
        File(context.cacheDir,GalleryProcessFixture.VERIFIED).writeText(
            "stoppedPid=$oldPid\nrestartedPid=$newPid\nwrongProjectNoCheck=true\npreviewOnlyAfterExplicitCheck=true\n" +
                "exactVisibleBytes=true\noneSyntheticGalleryRow=true\nsyntheticRowRemoved=true\n")
    }
}

internal object GalleryProcessFixture {
    const val PROJECT="test-gallery-process-death"
    const val UNRELATED="test-gallery-process-unrelated"
    const val NAME_PREFIX="AndroidMocks-force-stop-"
    const val READY="gallery-process-stop-ready.txt"
    const val VERIFIED="gallery-process-restarted.txt"

    fun requireHostPhase(phase:String) {
        // An ordinary connectedAndroidTest must not write the crash fixture,
        // sleep waiting for a host stop, or accept an unpaired relaunch.
        org.junit.Assume.assumeTrue("Requires the isolated two-phase host gate",
            InstrumentationRegistry.getArguments().getString("gallery_process_death")==phase)
    }

    fun png():ByteArray=ByteArrayOutputStream().use { out ->
        val image=Bitmap.createBitmap(2,2,Bitmap.Config.ARGB_8888)
        try {
            image.eraseColor(0xff589c67.toInt())
            check(image.compress(Bitmap.CompressFormat.PNG,100,out))
            out.toByteArray()
        } finally { image.recycle() }
    }

    fun prepareVisibleButUnacknowledged() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val app=context.applicationContext as StudioApplication
        app.projectStore.open(ProjectOpenRequest.DebugFixture(PROJECT)).get(15,TimeUnit.SECONDS)
        val checkpoint=app.galleryStillCheckpoint
        val resolver=context.contentResolver
        val name=NAME_PREFIX+UUID.randomUUID()+".png"
        val uri=checkNotNull(resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME,name)
                put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/AndroidMocks/")
                put(MediaStore.Images.Media.MIME_TYPE,"image/png")
                put(MediaStore.Images.Media.IS_PENDING,1)
            }))
        val bytes=png()
        val entry=GalleryStillCheckpoint.Entry(PROJECT,uri.toString(),name,StillFormat.PNG,PublishedStillBytes(bytes))
        try {
            val result=StillPublication.saveGallery(bytes,StillOutputTarget(
                write={resolver.openOutputStream(uri,"wt")},read={resolver.openInputStream(uri)},
                beforeVisibility={
                    assertFalse(StillPng.canConfirmGalleryVisibility(resolver,uri))
                    checkpoint.remember(entry)
                },
                publish={
                    val values=ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING,0) }
                    assertEquals(1,resolver.update(uri,values,null,null))
                    assertTrue(StillPng.canConfirmGalleryVisibility(resolver,uri))
                    File(context.cacheDir,READY).writeText("${Process.myPid()}\n")
                    // NO result is delivered. The host must see this live writer
                    // and actually stop its package before the second phase.
                    SystemClock.sleep(75_000)
                    false
                },
                discard={StillPng.removePendingGalleryRow(resolver,uri)},
            )) { false }
            error("Host did not force-stop the writer before a result: $result")
        } finally {
            checkpoint.forgetIfCurrent(entry)
            resolver.delete(uri,null,null)
        }
    }
}
