package com.example.ui.cardstudio

import com.example.data.card.CardTemplate

/**
 * Bounded 30-step Undo/Redo history stack for CardTemplate edits.
 * Pure Kotlin for deterministic unit testing and zero memory bloat.
 */
class CardStudioUndoStack(
    private val maxSteps: Int = DEFAULT_MAX_STEPS
) {
    private val undoDeque = ArrayDeque<CardTemplate>()
    private val redoDeque = ArrayDeque<CardTemplate>()

    val canUndo: Boolean get() = undoDeque.isNotEmpty()
    val canRedo: Boolean get() = redoDeque.isNotEmpty()
    val undoSize: Int get() = undoDeque.size
    val redoSize: Int get() = redoDeque.size

    /**
     * Records [previousState] before applying a new edit. Clears any redo branch.
     * Skips recording if [previousState] is identical to the most recent undo snapshot.
     */
    fun recordBeforeChange(previousState: CardTemplate) {
        if (undoDeque.lastOrNull() == previousState) return
        undoDeque.addLast(previousState)
        while (undoDeque.size > maxSteps) {
            undoDeque.removeFirst()
        }
        redoDeque.clear()
    }

    /**
     * Pops the latest snapshot from undo stack and pushes [currentState] onto redo stack.
     * Returns null when there is nothing to undo.
     */
    fun undo(currentState: CardTemplate): CardTemplate? {
        val previous = undoDeque.removeLastOrNull() ?: return null
        redoDeque.addLast(currentState)
        while (redoDeque.size > maxSteps) {
            redoDeque.removeFirst()
        }
        return previous
    }

    /**
     * Pops the latest snapshot from redo stack and pushes [currentState] onto undo stack.
     * Returns null when there is nothing to redo.
     */
    fun redo(currentState: CardTemplate): CardTemplate? {
        val next = redoDeque.removeLastOrNull() ?: return null
        undoDeque.addLast(currentState)
        while (undoDeque.size > maxSteps) {
            undoDeque.removeFirst()
        }
        return next
    }

    fun clear() {
        undoDeque.clear()
        redoDeque.clear()
    }

    companion object {
        const val DEFAULT_MAX_STEPS = 30
    }
}
