package com.androidmocks.app

import com.androidmocks.model.StudioBackground
import org.junit.Assert.*
import org.junit.Test

class RemovedScreenImageTest {
    @Test fun allowsOnlyTheExactOwnersAbsentScreenWithoutRollingBackNewSceneEdits() {
        val media=ProjectMedia("c".repeat(64),"image/png",16,32,108)
        val original=ProjectDocument.empty("project").edit(screenMedia=media)
        val owner=ProjectEditorSession(original.projectId,original.revision)
        val otherOwner=ProjectEditorSession(original.projectId,original.revision)
        val edited=original.edit(scene=original.scene.copy(background=StudioBackground.IVORY),screenMedia=null)
        var closed=0
        val removed=RemovedScreenImage(owner,media) { closed++ }
        assertTrue(removed.canRemove(owner,original))
        assertFalse(removed.canRemove(owner,edited))
        assertTrue(removed.canRestore(owner,edited))
        assertFalse(removed.canRestore(owner,original))
        assertFalse(removed.canRestore(otherOwner,edited))
        assertFalse(removed.canRestore(owner,edited.copy(projectId="other")))
        assertFalse(removed.canRestore(owner,edited.edit(screenMedia=media.copy(sha256="d".repeat(64)))))
        removed.close()
        removed.close()
        assertEquals(1,closed)
        assertFalse(removed.canRemove(owner,original))
        assertFalse(removed.canRestore(owner,edited))
    }
}
