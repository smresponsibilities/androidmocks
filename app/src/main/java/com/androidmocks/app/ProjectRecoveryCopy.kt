package com.androidmocks.app

import com.androidmocks.model.Scene
import java.util.concurrent.Future

/** A user can save these unsaved edits under a different name, without changing
 * the original or borrowing a newer editor's authority. Only the exact still-open
 * snapshot that offered recovery can supply a copy. */
internal class ProjectRecoveryCopy(val source:ProjectDocument,private val owner:ProjectEditorSession,
    val failedBase:ProjectDocument?=null,val mediaAvailable:Boolean=true) {
    private val expected=failedBase ?: source
    init {
        require(owner.projectId==source.projectId && expected.projectId==source.projectId)
        require(failedBase==null || failedBase.revision<source.revision)
    }
    fun resolve(current:ProjectDocument?,writer:ProjectEditorSession?,scene:Scene,motionIndex:Int):ProjectDocument? =
        source.takeIf { owner===writer && expected==current && scene==expected.scene && motionIndex==expected.motionIndex }
}

/** The receipt may be reviewed after dismissing the modal, but never carried
 * to another editor, a later source revision, or a fork that left media behind. */
internal fun ProjectOpenRequest.SavedCopy.canReviewFrom(current:ProjectDocument?,writer:ProjectEditorSession?,
    scene:Scene,motionIndex:Int,gestureActive:Boolean):Boolean =
    exactLiveRecovery && matchesLiveEditor(current,writer,scene,motionIndex,gestureActive)

internal fun ProjectOpenRequest.SavedCopy.matchesLiveEditor(current:ProjectDocument?,writer:ProjectEditorSession?,
    scene:Scene,motionIndex:Int,gestureActive:Boolean):Boolean =
    owner===writer && source==current && source.scene==scene && source.motionIndex==motionIndex && !gestureActive

/** A user-confirmed full fork already queued on the project lane. Rotation
 * may occur before its Activity callback sees the durable result. */
internal class PendingRecoveryCopy(
    val source:ProjectDocument,private val owner:ProjectEditorSession,
    private val destinationId:String,private val result:Future<ProjectDocument>,
) {
    fun belongsTo(document:ProjectDocument,writer:ProjectEditorSession):Boolean =
        source==document && owner===writer

    fun completedReceipt():ProjectOpenRequest.SavedCopy? {
        // Studio opens its replacement on the same serial lane after the fork.
        // Never wait for I/O on the Activity thread, or infer success from a name.
        if(!result.isDone) return null
        val saved=runCatching { result.get() }.getOrNull() ?: return null
        if(saved.projectId!=destinationId || saved.projectId==source.projectId ||
            saved!=source.fork(destinationId,source.screenMedia!=null)) return null
        return ProjectOpenRequest.SavedCopy(saved,source,owner,exactLiveRecovery=true)
    }
}
