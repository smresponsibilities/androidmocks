package com.androidmocks.app

import java.util.concurrent.atomic.AtomicBoolean

/** One private image kept for an explicit undo in this exact editor session.
 * A different writer or a new image must never inherit it, even for the same project ID.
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

    override fun close() {
        if(open.getAndSet(false)) lease.close()
    }
}
