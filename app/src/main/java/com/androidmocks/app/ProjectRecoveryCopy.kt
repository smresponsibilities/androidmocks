package com.androidmocks.app

import com.androidmocks.model.Scene

/** A user can save these unsaved edits under a different name, without changing
 * the original or borrowing a newer editor's authority. Only the exact still-open
 * snapshot that offered recovery can supply a copy. */
internal class ProjectRecoveryCopy(val source:ProjectDocument,private val owner:ProjectEditorSession) {
    init { require(owner.projectId==source.projectId) }
    fun resolve(current:ProjectDocument?,writer:ProjectEditorSession?,scene:Scene,motionIndex:Int):ProjectDocument? =
        source.takeIf { owner===writer && source==current && scene==source.scene && motionIndex==source.motionIndex }
}
