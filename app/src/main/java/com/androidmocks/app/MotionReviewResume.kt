package com.androidmocks.app

import com.androidmocks.model.MotionReviewRange
import com.androidmocks.model.MotionReviewScope
import java.nio.ByteBuffer
import java.security.MessageDigest

/** A paused review, never an export authorization, renderer, or running clock.
 * Live configuration continuity has structural equality; a saved bookmark
 * holds only a bounded set of primitives tied to the exact committed scene.
 */
internal class MotionReviewResume private constructor(
    private val source:ProjectDocument,
    private val cursor:Cursor,
) {
    data class Review(val timeUs:Long?,val scope:MotionReviewScope,val range:MotionReviewRange?,val repeat:Boolean)

    private data class Cursor(val timeUs:Long?,val scope:MotionReviewScope,val bounds:Pair<Long,Long>?,val repeat:Boolean) {
        fun bind(opened:ProjectDocument):Review? {
            val timeline=opened.scene.motion ?: return null
            if(timeUs!=null && timeUs !in 0..timeline.durationUs) return null
            val range=bounds?.let { MotionReviewRange.create(timeline,it.first,it.second) ?: return null }
            if(scope!=MotionReviewScope.WHOLE && scope.window(timeline,opened.motionIndex,range)==null) return null
            if(timeUs==null && scope==MotionReviewScope.WHOLE && range==null && !repeat) return null
            return Review(timeUs,scope,range,repeat)
        }
    }

    fun restore(opened:ProjectDocument,cleanOpen:Boolean):Review? =
        if(cleanOpen && opened==source) cursor.bind(opened) else null

    fun bookmark(committed:ProjectDocument,manifestDigest:ByteArray):ByteArray? {
        if(committed!=source || manifestDigest.size!=DIGEST_BYTES) return null
        // No project content, URI, or project identifier in the bookmark.
        return ByteBuffer.allocate(BOOKMARK_BYTES)
            .put(VERSION).put(manifestDigest)
            .putLong(cursor.timeUs ?: ABSENT)
            .putInt(cursor.scope.wire())
            .putLong(cursor.bounds?.first ?: ABSENT).putLong(cursor.bounds?.second ?: ABSENT)
            .put((if(cursor.repeat) 1 else 0).toByte()).array()
    }

    companion object {
        private const val VERSION:Byte=1
        private const val DIGEST_BYTES=32
        private const val ABSENT=-1L
        const val BOOKMARK_BYTES=1+DIGEST_BYTES+3*Long.SIZE_BYTES+Int.SIZE_BYTES+1

        // Explicit IDs; declaration order is not a persistence format.
        private fun MotionReviewScope.wire()=when(this) {
            MotionReviewScope.WHOLE -> 1
            MotionReviewScope.SELECTED -> 2
            MotionReviewScope.CUSTOM -> 3
        }

        fun capture(source:ProjectDocument,timeUs:Long?,scope:MotionReviewScope,
            range:MotionReviewRange?,repeat:Boolean):MotionReviewResume? {
            val timeline=source.scene.motion ?: return null
            val limits=range?.let { it.forTimeline(timeline) ?: return null }
            val cursor=Cursor(timeUs,scope,limits?.let { it.startUs to it.endUs },repeat)
            return if(cursor.bind(source)!=null) MotionReviewResume(source,cursor) else null
        }

        fun restoreBookmark(opened:ProjectDocument,encoded:ByteArray,manifestDigest:ByteArray):Review? {
            if(encoded.size!=BOOKMARK_BYTES || manifestDigest.size!=DIGEST_BYTES) return null
            val input=ByteBuffer.wrap(encoded)
            if(input.get()!=VERSION) return null
            val stored=ByteArray(DIGEST_BYTES).also { input.get(it) }
            if(!MessageDigest.isEqual(stored,manifestDigest)) return null
            val time=input.long
            val scope=when(input.int) {
                1 -> MotionReviewScope.WHOLE
                2 -> MotionReviewScope.SELECTED
                3 -> MotionReviewScope.CUSTOM
                else -> return null
            }
            val start=input.long
            val end=input.long
            val range=when {
                start==ABSENT && end==ABSENT -> null
                start>=0 && end>=0 -> start to end
                else -> return null
            }
            val repeat=when(input.get().toInt()) { 0 -> false; 1 -> true; else -> return null }
            return Cursor(time.takeUnless { it==ABSENT },scope,range,repeat).bind(opened)
        }
    }
}
