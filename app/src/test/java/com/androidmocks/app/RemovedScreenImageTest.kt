package com.androidmocks.app

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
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

    @Test fun exactRecreationTransfersAUniquePinAndRetiresEveryOldAction() {
        val source=ProjectDocument.empty("rotated").edit(scene=ProjectDocument.empty("rotated").scene.copy(
            background=StudioBackground.IVORY))
        val original=ProjectEditorSession(source.projectId,0)
        val media=ProjectMedia("d".repeat(64),"image/png",16,32,108)
        var released=0
        val token=RemovedScreenImage(original,media) { released++ }
        val holder=RetainedScreenRemoval()
        assertTrue(holder.park(original,source,token,RemovedScreenImage::close))
        val reopened=ProjectEditorSession(source.projectId,source.revision)
        val rebound=checkNotNull(holder.claim(reopened,source.copy()))
        assertEquals(media,rebound.media)
        assertFalse(token.canRestore(original,source))
        assertFalse(token.canRestore(reopened,source))
        assertTrue(rebound.canRestore(reopened,source))
        assertNull(holder.claim(reopened,source))
        token.close()
        holder.discard()
        assertEquals(0,released)
        rebound.close()
        rebound.close()
        assertEquals(1,released)
    }

    @Test fun changedSameNameOrOtherProjectReleasesOriginalAndCannotRecoverItLater() {
        val source=ProjectDocument.empty("source")
        val original=ProjectEditorSession(source.projectId,0)
        val media=ProjectMedia("d".repeat(64),"image/png",16,32,108)
        for(changed in listOf(source.edit(scene=source.scene.copy(background=StudioBackground.IVORY)),
                source.copy(revision=source.revision+1),source.copy(projectId="different"),source.edit(screenMedia=media))) {
            var released=0
            val token=RemovedScreenImage(original,media) { released++ }
            val holder=RetainedScreenRemoval()
            assertTrue(holder.park(original,source,token,RemovedScreenImage::close))
            assertNull(holder.claim(ProjectEditorSession(changed.projectId,changed.revision),changed))
            assertEquals(1,released)
            assertNull(holder.claim(ProjectEditorSession(source.projectId,0),source))
            assertFalse(token.canRestore(original,source))
        }
    }

    @Test fun abandonedActivityStoreClosesItsParkedLeaseExactlyOnce() {
        val source=ProjectDocument.empty("abandoned")
        val original=ProjectEditorSession(source.projectId,0)
        var released=0
        val token=RemovedScreenImage(original,ProjectMedia("d".repeat(64),"image/png",16,32,108)) { released++ }
        val lifecycle=ViewModelStore()
        val holder=ViewModelProvider.create(lifecycle,ViewModelProvider.NewInstanceFactory())[RetainedScreenRemoval::class]
        assertTrue(holder.park(original,source,token,RemovedScreenImage::close))
        assertEquals(0,released)
        lifecycle.clear()
        lifecycle.clear()
        assertEquals(1,released)
        assertFalse(token.canRestore(original,source))
    }
}
