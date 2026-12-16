package org.opennote.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.util.LruCache
import org.opennote.core.Eraser
import org.opennote.core.LassoSelector
import org.opennote.core.NoteKind
import org.opennote.core.NotebookDoc
import org.opennote.core.Page
import org.opennote.core.PageObject
import org.opennote.core.Point
import org.opennote.core.Stroke
import org.opennote.core.Tool

/**
 * In-memory document state, unified per-page undo/redo (covering strokes,
 * objects, lasso moves/deletes), layer lock enforcement, and lazy asset cache.
 */
class CanvasDocumentModel {

    private data class PageSnapshot(val strokes: List<Stroke>, val objects: List<PageObject>)
    private data class HistoryEntry(val pageIdx: Int, val before: PageSnapshot, val after: PageSnapshot)

    var doc: NotebookDoc = NotebookDoc()
        private set

    private val currentPages = mutableListOf<Page>()
    private val undoStack = mutableListOf<HistoryEntry>()
    private val redoStack = mutableListOf<HistoryEntry>()
    private val assetCache = object : LruCache<String, Bitmap>(16) {}

    // Active Lasso selection state
    var lassoPageIdx: Int = -1
    var selectedStrokes: List<Stroke> = emptyList()
    var selectedObjects: List<PageObject> = emptyList()

    init {
        currentPages.addAll(doc.pages)
    }

    fun setDocument(newDoc: NotebookDoc) {
        doc = newDoc
        currentPages.clear()
        currentPages.addAll(newDoc.pages)
        undoStack.clear()
        redoStack.clear()
        clearSelection()
        assetCache.evictAll()
    }

    fun pages(): List<Page> = currentPages

    fun snapshot(): NotebookDoc = doc.copy(pages = currentPages.toList())

    fun canUndo(): Boolean = undoStack.isNotEmpty()
    fun canRedo(): Boolean = redoStack.isNotEmpty()

    fun undo(): Boolean {
        val entry = undoStack.removeLastOrNull() ?: return false
        if (entry.pageIdx !in currentPages.indices) return false
        currentPages[entry.pageIdx] = currentPages[entry.pageIdx].copy(
            strokes = entry.before.strokes,
            objects = entry.before.objects
        )
        redoStack.add(entry)
        clearSelection()
        return true
    }

    fun redo(): Boolean {
        val entry = redoStack.removeLastOrNull() ?: return false
        if (entry.pageIdx !in currentPages.indices) return false
        currentPages[entry.pageIdx] = currentPages[entry.pageIdx].copy(
            strokes = entry.after.strokes,
            objects = entry.after.objects
        )
        undoStack.add(entry)
        clearSelection()
        return true
    }

    fun isActiveLayerLocked(pageIdx: Int): Boolean {
        val p = currentPages.getOrNull(pageIdx) ?: return false
        return p.layers.firstOrNull { it.id == p.activeLayerId }?.locked == true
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
        val page = currentPages.getOrNull(pageIdx) ?: return false
        if (isActiveLayerLocked(pageIdx)) return false
        val layerId = page.activeLayerId
        val before = PageSnapshot(page.strokes, page.objects)

        val updatedPage = when (tool) {
            EditorTool.ERASER -> {
                val threshold = (Eraser.DEFAULT_THRESHOLD / zoom.coerceAtLeast(0.4f)).coerceIn(14f, 60f)
                val toRemove = Eraser.findStrokesToErase(
                    page.strokes.filter { it.layerId == layerId },
                    points,
                    threshold
                ).toSet()
                if (toRemove.isEmpty()) return false
                page.copy(strokes = page.strokes.filterNot { it in toRemove })
            }
            EditorTool.FOUNTAIN -> page.add(Stroke(points, penColor, penWidth, Tool.PEN, layerId))
            EditorTool.BALLPOINT -> page.add(Stroke(points, penColor, penWidth, Tool.BALLPOINT, layerId))
            EditorTool.PENCIL -> page.add(Stroke(points, penColor, penWidth, Tool.PENCIL, layerId))
            EditorTool.HIGHLIGHTER -> page.add(Stroke(points, penColor, highlighterWidth, Tool.HIGHLIGHTER, layerId))
            EditorTool.LASER, EditorTool.LASSO, EditorTool.TEXT, EditorTool.HAND -> return false
        }

        currentPages[pageIdx] = updatedPage
        recordHistory(pageIdx, before, PageSnapshot(updatedPage.strokes, updatedPage.objects))
        maybeAutoAppendPage(pageIdx)
        return true
    }

    fun selectByLasso(pageIdx: Int, loop: List<Point>): Boolean {
        val page = currentPages.getOrNull(pageIdx) ?: return false
        val strokes = LassoSelector.selectStrokes(page.strokes, loop, page.activeLayerId)
        val objs = LassoSelector.selectObjects(page.objects, loop, page.activeLayerId)
        if (strokes.isEmpty() && objs.isEmpty()) {
            clearSelection()
            return false
        }
        lassoPageIdx = pageIdx
        selectedStrokes = strokes
        selectedObjects = objs
        return true
    }

    fun selectionBounds(): RectF? {
        if (lassoPageIdx !in currentPages.indices) return null
        if (selectedStrokes.isEmpty() && selectedObjects.isEmpty()) return null
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        selectedStrokes.forEach { s ->
            s.points.forEach { p ->
                minX = minOf(minX, p.x); minY = minOf(minY, p.y)
                maxX = maxOf(maxX, p.x); maxY = maxOf(maxY, p.y)
            }
        }
        selectedObjects.forEach { o ->
            minX = minOf(minX, o.x); minY = minOf(minY, o.y)
            maxX = maxOf(maxX, o.x + o.width); maxY = maxOf(maxY, o.y + o.height)
        }
        return if (minX <= maxX) RectF(minX - 16f, minY - 16f, maxX + 16f, maxY + 16f) else null
    }

    fun moveSelection(dx: Float, dy: Float): Boolean {
        val idx = lassoPageIdx
        val page = currentPages.getOrNull(idx) ?: return false
        if (selectedStrokes.isEmpty() && selectedObjects.isEmpty()) return false
        val before = PageSnapshot(page.strokes, page.objects)

        val strokeSet = selectedStrokes.toHashSet()
        val objIds = selectedObjects.map { it.id }.toHashSet()
        val newSelectedStrokes = selectedStrokes.map { LassoSelector.translateStroke(it, dx, dy) }
        val newSelectedObjects = selectedObjects.map { it.copy(x = it.x + dx, y = it.y + dy) }

        val remStrokes = page.strokes.filterNot { it in strokeSet } + newSelectedStrokes
        val remObjects = page.objects.filterNot { it.id in objIds } + newSelectedObjects
        val updated = page.copy(strokes = remStrokes, objects = remObjects)
        currentPages[idx] = updated
        selectedStrokes = newSelectedStrokes
        selectedObjects = newSelectedObjects
        recordHistory(idx, before, PageSnapshot(updated.strokes, updated.objects))
        return true
    }

    fun deleteSelection(): Boolean {
        val idx = lassoPageIdx
        val page = currentPages.getOrNull(idx) ?: return false
        if (selectedStrokes.isEmpty() && selectedObjects.isEmpty()) return false
        val before = PageSnapshot(page.strokes, page.objects)
        val strokeSet = selectedStrokes.toHashSet()
        val objIds = selectedObjects.map { it.id }.toHashSet()
        val updated = page.copy(
            strokes = page.strokes.filterNot { it in strokeSet },
            objects = page.objects.filterNot { it.id in objIds }
        )
        currentPages[idx] = updated
        clearSelection()
        recordHistory(idx, before, PageSnapshot(updated.strokes, updated.objects))
        return true
    }

    fun recolorSelection(color: Int): Boolean {
        val idx = lassoPageIdx
        val page = currentPages.getOrNull(idx) ?: return false
        if (selectedStrokes.isEmpty() && selectedObjects.isEmpty()) return false
        val before = PageSnapshot(page.strokes, page.objects)
        val strokeSet = selectedStrokes.toHashSet()
        val objIds = selectedObjects.map { it.id }.toHashSet()
        val recoloredStrokes = selectedStrokes.map { it.copy(color = color) }
        val recoloredObjs = selectedObjects.map { it.copy(color = color) }
        val updated = page.copy(
            strokes = page.strokes.filterNot { it in strokeSet } + recoloredStrokes,
            objects = page.objects.filterNot { it.id in objIds } + recoloredObjs
        )
        currentPages[idx] = updated
        selectedStrokes = recoloredStrokes
        selectedObjects = recoloredObjs
        recordHistory(idx, before, PageSnapshot(updated.strokes, updated.objects))
        return true
    }

    fun clearSelection() {
        lassoPageIdx = -1
        selectedStrokes = emptyList()
        selectedObjects = emptyList()
    }

    fun addObject(pageIdx: Int, obj: PageObject): Boolean {
        val page = currentPages.getOrNull(pageIdx) ?: return false
        if (isActiveLayerLocked(pageIdx)) return false
        val before = PageSnapshot(page.strokes, page.objects)
        val updated = page.copy(objects = page.objects + obj.copy(layerId = page.activeLayerId))
        currentPages[pageIdx] = updated
        recordHistory(pageIdx, before, PageSnapshot(updated.strokes, updated.objects))
        return true
    }

    fun updateObject(pageIdx: Int, obj: PageObject): Boolean {
        val page = currentPages.getOrNull(pageIdx) ?: return false
        val before = PageSnapshot(page.strokes, page.objects)
        val updated = page.copy(objects = page.objects.map { if (it.id == obj.id) obj else it })
        currentPages[pageIdx] = updated
        recordHistory(pageIdx, before, PageSnapshot(updated.strokes, updated.objects))
        return true
    }

    fun updatePageDirect(pageIdx: Int, transform: (Page) -> Page) {
        val page = currentPages.getOrNull(pageIdx) ?: return
        currentPages[pageIdx] = transform(page)
    }

    fun clearPage(pageIdx: Int): Boolean {
        val page = currentPages.getOrNull(pageIdx) ?: return false
        if (page.strokes.isEmpty() && page.objects.isEmpty()) return false
        val before = PageSnapshot(page.strokes, page.objects)
        val updated = page.copy(strokes = emptyList(), objects = emptyList())
        currentPages[pageIdx] = updated
        clearSelection()
        recordHistory(pageIdx, before, PageSnapshot(emptyList(), emptyList()))
        return true
    }

    fun addAsset(path: String, bytes: ByteArray) {
        doc = doc.copy(assets = doc.assets + (path to bytes))
        assetCache.remove(path)
    }

    private fun maybeAutoAppendPage(writtenPageIdx: Int) {
        if (doc.autoAddPage && doc.kind == NoteKind.NOTEBOOK && writtenPageIdx == currentPages.lastIndex) {
            currentPages.add(Page.fromTemplate(doc.defaultTemplate))
        }
    }

    private fun recordHistory(pageIdx: Int, before: PageSnapshot, after: PageSnapshot) {
        undoStack.add(HistoryEntry(pageIdx, before, after))
        redoStack.clear()
    }

    fun pageOffsets(gap: Float = PAGE_GAP): FloatArray {
        val offsets = FloatArray(currentPages.size)
        var pos = 0f
        for (i in currentPages.indices) {
            offsets[i] = pos
            pos += (if (doc.turnHorizontal) currentPages[i].width else currentPages[i].height) + gap
        }
        return offsets
    }

    fun hitTestPage(wx: Float, wy: Float, gap: Float = PAGE_GAP): Int {
        if (doc.kind == NoteKind.WHITEBOARD) return 0
        val offsets = pageOffsets(gap)
        for (i in offsets.indices) {
            val p = currentPages[i]
            val off = offsets[i]
            val inBounds = if (doc.turnHorizontal) {
                wx in (off - 20f)..(off + p.width + 20f) && wy in -40f..(p.height + 40f)
            } else {
                wx in -40f..(p.width + 40f) && wy in (off - 20f)..(off + p.height + 20f)
            }
            if (inBounds) return i
        }
        return -1
    }

    fun pageAtCenter(centerWorldX: Float, centerWorldY: Float, gap: Float = PAGE_GAP): Int {
        if (doc.kind == NoteKind.WHITEBOARD || currentPages.size <= 1) return 0
        val offsets = pageOffsets(gap)
        val probe = if (doc.turnHorizontal) centerWorldX else centerWorldY
        for (i in offsets.indices) {
            val size = if (doc.turnHorizontal) currentPages[i].width else currentPages[i].height
            if (probe <= offsets[i] + size + gap) return i
        }
        return currentPages.lastIndex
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
