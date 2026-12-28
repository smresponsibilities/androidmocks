package com.androidmocks.app

import com.androidmocks.model.EditorState

/** Bounded scene history for Activity recreation in this task only.
 * Holds no bitmap, native object, export authority or disk serialization. */
internal class EditorHistoryResume private constructor(
    private val source:ProjectDocument,
    private val editor:EditorState,
    private val gestureSerial:Long,
) {
    data class Restored(val editor:EditorState,val gestureSerial:Long)

    fun restore(reopened:ProjectDocument, exactSourceAvailable:Boolean):Restored? {
        if(!exactSourceAvailable || source!=reopened) return null
        return editor.resumeEquivalentScene(reopened.scene)?.let { Restored(it,gestureSerial) }
    }

    companion object {
        fun capture(source:ProjectDocument,editor:EditorState,motionIndex:Int,gestureSerial:Long):EditorHistoryResume? =
            if(gestureSerial>=0 && editor.activeGestureId==null && source.scene==editor.scene &&
                source.motionIndex==motionIndex && (editor.canUndo || editor.canRedo))
                EditorHistoryResume(source,editor,gestureSerial)
            else null
    }
}
