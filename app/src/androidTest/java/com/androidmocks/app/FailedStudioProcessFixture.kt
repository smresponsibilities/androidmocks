package com.androidmocks.app

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.test.core.app.ActivityScenario
import com.androidmocks.model.MotionKeyframe
import com.androidmocks.model.MotionTimeline
import com.androidmocks.model.StillFormat
import com.androidmocks.model.StillPixels
import com.androidmocks.model.StillSize
import com.androidmocks.model.withStudioRig
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*

/** Uses the existing isolated Android force-stop gate; no synthetic lifecycle callbacks. */
internal object FailedStudioProcessFixture {
    private data class Case(val source:String,val copy:String,val color:Int,val damaged:Boolean)
    private val complete=Case("test-studio-failed-process","test-studio-recovered-process",0xff19d237.toInt(),false)
    private val partial=Case("test-studio-damaged-process","test-studio-salvaged-layout",0xff993a61.toInt(),true)
    private fun screen(color:Int):ByteArray = ByteArrayOutputStream().use { output ->
        val image=Bitmap.createBitmap(9,7,Bitmap.Config.ARGB_8888)
        try {
            image.eraseColor(color)
            check(image.compress(Bitmap.CompressFormat.PNG,100,output))
            output.toByteArray()
        } finally { image.recycle() }
    }
    private fun exactMedia(bytes:ByteArray):ProjectMedia {
        val hash=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
        return ProjectMedia(hash,"image/png",9,7,bytes.size.toLong())
    }
    private fun draft(original:ProjectDocument,media:ProjectMedia):ProjectDocument {
        val rig=checkNotNull(original.scene.studioRig)
        val authored=rig.orbit(49.0,-19.0)
        val timeline=MotionTimeline(listOf(MotionKeyframe(rig,100_003,700_003),MotionKeyframe(authored,125_007)))
        return original.edit(scene=original.scene.withStudioRig(authored).copy(motion=timeline),motionIndex=1,screenMedia=media)
    }
    private fun dir(context:Context,id:String)=File(context.filesDir,"studio/projects/$id")

    fun prepare(context:Context) = listOf(complete,partial).forEach { probe ->
        val store=ProjectStore.get(context)
        val source=dir(context,probe.source)
        val opened=store.open(ProjectOpenRequest.DebugFixture(probe.source)).get(15,TimeUnit.SECONDS)
        assertEquals(ProjectDocument.empty(probe.source),opened.document)
        val path=File(source,"project.json.bak")
        assertTrue(path.mkdir())
        File(path,"preserve").writeText("synthetic obstruction")
        val png=screen(probe.color)
        val imported=store.importPhotoStream { png.inputStream() }.get(15,TimeUnit.SECONDS)
        val media=exactMedia(png)
        assertEquals(media,imported.media)
        store.enqueueSave(opened.editorSession,draft(opened.document,media),imported)
        assertTrue(store.flush(probe.source).get(15,TimeUnit.SECONDS).isFailure)
        assertArrayEquals(ProjectJson.encode(opened.document),File(source,"project.json").readBytes())
        assertTrue(File(source,"failed-edit-v1").isFile)
    }

    fun verify(context:Context,touch:VerifiedStudioTouch):String =
        verifyCase(context,touch,complete)+verifyCase(context,touch,partial)

    private fun awaitExactRender(scenario:ActivityScenario<MainActivity>,expected:ProjectDocument) {
        val deadline=SystemClock.elapsedRealtime()+20_000L
        var rendered=false
        var last="no current Studio"
        do {
            scenario.onActivity { activity ->
                val view=activity.studioViewport
                last="exactDocument=${activity.activeDocument==expected} view=${view?.presentationState()} " +
                    "exactCamera=${view?.displayedStudioRig==expected.scene.studioRig}"
                rendered=activity.activeDocument==expected && view?.let {
                    it.surfaceBound && it.holder.surface.isValid && !it.screenPreparationFailed &&
                        !it.screenPreparationPending && it.submittedFrameCount>0 &&
                        it.displayedStudioRig==expected.scene.studioRig
                }==true
            }
            if(!rendered) SystemClock.sleep(60)
        } while(!rendered && SystemClock.elapsedRealtime()<deadline)
        assertTrue("Only the exact requested project and camera may render: $last",rendered)
    }

    private fun renderedMask(scenario:ActivityScenario<MainActivity>):BooleanArray {
        val size=StillSize(256,256)
        val result=AtomicReference<BooleanArray>()
        val done=CountDownLatch(1)
        scenario.onActivity { activity ->
            assertTrue(checkNotNull(activity.studioViewport).captureStill(true,exact=size,onFailure=done::countDown) { _,pixels ->
                val rgba=pixels.duplicate()
                try { result.set(BooleanArray(size.width*size.height) { (rgba.get(it*4+3).toInt() and 255)>127 }) }
                finally { done.countDown() }
            })
        }
        assertTrue(done.await(20,TimeUnit.SECONDS))
        val mask=checkNotNull(result.get())
        assertTrue("A real still must contain both the device silhouette and transparent space",
            mask.count { it }>100 && mask.count { !it }>100)
        return mask
    }

    private data class StillSample(val size:StillSize,val pixels:IntArray) {
        val marks=IntArray(pixels.size) { i ->
            val color=pixels[i]
            when {
                Color.alpha(color)<128 -> 0
                Color.green(color)>120 && Color.green(color)>Color.red(color)*1.5 &&
                    Color.green(color)>Color.blue(color)*1.5 -> 2
                else -> 1
            }
        }
        fun outlineDifference(other:StillSample):Int {
            assertEquals(size,other.size)
            return marks.indices.count { (marks[it]==0)!=(other.marks[it]==0) }
        }
        fun visibleColorDifference(other:StillSample):Int {
            assertEquals(size,other.size)
            return pixels.indices.count { i ->
                val a=pixels[i]; val b=other.pixels[i]
                marks[i]!=0 && other.marks[i]!=0 && maxOf(
                    kotlin.math.abs(Color.red(a)-Color.red(b)),
                    kotlin.math.abs(Color.green(a)-Color.green(b)),
                    kotlin.math.abs(Color.blue(a)-Color.blue(b)))>16
            }
        }
    }

    private fun sample(size:StillSize,pixel:(Int,Int)->Int) = StillSample(size,IntArray(64*64) { i ->
        pixel((2*(i%64)+1)*size.width/128,(2*(i/64)+1)*size.height/128)
    })

    private fun reference(scenario:ActivityScenario<MainActivity>,document:ProjectDocument):StillSample {
        val recipe=document.stillExport
        val result=AtomicReference<StillSample>()
        val done=CountDownLatch(1)
        scenario.onActivity { activity ->
            assertEquals(document,activity.activeDocument)
            assertTrue(checkNotNull(activity.studioViewport).captureStill(
                recipe.transparent,recipe.longEdge,recipe.aspect.size(recipe.longEdge),onFailure=done::countDown) { size,rgba ->
                try {
                    val row=IntArray(size.width)
                    var lastY=-1
                    result.set(sample(size) { x,y ->
                        if(y!=lastY) { StillPixels.rowToStraightArgb(rgba,size,y,row); lastY=y }
                        row[x]
                    })
                } finally { done.countDown() }
            })
        }
        assertTrue("Expected a native reference at the displayed camera",done.await(20,TimeUnit.SECONDS))
        return checkNotNull(result.get())
    }

    /** Write only through two real Editor controls; read back the exact visible app-owned row.
     * The in-memory native reference above never opens a destination. */
    private fun verifyGalleryExport(context:Context,touch:VerifiedStudioTouch,scenario:ActivityScenario<MainActivity>,
        probe:Case,expected:ProjectDocument,original:StillSample):String {
        val resolver=context.contentResolver
        val app=context.applicationContext as StudioApplication
        val checkpoint=app.galleryStillCheckpoint
        val collection=MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        fun ownedPngs():Set<Uri> {
            val id=MediaStore.Images.Media._ID
            return checkNotNull(resolver.query(collection,arrayOf(id),
                "${MediaStore.Images.Media.OWNER_PACKAGE_NAME}=? AND ${MediaStore.Images.Media.RELATIVE_PATH}=? AND "+
                    "${MediaStore.Images.Media.MIME_TYPE}=? AND ${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?",
                arrayOf(context.packageName,"Pictures/AndroidMocks/","image/png","AndroidMocks-%.png"),null)).use { rows ->
                buildSet { while(rows.moveToNext()) add(ContentUris.withAppendedId(collection,rows.getLong(0))) }
            }
        }
        val target=reference(scenario,expected)
        val separation=original.outlineDifference(target)
        assertTrue("The recovered camera must differ from its source",separation>=12)
        val marked=target.marks.count { it==2 }
        if(probe.damaged) assertNull(expected.screenMedia)
        else assertTrue("Recovered image must appear in the native frame",marked>=12)

        val before=ownedPngs()
        val registered=linkedMapOf<Uri,GalleryStillCheckpoint.Entry>()
        assertNull(checkpoint.forProject(probe.copy))
        assertNull(checkpoint.forProject(probe.source))

        fun savedAttempt(save:VerifiedStudioTouch.TouchReceipt,prior:Set<Uri>):Pair<GalleryStillIdentity,ByteArray> {
            touch.awaitVisibleLabel(StudioActionId.EXPORT_STATUS,context.getString(R.string.still_saved),save.windowId)
            val created=ownedPngs()-before-prior
            assertEquals("Exactly one new Gallery row",1,created.size)
            val saved=checkNotNull(checkpoint.forProject(probe.copy))
            assertNull("The original may not inherit the copy's receipt",checkpoint.forProject(probe.source))
            val uri=saved.uri.toUri()
            assertEquals(MediaStore.VOLUME_EXTERNAL_PRIMARY,MediaStore.getVolumeName(uri))
            assertEquals(setOf(uri),created)
            registered[uri]=saved
            assertEquals(StillFormat.PNG,saved.format)
            val identity=GalleryStillIdentity(uri,saved.name,saved.format,saved.proof)
            val bytes=checkNotNull(StillPng.readPublishedGallery(resolver,identity))
            assertTrue(bytes.size in 1..(6*1024*1024))
            val image=checkNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size))
            val actual=try { sample(StillSize(image.width,image.height),image::getPixel) } finally { image.recycle() }
            assertEquals(target.size,actual.size)
            assertEquals(expected.stillExport.longEdge,maxOf(actual.size.width,actual.size.height))
            assertTrue("Gallery exported the wrong project or camera",
                actual.outlineDifference(target)<=maxOf(4,separation/4) &&
                    actual.outlineDifference(original)>=separation/2)
            // The bundled default screen also has a green patch. Compare
            // visible colors to the actual layout/screen at this exact pose.
            val colorDifference=actual.visibleColorDifference(target)
            assertTrue("Gallery used a different device screen: $colorDifference sampled pixels differ",
                colorDifference<=maxOf(6,target.marks.count { it!=0 }/50))
            if(!probe.damaged) assertTrue("Gallery lost the recovered screen",
                actual.marks.indices.count { actual.marks[it]==2 && target.marks[it]==2 }>=marked*3/4)
            scenario.onActivity { assertEquals(expected,it.activeDocument) }
            return identity to bytes
        }

        fun review(label:Int,windowId:Int,identity:GalleryStillIdentity,bytes:ByteArray) {
            touch.tapInWindow(label,StudioActionId.REVIEW_GALLERY,windowId)
            touch.awaitVisibleLabel(StudioActionId.REVIEW_DIMENSIONS,
                context.getString(R.string.still_gallery_review_size,target.size.width,target.size.height),windowId)
            touch.awaitVisibleLabel(StudioActionId.REVIEW_IMAGE,
                context.getString(R.string.still_gallery_review_preview),windowId)
            assertArrayEquals(bytes,StillPng.readPublishedGallery(resolver,identity))
            assertEquals(registered.keys,ownedPngs()-before)
            touch.tapInWindow(R.string.still_gallery_review_close,StudioActionId.CLOSE_REVIEW,windowId)
        }

        fun receipt(kind:String,identity:GalleryStillIdentity,bytes:ByteArray):String {
            File(context.cacheDir,"recovered-gallery-$kind.png").writeBytes(bytes)
            return "${kind}RecoveryGalleryPng=${target.size.width}x${target.size.height}:${identity.proof.checkpointDigest()}\n"
        }

        var primary:Throwable?=null
        try {
            touch.tap(R.string.studio_export,StudioActionId.EXPORT)
            touch.assertAbsent(StudioActionId.REVIEW_GALLERY)
            val save=touch.tapInWindow(R.string.still_gallery,StudioActionId.SAVE_GALLERY)
            val (first,bytes)=savedAttempt(save,emptySet())
            review(R.string.still_gallery_review,save.windowId,first,bytes)
            if(probe.damaged) return receipt("layout",first,bytes)

            // Delay only the still worker, not Android touch, renderer, or MediaStore.
            // Cancel must win before the destination is opened.
            val entered=CountDownLatch(1)
            val unblock=CountDownLatch(1)
            val holder=MainActivity::class.java.getDeclaredField("exportHolder").apply { isAccessible=true }
            scenario.onActivity { activity ->
                (holder.get(activity) as StillExportRetainer).worker.execute {
                    entered.countDown()
                    unblock.await(45,TimeUnit.SECONDS)
                }
            }
            val cancel=try {
                assertTrue("The second save must be queued",entered.await(8,TimeUnit.SECONDS))
                touch.tap(R.string.studio_export,StudioActionId.EXPORT)
                val again=touch.tapInWindow(R.string.still_gallery,StudioActionId.SAVE_GALLERY)
                touch.assertAbsent(StudioActionId.REVIEW_GALLERY)
                touch.tapInWindow(R.string.still_cancel_preparation,StudioActionId.CANCEL_EXPORT,again.windowId)
            } finally { unblock.countDown() }
            touch.awaitVisibleLabel(StudioActionId.EXPORT_STATUS,context.getString(R.string.still_cancelled),cancel.windowId)
            assertEquals(setOf(first.uri),ownedPngs()-before)
            assertEquals(first.uri,checkNotNull(checkpoint.forProject(probe.copy)).uri.toUri())
            review(R.string.still_gallery_check_previous,cancel.windowId,first,bytes)

            touch.tap(R.string.studio_export,StudioActionId.EXPORT)
            val retryTap=touch.tapInWindow(R.string.still_gallery,StudioActionId.SAVE_GALLERY)
            val (retry,retryBytes)=savedAttempt(retryTap,setOf(first.uri))
            assertNotEquals(first.uri,retry.uri)
            review(R.string.still_gallery_review,retryTap.windowId,retry,retryBytes)
            assertArrayEquals("Retry cannot replace the first saved image",bytes,StillPng.readPublishedGallery(resolver,first))
            scenario.onActivity { assertEquals(expected,it.activeDocument) }
            return receipt("full",first,bytes)+receipt("retry",retry,retryBytes)+
                "recoveredGalleryCancelPreservedFirst=true\n"
        } catch(failure:Throwable) {
            primary=failure
            throw failure
        } finally {
            // Never cleanup a row by name or the newest ID. Cleanup must not mask
            // the first camera, review, or transaction assertion in the archive.
            try {
                val owned=ownedPngs()-before
                val current=checkpoint.forProject(probe.copy)
                current?.let { saved ->
                    val uri=saved.uri.toUri()
                    if(uri in owned) registered[uri]=saved
                }
                for((uri,saved) in registered) if(uri in owned) {
                    assertEquals(1,resolver.delete(uri,null,null))
                    checkpoint.forgetIfCurrent(saved)
                }
                assertTrue("Unexpected synthetic Gallery rows remain",(ownedPngs()-before).isEmpty())
            } catch(cleanup:Throwable) {
                val failure=primary
                if(failure==null) throw cleanup else failure.addSuppressed(cleanup)
            }
        }
    }

    private fun verifyCase(context:Context,touch:VerifiedStudioTouch,probe:Case):String {
        val store=ProjectStore.get(context)
        val base=ProjectDocument.empty(probe.source)
        val png=screen(probe.color)
        val media=exactMedia(png)
        val screenshot=File(context.filesDir,"studio/media/${media.sha256}.bin")
        val expected=draft(base,media).fork(probe.copy,!probe.damaged)
        val source=dir(context,probe.source)
        val obstruction=File(source,"project.json.bak")
        val corrupt=png.copyOf().also { it[0]=(it[0].toInt() xor 1).toByte() }
        try {
            assertArrayEquals(png,screenshot.readBytes())
            if(probe.damaged) screenshot.writeBytes(corrupt)
            val gallery=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java)
                .putExtra("studio_test_project",probe.source)).use { scenario ->
                awaitExactRender(scenario,base)
                val baseline=if(probe.damaged) renderedMask(scenario) else null
                val original=reference(scenario,base)
                touch.tap(R.string.project_recovery_copy,StudioActionId.PROJECT_RECOVERY_COPY)
                if(probe.damaged) touch.awaitVisibleLabel(StudioActionId.RECOVERY_MISSING_SCREEN,
                    context.getString(R.string.project_recovery_missing_screen))
                touch.enterProjectName(probe.copy)
                touch.tap(if(probe.damaged) R.string.project_create_layout_copy else R.string.project_create_copy,
                    StudioActionId.CREATE_PROJECT)
                touch.awaitVisibleLabel(StudioActionId.PROJECT_COPY_SAVED,context.getString(R.string.project_copy_saved,probe.copy))
                scenario.onActivity { assertEquals(base,it.activeDocument) }
                touch.tap(R.string.project_copy_open,StudioActionId.OPEN_SAVED_COPY)
                awaitExactRender(scenario,expected)
                if(baseline!=null) {
                    val recovered=renderedMask(scenario)
                    assertTrue("Recovered still silhouette must differ from the original camera",
                        recovered.indices.count { recovered[it]!=baseline[it] }>80)
                }
                verifyGalleryExport(context,touch,scenario,probe,expected,original)
            }
            val saved=store.load(probe.copy).get(15,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found
            assertEquals(expected,saved.value)
            assertArrayEquals(ProjectJson.encode(expected),File(dir(context,probe.copy),"project.json").readBytes())
            assertArrayEquals(if(probe.damaged) corrupt else png,screenshot.readBytes())
            if(probe.damaged) assertNull(saved.value.screenMedia)
            else {
                val texture=store.decodePhoto(media).get(15,TimeUnit.SECONDS)
                try {
                    assertEquals(9,texture.width); assertEquals(7,texture.height)
                    assertEquals(probe.color,texture.getPixel(8,6))
                } finally { texture.recycle() }
            }
            assertArrayEquals(ProjectJson.encode(base),File(source,"project.json").readBytes())
            assertEquals("synthetic obstruction",File(obstruction,"preserve").readText())
            assertEquals(probe.damaged,File(source,"failed-edit-v1").exists())
            return gallery
        } finally {
            File(obstruction,"preserve").delete()
            obstruction.delete()
            store.delete(probe.source).get(15,TimeUnit.SECONDS)
            store.delete(probe.copy).get(15,TimeUnit.SECONDS)
        }
    }
}
