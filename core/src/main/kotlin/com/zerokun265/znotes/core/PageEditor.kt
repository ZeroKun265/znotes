package com.zerokun265.znotes.core

/**
 * Undo/redo for one page's strokes. Every [add] or [erase] is a single step; [erase]
 * removes every matching stroke in one step so one erase drag undoes back to before it.
 * State is kept as immutable list snapshots, so old steps never mutate.
 */
class PageEditor(initialStrokes: List<Stroke> = emptyList()) {

    private var strokes = initialStrokes
    private val undo = mutableListOf<List<Stroke>>()
    private val redo = mutableListOf<List<Stroke>>()

    val currentStrokes: List<Stroke> get() = strokes

    fun add(stroke: Stroke) {
        undo.add(strokes)
        redo.clear()
        strokes = strokes + stroke
    }

    fun erase(toRemove: List<Stroke>) {
        if (toRemove.isEmpty()) return
        undo.add(strokes)
        redo.clear()
        strokes = strokes.filterNot { toRemove.contains(it) }
    }

    fun undo(): Boolean {
        if (undo.isEmpty()) return false
        redo.add(strokes)
        strokes = undo.removeLast()
        return true
    }

    fun redo(): Boolean {
        if (redo.isEmpty()) return false
        undo.add(strokes)
        strokes = redo.removeLast()
        return true
    }

    fun canUndo(): Boolean = undo.isNotEmpty()
    fun canRedo(): Boolean = redo.isNotEmpty()

    /** Drops all history, e.g. when a new page is created. */
    fun reset() {
        undo.clear()
        redo.clear()
    }
}
