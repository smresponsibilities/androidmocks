package com.androidmocks.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import com.androidmocks.model.MotionKeyframe
import com.androidmocks.model.MotionTimeline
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
    private val complete=Case("test-studio-failed-process","test-studio-recovered-process",0xff3d728f.toInt(),false)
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

    fun verify(context:Context,touch:VerifiedStudioTouch) {
        for(probe in listOf(complete,partial)) verifyCase(context,touch,probe)
    }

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

    private fun verifyCase(context:Context,touch:VerifiedStudioTouch,probe:Case) {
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
            ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java)
                .putExtra("studio_test_project",probe.source)).use { scenario ->
                awaitExactRender(scenario,base)
                val baseline=if(probe.damaged) renderedMask(scenario) else null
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
        } finally {
            File(obstruction,"preserve").delete()
            obstruction.delete()
            store.delete(probe.source).get(15,TimeUnit.SECONDS)
            store.delete(probe.copy).get(15,TimeUnit.SECONDS)
        }
    }
}
