package com.androidmocks.app

/** A successful open issues one in-memory writer for this project. Not serialized or restored. */
internal class ProjectEditorSession(val projectId: String,private val revisionFloor: Long) {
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
