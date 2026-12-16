package org.opennote.app

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import org.opennote.core.NoteKind
import org.opennote.core.Point
import org.opennote.core.Tool

/**
 * Tracks zoom/pan state and renders notebook pages or the infinite whiteboard
 * onto [Canvas] for [InkView].
 */
class CanvasViewport {
    var zoom = 1f
    var panX = 0f
    var panY = 0f
    var ready = false

    private var isPanning = false
    private var lastFocusX = 0f
    private var lastFocusY = 0f

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val patternPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(35, 0, 0, 0) }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = Color.argb(45, 100, 116, 139)
    }

    fun fitInitial(viewWidth: Int, viewHeight: Int, pageWidth: Float, margin: Float, isWhiteboard: Boolean) {
        if (viewWidth <= 0 || viewHeight <= 0) return
        zoom = ((viewWidth - margin * 2f) / pageWidth).coerceIn(0.25f, 3f)
        panX = (viewWidth - pageWidth * zoom) * 0.5f
        panY = if (isWhiteboard) viewHeight * 0.25f else margin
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
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                isPanning = true; lastFocusX = fx; lastFocusY = fy
            }
            MotionEvent.ACTION_MOVE -> if (isPanning && !scaling) {
                panX += fx - lastFocusX
                panY += fy - lastFocusY
                lastFocusX = fx; lastFocusY = fy
                onViewportChanged()
                return true
            } else {
                lastFocusX = fx; lastFocusY = fy
            }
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
        activeTool: EditorTool,
        penColor: Int,
        penWidth: Float,
        highlighterWidth: Float
    ) {
        canvas.drawColor(backdropColor)
        canvas.save()
        canvas.translate(panX, panY)
        canvas.scale(zoom, zoom)

        if (model.doc.kind == NoteKind.WHITEBOARD) {
            val page = model.doc.pages.firstOrNull()
            if (page != null) {
                val wl = (-panX) / zoom
                val wt = (-panY) / zoom
                val wr = (viewWidth - panX) / zoom
                val wb = (viewHeight - panY) / zoom
                patternPaint.style = Paint.Style.FILL
                patternPaint.color = page.paperColor
                canvas.drawRect(wl, wt, wr, wb, patternPaint)
                PageRenderer.drawPattern(canvas, page.template, page.patternSpacing, page.patternColor, wl, wt, wr, wb, patternPaint, zoom)
                (model.editors.firstOrNull()?.currentStrokes ?: page.strokes).forEach {
                    PageRenderer.drawStroke(canvas, it, strokePaint)
                }
                if (activePageIdx == 0) drawPreview(canvas, current, activeTool, penColor, penWidth, highlighterWidth)
            }
        } else {
            val tops = model.pageTops()
            val viewTop = (-panY) / zoom
            val viewBottom = (viewHeight - panY) / zoom
            for (i in model.doc.pages.indices) {
                val strokes = model.editors.getOrNull(i)?.currentStrokes ?: model.doc.pages[i].strokes
                val page = model.doc.pages[i].copy(strokes = strokes)
                val top = tops[i]
                if (top > viewBottom || top + page.height < viewTop) continue
                canvas.save()
                canvas.translate(0f, top)
                canvas.drawRect(6f, 8f, page.width + 6f, page.height + 8f, shadowPaint)
                PageRenderer.drawPage(canvas, page, model.assetBitmap(page.backgroundAsset), strokePaint, patternPaint, bitmapPaint, zoom)
                canvas.drawRect(0f, 0f, page.width, page.height, borderPaint)
                if (activePageIdx == i) drawPreview(canvas, current, activeTool, penColor, penWidth, highlighterWidth)
                canvas.restore()
            }
        }
        canvas.restore()
    }

    private fun drawPreview(
        canvas: Canvas,
        current: List<Point>,
        tool: EditorTool,
        penColor: Int,
        penWidth: Float,
        highlighterWidth: Float
    ) {
        if (current.isEmpty()) return
        when (tool) {
            EditorTool.PEN -> PageRenderer.drawPoints(canvas, current, penColor, penWidth, Tool.PEN, strokePaint)
            EditorTool.HIGHLIGHTER -> PageRenderer.drawPoints(canvas, current, penColor, highlighterWidth, Tool.HIGHLIGHTER, strokePaint)
            EditorTool.ERASER -> PageRenderer.drawPoints(canvas, current, Color.argb(120, 239, 68, 68), 10f / zoom, Tool.PEN, strokePaint)
            EditorTool.HAND -> Unit
        }
    }

    private fun focus(e: MotionEvent, xAxis: Boolean): Float {
        var sum = 0f
        var n = 0
        for (i in 0 until e.pointerCount) {
            if (e.actionMasked == MotionEvent.ACTION_POINTER_UP && i == e.actionIndex) continue
            sum += if (xAxis) e.getX(i) else e.getY(i)
            n++
        }
        return sum / n.coerceAtLeast(1)
    }
}
