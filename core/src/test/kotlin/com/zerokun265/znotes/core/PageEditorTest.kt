package com.zerokun265.znotes.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PageEditorTest {

    private val a = Stroke(listOf(Point(0f, 0f)), 0, 3f)
    private val b = Stroke(listOf(Point(1f, 1f)), 0, 3f)
    private val c = Stroke(listOf(Point(2f, 2f)), 0, 3f)

    @Test
    fun addAppendsAndTracksUndo() {
        val editor = PageEditor()
        editor.add(a)
        assertEquals(1, editor.currentStrokes.size)
        assertTrue(editor.canUndo())
        assertFalse(editor.canRedo())
    }

    @Test
    fun undoRedoReturnThroughState() {
        val editor = PageEditor()
        editor.add(a)
        editor.add(b)
        assertEquals(2, editor.currentStrokes.size)
        assertTrue(editor.undo())
        assertEquals(1, editor.currentStrokes.size)
        assertTrue(editor.canRedo())
        assertTrue(editor.redo())
        assertEquals(2, editor.currentStrokes.size)
    }

    @Test
    fun addAfterUndoClearsRedo() {
        val editor = PageEditor()
        editor.add(a)
        editor.add(b)
        editor.undo()
        editor.add(c)
        assertEquals(2, editor.currentStrokes.size)
        assertFalse(editor.canRedo())
    }

    @Test
    fun eraseIsSingleUndoStep() {
        val editor = PageEditor(listOf(a, b, c))
        editor.erase(listOf(a, c))
        assertEquals(listOf(b), editor.currentStrokes)
        assertTrue(editor.undo())
        assertEquals(listOf(a, b, c), editor.currentStrokes)
    }

    @Test
    fun eraseEmptyIsNoOp() {
        val editor = PageEditor(listOf(a, b))
        editor.erase(emptyList())
        assertEquals(2, editor.currentStrokes.size)
        assertFalse(editor.canUndo())
    }

    @Test
    fun undoOnEmptyReturnsFalse() {
        val editor = PageEditor()
        assertFalse(editor.undo())
    }

    @Test
    fun historySnapshotsAreImmutable() {
        val editor = PageEditor()
        editor.add(a)
        val snapshotBefore = editor.currentStrokes
        editor.add(b)
        assertEquals(1, snapshotBefore.size)
    }

    @Test
    fun resetClearsHistory() {
        val editor = PageEditor(listOf(a))
        editor.add(b)
        editor.reset()
        assertFalse(editor.canUndo())
        assertFalse(editor.canRedo())
    }
}
