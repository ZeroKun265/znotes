package org.opennote.app

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import org.opennote.core.NoteKind
import org.opennote.core.PageObject
import org.opennote.core.Point
import org.opennote.core.StrokeStyle
import org.opennote.core.Tool
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Tracks zoom/pan state (supporting simultaneous 2-finger zoom and pan),
 * renders notebook pages (vertical, horizontal, and two-page spread) and
 * infinite whiteboards, plus rotatable ruler, object selection handles,
 * freeform/boxed lasso, clean eraser cursor, and glowing animated laser trail.
 */
class CanvasViewport {
    var zoom = 1f
    var panX = 0f
    var panY = 0f
    var ready = false

    // Rotatable ruler state in screen coordinates
    var rulerVisible = false
    var rulerCenterX = 520f
    var rulerCenterY = 440f
    var rulerAngleDeg = 0f
    var rulerLength = 760f
    val rulerThickness = 72f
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
    private val objSelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.5f; color = Color.parseColor("#FF2563EB")
    }
    private val objHandleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL; color = Color.WHITE
    }
    private val eraserFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL; color = Color.argb(32, 100, 116, 139)
    }
    private val eraserRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.argb(175, 100, 116, 139)
    }
    private val rulerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(222, 30, 41, 59) }
    private val rulerBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f; color = Color.argb(170, 148, 163, 184)
    }
    private val rulerTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = 2f; textSize = 20f }
    private val rulerAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF3B82F6") }

    fun fitInitial(viewWidth: Int, viewHeight: Int, pageWidth: Float, margin: Float, isWhiteboard: Boolean, twoPageSpread: Boolean = false) {
        if (viewWidth <= 0 || viewHeight <= 0) return
        val effectiveW = if (twoPageSpread && !isWhiteboard) pageWidth * 2f + CanvasDocumentModel.SPREAD_INNER_GAP else pageWidth
        zoom = ((viewWidth - margin * 2f) / effectiveW).coerceIn(0.2f, 3f)
        panX = (viewWidth - effectiveW * zoom) * 0.5f
        panY = if (isWhiteboard) viewHeight * 0.25f else margin
        rulerCenterX = viewWidth * 0.5f
        rulerCenterY = viewHeight * 0.48f
        rulerLength = (viewWidth * 0.78f).coerceIn(420f, 1100f)
    }

    fun zoomAround(scaleFactor: Float, focusX: Float, focusY: Float) {
        val newZoom = (zoom * scaleFactor).coerceIn(0.18f, 6f)
        val f = newZoom / zoom
        panX = focusX - (focusX - panX) * f
        panY = focusY - (focusY - panY) * f
        zoom = newZoom
    }

    /**
     * Tracks single-finger or multi-finger centroid translation continuously,
     * allowing simultaneous 2-finger pinch-zoom and pan without locking either.
     */
    fun handlePan(event: MotionEvent, onViewportChanged: () -> Unit): Boolean {
        val fx = focus(event, true)
        val fy = focus(event, false)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                isPanning = true; lastFocusX = fx; lastFocusY = fy
            }
            MotionEvent.ACTION_MOVE -> if (isPanning) {
                val dx = fx - lastFocusX
                val dy = fy - lastFocusY
                lastFocusX = fx; lastFocusY = fy
                if (abs(dx) > 0.05f || abs(dy) > 0.05f) {
                    panX += dx; panY += dy
                    onViewportChanged()
                    return true
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                lastFocusX = fx; lastFocusY = fy
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isPanning = false
            }
        }
        return false
    }

    // ---- Rotatable Ruler Geometry ----

    fun screenToRulerLocal(sx: Float, sy: Float): Pair<Float, Float> {
        val dx = sx - rulerCenterX
        val dy = sy - rulerCenterY
        val rad = Math.toRadians((-rulerAngleDeg).toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        return (dx * c - dy * s) to (dx * s + dy * c)
    }

    fun rulerLocalToScreen(lx: Float, ly: Float): Pair<Float, Float> {
        val rad = Math.toRadians(rulerAngleDeg.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        return (rulerCenterX + lx * c - ly * s) to (rulerCenterY + lx * s + ly * c)
    }

    fun hitTestRulerRotateHandle(sx: Float, sy: Float): Boolean {
        val (lx, ly) = screenToRulerLocal(sx, sy)
        val hx = rulerLength * 0.5f - 36f
        return hypot((lx - hx).toDouble(), ly.toDouble()) <= 44.0
    }

    fun hitTestRulerBody(sx: Float, sy: Float): Boolean {
        val (lx, ly) = screenToRulerLocal(sx, sy)
        return abs(lx) <= rulerLength * 0.5f + 8f && abs(ly) <= rulerThickness * 0.5f + 10f
    }

    fun snapPointToRulerEdge(sx: Float, sy: Float): Pair<Float, Float> {
        if (!rulerVisible) return sx to sy
        val (lx, ly) = screenToRulerLocal(sx, sy)
        if (abs(lx) > rulerLength * 0.5f + 24f) return sx to sy
        val halfH = rulerThickness * 0.5f
        return when {
            abs(ly - (-halfH)) < 26f -> rulerLocalToScreen(lx, -halfH - 2f)
            abs(ly - halfH) < 26f -> rulerLocalToScreen(lx, halfH + 2f)
            else -> sx to sy
        }
    }

    fun snapRulerAngle(rawDeg: Float): Float {
        var norm = ((rawDeg % 360f) + 360f) % 360f
        if (norm > 180f) norm -= 360f
        val snapAngles = floatArrayOf(-180f, -135f, -90f, -60f, -45f, -30f, 0f, 30f, 45f, 60f, 90f, 135f, 180f)
        for (target in snapAngles) {
            if (abs(norm - target) <= 2.4f) return if (target == -180f) 180f else target
        }
        return norm
    }

    // ---- Rendering ----

    data class DrawParams(
        val viewWidth: Int,
        val viewHeight: Int,
        val backdropColor: Int,
        val model: CanvasDocumentModel,
        val activePageIdx: Int,
        val current: List<Point>,
        val laserPageIdx: Int,
        val laserTrail: List<LaserPoint>,
        val laserColor: Int,
        val laserDurationMs: Long,
        val nowMs: Long,
        val activeTool: EditorTool,
        val penColor: Int,
        val penWidth: Float,
        val highlighterWidth: Float,
        val tapeWidth: Float,
        val strokeStyle: StrokeStyle,
        val strokeOpacity: Float,
        val highlighterMultiply: Boolean,
        val lassoBoxMode: Boolean,
        val lassoDragDx: Float,
        val lassoDragDy: Float,
        val eraserCursor: Point?,
        val eraserRadiusWorld: Float,
        val objDragDx: Float,
        val objDragDy: Float,
        val objResizeDw: Float,
        val objResizeDh: Float
    )

    fun draw(canvas: Canvas, p: DrawParams) {
        canvas.drawColor(p.backdropColor)
        canvas.save()
        canvas.translate(panX, panY)
        canvas.scale(zoom, zoom)

        if (p.model.doc.kind == NoteKind.WHITEBOARD) {
            drawWhiteboard(canvas, p)
        } else {
            drawNotebookPages(canvas, p)
        }
        canvas.restore()

        if (rulerVisible) drawRuler(canvas)
    }

    private fun drawWhiteboard(canvas: Canvas, p: DrawParams) {
        val page = p.model.pages().firstOrNull() ?: return
        val wl = (-panX) / zoom; val wt = (-panY) / zoom
        val wr = (p.viewWidth - panX) / zoom; val wb = (p.viewHeight - panY) / zoom
        patternPaint.style = Paint.Style.FILL; patternPaint.color = page.paperColor
        canvas.drawRect(wl, wt, wr, wb, patternPaint)
        PageRenderer.drawPattern(canvas, page.template, page.patternSpacing, page.patternColor, wl, wt, wr, wb, patternPaint, zoom)
        val visibleLayers = page.layers.filter { it.visible }.map { it.id }.toSet()
        page.objects.filter { it.layerId in visibleLayers }.forEach { obj ->
            val adjusted = applySelectedObjectPreview(obj, 0, p)
            PageRenderer.drawObject(canvas, adjusted, { k -> p.model.assetBitmap(k) }, strokePaint, bitmapPaint, p.model.doc.smartDarkInversion)
        }
        page.strokes.filter { it.layerId in visibleLayers }.forEach {
            PageRenderer.drawStroke(
                canvas, it, strokePaint, p.model.doc.smartDarkInversion,
                allTapeRevealed = p.model.doc.allTapeRevealed,
                highlighterMultiply = p.highlighterMultiply
            )
        }
        drawPageOverlays(canvas, 0, p)
    }

    private fun drawNotebookPages(canvas: Canvas, p: DrawParams) {
        val pages = p.model.pages()
        val rects = p.model.pageLayoutRects()
        val vl = (-panX) / zoom; val vt = (-panY) / zoom
        val vr = (p.viewWidth - panX) / zoom; val vb = (p.viewHeight - panY) / zoom

        for (i in pages.indices) {
            val r = rects[i]
            if (r.right < vl || r.left > vr || r.bottom < vt || r.top > vb) continue
            val page = pages[i]

            canvas.save()
            canvas.translate(r.left, r.top)
            canvas.drawRect(6f, 8f, page.width + 6f, page.height + 8f, shadowPaint)
            val displayPage = if (p.model.selectedObjectPageIdx == i &&
                (p.objDragDx != 0f || p.objDragDy != 0f || p.objResizeDw != 0f || p.objResizeDh != 0f)
            ) {
                page.copy(objects = page.objects.map { applySelectedObjectPreview(it, i, p) })
            } else page

            PageRenderer.drawPage(
                canvas, displayPage, p.model.assetBitmap(page.backgroundAsset),
                { path -> p.model.assetBitmap(path) },
                strokePaint, patternPaint, bitmapPaint, zoom,
                smartDarkInversion = p.model.doc.smartDarkInversion,
                allTapeRevealed = p.model.doc.allTapeRevealed,
                highlighterMultiply = p.highlighterMultiply
            )
            canvas.drawRect(0f, 0f, page.width, page.height, borderPaint)
            drawPageOverlays(canvas, i, p)
            canvas.restore()
        }
    }

    private fun applySelectedObjectPreview(obj: PageObject, pageIdx: Int, p: DrawParams): PageObject {
        if (p.model.selectedObjectPageIdx != pageIdx || obj.id != p.model.selectedObjectId) return obj
        return obj.copy(
            x = obj.x + p.objDragDx,
            y = obj.y + p.objDragDy,
            width = (obj.width + p.objResizeDw).coerceAtLeast(48f),
            height = (obj.height + p.objResizeDh).coerceAtLeast(36f)
        )
    }

    private fun drawPageOverlays(canvas: Canvas, pageIdx: Int, p: DrawParams) {
        if (p.model.lassoPageIdx == pageIdx) {
            drawLassoSelection(canvas, p.model.selectionBounds(), p.lassoDragDx, p.lassoDragDy)
        }
        if (p.model.selectedObjectPageIdx == pageIdx) {
            p.model.selectedObject()?.let { obj ->
                drawSelectedObjectFrame(canvas, applySelectedObjectPreview(obj, pageIdx, p))
            }
        }
        if (p.activePageIdx == pageIdx) {
            drawPreview(canvas, p)
        }
        if (p.laserPageIdx == pageIdx && p.laserTrail.isNotEmpty()) {
            PageRenderer.drawLaserTrail(canvas, p.laserTrail, p.laserColor, p.penWidth, p.nowMs, p.laserDurationMs, strokePaint)
        }
    }

    private fun drawSelectedObjectFrame(canvas: Canvas, obj: PageObject) {
        val pad = (6f / zoom).coerceIn(3f, 14f)
        val rect = RectF(obj.x - pad, obj.y - pad, obj.x + obj.width + pad, obj.y + obj.height + pad)
        objSelPaint.strokeWidth = (2.4f / zoom).coerceIn(1.4f, 6f)
        canvas.drawRoundRect(rect, 8f / zoom, 8f / zoom, objSelPaint)
        val handleR = (11f / zoom).coerceIn(6f, 24f)
        canvas.drawCircle(rect.right, rect.bottom, handleR, objHandleFill)
        canvas.drawCircle(rect.right, rect.bottom, handleR, objSelPaint)
    }

    private fun drawLassoSelection(canvas: Canvas, bounds: RectF?, dx: Float, dy: Float) {
        if (bounds == null) return
        val shifted = RectF(bounds.left + dx, bounds.top + dy, bounds.right + dx, bounds.bottom + dy)
        lassoPaint.strokeWidth = (2.5f / zoom).coerceIn(1.5f, 8f)
        canvas.drawRoundRect(shifted, 10f, 10f, lassoPaint)
    }

    private fun drawPreview(canvas: Canvas, p: DrawParams) {
        if (p.activeTool == EditorTool.ERASER) {
            val cur = p.eraserCursor ?: return
            eraserRingPaint.strokeWidth = (2f / zoom).coerceIn(1.2f, 5f)
            canvas.drawCircle(cur.x, cur.y, p.eraserRadiusWorld, eraserFillPaint)
            canvas.drawCircle(cur.x, cur.y, p.eraserRadiusWorld, eraserRingPaint)
            return
        }
        if (p.current.isEmpty()) return
        when (p.activeTool) {
            EditorTool.FOUNTAIN -> PageRenderer.drawPoints(canvas, p.current, p.penColor, p.penWidth, Tool.PEN, strokePaint, p.strokeStyle, p.strokeOpacity)
            EditorTool.BALLPOINT -> PageRenderer.drawPoints(canvas, p.current, p.penColor, p.penWidth, Tool.BALLPOINT, strokePaint, p.strokeStyle, p.strokeOpacity)
            EditorTool.PENCIL -> PageRenderer.drawPoints(canvas, p.current, p.penColor, p.penWidth, Tool.PENCIL, strokePaint, p.strokeStyle, p.strokeOpacity)
            EditorTool.HIGHLIGHTER -> PageRenderer.drawPoints(canvas, p.current, p.penColor, p.highlighterWidth, Tool.HIGHLIGHTER, strokePaint, p.strokeStyle, p.strokeOpacity, highlighterMultiply = p.highlighterMultiply)
            EditorTool.TAPE -> PageRenderer.drawPoints(canvas, p.current, p.penColor, p.tapeWidth, Tool.TAPE, strokePaint)
            EditorTool.LASER -> Unit // Drawn via animated drawLaserTrail
            EditorTool.LASSO -> {
                lassoPaint.strokeWidth = (2.5f / zoom).coerceIn(1.5f, 8f)
                if (p.lassoBoxMode && p.current.size >= 2) {
                    val a = p.current.first(); val b = p.current.last()
                    canvas.drawRect(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y), lassoPaint)
                } else {
                    val path = Path().apply {
                        moveTo(p.current[0].x, p.current[0].y)
                        p.current.drop(1).forEach { lineTo(it.x, it.y) }
                    }
                    canvas.drawPath(path, lassoPaint)
                }
            }
            EditorTool.TEXT, EditorTool.HAND -> Unit
        }
    }

    private fun drawRuler(canvas: Canvas) {
        val halfL = rulerLength * 0.5f
        val halfH = rulerThickness * 0.5f
        canvas.save()
        canvas.translate(rulerCenterX, rulerCenterY)
        canvas.rotate(rulerAngleDeg)

        val rect = RectF(-halfL, -halfH, halfL, halfH)
        canvas.drawRoundRect(rect, 12f, 12f, rulerBgPaint)
        canvas.drawRoundRect(rect, 12f, 12f, rulerBorderPaint)

        // Graduated tick marks along top and bottom edges
        val step = (if (rulerMetric) 24f * zoom else 38f * zoom).coerceIn(10f, 90f)
        var x = -halfL + 18f
        var tick = 0
        while (x < halfL - 74f) {
            val major = tick % 5 == 0
            val h = if (major) 20f else 11f
            canvas.drawLine(x, -halfH, x, -halfH + h, rulerTickPaint)
            canvas.drawLine(x, halfH, x, halfH - h * 0.7f, rulerTickPaint)
            if (major && tick > 0) {
                val label = if (rulerMetric) "${tick / 5}" else "${tick / 5}\""
                canvas.drawText(label, x - 6f, -halfH + 38f, rulerTickPaint)
            }
            x += step; tick++
        }

        // Center degree pill badge
        val degText = "${rulerAngleDeg.roundToInt()}°"
        val badgeW = 68f
        val badgeRect = RectF(-badgeW * 0.5f, -15f, badgeW * 0.5f, 15f)
        canvas.drawRoundRect(badgeRect, 15f, 15f, rulerAccentPaint)
        rulerTickPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(degText, 0f, 7f, rulerTickPaint)
        rulerTickPaint.textAlign = Paint.Align.LEFT

        // Right-end circular rotate handle knob
        val hx = halfL - 36f
        canvas.drawCircle(hx, 0f, 22f, rulerAccentPaint)
        canvas.drawCircle(hx, 0f, 22f, rulerBorderPaint)
        rulerTickPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("↻", hx, 7f, rulerTickPaint)
        rulerTickPaint.textAlign = Paint.Align.LEFT

        canvas.restore()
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
