package com.androidmocks.app

import androidx.lifecycle.ViewModel

/** Activity task memory, not saved state. Owns at most one app-private media
 * lease while the old viewport dies and its exact source is reopened. */
internal class RetainedScreenRemoval : ViewModel() {
    private data class Pending(val owner:ProjectEditorSession,val source:ProjectDocument,
        val removed:RemovedScreenImage,val release:(RemovedScreenImage)->Unit)
    private var pending:Pending?=null

    fun park(owner:ProjectEditorSession,source:ProjectDocument,removed:RemovedScreenImage,
        release:(RemovedScreenImage)->Unit):Boolean {
        if(!removed.canRestore(owner,source)) return false
        if(pending?.removed===removed) return true
        discard()
        pending=Pending(owner,source,removed,release)
        return true
    }

    fun claim(owner:ProjectEditorSession,reopened:ProjectDocument):RemovedScreenImage? {
        val held=pending ?: return null
        pending=null
        val rebound=held.removed.transferAfterRecreation(held.owner,held.source,owner,reopened)
        if(rebound==null) held.release(held.removed)
        return rebound
    }

    fun discard() {
        val held=pending ?: return
        pending=null
        held.release(held.removed)
    }

    // This drops an abandoned rotation even if no replacement Activity ever
    // claims it. The supplied release runs on the app's private storage lane.
    override fun onCleared() { discard() }
}
