package com.androidmocks.app

import com.androidmocks.model.MotionEase
import com.androidmocks.model.MotionKeyframe
import com.androidmocks.model.MotionStoryboard
import com.androidmocks.model.MotionTimeline
import com.androidmocks.model.PoseShelf
import com.androidmocks.model.StillAspect
import org.junit.Assert.*
import org.junit.Test

class MotionStoryboardProjectTest {
    @Test fun organizeAndForkKeepResolvedCompositionAndPrivateStill() {
        val blank = ProjectDocument.empty("storyboard")
        val a = checkNotNull(blank.scene.studioRig)
        val b = a.orbit(130.0,-18.0).pan(.042,-.026)
        val timeline = MotionTimeline(listOf(
            MotionKeyframe(a,150_001,400_099,MotionEase.EASE_OUT),MotionKeyframe(b,123_457),
        ))
        val media = ProjectMedia("a".repeat(64),"image/png",720,1536,1500)
        val recipe = StillExportRecipe(StillAspect.STORY,2048,StillFormat.JPEG,false)
        var current = blank.edit(scene=blank.scene.copy(motion=timeline,poses=PoseShelf.Empty.save("Hero",a)),
            screenMedia=media,screenFit="COVER",stillExport=recipe)
        val original = current
        for (command in listOf(MotionStoryboard.Command.DUPLICATE,MotionStoryboard.Command.MOVE_EARLIER,
            MotionStoryboard.Command.REVERSE,MotionStoryboard.Command.MOVE_EARLIER,MotionStoryboard.Command.MOVE_LATER)) {
            val old = current
            val edit = requireNotNull(MotionStoryboard.edit(requireNotNull(old.scene.motion),old.motionIndex,command))
            current = old.edit(scene=edit.applyTo(old.scene),motionIndex=edit.selectedIndex)
            assertEquals(old.revision+1,current.revision)
            assertEquals(media,current.screenMedia)
            assertEquals(setOf(media.sha256),current.mediaHashes)
            assertEquals(recipe,current.stillExport)
            assertEquals("COVER",current.screenFit)
            assertEquals(original.scene.poses,current.scene.poses)
            assertEquals(edit.timeline,current.scene.motion)
            assertEquals(current.scene.studioRig,edit.timeline.keyframes[current.motionIndex].rig)
        }
        val layout = current.fork("fresh-layout",false)
        assertEquals(current.scene,layout.scene)
        assertEquals(current.motionIndex,layout.motionIndex)
        assertEquals(recipe,layout.stillExport)
        assertTrue(layout.mediaHashes.isEmpty())
        assertEquals(timeline,original.scene.motion)
        assertEquals(0,original.motionIndex)
    }
}
