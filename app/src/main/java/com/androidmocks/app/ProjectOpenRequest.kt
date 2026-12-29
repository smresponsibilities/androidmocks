package com.androidmocks.app

import java.io.IOException

/** Only Create (and explicit debug fixtures) may publish a new project. */
internal sealed interface ProjectOpenRequest {
    data object Restore: ProjectOpenRequest
    data class Existing(val id: String): ProjectOpenRequest
    // An explicit handoff from a named copy receipt, never an alias for a Library row.
    data class SavedCopy(val saved:ProjectDocument,val source:ProjectDocument,
        val owner:ProjectEditorSession,val exactLiveRecovery:Boolean):ProjectOpenRequest
    data class Create(val id: String): ProjectOpenRequest
    data class DebugFixture(val id: String): ProjectOpenRequest
}

internal enum class ProjectOpenProblem {
    MISSING, NEWER_SCHEMA, NO_READABLE_REVISION, ALREADY_EXISTS, CHOOSE_PROJECT, SELECTION_UNREADABLE, SAVED_COPY_CHANGED,
}

internal class ProjectOpenException(val problem: ProjectOpenProblem): IOException(problem.name)
