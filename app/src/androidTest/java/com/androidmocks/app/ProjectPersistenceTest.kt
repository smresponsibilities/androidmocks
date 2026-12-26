package com.androidmocks.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.androidmocks.model.MotionEase
import com.androidmocks.model.MotionKeyframe
import com.androidmocks.model.MotionRetiming
import com.androidmocks.model.MotionTimeline
import com.androidmocks.model.StillAspect
import com.androidmocks.model.StudioDevice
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
        val store=ProjectStore({files},{error("No source photo requested")},io)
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

}
