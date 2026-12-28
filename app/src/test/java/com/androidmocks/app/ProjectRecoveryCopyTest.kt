package com.androidmocks.app

import com.androidmocks.model.MotionKeyframe
import com.androidmocks.model.MotionTimeline
import com.androidmocks.model.StudioBackground
import org.junit.Assert.*
import org.junit.Test

class ProjectRecoveryCopyTest {
    @Test fun copyRequiresTheExactPresentedWriterSceneRevisionAndSelection() {
        val original=ProjectDocument.empty("source")
        val rig=checkNotNull(original.scene.studioRig)
        val source=original.edit(scene=original.scene.copy(
            motion=MotionTimeline(listOf(MotionKeyframe(rig,holdUs=600_000)))))
        val owner=ProjectEditorSession(original.projectId,original.revision)
        val move=ProjectRecoveryCopy(source,owner)
        assertSame(source,move.resolve(source,owner,source.scene,0))
        assertNull(move.resolve(source,ProjectEditorSession(source.projectId,0),source.scene,0))
        assertNull(move.resolve(original,owner,source.scene,0))
        assertNull(move.resolve(source.copy(revision=source.revision+1),owner,source.scene,0))
        assertNull(move.resolve(source.fork("other",false),owner,source.scene,0))
        assertNull(move.resolve(source,owner,source.scene.copy(background=StudioBackground.IVORY),0))
        assertNull(move.resolve(source,owner,source.scene,1))
    }
}
