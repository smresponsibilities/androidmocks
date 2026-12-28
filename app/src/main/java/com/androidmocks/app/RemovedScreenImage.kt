package com.androidmocks.app

import java.util.concurrent.atomic.AtomicBoolean

/** One private image kept for an explicit undo in this exact editor session.
 * An unrelated writer or a new image must never inherit it, even for the same
 * project ID. Only an exact in-task Activity recreation may transfer the pin.
 * There is no persisted history, URI, or bitmap.
 */
internal class RemovedScreenImage(
    private val owner:ProjectEditorSession,
    val media:ProjectMedia,
    private val lease:AutoCloseable,
):AutoCloseable {
    private val open=AtomicBoolean(true)

    private fun applies(writer:ProjectEditorSession?,document:ProjectDocument?):Boolean =
        open.get() && writer===owner && document?.projectId==owner.projectId

    fun canRemove(writer:ProjectEditorSession?,document:ProjectDocument?):Boolean =
        applies(writer,document) && document?.screenMedia==media

    fun canRestore(writer:ProjectEditorSession?,document:ProjectDocument?):Boolean =
        applies(writer,document) && document?.screenMedia==null

    /** Transfer, not copy, the lease. The prior Activity's action is then
     * permanently retired even if an old callback still holds this token. */
    fun transferAfterRecreation(prior:ProjectEditorSession,source:ProjectDocument,
        current:ProjectEditorSession,reopened:ProjectDocument):RemovedScreenImage? {
        if(prior===current || current.projectId!=source.projectId || source!=reopened ||
            !canRestore(prior,source) || !open.compareAndSet(true,false)) return null
        return RemovedScreenImage(current,media,lease)
    }

    override fun close() {
        if(open.getAndSet(false)) lease.close()
    }
}
