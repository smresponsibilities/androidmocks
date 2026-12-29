package com.androidmocks.app

/** A successful open issues one in-memory writer for this project. Not serialized or restored. */
internal class ProjectEditorSession(val projectId: String,private val revisionFloor: Long,
    internal val durableAtOpen:ProjectDocument?=null) {
    /** A recovered document retains its on-disk revision until the user actually changes it. */
    fun edit(current: ProjectDocument,change:(ProjectDocument)->ProjectDocument): ProjectDocument? {
        require(current.projectId==projectId)
        val baseRevision=maxOf(current.revision,revisionFloor)
        // Check a no-op without minting a revision or overflowing a full revision sequence.
        val editableRevision=baseRevision.coerceAtMost(ProjectDocument.MAX_REVISION-1)
        val base=if(editableRevision==current.revision) current else current.copy(revision=editableRevision)
        val next=change(base)
        if(next==base) return current
        return next.takeIf { baseRevision<ProjectDocument.MAX_REVISION }
    }

    /** Merely opening, quitting or foregrounding a recovered scene never installs its backup. */
    fun hasNewEdit(value: ProjectDocument): Boolean = value.projectId==projectId && value.revision>revisionFloor
}


// Process-local Activity recreation only. The serial storage lane transfers this
// authority if another recreation happens before the first result reaches UI.
internal class ProjectRecreationDraft(val document:ProjectDocument, writer:ProjectEditorSession,
    savedRecovery:ProjectOpenRequest.SavedCopy?=null,pendingRecovery:PendingRecoveryCopy?=null) {
    init { require(writer.hasNewEdit(document)) }
    private var owner=writer
    private var rebound=false
    private var recovery=savedRecovery?.takeIf {
        it.canReviewFrom(document,writer,document.scene,document.motionIndex,false)
    }
    private var inFlight=pendingRecovery?.takeIf { it.belongsTo(document,writer) }
    @Synchronized fun accepts(writer:ProjectEditorSession?,pending:ProjectDocument?,durable:ProjectDocument,
        expectedDurable:ProjectDocument?) =
        owner===writer && document==pending && durable==expectedDurable && document.revision>durable.revision

    @Synchronized fun rebind(writer:ProjectEditorSession) {
        require(writer.projectId==document.projectId)
        owner=writer
        rebound=true
    }

    /** No disk or Bundle token. Only the UI installing the exact resumed
     * writer can claim the saved receipt once, after the storage lane rebound. */
    @Synchronized fun takeRecoveryCopy(current:ProjectDocument,writer:ProjectEditorSession):ProjectOpenRequest.SavedCopy? {
        if(!rebound || owner!==writer || current!=document) return null
        val receipt=inFlight?.completedReceipt() ?: recovery
        inFlight=null
        recovery=null
        return receipt?.copy(owner=writer)
    }
}
