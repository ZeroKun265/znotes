package com.zerokun265.znotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.util.LruCache
import com.zerokun265.znotes.core.Eraser
import com.zerokun265.znotes.core.EraserTarget
import com.zerokun265.znotes.core.LassoSelector
import com.zerokun265.znotes.core.NoteKind
import com.zerokun265.znotes.core.NotebookDoc
import com.zerokun265.znotes.core.Page
import com.zerokun265.znotes.core.PageItemKind
import com.zerokun265.znotes.core.PageObject
import com.zerokun265.znotes.core.Point
import com.zerokun265.znotes.core.Stroke
import com.zerokun265.znotes.core.StrokeSmoother
import com.zerokun265.znotes.core.StrokeStyle
import com.zerokun265.znotes.core.TapeDrawMode
import com.zerokun265.znotes.core.TapePattern
import com.zerokun265.znotes.core.Tool
import com.zerokun265.znotes.core.ZOrderAction
import com.zerokun265.znotes.core.ZOrderHelper
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * In-memory document state, unified per-page undo/redo (covering strokes,
 * live eraser drags, objects, 8-handle resizing, lasso moves/scales/duplicates/
 * pastes, and study tape show/hide), layer lock enforcement, two-page spread
 * layout, and lazy asset cache.
 */
class CanvasDocumentModel {

    private data class PageSnapshot(val strokes: List<Stroke>, val objects: List<PageObject>)
    private data class PageDelta(val pageIdx: Int, val before: PageSnapshot, val after: PageSnapshot)
    private data class HistoryEntry(val deltas: List<PageDelta>)
    private data class ClipboardPayload(val strokes: List<Stroke>, val objects: List<PageObject>)

    var doc: NotebookDoc = NotebookDoc()
        private set

    // Global editor-wide canvas layout flags (from AppSettings, NOT per-sheet!)
    var globalAutoAddPage: Boolean = false
    var globalTurnHorizontal: Boolean = false
    var globalTwoPageSpread: Boolean = false

    private val currentPages = mutableListOf<Page>()
    private val undoStack = mutableListOf<HistoryEntry>()
    private val redoStack = mutableListOf<HistoryEntry>()
    // Byte-sized cache (~40 MB) so 16 high-res imported images cannot trigger OOM
    private val assetCache = object : LruCache<String, Bitmap>(40 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    // Memoized page layout rects so 120Hz onDraw/onTouchEvent never re-allocates N RectFs per frame!
    private var cachedLayoutRects: List<RectF>? = null
    private var cachedLayoutKey: Long = Long.MIN_VALUE

    // Live erase transaction (records one undo entry for an entire erase drag)
    private var liveErasePageIdx: Int = -1
    private var liveEraseBefore: PageSnapshot? = null
    private var liveEraseMutated: Boolean = false

    // Active Lasso selection state
    var lassoPageIdx: Int = -1
    var selectedStrokes: List<Stroke> = emptyList()
    var selectedObjects: List<PageObject> = emptyList()

    // Direct single-object selection state (text, image, sticker, sticky note, link)
    var selectedObjectPageIdx: Int = -1
    var selectedObjectId: String? = null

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
        clearObjectSelection()
        assetCache.evictAll()
    }

    /**
     * Synchronizes document updates from a mirrored duplicate split-screen pane WITHOUT
     * clearing undo/redo stacks or evicting decoded image/LaTeX bitmaps from [assetCache].
     */
    fun syncDocumentFromMirror(newDoc: NotebookDoc) {
        val oldAssets = doc.assets
        doc = newDoc
        currentPages.clear()
        currentPages.addAll(newDoc.pages)
        // Only evict assets whose bytes actually changed or were removed
        for (key in oldAssets.keys) {
            if (newDoc.assets[key] !== oldAssets[key]) {
                assetCache.remove(key)
            }
        }
        clearSelection()
        clearObjectSelection()
    }

    fun pages(): List<Page> = currentPages

    fun snapshot(): NotebookDoc = doc.copy(pages = currentPages.toList())

    fun canUndo(): Boolean = undoStack.isNotEmpty()
    fun canRedo(): Boolean = redoStack.isNotEmpty()

    fun undo(): Boolean {
        val entry = undoStack.removeLastOrNull() ?: return false
        if (entry.deltas.any { it.pageIdx !in currentPages.indices }) return false
        entry.deltas.forEach { d ->
            val p = currentPages[d.pageIdx]
            currentPages[d.pageIdx] = p.copy(
                strokes = d.before.strokes,
                objects = d.before.objects,
                ocrText = clearOcrIfNoInk(p.ocrText, d.before.strokes)
            )
        }
        redoStack.add(entry)
        clearSelection()
        clearObjectSelection()
        return true
    }

    fun redo(): Boolean {
        val entry = redoStack.removeLastOrNull() ?: return false
        if (entry.deltas.any { it.pageIdx !in currentPages.indices }) return false
        entry.deltas.forEach { d ->
            val p = currentPages[d.pageIdx]
            currentPages[d.pageIdx] = p.copy(
                strokes = d.after.strokes,
                objects = d.after.objects,
                ocrText = clearOcrIfNoInk(p.ocrText, d.after.strokes)
            )
        }
        undoStack.add(entry)
        clearSelection()
        clearObjectSelection()
        return true
    }

    fun isActiveLayerEditable(pageIdx: Int): Boolean {
        val p = currentPages.getOrNull(pageIdx) ?: return false
        val layer = p.layers.firstOrNull { it.id == p.activeLayerId } ?: return true
        return layer.visible && !layer.locked
    }

    fun isActiveLayerLocked(pageIdx: Int): Boolean = !isActiveLayerEditable(pageIdx)

    fun commitGesture(
        pageIdx: Int,
        tool: EditorTool,
        points: List<Point>,
        penColor: Int,
        width: Float,
        strokeStyle: StrokeStyle,
        opacity: Float,
        roundCap: Boolean,
        smoothingLevel: Int,
        feather: Float = 0.5f,
        tapeDrawMode: TapeDrawMode = TapeDrawMode.DRAW,
        tapePattern: TapePattern = TapePattern.STRIPED,
        audioClipId: String? = null,
        audioTimeMs: Long? = null
    ): Boolean {
        val page = currentPages.getOrNull(pageIdx) ?: return false
        if (isActiveLayerLocked(pageIdx)) return false
        val layerId = page.activeLayerId
        val before = PageSnapshot(page.strokes, page.objects)
        val smoothed = if (smoothingLevel > 0 && points.size > 3) StrokeSmoother.smooth(points, smoothingLevel) else points

        val updatedPage = when (tool) {
            EditorTool.FOUNTAIN -> page.add(Stroke(smoothed, penColor, width, Tool.PEN, layerId, strokeStyle, opacity, roundCap = true, audioClipId = audioClipId, audioTimeMs = audioTimeMs))
            EditorTool.BALLPOINT -> page.add(Stroke(smoothed, penColor, width, Tool.BALLPOINT, layerId, strokeStyle, opacity, roundCap = true, audioClipId = audioClipId, audioTimeMs = audioTimeMs))
            EditorTool.PENCIL -> page.add(Stroke(smoothed, penColor, width, Tool.PENCIL, layerId, strokeStyle, opacity, roundCap = true, feather = feather, audioClipId = audioClipId, audioTimeMs = audioTimeMs))
            EditorTool.HIGHLIGHTER -> page.add(Stroke(smoothed, penColor, width, Tool.HIGHLIGHTER, layerId, strokeStyle, opacity, roundCap = roundCap, audioClipId = audioClipId, audioTimeMs = audioTimeMs))
            EditorTool.TAPE -> {
                val stroke = if (tapeDrawMode == TapeDrawMode.RECTANGLE && points.size >= 2) {
                    val a = points.first(); val b = points.last()
                    val left = minOf(a.x, b.x); val right = maxOf(a.x, b.x).coerceAtLeast(left + 16f)
                    val top = minOf(a.y, b.y); val bottom = maxOf(a.y, b.y).coerceAtLeast(top + 16f)
                    Stroke(
                        points = listOf(Point(left, top), Point(right, top), Point(right, bottom), Point(left, bottom)),
                        color = penColor,
                        width = width,
                        tool = Tool.TAPE,
                        layerId = layerId,
                        style = StrokeStyle.SOLID,
                        opacity = 1f,
                        revealed = false,
                        roundCap = roundCap,
                        tapePattern = tapePattern,
                        isRectTape = true,
                        audioClipId = audioClipId,
                        audioTimeMs = audioTimeMs
                    )
                } else {
                    Stroke(smoothed, penColor, width, Tool.TAPE, layerId, StrokeStyle.SOLID, 1f, revealed = false, roundCap = roundCap, tapePattern = tapePattern, audioClipId = audioClipId, audioTimeMs = audioTimeMs)
                }
                page.add(stroke)
            }
            EditorTool.ERASER, EditorTool.LASER, EditorTool.LASSO, EditorTool.SHAPE, EditorTool.TEXT, EditorTool.HAND -> return false
        }

        currentPages[pageIdx] = updatedPage
        recordHistory(pageIdx, before, PageSnapshot(updatedPage.strokes, updatedPage.objects))
        maybeAutoAppendPage(pageIdx)
        return true
    }

    // ---- Live Eraser ----

    fun beginLiveErase(pageIdx: Int) {
        val page = currentPages.getOrNull(pageIdx) ?: return
        if (isActiveLayerLocked(pageIdx)) return
        liveErasePageIdx = pageIdx
        liveEraseBefore = PageSnapshot(page.strokes, page.objects)
        liveEraseMutated = false
    }

    fun applyLiveErase(
        pageIdx: Int,
        eraserPts: List<Point>,
        radius: Float,
        precision: Boolean,
        highlightOnly: Boolean,
        tapeOnly: Boolean,
        shapesOnly: Boolean = false
    ): Boolean {
        if (pageIdx != liveErasePageIdx || eraserPts.isEmpty()) return false
        val page = currentPages.getOrNull(pageIdx) ?: return false
        val layerId = page.activeLayerId

        if (shapesOnly) {
            val remaining = page.objects.filterNot { obj ->
                obj.kind == PageItemKind.SHAPE && obj.layerId == layerId && eraserHitsShape(obj, eraserPts, radius)
            }
            if (remaining.size == page.objects.size) return false
            if (selectedObjectPageIdx == pageIdx && remaining.none { it.id == selectedObjectId }) {
                clearObjectSelection()
            }
            currentPages[pageIdx] = page.copy(objects = remaining)
            liveEraseMutated = true
            return true
        }

        val eligible: (Stroke) -> Boolean = { s ->
            s.layerId == layerId && s.tool != Tool.ERASER && when {
                tapeOnly -> s.tool == Tool.TAPE
                highlightOnly -> s.tool == Tool.HIGHLIGHTER
                else -> s.tool != Tool.TAPE
            }
        }

        val updatedStrokes = if (precision) {
            var changed = false
            val out = mutableListOf<Stroke>()
            for (s in page.strokes) {
                if (!eligible(s)) {
                    out.add(s)
                    continue
                }
                val pieces = StrokeSmoother.erasePartial(listOf(s), eraserPts, radius)
                if (pieces.size != 1 || pieces[0] !== s) {
                    changed = true
                }
                out.addAll(pieces)
            }
            if (!changed) return false
            out
        } else {
            val targets = Eraser.findStrokesToErase(page.strokes.filter(eligible), eraserPts, radius).toSet()
            if (targets.isEmpty()) return false
            page.strokes.filterNot { it in targets }
        }

        currentPages[pageIdx] = page.copy(strokes = updatedStrokes)
        liveEraseMutated = true
        return true
    }

    private fun eraserHitsShape(obj: PageObject, eraserPts: List<Point>, radius: Float): Boolean {
        val cx = obj.x + obj.width * 0.5f
        val cy = obj.y + obj.height * 0.5f
        val pad = radius + obj.strokeWidth * 0.5f
        val l = obj.x - pad
        val t = obj.y - pad
        val r = obj.x + obj.width + pad
        val b = obj.y + obj.height + pad
        val rot = obj.rotation
        fun testPt(p: Point): Boolean {
            if (obj.masks.isNotEmpty() && Eraser.isPointInMasks(p, obj.masks)) return false
            val lp = if (kotlin.math.abs(rot) > 0.05f) LassoSelector.rotatePoint(p, cx, cy, -rot) else p
            return lp.x in l..r && lp.y in t..b
        }
        for (i in eraserPts.indices) {
            if (testPt(eraserPts[i])) return true
            if (i + 1 < eraserPts.size) {
                val a = eraserPts[i]; val bPt = eraserPts[i + 1]
                if (testPt(Point((a.x + bPt.x) * 0.5f, (a.y + bPt.y) * 0.5f))) return true
            }
        }
        return false
    }

    /**
     * Attaches a non-destructive precision [com.zerokun265.znotes.core.EraserMask] to every
     * matching stroke it touches on [pageIdx], and permanently deletes any stroke
     * whose accumulated masks now cover the entire stroke.
     */
    fun commitPrecisionEraseMask(
        pageIdx: Int,
        points: List<Point>,
        diameter: Float,
        highlightOnly: Boolean,
        tapeOnly: Boolean,
        shapesOnly: Boolean = false
    ): Boolean {
        if (points.isEmpty()) return false
        val page = currentPages.getOrNull(pageIdx) ?: return false
        if (isActiveLayerLocked(pageIdx)) return false
        val layerId = page.activeLayerId
        val target = when {
            shapesOnly -> EraserTarget.SHAPES
            highlightOnly -> EraserTarget.HIGHLIGHTER
            tapeOnly -> EraserTarget.TAPE
            else -> EraserTarget.ALL
        }
        val nextStrokes = if (!shapesOnly) {
            Eraser.applyPrecisionMask(page.strokes, layerId, points, diameter, target)
        } else null
        val nextObjects = if (shapesOnly || (!highlightOnly && !tapeOnly)) {
            Eraser.applyPrecisionMaskToShapes(page.objects, layerId, points, diameter)
        } else null
        if (nextStrokes == null && nextObjects == null) return false

        val before = PageSnapshot(page.strokes, page.objects)
        val finalObjects = nextObjects ?: page.objects
        if (selectedObjectPageIdx == pageIdx && finalObjects.none { it.id == selectedObjectId }) {
            clearObjectSelection()
        }
        val finalStrokes = nextStrokes ?: page.strokes
        val updated = page.copy(
            strokes = finalStrokes,
            objects = finalObjects,
            ocrText = clearOcrIfNoInk(page.ocrText, finalStrokes)
        )
        currentPages[pageIdx] = updated
        recordHistory(pageIdx, before, PageSnapshot(updated.strokes, updated.objects))
        return true
    }

    fun finishLiveErase(): Boolean {
        val idx = liveErasePageIdx
        val before = liveEraseBefore
        val mutated = liveEraseMutated
        liveErasePageIdx = -1
        liveEraseBefore = null
        liveEraseMutated = false
        if (!mutated || before == null || idx !in currentPages.indices) return false
        var page = currentPages[idx]
        val nextOcr = clearOcrIfNoInk(page.ocrText, page.strokes)
        if (nextOcr != page.ocrText) {
            page = page.copy(ocrText = nextOcr)
            currentPages[idx] = page
        }
        recordHistory(idx, before, PageSnapshot(page.strokes, page.objects))
        return true
    }

    // ---- Study Tape tap-to-reveal + Show All / Hide All overwrite ----

    fun toggleTapeAt(pageIdx: Int, pt: Point): Boolean {
        val page = currentPages.getOrNull(pageIdx) ?: return false
        val visibleLayers = page.layers.filter { it.visible }.map { it.id }.toSet()
        val hitIdx = page.strokes.indexOfLast { s ->
            s.tool == Tool.TAPE && s.layerId in visibleLayers && (
                (s.isRectTape && s.points.size >= 3 && LassoSelector.containsPoint(pt, s.points)) ||
                    isPointNearStroke(pt, s, (s.width * 0.65f).coerceAtLeast(18f))
                )
        }
        if (hitIdx < 0) return false
        val before = PageSnapshot(page.strokes, page.objects)
        val updatedStrokes = page.strokes.mapIndexed { i, s ->
            if (i == hitIdx) s.copy(revealed = !s.revealed) else s
        }
        val updated = page.copy(strokes = updatedStrokes)
        currentPages[pageIdx] = updated
        recordHistory(pageIdx, before, PageSnapshot(updated.strokes, updated.objects))
        return true
    }

    /**
     * Overwrites the revealed/hidden state of EVERY Study Tape strip across all
     * pages, clearing any manual per-strip overrides.
     */
    fun setAllTapeState(revealed: Boolean): Boolean {
        doc = doc.copy(allTapeRevealed = false)
        var anyChanged = false
        for (i in currentPages.indices) {
            val page = currentPages[i]
            val hasTape = page.strokes.any { it.tool == Tool.TAPE && it.revealed != revealed }
            if (!hasTape) continue
            val before = PageSnapshot(page.strokes, page.objects)
            val updated = page.copy(strokes = page.strokes.map { s ->
                if (s.tool == Tool.TAPE) s.copy(revealed = revealed) else s
            })
            currentPages[i] = updated
            recordHistory(i, before, PageSnapshot(updated.strokes, updated.objects))
            anyChanged = true
        }
        return anyChanged
    }

    private fun isPointNearStroke(pt: Point, stroke: Stroke, threshold: Float): Boolean {
        if (stroke.points.size == 1) {
            val p = stroke.points[0]
            return hypot((p.x - pt.x).toDouble(), (p.y - pt.y).toDouble()) <= threshold
        }
        return Eraser.distanceToPolyline(pt, stroke.points) <= threshold
    }

    // ---- Direct single-object selection & 8-handle manipulation ----

    fun hitTestObject(pageIdx: Int, pt: Point): PageObject? {
        val page = currentPages.getOrNull(pageIdx) ?: return null
        val activeLayer = page.layers.firstOrNull { it.id == page.activeLayerId }
        if (activeLayer != null && (!activeLayer.visible || activeLayer.locked)) return null
        return ZOrderHelper.orderedForHitTest(page.objects, page.activeLayerId).firstOrNull { o ->
            val ew = o.effectiveWidth()
            val eh = o.effectiveHeight()
            val localPt = if (o.rotation == 0f) pt else LassoSelector.rotatePoint(pt, o.x + ew * 0.5f, o.y + eh * 0.5f, -o.rotation)
            localPt.x in (o.x - 10f)..(o.x + ew + 10f) &&
                localPt.y in (o.y - 10f)..(o.y + eh + 10f)
        }
    }

    fun selectedObject(): PageObject? {
        val page = currentPages.getOrNull(selectedObjectPageIdx) ?: return null
        val id = selectedObjectId ?: return null
        return page.objects.firstOrNull { it.id == id }
    }

    fun selectObject(pageIdx: Int, obj: PageObject) {
        clearSelection()
        selectedObjectPageIdx = pageIdx
        selectedObjectId = obj.id
    }

    fun clearObjectSelection() {
        selectedObjectPageIdx = -1
        selectedObjectId = null
    }

    fun transformSelectedObject(
        newX: Float,
        newY: Float,
        newWidth: Float,
        newHeight: Float,
        newRotation: Float? = null
    ): Boolean {
        val idx = selectedObjectPageIdx
        val obj = selectedObject() ?: return false
        val cw = newWidth.coerceAtLeast(48f)
        val ch = newHeight.coerceAtLeast(36f)
        val rot = newRotation ?: obj.rotation
        return updateObject(
            idx,
            obj.copy(
                x = newX,
                y = newY,
                width = cw,
                height = ch,
                rotation = rot,
                masks = LassoSelector.transformObjectMasks(obj, newX, newY, cw, ch, rot)
            )
        )
    }

    /** Moves the currently selected object from its current page onto [targetPageIdx] in a single atomic undo step. */
    fun moveSelectedObjectToPage(
        targetPageIdx: Int,
        newX: Float,
        newY: Float,
        newWidth: Float,
        newHeight: Float
    ): Boolean {
        val srcIdx = selectedObjectPageIdx
        val obj = selectedObject() ?: return false
        if (srcIdx == targetPageIdx) return transformSelectedObject(newX, newY, newWidth, newHeight)
        val srcPage = currentPages.getOrNull(srcIdx) ?: return false
        val dstPage = currentPages.getOrNull(targetPageIdx) ?: return false
        if (isActiveLayerLocked(targetPageIdx)) return false

        val srcBefore = PageSnapshot(srcPage.strokes, srcPage.objects)
        val dstBefore = PageSnapshot(dstPage.strokes, dstPage.objects)
        val cw = newWidth.coerceAtLeast(48f)
        val ch = newHeight.coerceAtLeast(36f)
        val moved = obj.copy(
            x = newX,
            y = newY,
            width = cw,
            height = ch,
            masks = LassoSelector.transformObjectMasks(obj, newX, newY, cw, ch, obj.rotation),
            layerId = dstPage.activeLayerId
        )
        val srcAfterPage = srcPage.copy(objects = srcPage.objects.filterNot { it.id == obj.id })
        val dstAfterPage = dstPage.copy(objects = dstPage.objects + moved)
        currentPages[srcIdx] = srcAfterPage
        currentPages[targetPageIdx] = dstAfterPage
        selectedObjectPageIdx = targetPageIdx
        selectedObjectId = moved.id
        recordMultiHistory(
            listOf(
                PageDelta(srcIdx, srcBefore, PageSnapshot(srcAfterPage.strokes, srcAfterPage.objects)),
                PageDelta(targetPageIdx, dstBefore, PageSnapshot(dstAfterPage.strokes, dstAfterPage.objects))
            )
        )
        return true
    }

    fun copySelectedObject(): Boolean {
        val obj = selectedObject() ?: return false
        clipboard = ClipboardPayload(emptyList(), listOf(obj))
        return true
    }

    fun toggleSelectedObjectCollapsed(): Boolean {
        val idx = selectedObjectPageIdx
        val obj = selectedObject() ?: return false
        return updateObject(idx, obj.copy(collapsed = !obj.collapsed))
    }

    fun toggleSelectedObjectBookmark(): Boolean {
        val idx = selectedObjectPageIdx
        val obj = selectedObject() ?: return false
        val nextBookmark = !obj.isBookmark
        // Give newly converted bookmarks a crisp bookmark-banner aspect if tall
        val nextH = if (nextBookmark && obj.height > 120f) 76f else obj.height
        return updateObject(idx, obj.copy(isBookmark = nextBookmark, height = nextH))
    }

    fun deleteSelectedObject(): Boolean {
        val idx = selectedObjectPageIdx
        val id = selectedObjectId ?: return false
        val page = currentPages.getOrNull(idx) ?: return false
        val before = PageSnapshot(page.strokes, page.objects)
        val remainingObjects = page.objects.filterNot { it.id == id }
        val updated = page.copy(
            objects = remainingObjects,
            imageOcrText = clearImageOcrIfNoImages(page.imageOcrText, remainingObjects)
        )
        currentPages[idx] = updated
        clearObjectSelection()
        recordHistory(idx, before, PageSnapshot(updated.strokes, updated.objects))
        return true
    }

    fun deleteObjectById(pageIdx: Int, objId: String): Boolean {
        val page = currentPages.getOrNull(pageIdx) ?: return false
        if (page.objects.none { it.id == objId }) return false
        val before = PageSnapshot(page.strokes, page.objects)
        val remainingObjects = page.objects.filterNot { it.id == objId }
        val updated = page.copy(
            objects = remainingObjects,
            imageOcrText = clearImageOcrIfNoImages(page.imageOcrText, remainingObjects)
        )
        currentPages[pageIdx] = updated
        if (selectedObjectId == objId) clearObjectSelection()
        recordHistory(pageIdx, before, PageSnapshot(updated.strokes, updated.objects))
        return true
    }

    fun duplicateSelectedObject(): Boolean {
        val idx = selectedObjectPageIdx
        val obj = selectedObject() ?: return false
        val copy = LassoSelector.translateObject(obj, 28f, 28f).copy(id = UUID.randomUUID().toString())
        if (!addObject(idx, copy)) return false
        selectedObjectPageIdx = idx
        selectedObjectId = copy.id
        return true
    }

    fun bringSelectedObjectToFront(): Boolean = reorderSelectedObject(ZOrderAction.BRING_TO_FRONT)

    fun reorderSelectedObject(action: ZOrderAction): Boolean {
        val idx = selectedObjectPageIdx
        val obj = selectedObject() ?: return false
        val page = currentPages.getOrNull(idx) ?: return false
        if (!isActiveLayerEditable(idx)) return false
        val hasStrokes = page.strokes.any { it.layerId == obj.layerId && it.tool != Tool.ERASER }
        val nextObjects = ZOrderHelper.reorderObject(page.objects, obj.id, hasStrokes, action) ?: return false
        val before = PageSnapshot(page.strokes, page.objects)
        val updated = page.copy(objects = nextObjects)
        currentPages[idx] = updated
        recordHistory(idx, before, PageSnapshot(updated.strokes, updated.objects))
        return true
    }

    fun reorderSelection(action: ZOrderAction): Boolean {
        val idx = lassoPageIdx
        val page = currentPages.getOrNull(idx) ?: return false
        if (!isActiveLayerEditable(idx)) return false
        if (selectedStrokes.isEmpty() && selectedObjects.isEmpty()) return false
        val before = PageSnapshot(page.strokes, page.objects)
        var nextStrokes = page.strokes
        var nextObjects = page.objects
        var changed = false

        if (selectedStrokes.isNotEmpty()) {
            val strokeSet = identityStrokeSet(selectedStrokes)
            val reordered = ZOrderHelper.reorderStrokes(nextStrokes, page.activeLayerId, action) { strokeSet.containsKey(it) }
            if (reordered != null) {
                nextStrokes = reordered
                changed = true
            }
        }
        if (selectedObjects.isNotEmpty()) {
            val hasStrokes = nextStrokes.any { it.layerId == page.activeLayerId && it.tool != Tool.ERASER }
            val orderedSel = when (action) {
                ZOrderAction.BRING_FORWARD, ZOrderAction.BRING_TO_FRONT -> selectedObjects.asReversed()
                ZOrderAction.SEND_BACKWARD, ZOrderAction.SEND_TO_BACK -> selectedObjects
            }
            var curObjs = nextObjects
            for (o in orderedSel) {
                val res = ZOrderHelper.reorderObject(curObjs, o.id, hasStrokes, action)
                if (res != null) {
                    curObjs = res
                    changed = true
                }
            }
            if (curObjs !== nextObjects) {
                nextObjects = curObjs
                val selIds = selectedObjects.map { it.id }.toHashSet()
                selectedObjects = nextObjects.filter { it.id in selIds }
            }
        }
        if (!changed) return false
        val updated = page.copy(
            strokes = nextStrokes,
            objects = nextObjects,
            ocrText = clearOcrIfNoInk(page.ocrText, nextStrokes)
        )
        currentPages[idx] = updated
        recordHistory(idx, before, PageSnapshot(updated.strokes, updated.objects))
        return true
    }

    // ---- Filtered Lasso Selection ----

    private fun identityStrokeSet(list: List<Stroke>): java.util.IdentityHashMap<Stroke, Boolean> =
        java.util.IdentityHashMap<Stroke, Boolean>(list.size).apply {
            for (s in list) put(s, java.lang.Boolean.TRUE)
        }

    fun selectByLasso(
        pageIdx: Int,
        loop: List<Point>,
        selectInk: Boolean = true,
        selectHighlighter: Boolean = true,
        selectTape: Boolean = true,
        selectObjects: Boolean = true
    ): Boolean {
        clearObjectSelection()
        val page = currentPages.getOrNull(pageIdx) ?: return false
        if (!isActiveLayerEditable(pageIdx)) {
            clearSelection()
            return false
        }
        val eligibleStrokes = page.strokes.filter { s ->
            s.tool != Tool.ERASER && when (s.tool) {
                Tool.HIGHLIGHTER -> selectHighlighter
                Tool.TAPE -> selectTape
                else -> selectInk
            }
        }
        val strokes = LassoSelector.selectStrokes(eligibleStrokes, loop, page.activeLayerId)
        val objs = if (selectObjects) LassoSelector.selectObjects(page.objects, loop, page.activeLayerId) else emptyList()
        if (strokes.isEmpty() && objs.isEmpty()) {
            clearSelection()
            return false
        }
        lassoPageIdx = pageIdx
        selectedStrokes = strokes
        selectedObjects = objs
        return true
    }

    fun selectByBox(
        pageIdx: Int,
        rect: RectF,
        selectInk: Boolean = true,
        selectHighlighter: Boolean = true,
        selectTape: Boolean = true,
        selectObjects: Boolean = true
    ): Boolean {
        val loop = listOf(
            Point(rect.left, rect.top),
            Point(rect.right, rect.top),
            Point(rect.right, rect.bottom),
            Point(rect.left, rect.bottom)
        )
        return selectByLasso(pageIdx, loop, selectInk, selectHighlighter, selectTape, selectObjects)
    }

    fun selectionBounds(): RectF? {
        if (lassoPageIdx !in currentPages.indices) return null
        if (selectedStrokes.isEmpty() && selectedObjects.isEmpty()) return null
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        selectedStrokes.forEach { s ->
            val runs = LassoSelector.visibleStrokeRuns(s)
            val pts = if (runs.isNotEmpty()) runs.flatten() else s.points
            val hw = s.width * 0.5f
            pts.forEach { p ->
                minX = minOf(minX, p.x - hw); minY = minOf(minY, p.y - hw)
                maxX = maxOf(maxX, p.x + hw); maxY = maxOf(maxY, p.y + hw)
            }
        }
        selectedObjects.forEach { o ->
            LassoSelector.objectCorners(o).forEach { c ->
                minX = minOf(minX, c.x); minY = minOf(minY, c.y)
                maxX = maxOf(maxX, c.x); maxY = maxOf(maxY, c.y)
            }
        }
        return if (minX <= maxX) RectF(minX - 10f, minY - 10f, maxX + 10f, maxY + 10f) else null
    }

    fun moveSelection(dx: Float, dy: Float): Boolean {
        val idx = lassoPageIdx
        val page = currentPages.getOrNull(idx) ?: return false
        if (!isActiveLayerEditable(idx)) return false
        if (selectedStrokes.isEmpty() && selectedObjects.isEmpty()) return false
        val before = PageSnapshot(page.strokes, page.objects)

        val strokeSet = identityStrokeSet(selectedStrokes)
        val objIds = selectedObjects.map { it.id }.toHashSet()
        val newSelectedStrokes = selectedStrokes.map { LassoSelector.translateStroke(it, dx, dy) }
        val newSelectedObjects = selectedObjects.map { LassoSelector.translateObject(it, dx, dy) }

        val remStrokes = page.strokes.filterNot { strokeSet.containsKey(it) } + newSelectedStrokes
        val remObjects = page.objects.filterNot { it.id in objIds } + newSelectedObjects
        val updated = page.copy(strokes = remStrokes, objects = remObjects)
        currentPages[idx] = updated
        selectedStrokes = newSelectedStrokes
        selectedObjects = newSelectedObjects
        recordHistory(idx, before, PageSnapshot(updated.strokes, updated.objects))
        return true
    }

    /** Moves all Lasso-selected strokes (with their masks) and objects onto [targetPageIdx] in a single undo step. */
    fun moveSelectionToPage(targetPageIdx: Int, dx: Float, dy: Float): Boolean {
        val srcIdx = lassoPageIdx
        if (srcIdx == targetPageIdx) return moveSelection(dx, dy)
        val srcPage = currentPages.getOrNull(srcIdx) ?: return false
        val dstPage = currentPages.getOrNull(targetPageIdx) ?: return false
        if (selectedStrokes.isEmpty() && selectedObjects.isEmpty()) return false
        if (!isActiveLayerEditable(srcIdx) || !isActiveLayerEditable(targetPageIdx)) return false

        val srcBefore = PageSnapshot(srcPage.strokes, srcPage.objects)
        val dstBefore = PageSnapshot(dstPage.strokes, dstPage.objects)
        val strokeSet = identityStrokeSet(selectedStrokes)
        val objIds = selectedObjects.map { it.id }.toHashSet()
        val dstLayer = dstPage.activeLayerId
        val movedStrokes = selectedStrokes.map { LassoSelector.translateStroke(it, dx, dy).copy(layerId = dstLayer) }
        val movedObjects = selectedObjects.map { LassoSelector.translateObject(it, dx, dy).copy(layerId = dstLayer) }

        val srcAfter = srcPage.copy(
            strokes = srcPage.strokes.filterNot { strokeSet.containsKey(it) },
            objects = srcPage.objects.filterNot { it.id in objIds }
        )
        val dstAfter = dstPage.copy(
            strokes = dstPage.strokes + movedStrokes,
            objects = dstPage.objects + movedObjects
        )
        currentPages[srcIdx] = srcAfter
        currentPages[targetPageIdx] = dstAfter
        lassoPageIdx = targetPageIdx
        selectedStrokes = movedStrokes
        selectedObjects = movedObjects
        recordMultiHistory(
            listOf(
                PageDelta(srcIdx, srcBefore, PageSnapshot(srcAfter.strokes, srcAfter.objects)),
                PageDelta(targetPageIdx, dstBefore, PageSnapshot(dstAfter.strokes, dstAfter.objects))
            )
        )
        return true
    }

    /**
     * Maps all Lasso-selected strokes and objects linearly from [origBounds]
     * into [targetBounds], supporting both aspect-locked corner resizing and
     * independent horizontal/vertical side stretching.
     */
    fun transformSelection(origBounds: RectF, targetBounds: RectF): Boolean {
        val idx = lassoPageIdx
        val page = currentPages.getOrNull(idx) ?: return false
        if (!isActiveLayerEditable(idx)) return false
        if (selectedStrokes.isEmpty() && selectedObjects.isEmpty()) return false
        val ow = origBounds.width().coerceAtLeast(1f)
        val oh = origBounds.height().coerceAtLeast(1f)
        val sx = targetBounds.width().coerceAtLeast(16f) / ow
        val sy = targetBounds.height().coerceAtLeast(16f) / oh

        val before = PageSnapshot(page.strokes, page.objects)
        val strokeSet = identityStrokeSet(selectedStrokes)
        val objIds = selectedObjects.map { it.id }.toHashSet()

        val nextStrokes = selectedStrokes.map { s ->
            LassoSelector.transformStroke(s, origBounds.left, origBounds.top, targetBounds.left, targetBounds.top, sx, sy)
        }
        val nextObjects = selectedObjects.map { o ->
            LassoSelector.transformObject(o, origBounds.left, origBounds.top, targetBounds.left, targetBounds.top, sx, sy)
        }
        val updated = page.copy(
            strokes = page.strokes.filterNot { strokeSet.containsKey(it) } + nextStrokes,
            objects = page.objects.filterNot { it.id in objIds } + nextObjects
        )
        currentPages[idx] = updated
        selectedStrokes = nextStrokes
        selectedObjects = nextObjects
        recordHistory(idx, before, PageSnapshot(updated.strokes, updated.objects))
        return true
    }

    fun rotateSelection(cx: Float, cy: Float, deltaDeg: Float): Boolean {
        val idx = lassoPageIdx
        val page = currentPages.getOrNull(idx) ?: return false
        if (!isActiveLayerEditable(idx)) return false
        if (selectedStrokes.isEmpty() && selectedObjects.isEmpty()) return false
        if (kotlin.math.abs(deltaDeg) < 0.05f) return false

        val before = PageSnapshot(page.strokes, page.objects)
        val strokeSet = identityStrokeSet(selectedStrokes)
        val objIds = selectedObjects.map { it.id }.toHashSet()

        val rotatedStrokes = selectedStrokes.map { LassoSelector.rotateStroke(it, cx, cy, deltaDeg) }
        val rotatedObjects = selectedObjects.map { o ->
            LassoSelector.rotateObject(o, cx, cy, deltaDeg)
        }
        val updated = page.copy(
            strokes = page.strokes.filterNot { strokeSet.containsKey(it) } + rotatedStrokes,
            objects = page.objects.filterNot { it.id in objIds } + rotatedObjects
        )
        currentPages[idx] = updated
        selectedStrokes = rotatedStrokes
        selectedObjects = rotatedObjects
        recordHistory(idx, before, PageSnapshot(updated.strokes, updated.objects))
        return true
    }

    fun scaleSelection(factor: Float): Boolean {
        val idx = lassoPageIdx
        val page = currentPages.getOrNull(idx) ?: return false
        if (!isActiveLayerEditable(idx)) return false
        val bounds = selectionBounds() ?: return false
        val cx = bounds.centerX(); val cy = bounds.centerY()
        val before = PageSnapshot(page.strokes, page.objects)

        val strokeSet = identityStrokeSet(selectedStrokes)
        val objIds = selectedObjects.map { it.id }.toHashSet()
        val scaledStrokes = selectedStrokes.map { LassoSelector.scaleStroke(it, cx, cy, factor) }
        val scaledObjects = selectedObjects.map { o ->
            LassoSelector.scaleObject(o, cx, cy, factor)
        }
        val updated = page.copy(
            strokes = page.strokes.filterNot { strokeSet.containsKey(it) } + scaledStrokes,
            objects = page.objects.filterNot { it.id in objIds } + scaledObjects
        )
        currentPages[idx] = updated
        selectedStrokes = scaledStrokes
        selectedObjects = scaledObjects
        recordHistory(idx, before, PageSnapshot(updated.strokes, updated.objects))
        return true
    }

    fun copySelection(): Boolean {
        if (selectedStrokes.isEmpty() && selectedObjects.isEmpty()) return false
        clipboard = ClipboardPayload(selectedStrokes.toList(), selectedObjects.toList())
        return true
    }

    fun cutSelection(): Boolean {
        if (!copySelection()) return false
        return deleteSelection()
    }

    fun hasClipboard(): Boolean = clipboard != null

    fun pasteSelection(targetPageIdx: Int): Boolean {
        val payload = clipboard ?: return false
        val page = currentPages.getOrNull(targetPageIdx) ?: return false
        if (isActiveLayerLocked(targetPageIdx)) return false
        val before = PageSnapshot(page.strokes, page.objects)
        val layerId = page.activeLayerId
        val pastedStrokes = payload.strokes.map { LassoSelector.translateStroke(it, 28f, 28f).copy(layerId = layerId) }
        val pastedObjects = payload.objects.map {
            LassoSelector.translateObject(it, 28f, 28f).copy(id = UUID.randomUUID().toString(), layerId = layerId)
        }
        val updated = page.copy(strokes = page.strokes + pastedStrokes, objects = page.objects + pastedObjects)
        currentPages[targetPageIdx] = updated
        lassoPageIdx = targetPageIdx
        selectedStrokes = pastedStrokes
        selectedObjects = pastedObjects
        recordHistory(targetPageIdx, before, PageSnapshot(updated.strokes, updated.objects))
        return true
    }

    /** Pastes clipboard strokes or objects centered at `(pageX, pageY)` on [targetPageIdx]. */
    fun pasteClipboardAt(targetPageIdx: Int, pageX: Float, pageY: Float): Boolean {
        val payload = clipboard ?: return false
        return pasteItemsAt(targetPageIdx, pageX, pageY, payload.strokes, payload.objects)
    }

    /** Pastes arbitrary vector strokes & objects (e.g. a saved vector sticker snippet) centered at `(pageX, pageY)`. */
    fun pasteItemsAt(
        targetPageIdx: Int,
        pageX: Float,
        pageY: Float,
        strokes: List<Stroke>,
        objects: List<PageObject>
    ): Boolean {
        if (strokes.isEmpty() && objects.isEmpty()) return false
        val page = currentPages.getOrNull(targetPageIdx) ?: return false
        if (isActiveLayerLocked(targetPageIdx)) return false

        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        strokes.forEach { s -> s.points.forEach { p -> minX = minOf(minX, p.x); minY = minOf(minY, p.y); maxX = maxOf(maxX, p.x); maxY = maxOf(maxY, p.y) } }
        objects.forEach { o -> minX = minOf(minX, o.x); minY = minOf(minY, o.y); maxX = maxOf(maxX, o.x + o.effectiveWidth()); maxY = maxOf(maxY, o.y + o.effectiveHeight()) }
        val dx = pageX - (minX + maxX) * 0.5f
        val dy = pageY - (minY + maxY) * 0.5f

        val before = PageSnapshot(page.strokes, page.objects)
        val layerId = page.activeLayerId
        val pastedStrokes = strokes.map { LassoSelector.translateStroke(it, dx, dy).copy(layerId = layerId) }
        val pastedObjects = objects.map {
            LassoSelector.translateObject(it, dx, dy).copy(id = UUID.randomUUID().toString(), layerId = layerId)
        }
        val updated = page.copy(strokes = page.strokes + pastedStrokes, objects = page.objects + pastedObjects)
        currentPages[targetPageIdx] = updated
        if (pastedStrokes.isEmpty() && pastedObjects.size == 1) {
            selectObject(targetPageIdx, pastedObjects.first())
        } else {
            clearObjectSelection()
            lassoPageIdx = targetPageIdx
            selectedStrokes = pastedStrokes
            selectedObjects = pastedObjects
        }
        recordHistory(targetPageIdx, before, PageSnapshot(updated.strokes, updated.objects))
        return true
    }

    fun duplicateSelection(): Boolean {
        if (!copySelection()) return false
        return pasteSelection(lassoPageIdx)
    }

    fun deleteSelection(): Boolean {
        val idx = lassoPageIdx
        val page = currentPages.getOrNull(idx) ?: return false
        if (!isActiveLayerEditable(idx)) return false
        if (selectedStrokes.isEmpty() && selectedObjects.isEmpty()) return false
        val before = PageSnapshot(page.strokes, page.objects)
        val strokeSet = identityStrokeSet(selectedStrokes)
        val objIds = selectedObjects.map { it.id }.toHashSet()
        val remainingStrokes = page.strokes.filterNot { strokeSet.containsKey(it) }
        val updated = page.copy(
            strokes = remainingStrokes,
            objects = page.objects.filterNot { it.id in objIds },
            ocrText = clearOcrIfNoInk(page.ocrText, remainingStrokes)
        )
        currentPages[idx] = updated
        clearSelection()
        recordHistory(idx, before, PageSnapshot(updated.strokes, updated.objects))
        return true
    }

    /** Atomically replaces the current Lasso selection with [obj] in a SINGLE undo step. */
    fun replaceSelectionWithObject(targetPageIdx: Int, obj: PageObject): Boolean {
        val page = currentPages.getOrNull(targetPageIdx) ?: return false
        if (!isActiveLayerEditable(targetPageIdx)) return false
        val hasLassoOnPage = lassoPageIdx == targetPageIdx && (selectedStrokes.isNotEmpty() || selectedObjects.isNotEmpty())
        val before = PageSnapshot(page.strokes, page.objects)
        val strokeSet = if (hasLassoOnPage) identityStrokeSet(selectedStrokes) else null
        val objIds = if (hasLassoOnPage) selectedObjects.map { it.id }.toHashSet() else null
        val placed = obj.copy(layerId = page.activeLayerId)
        val nextStrokes = if (strokeSet != null) page.strokes.filterNot { strokeSet.containsKey(it) } else page.strokes
        val nextObjects = (if (objIds != null) page.objects.filterNot { it.id in objIds } else page.objects) + placed
        val updated = page.copy(
            strokes = nextStrokes,
            objects = nextObjects,
            ocrText = clearOcrIfNoInk(page.ocrText, nextStrokes)
        )
        currentPages[targetPageIdx] = updated
        clearSelection()
        selectObject(targetPageIdx, placed)
        recordHistory(targetPageIdx, before, PageSnapshot(updated.strokes, updated.objects))
        return true
    }

    fun recolorSelection(color: Int): Boolean {
        val idx = lassoPageIdx
        val page = currentPages.getOrNull(idx) ?: return false
        if (!isActiveLayerEditable(idx)) return false
        if (selectedStrokes.isEmpty() && selectedObjects.isEmpty()) return false
        val before = PageSnapshot(page.strokes, page.objects)
        val strokeSet = identityStrokeSet(selectedStrokes)
        val objIds = selectedObjects.map { it.id }.toHashSet()
        val recoloredStrokes = selectedStrokes.map { it.copy(color = color) }
        val recoloredObjs = selectedObjects.map { it.copy(color = color) }
        val updated = page.copy(
            strokes = page.strokes.filterNot { strokeSet.containsKey(it) } + recoloredStrokes,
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

    fun clearPage(pageIdx: Int): Boolean {
        val page = currentPages.getOrNull(pageIdx) ?: return false
        val editableLayerIds = page.layers.filter { it.visible && !it.locked }.map { it.id }.toHashSet()
        val remainingStrokes = page.strokes.filterNot { it.layerId in editableLayerIds }
        val remainingObjects = page.objects.filterNot { it.layerId in editableLayerIds }
        if (remainingStrokes.size == page.strokes.size && remainingObjects.size == page.objects.size) return false
        val before = PageSnapshot(page.strokes, page.objects)
        val updated = page.copy(
            strokes = remainingStrokes,
            objects = remainingObjects,
            ocrText = clearOcrIfNoInk(page.ocrText, remainingStrokes),
            imageOcrText = clearImageOcrIfNoImages(page.imageOcrText, remainingObjects)
        )
        currentPages[pageIdx] = updated
        clearSelection()
        clearObjectSelection()
        recordHistory(pageIdx, before, PageSnapshot(updated.strokes, updated.objects))
        return true
    }

    private fun clearOcrIfNoInk(currentOcr: String, strokes: List<Stroke>): String {
        if (currentOcr.isEmpty()) return currentOcr
        val hasInk = strokes.any { it.tool == Tool.PEN || it.tool == Tool.BALLPOINT || it.tool == Tool.PENCIL }
        return if (hasInk) currentOcr else ""
    }

    private fun clearImageOcrIfNoImages(currentImgOcr: String, objects: List<PageObject>): String {
        if (currentImgOcr.isEmpty()) return currentImgOcr
        val hasImg = objects.any { it.kind == PageItemKind.IMAGE }
        return if (hasImg) currentImgOcr else ""
    }

    fun addAsset(path: String, bytes: ByteArray) {
        doc = doc.copy(assets = doc.assets + (path to bytes))
        assetCache.remove(path)
    }

    /** Removes [path] from [doc.assets] only if no page/object references it anywhere in the notebook. */
    fun pruneAssetIfUnused(path: String?) {
        if (path == null || path !in doc.assets) return
        val stillUsed = currentPages.any { p ->
            p.backgroundAsset == path || p.pdfAssetPath == path || p.objects.any { it.assetPath == path }
        } || doc.audioClips.any { it.assetPath == path }
        if (!stillUsed) {
            doc = doc.copy(assets = doc.assets - path)
            assetCache.remove(path)
        }
    }

    private fun maybeAutoAppendPage(writtenPageIdx: Int) {
        if (globalAutoAddPage && doc.kind == NoteKind.NOTEBOOK && writtenPageIdx == currentPages.lastIndex) {
            currentPages.add(Page.fromTemplate(doc.defaultTemplate))
        }
    }

    private fun recordHistory(pageIdx: Int, before: PageSnapshot, after: PageSnapshot) {
        undoStack.add(HistoryEntry(listOf(PageDelta(pageIdx, before, after))))
        redoStack.clear()
    }

    private fun recordMultiHistory(deltas: List<PageDelta>) {
        undoStack.add(HistoryEntry(deltas))
        redoStack.clear()
    }

    fun pageLayoutRects(gap: Float = PAGE_GAP): List<RectF> {
        var key = (currentPages.size.toLong() shl 24) xor gap.toBits().toLong()
        if (globalTurnHorizontal) key = key xor (1L shl 50)
        if (globalTwoPageSpread) key = key xor (1L shl 51)
        for (i in currentPages.indices) {
            val p = currentPages[i]
            key = key * 31L + p.width.toBits().toLong() * 17L + p.height.toBits().toLong()
        }
        val hit = cachedLayoutRects
        if (hit != null && cachedLayoutKey == key) return hit

        val rects = ArrayList<RectF>(currentPages.size)
        if (globalTwoPageSpread && currentPages.size > 1) {
            if (globalTurnHorizontal) {
                var x = 0f
                var i = 0
                while (i < currentPages.size) {
                    val leftP = currentPages[i]
                    rects.add(RectF(x, 0f, x + leftP.width, leftP.height))
                    x += leftP.width
                    if (i + 1 < currentPages.size) {
                        x += SPREAD_INNER_GAP
                        val rightP = currentPages[i + 1]
                        rects.add(RectF(x, 0f, x + rightP.width, rightP.height))
                        x += rightP.width
                    }
                    x += gap * 1.5f
                    i += 2
                }
            } else {
                var y = 0f
                var i = 0
                while (i < currentPages.size) {
                    val leftP = currentPages[i]
                    rects.add(RectF(0f, y, leftP.width, y + leftP.height))
                    var rowH = leftP.height
                    if (i + 1 < currentPages.size) {
                        val rightP = currentPages[i + 1]
                        val rx = leftP.width + SPREAD_INNER_GAP
                        rects.add(RectF(rx, y, rx + rightP.width, y + rightP.height))
                        rowH = maxOf(rowH, rightP.height)
                    }
                    y += rowH + gap
                    i += 2
                }
            }
            cachedLayoutKey = key
            cachedLayoutRects = rects
            return rects
        }

        var pos = 0f
        for (p in currentPages) {
            if (globalTurnHorizontal) {
                rects.add(RectF(pos, 0f, pos + p.width, p.height))
                pos += p.width + gap
            } else {
                rects.add(RectF(0f, pos, p.width, pos + p.height))
                pos += p.height + gap
            }
        }
        cachedLayoutKey = key
        cachedLayoutRects = rects
        return rects
    }

    fun hitTestPage(wx: Float, wy: Float, gap: Float = PAGE_GAP): Int {
        if (doc.kind == NoteKind.WHITEBOARD) return 0
        val rects = pageLayoutRects(gap)
        for (i in rects.indices) {
            val r = rects[i]
            if (wx in (r.left - 24f)..(r.right + 24f) && wy in (r.top - 24f)..(r.bottom + 24f)) return i
        }
        return -1
    }

    fun pageAtCenter(centerWorldX: Float, centerWorldY: Float, gap: Float = PAGE_GAP): Int {
        if (doc.kind == NoteKind.WHITEBOARD || currentPages.size <= 1) return 0
        val rects = pageLayoutRects(gap)
        var bestIdx = 0
        var bestDist = Float.MAX_VALUE
        for (i in rects.indices) {
            val r = rects[i]
            if (r.contains(centerWorldX, centerWorldY)) return i
            val d = hypot((r.centerX() - centerWorldX).toDouble(), (r.centerY() - centerWorldY).toDouble()).toFloat()
            if (d < bestDist) { bestDist = d; bestIdx = i }
        }
        return bestIdx
    }

    fun pageBackgroundBitmap(context: Context, page: Page, onReady: () -> Unit): Bitmap? {
        val pdfPath = page.pdfAssetPath
        val pdfIdx = page.pdfPageIndex
        if (pdfPath != null && pdfIdx != null) {
            return PdfPageRenderCache.getOrRequestBasePage(context, pdfPath, doc.assets, pdfIdx, onReady)
        }
        return assetBitmap(page.backgroundAsset)
    }

    fun pagePdfDetailTile(
        context: Context,
        page: Page,
        visiblePageRect: RectF,
        zoom: Float,
        onReady: () -> Unit
    ): PdfDetailTile? {
        val pdfPath = page.pdfAssetPath ?: return null
        val pdfIdx = page.pdfPageIndex ?: return null
        return PdfPageRenderCache.getOrRequestDetailTile(
            context = context,
            assetPath = pdfPath,
            assets = doc.assets,
            pageIndex = pdfIdx,
            pageW = page.width,
            pageH = page.height,
            visiblePageRect = visiblePageRect,
            zoom = zoom,
            onReady = onReady
        )
    }

    fun assetBitmap(key: String?): Bitmap? {
        if (key == null) return null
        assetCache.get(key)?.let { if (!it.isRecycled) return it }
        val bytes = doc.assets[key] ?: return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.also { assetCache.put(key, it) }
    }

    companion object {
        const val PAGE_GAP = 36f
        const val SPREAD_INNER_GAP = 14f
        private var clipboard: ClipboardPayload? = null
    }
}
