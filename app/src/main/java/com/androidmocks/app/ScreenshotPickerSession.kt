package com.androidmocks.app

import java.util.UUID

/** Main-thread transaction. A provider result belongs to one launch and one open project editor. */
internal class ScreenshotPickerSession {
    internal enum class Outcome { UNKNOWN, CANCELLED, REJECTED, DECODE }
    internal class Attempt internal constructor(val key: String,private val owner: ProjectEditorSession,
        private val previousImage: ProjectMedia?) {
        fun appliesTo(writer: ProjectEditorSession?,current: ProjectDocument?): Boolean =
            owner===writer && current?.projectId==owner.projectId && current.screenMedia==previousImage
    }
    private var pending: Attempt?=null
    private var decoding: Attempt?=null
    val waitingKey: String? get()=pending?.key

    fun begin(writer: ProjectEditorSession?,current: ProjectDocument?): Attempt? {
        if (writer==null || current==null || writer.projectId!=current.projectId || pending!=null || decoding!=null) return null
        return Attempt(PREFIX+UUID.randomUUID(),writer,current.screenMedia).also { pending=it }
    }

    fun accept(attempt: Attempt,writer: ProjectEditorSession?,current: ProjectDocument?,scheme: String?,
        blocked: Boolean): Outcome {
        if (pending!==attempt) return Outcome.UNKNOWN
        pending=null
        if (scheme==null) return Outcome.CANCELLED
        if (scheme!="content" || blocked || !attempt.appliesTo(writer,current)) return Outcome.REJECTED
        decoding=attempt
        return Outcome.DECODE
    }

    fun failLaunch(attempt: Attempt) {
        if (pending===attempt) pending=null
    }

    /** Only the matching completion may retire the decode. Ownership is checked again at handoff. */
    fun finish(attempt: Attempt,writer: ProjectEditorSession?,current: ProjectDocument?): Boolean {
        if (decoding!==attempt) return false
        decoding=null
        return attempt.appliesTo(writer,current)
    }

    fun invalidate() { pending=null; decoding=null }

    companion object {
        private const val PREFIX="studio.screenshot."
        private val KEY=Regex("studio\\.screenshot\\.[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
        /** Keep only opaque keys, never media URI, source identity or a live authorization. */
        fun restorableKeys(previous: List<String>?,waitingKey: String?): List<String> =
            (previous.orEmpty()+listOfNotNull(waitingKey)).filter(KEY::matches).distinct().takeLast(8)
    }
}
