package com.androidmocks.app

internal enum class ProjectDialogExit { CANCEL_BUTTON, BACK, BACKDROP, OPEN_STAGE_LIBRARY }

/** A queued action from an outgoing dialog must never close the replacement. */
internal fun canCloseProjectDialog(open:Boolean, busy:Boolean, current:Long, requested:Long):Boolean =
    open && !busy && current==requested

/** Close is a state transition first. Only an accepted close releases this window's IME. */
internal fun finishProjectDialogDismissal(request:()->Boolean, releaseInput:()->Unit):Boolean {
    if(!request()) return false
    releaseInput()
    return true
}
