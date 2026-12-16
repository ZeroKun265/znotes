package org.opennote.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import org.opennote.core.Eraser
import org.opennote.core.NoteKind
import org.opennote.core.NotebookDoc
import org.opennote.core.Page
import org.opennote.core.PageEditor
import org.opennote.core.Point
import org.opennote.core.Stroke
import org.opennote.core.Tool

/**
 * In-memory document state, per-page undo/redo stacks, asset bitmap cache,
 * and page layout geometry for [InkView].
 */
class CanvasDocumentModel {
    var doc: NotebookDoc = NotebookDoc()
        private set

    val editors = mutableListOf<PageEditor>()
    private val undoPages = mutableListOf<Int>()
    private val redoPages = mutableListOf<Int>()
    private val assetCache = object : LruCache<String, Bitmap>(12) {}

    init {
        doc.pages.forEach { editors.add(PageEditor(it.strokes)) }
    }

    fun setDocument(newDoc: NotebookDoc) {
        doc = newDoc
        editors.clear()
        doc.pages.forEach { editors.add(PageEditor(it.strokes)) }
        undoPages.clear()
        redoPages.clear()
        assetCache.evictAll()
    }

    fun snapshot(): NotebookDoc {
        val updatedPages = doc.pages.mapIndexed { i, p ->
            val strokes = editors.getOrNull(i)?.currentStrokes ?: p.strokes
            p.copy(strokes = strokes)
        }
        return doc.copy(pages = updatedPages)
    }

    fun canUndo(): Boolean = undoPages.isNotEmpty()
    fun canRedo(): Boolean = redoPages.isNotEmpty()

    fun undo(): Boolean {
        val idx = undoPages.removeLastOrNull() ?: return false
        if (idx in editors.indices && editors[idx].undo()) {
            redoPages.add(idx)
            return true
        }
        return false
    }

    fun redo(): Boolean {
        val idx = redoPages.removeLastOrNull() ?: return false
        if (idx in editors.indices && editors[idx].redo()) {
            undoPages.add(idx)
            return true
        }
        return false
    }

    fun commitGesture(
        pageIdx: Int,
        tool: EditorTool,
        points: List<Point>,
        penColor: Int,
        penWidth: Float,
        highlighterWidth: Float,
        zoom: Float
    ): Boolean {
        val editor = editors.getOrNull(pageIdx) ?: return false
        when (tool) {
            EditorTool.ERASER -> {
                val threshold = (Eraser.DEFAULT_THRESHOLD / zoom.coerceAtLeast(0.4f)).coerceIn(14f, 60f)
                val toRemove = Eraser.findStrokesToErase(editor.currentStrokes, points, threshold)
                if (toRemove.isEmpty()) return false
                editor.erase(toRemove)
            }
            EditorTool.PEN -> editor.add(Stroke(points, penColor, penWidth, Tool.PEN))
            EditorTool.HIGHLIGHTER -> editor.add(Stroke(points, penColor, highlighterWidth, Tool.HIGHLIGHTER))
            EditorTool.HAND -> return false
        }
        undoPages.add(pageIdx)
        redoPages.clear()
        return true
    }

    fun clearPage(pageIdx: Int): Boolean {
        val editor = editors.getOrNull(pageIdx) ?: return false
        if (editor.currentStrokes.isEmpty()) return false
        editor.erase(editor.currentStrokes)
        undoPages.add(pageIdx)
        redoPages.clear()
        return true
    }

    fun pageTops(gap: Float = PAGE_GAP): FloatArray {
        val tops = FloatArray(doc.pages.size)
        var y = 0f
        for (i in doc.pages.indices) {
            tops[i] = y
            y += doc.pages[i].height + gap
        }
        return tops
    }

    fun hitTestPage(wx: Float, wy: Float, gap: Float = PAGE_GAP): Int {
        if (doc.kind == NoteKind.WHITEBOARD) return 0
        val tops = pageTops(gap)
        for (i in tops.indices) {
            val p = doc.pages[i]
            val t = tops[i]
            if (wx in -40f..(p.width + 40f) && wy in (t - 20f)..(t + p.height + 20f)) return i
        }
        return -1
    }

    fun pageAtCenter(centerWorldY: Float, gap: Float = PAGE_GAP): Int {
        if (doc.kind == NoteKind.WHITEBOARD || doc.pages.size <= 1) return 0
        val tops = pageTops(gap)
        for (i in tops.indices) {
            if (centerWorldY <= tops[i] + doc.pages[i].height + gap) return i
        }
        return doc.pages.lastIndex
    }

    fun assetBitmap(key: String?): Bitmap? {
        if (key == null) return null
        assetCache.get(key)?.let { if (!it.isRecycled) return it }
        val bytes = doc.assets[key] ?: return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.also { assetCache.put(key, it) }
    }

    companion object {
        const val PAGE_GAP = 36f
    }
}
