package com.androidmocks.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.androidmocks.model.MotionEase
import com.androidmocks.model.MotionKeyframe
import com.androidmocks.model.MotionRetiming
import com.androidmocks.model.MotionPreviewCamera
import com.androidmocks.model.MotionTimeline
import com.androidmocks.model.MotionTrim
import com.androidmocks.model.MotionReviewRange
import com.androidmocks.model.StillAspect
import com.androidmocks.model.StudioDevice
import com.androidmocks.model.withStudioRig
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Actual Android JSON and disk transactions, without loading Studio's renderer. */
@RunWith(AndroidJUnit4::class)
class ProjectPersistenceTest {
    @Test fun schemaSixMigratesAndRecoversExportPreferences() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir,"schema-six-"+UUID.randomUUID())
        try { checkProjectJson(root) } finally { root.deleteRecursively() }
    }

    @Test fun persistOneRetimedMotionAndKeepItsDormantMoveAndOutputRecipe() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(context.cacheDir,"retimed-motion-"+UUID.randomUUID())
        val io=ScheduledThreadPoolExecutor(1)
        val files=ProjectStorage(root,ProjectJson)
        val store=ProjectStore({files},{error("No source photo requested")},io,root)
        try {
            val base=ProjectDocument.empty("retime")
            val a=StudioDevice.PHONE.homeRig()
            val b=a.orbit(35.0,-10.0)
            val source=MotionTimeline(listOf(MotionKeyframe(a,325_001,700_001,MotionEase.EASE_IN),
                MotionKeyframe(b,90_000,55_000,MotionEase.EASE_OUT)))
            val saved=base.edit(scene=base.scene.copy(motion=source),motionIndex=1,
                stillExport=StillExportRecipe(StillAspect.STORY,1080))
            files.createNew(saved)
            val opened=store.open(ProjectOpenRequest.Existing(saved.projectId)).get(10,TimeUnit.SECONDS)
            val before=opened.document
            val edited=before.edit(scene=checkNotNull(MotionRetiming.edit(before.scene,checkNotNull(before.scene.motion),2_750_000)))
            store.enqueueSave(opened.editorSession,edited)
            store.flush(edited.projectId).get(10,TimeUnit.SECONDS).getOrThrow()
            val reopened=store.open(ProjectOpenRequest.Existing(edited.projectId)).get(10,TimeUnit.SECONDS).document
            assertEquals(edited,reopened)
            assertEquals(2_750_000L,reopened.scene.motion?.durationUs)
            assertEquals(55_000L,reopened.scene.motion?.keyframes?.last()?.transitionUs)
            assertEquals(1,reopened.motionIndex)
            assertEquals(saved.stillExport,reopened.stillExport)
            assertArrayEquals(ProjectJson.encode(saved),File(root,"projects/retime/project.json.bak").readBytes())
        } finally { io.shutdownNow(); io.awaitTermination(10,TimeUnit.SECONDS); root.deleteRecursively() }
    }


    @Test fun previewTakePersistsTheStillCameraWithoutReauthoringMotion() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(context.cacheDir,"preview-camera-"+UUID.randomUUID())
        val io=ScheduledThreadPoolExecutor(1)
        val files=ProjectStorage(root,ProjectJson)
        val store=ProjectStore({files},{error("No source photo requested")},io,root)
        try {
            val base=ProjectDocument.empty("camera")
            val a=StudioDevice.PHONE.homeRig()
            val b=a.orbit(75.0,-14.0)
            val motion=MotionTimeline(listOf(MotionKeyframe(a,50_000,120_000,MotionEase.EASE_IN),MotionKeyframe(b,400_000)))
            val saved=base.edit(scene=base.scene.copy(motion=motion),motionIndex=1,stillExport=StillExportRecipe(StillAspect.STORY,1080))
            files.createNew(saved)
            val opened=store.open(ProjectOpenRequest.Existing(saved.projectId)).get(10,TimeUnit.SECONDS)
            val timeline=checkNotNull(opened.document.scene.motion)
            val sampled=checkNotNull(MotionPreviewCamera.sample(opened.document.scene,timeline,120_003))
            val taken=checkNotNull(opened.editorSession.edit(opened.document) { it.edit(scene=sampled) })
            store.enqueueSave(opened.editorSession,taken)
            store.flush(taken.projectId).get(10,TimeUnit.SECONDS).getOrThrow()
            val reopened=store.open(ProjectOpenRequest.Existing(taken.projectId)).get(10,TimeUnit.SECONDS).document
            assertEquals(taken,reopened)
            assertEquals(sampled.studioRig,reopened.scene.studioRig)
            assertArrayEquals(timeline.encode(),checkNotNull(reopened.scene.motion).encode(),0.0)
            assertEquals(saved.motionIndex,reopened.motionIndex)
            assertEquals(saved.stillExport,reopened.stillExport)
        } finally { io.shutdownNow(); io.awaitTermination(10,TimeUnit.SECONDS); root.deleteRecursively() }
    }

    @Test fun confirmationSavesOnlyTrimmedMotionAndLeavesOriginalInProjectBackup() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(context.cacheDir,"trimmed-motion-"+UUID.randomUUID())
        val io=ScheduledThreadPoolExecutor(1)
        val files=ProjectStorage(root,ProjectJson)
        val store=ProjectStore({files},{error("No media operation expected")},io,root)
        try {
            val base=ProjectDocument.empty("trim")
            val a=StudioDevice.PHONE.homeRig()
            val b=a.orbit(100.0,-14.0).dolly(.9)
            val c=a.orbit(-31.0,35.0)
            val source=MotionTimeline(listOf(MotionKeyframe(a,50_011,120_000,MotionEase.EASE_IN),
                MotionKeyframe(b,0,0),MotionKeyframe(c,400_000)))
            val saved=base.edit(scene=base.scene.withStudioRig(b).copy(motion=source),motionIndex=1,
                stillExport=StillExportRecipe(StillAspect.STORY,1080))
            files.createNew(saved)
            val opened=store.open(ProjectOpenRequest.Existing(saved.projectId)).get(10,TimeUnit.SECONDS)
            val current=checkNotNull(opened.document.scene.motion)
            val range=checkNotNull(MotionReviewRange.create(current,119_003,170_011))
            val clipped=checkNotNull(MotionTrim.edit(opened.document.scene,range))
            val changed=checkNotNull(opened.editorSession.edit(opened.document) { it.edit(scene=clipped,motionIndex=0) })
            store.enqueueSave(opened.editorSession,changed)
            store.flush(changed.projectId).get(10,TimeUnit.SECONDS).getOrThrow()
            val reopening=store.open(ProjectOpenRequest.Existing(changed.projectId)).get(10,TimeUnit.SECONDS).document
            val motion=checkNotNull(reopening.scene.motion)
            assertEquals(changed,reopening)
            assertEquals(51_008L,motion.durationUs)
            assertEquals(b,motion.keyframes[1].rig)
            assertEquals(c,motion.evaluate(motion.durationUs))
            assertEquals(saved.scene, reopening.scene.copy(motion=source))
            assertEquals(saved.stillExport,reopening.stillExport)
            assertArrayEquals(ProjectJson.encode(saved),File(root,"projects/trim/project.json.bak").readBytes())
        } finally { io.shutdownNow(); io.awaitTermination(10,TimeUnit.SECONDS); root.deleteRecursively() }
    }

}
