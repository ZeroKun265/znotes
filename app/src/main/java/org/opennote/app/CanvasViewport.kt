package org.opennote.app

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import org.opennote.core.NoteKind
import org.opennote.core.Point
import org.opennote.core.Tool

/**
 * Tracks zoom/pan state, renders notebook pages (vertical or horizontal) and
 * infinite whiteboards, plus lasso selection boxes, laser trails, and the ruler.
 */
class CanvasViewport {
    var zoom = 1f
    var panX = 0f
    var panY = 0f
    var ready = false

    var rulerVisible = false
    var rulerYScreen = 380f
    var rulerMetric = true

    private var isPanning = false
    private var lastFocusX = 0f
    private var lastFocusY = 0f

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val patternPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(35, 0, 0, 0) }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.5f; color = Color.argb(45, 100, 116, 139)
    }
    private val lassoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3f; color = Color.parseColor("#FF2563EB")
        pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
    }
    private val rulerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(215, 30, 41, 59) }
    private val rulerTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = 2f; textSize = 22f }

    fun fitInitial(viewWidth: Int, viewHeight: Int, pageWidth: Float, margin: Float, isWhiteboard: Boolean) {
        if (viewWidth <= 0 || viewHeight <= 0) return
        zoom = ((viewWidth - margin * 2f) / pageWidth).coerceIn(0.25f, 3f)
        panX = (viewWidth - pageWidth * zoom) * 0.5f
        panY = if (isWhiteboard) viewHeight * 0.25f else margin
        rulerYScreen = viewHeight * 0.48f
    }

    fun zoomAround(scaleFactor: Float, focusX: Float, focusY: Float) {
        val newZoom = (zoom * scaleFactor).coerceIn(0.18f, 6f)
        val f = newZoom / zoom
        panX = focusX - (focusX - panX) * f
        panY = focusY - (focusY - panY) * f
        zoom = newZoom
    }

    fun handlePan(event: MotionEvent, scaling: Boolean, onViewportChanged: () -> Unit): Boolean {
        val fx = focus(event, true)
        val fy = focus(event, false)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> { isPanning = true; lastFocusX = fx; lastFocusY = fy }
            MotionEvent.ACTION_MOVE -> if (isPanning && !scaling) {
                panX += fx - lastFocusX; panY += fy - lastFocusY
                lastFocusX = fx; lastFocusY = fy
                onViewportChanged(); return true
            } else { lastFocusX = fx; lastFocusY = fy }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                if (event.pointerCount <= 1) isPanning = false else { lastFocusX = fx; lastFocusY = fy }
            }
        }
        return false
    }

    fun draw(
        canvas: Canvas,
        viewWidth: Int,
        viewHeight: Int,
        backdropColor: Int,
        model: CanvasDocumentModel,
        activePageIdx: Int,
        current: List<Point>,
        laserTrail: List<Point>,
        activeTool: EditorTool,
        penColor: Int,
        penWidth: Float,
        highlighterWidth: Float,
        lassoDragDx: Float,
        lassoDragDy: Float
    ) {
        canvas.drawColor(backdropColor)
        canvas.save()
        canvas.translate(panX, panY)
        canvas.scale(zoom, zoom)

        if (model.doc.kind == NoteKind.WHITEBOARD) {
            drawWhiteboard(canvas, viewWidth, viewHeight, model, activePageIdx, current, laserTrail, activeTool, penColor, penWidth, highlighterWidth, lassoDragDx, lassoDragDy)
        } else {
            drawNotebookPages(canvas, viewWidth, viewHeight, model, activePageIdx, current, laserTrail, activeTool, penColor, penWidth, highlighterWidth, lassoDragDx, lassoDragDy)
        }
        canvas.restore()

        if (rulerVisible) drawRuler(canvas, viewWidth)
    }

    private fun drawWhiteboard(
        canvas: Canvas, vw: Int, vh: Int, model: CanvasDocumentModel, activePageIdx: Int,
        current: List<Point>, laserTrail: List<Point>, tool: EditorTool, penColor: Int, penWidth: Float, highlighterWidth: Float,
        lassoDx: Float, lassoDy: Float
    ) {
        val page = model.pages().firstOrNull() ?: return
        val wl = (-panX) / zoom; val wt = (-panY) / zoom
        val wr = (vw - panX) / zoom; val wb = (vh - panY) / zoom
        patternPaint.style = Paint.Style.FILL; patternPaint.color = page.paperColor
        canvas.drawRect(wl, wt, wr, wb, patternPaint)
        PageRenderer.drawPattern(canvas, page.template, page.patternSpacing, page.patternColor, wl, wt, wr, wb, patternPaint, zoom)
        val visibleLayers = page.layers.filter { it.visible }.map { it.id }.toSet()
        page.objects.filter { it.layerId in visibleLayers }.forEach {
            PageRenderer.drawObject(canvas, it, { k -> model.assetBitmap(k) }, strokePaint, bitmapPaint, model.doc.smartDarkInversion)
        }
        page.strokes.filter { it.layerId in visibleLayers }.forEach {
            PageRenderer.drawStroke(canvas, it, strokePaint, model.doc.smartDarkInversion)
        }
        if (model.lassoPageIdx == 0) drawLassoSelection(canvas, model.selectionBounds(), lassoDx, lassoDy)
        if (activePageIdx == 0) drawPreview(canvas, current, tool, penColor, penWidth, highlighterWidth)
        if (laserTrail.isNotEmpty()) PageRenderer.drawPoints(canvas, laserTrail, Color.RED, penWidth, Tool.LASER, strokePaint)
    }

    private fun drawNotebookPages(
        canvas: Canvas, vw: Int, vh: Int, model: CanvasDocumentModel, activePageIdx: Int,
        current: List<Point>, laserTrail: List<Point>, tool: EditorTool, penColor: Int, penWidth: Float, highlighterWidth: Float,
        lassoDx: Float, lassoDy: Float
    ) {
        val pages = model.pages()
        val offsets = model.pageOffsets()
        val horiz = model.doc.turnHorizontal
        val viewMin = if (horiz) (-panX) / zoom else (-panY) / zoom
        val viewMax = if (horiz) (vw - panX) / zoom else (vh - panY) / zoom

        for (i in pages.indices) {
            val page = pages[i]
            val off = offsets[i]
            val size = if (horiz) page.width else page.height
            if (off > viewMax || off + size < viewMin) continue

            canvas.save()
            if (horiz) canvas.translate(off, 0f) else canvas.translate(0f, off)
            canvas.drawRect(6f, 8f, page.width + 6f, page.height + 8f, shadowPaint)
            PageRenderer.drawPage(
                canvas, page, model.assetBitmap(page.backgroundAsset),
                { path -> model.assetBitmap(path) },
                strokePaint, patternPaint, bitmapPaint, zoom, model.doc.smartDarkInversion
            )
            canvas.drawRect(0f, 0f, page.width, page.height, borderPaint)
            if (model.lassoPageIdx == i) drawLassoSelection(canvas, model.selectionBounds(), lassoDx, lassoDy)
            if (activePageIdx == i) drawPreview(canvas, current, tool, penColor, penWidth, highlighterWidth)
            if (activePageIdx == i && laserTrail.isNotEmpty()) {
                PageRenderer.drawPoints(canvas, laserTrail, Color.RED, penWidth, Tool.LASER, strokePaint)
            }
            canvas.restore()
        }
    }

    private fun drawLassoSelection(canvas: Canvas, bounds: RectF?, dx: Float, dy: Float) {
        if (bounds == null) return
        val shifted = RectF(bounds.left + dx, bounds.top + dy, bounds.right + dx, bounds.bottom + dy)
        lassoPaint.strokeWidth = (2.5f / zoom).coerceIn(1.5f, 8f)
        canvas.drawRoundRect(shifted, 10f, 10f, lassoPaint)
    }

    private fun drawPreview(canvas: Canvas, current: List<Point>, tool: EditorTool, penColor: Int, penWidth: Float, hlWidth: Float) {
        if (current.isEmpty()) return
        when (tool) {
            EditorTool.FOUNTAIN -> PageRenderer.drawPoints(canvas, current, penColor, penWidth, Tool.PEN, strokePaint)
            EditorTool.BALLPOINT -> PageRenderer.drawPoints(canvas, current, penColor, penWidth, Tool.BALLPOINT, strokePaint)
            EditorTool.PENCIL -> PageRenderer.drawPoints(canvas, current, penColor, penWidth, Tool.PENCIL, strokePaint)
            EditorTool.HIGHLIGHTER -> PageRenderer.drawPoints(canvas, current, penColor, hlWidth, Tool.HIGHLIGHTER, strokePaint)
            EditorTool.LASER -> PageRenderer.drawPoints(canvas, current, Color.RED, penWidth, Tool.LASER, strokePaint)
            EditorTool.ERASER -> PageRenderer.drawPoints(canvas, current, Color.argb(120, 239, 68, 68), 10f / zoom, Tool.BALLPOINT, strokePaint)
            EditorTool.LASSO -> {
                val path = Path().apply {
                    moveTo(current[0].x, current[0].y)
                    current.drop(1).forEach { lineTo(it.x, it.y) }
                }
                lassoPaint.strokeWidth = (2.5f / zoom).coerceIn(1.5f, 8f)
                canvas.drawPath(path, lassoPaint)
            }
            EditorTool.TEXT, EditorTool.HAND -> Unit
        }
    }

    private fun drawRuler(canvas: Canvas, viewWidth: Int) {
        val barH = 74f
        canvas.drawRect(0f, rulerYScreen, viewWidth.toFloat(), rulerYScreen + barH, rulerBgPaint)
        val step = if (rulerMetric) 40f * zoom else 64f * zoom
        var x = (panX % step).let { if (it < 0) it + step else it }
        var tick = 0
        while (x < viewWidth) {
            val h = if (tick % 5 == 0) 26f else 14f
            canvas.drawLine(x, rulerYScreen, x, rulerYScreen + h, rulerTickPaint)
            if (tick % 5 == 0) {
                val label = if (rulerMetric) "${tick / 5}cm" else "${tick / 5}in"
                canvas.drawText(label, x + 4f, rulerYScreen + 48f, rulerTickPaint)
            }
            x += step; tick++
        }
    }

    private fun focus(e: MotionEvent, xAxis: Boolean): Float {
        var sum = 0f; var n = 0
        for (i in 0 until e.pointerCount) {
            if (e.actionMasked == MotionEvent.ACTION_POINTER_UP && i == e.actionIndex) continue
            sum += if (xAxis) e.getX(i) else e.getY(i); n++
        }
        return sum / n.coerceAtLeast(1)
    }
}
