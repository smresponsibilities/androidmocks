package com.androidmocks.studio.model

/**
 * Bounded undo/redo stacks of immutable committed states. Pure Kotlin and UI-agnostic: the caller
 * holds the current state, pushes the previous state before applying a change, and pulls restored
 * states back out. Stacks are bounded so long sessions cannot grow without limit.
 */
class EditHistory<T>(private val limit: Int = DEFAULT_LIMIT) {
    private val undoStack = ArrayDeque<T>()
    private val redoStack = ArrayDeque<T>()

    val canUndo: Boolean
        get() = undoStack.isNotEmpty()

    val canRedo: Boolean
        get() = redoStack.isNotEmpty()

    /** Records a state worth returning to, before the change that replaces it is applied. */
    fun pushUndo(state: T) {
        require(limit >= 1) { "History limit must be positive." }
        undoStack.addLast(state)
        while (undoStack.size > limit) undoStack.removeFirst()
        redoStack.clear()
    }

    fun undo(current: T): T? {
        if (undoStack.isEmpty()) return null
        redoStack.addLast(current)
        return undoStack.removeLast()
    }

    fun redo(current: T): T? {
        if (redoStack.isEmpty()) return null
        undoStack.addLast(current)
        return redoStack.removeLast()
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }

    companion object {
        const val DEFAULT_LIMIT = 50
    }
}
