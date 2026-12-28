package com.androidmocks.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import com.androidmocks.model.MotionKeyframe
import com.androidmocks.model.MotionTimeline
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import org.junit.Assert.*

/** Uses the existing isolated Android force-stop gate; no synthetic lifecycle callbacks. */
internal object FailedStudioProcessFixture {
    private const val SOURCE="test-studio-failed-process"
    private const val COPY="test-studio-recovered-process"
    private const val COLOR=-12750193
    private fun screen():ByteArray = ByteArrayOutputStream().use { output ->
        val image=Bitmap.createBitmap(9,7,Bitmap.Config.ARGB_8888)
        try {
            image.eraseColor(COLOR)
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
        val timeline=MotionTimeline(listOf(MotionKeyframe(rig,100_003,700_003),
            MotionKeyframe(rig.orbit(35.0,-11.0),125_007)))
        return original.edit(scene=original.scene.copy(motion=timeline),motionIndex=1,screenMedia=media)
    }
    private fun dir(context:Context)=File(context.filesDir,"studio/projects/$SOURCE")
    private fun obstruction(context:Context)=File(dir(context),"project.json.bak")

    fun prepare(context:Context) {
        val store=ProjectStore.get(context)
        val opened=store.open(ProjectOpenRequest.DebugFixture(SOURCE)).get(15,TimeUnit.SECONDS)
        assertEquals(ProjectDocument.empty(SOURCE),opened.document)
        val path=obstruction(context)
        assertTrue(path.mkdir())
        File(path,"preserve").writeText("synthetic obstruction")
        val png=screen()
        val imported=store.importPhotoStream { png.inputStream() }.get(15,TimeUnit.SECONDS)
        val media=exactMedia(png)
        assertEquals(media,imported.media)
        store.enqueueSave(opened.editorSession,draft(opened.document,media),imported)
        assertTrue(store.flush(SOURCE).get(15,TimeUnit.SECONDS).isFailure)
        assertArrayEquals(ProjectJson.encode(opened.document),File(dir(context),"project.json").readBytes())
        assertTrue(File(dir(context),"failed-edit-v1").isFile)
    }

    fun verify(context:Context,touch:VerifiedStudioTouch) {
        val store=ProjectStore.get(context)
        val base=ProjectDocument.empty(SOURCE)
        val png=screen()
        val media=exactMedia(png)
        val expected=draft(base,media).fork(COPY,true)
        try {
            ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java)
                .putExtra("studio_test_project",SOURCE)).use { scenario ->
                val deadline=SystemClock.elapsedRealtime()+20_000L
                var opened=false
                do {
                    scenario.onActivity { opened=it.activeDocument==base && it.studioViewport!=null }
                    if(!opened) SystemClock.sleep(60)
                } while(!opened && SystemClock.elapsedRealtime()<deadline)
                assertTrue("The original, not its draft, must be open after restart",opened)
                touch.tap(R.string.project_recovery_copy,StudioActionId.PROJECT_RECOVERY_COPY)
                touch.enterProjectName(COPY)
                touch.tap(R.string.project_create_copy,StudioActionId.CREATE_PROJECT)
                touch.awaitVisibleLabel(StudioActionId.PROJECT_COPY_SAVED,context.getString(R.string.project_copy_saved,COPY))
                scenario.onActivity { assertEquals(base,it.activeDocument) }
                touch.tap(R.string.project_copy_open,StudioActionId.OPEN_SAVED_COPY)
                val renderDeadline=SystemClock.elapsedRealtime()+20_000L
                var rendered=false
                do {
                    scenario.onActivity { activity ->
                        rendered=activity.activeDocument==expected && activity.studioViewport?.let {
                            !it.screenPreparationFailed && !it.screenPreparationPending && it.submittedFrameCount>0
                        }==true
                    }
                    if(!rendered) SystemClock.sleep(60)
                } while(!rendered && SystemClock.elapsedRealtime()<renderDeadline)
                assertTrue("The copy, with the exact new screen, must render",rendered)
            }
            val saved=store.load(COPY).get(15,TimeUnit.SECONDS) as ProjectStorage.Loaded.Found
            assertEquals(expected,saved.value)
            assertArrayEquals(ProjectJson.encode(expected),
                File(context.filesDir,"studio/projects/$COPY/project.json").readBytes())
            assertArrayEquals(png,File(context.filesDir,"studio/media/${media.sha256}.bin").readBytes())
            val texture=store.decodePhoto(media).get(15,TimeUnit.SECONDS)
            try {
                assertEquals(9,texture.width); assertEquals(7,texture.height)
                assertEquals(COLOR,texture.getPixel(8,6))
            } finally { texture.recycle() }
            assertArrayEquals(ProjectJson.encode(base),File(dir(context),"project.json").readBytes())
            assertEquals("synthetic obstruction",File(obstruction(context),"preserve").readText())
            assertFalse(File(dir(context),"failed-edit-v1").exists())
        } finally {
            File(obstruction(context),"preserve").delete()
            obstruction(context).delete()
            store.delete(SOURCE).get(15,TimeUnit.SECONDS)
            store.delete(COPY).get(15,TimeUnit.SECONDS)
        }
    }
}
