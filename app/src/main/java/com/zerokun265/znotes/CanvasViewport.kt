package com.zerokun265.znotes

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.OverScroller
import com.zerokun265.znotes.core.HighlighterBlendMode
import com.zerokun265.znotes.core.LassoSelector
import com.zerokun265.znotes.core.NoteKind
import com.zerokun265.znotes.core.Page
import com.zerokun265.znotes.core.PageObject
import com.zerokun265.znotes.core.Point
import com.zerokun265.znotes.core.SmartDarkColors
import com.zerokun265.znotes.core.Stroke
import com.zerokun265.znotes.core.StrokeStyle
import com.zerokun265.znotes.core.TapeDrawMode
import com.zerokun265.znotes.core.TapePattern
import com.zerokun265.znotes.core.Tool
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Tracks zoom/pan state (simultaneous 2-finger zoom and pan), renders notebook
 * pages (vertical, horizontal, two-page spread, writable covers) and infinite
 * whiteboards, plus a taller edge-to-edge rotatable ruler, 8-handle object
 * selection frame (4 corners + 4 sides), freeform/boxed lasso, clean eraser
 * cursor, and uniform glowing laser beams.
 */
class CanvasViewport {
    var zoom = 1f
    var panX = 0f
    var panY = 0f
    var ready = false

    // Taller full-screen-spanning rotatable ruler state (screen-anchored or page-pinned)
    var rulerVisible = false
    var rulerCenterX = 520f
    var rulerCenterY = 440f
    var rulerAngleDeg = 0f
    var rulerLength = 2600f
    var rulerThickness = 132f
    var rulerMetric = true
    var rulerPinned = false
    var rulerWorldX = 0f
    var rulerWorldY = 0f

    fun effectiveRulerCenter(): Pair<Float, Float> = if (rulerPinned) {
        (panX + rulerWorldX * zoom) to (panY + rulerWorldY * zoom)
    } else {
        rulerCenterX to rulerCenterY
    }

    fun toggleRulerPinned(): Boolean {
        if (!rulerPinned) {
            rulerWorldX = (rulerCenterX - panX) / zoom.coerceAtLeast(0.05f)
            rulerWorldY = (rulerCenterY - panY) / zoom.coerceAtLeast(0.05f)
            rulerPinned = true
        } else {
            val (sx, sy) = effectiveRulerCenter()
            rulerCenterX = sx
            rulerCenterY = sy
            rulerPinned = false
        }
        return rulerPinned
    }

    fun moveRulerByScreenDelta(dx: Float, dy: Float, viewW: Int, viewH: Int) {
        if (rulerPinned) {
            val z = zoom.coerceAtLeast(0.05f)
            rulerWorldX += dx / z
            rulerWorldY += dy / z
            rulerCenterX = panX + rulerWorldX * zoom
            rulerCenterY = panY + rulerWorldY * zoom
        } else {
            rulerCenterX = (rulerCenterX + dx).coerceIn(80f, (viewW - 80f).coerceAtLeast(100f))
            rulerCenterY = (rulerCenterY + dy).coerceIn(80f, (viewH - 80f).coerceAtLeast(100f))
        }
    }

    private var isPanning = false
    private var lastFocusX = 0f
    private var lastFocusY = 0f
    private var velocityTracker: VelocityTracker? = null
    private var scroller: OverScroller? = null
    private var minFlingVel = 180f
    private var maxFlingVel = 12000f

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
    private val rotIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF2563EB")
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val angleBadgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL; color = Color.argb(215, 24, 24, 27)
    }
    private val angleBadgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER; isFakeBoldText = true
    }
    private val eraserFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL; color = Color.argb(32, 100, 116, 139)
    }
    private val eraserRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.argb(175, 100, 116, 139)
    }
    private val rulerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(226, 30, 41, 59) }
    private val rulerBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.2f; color = Color.argb(180, 148, 163, 184)
    }
    private val rulerTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = 2.2f; textSize = 24f }
    private val rulerAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF3B82F6") }

    fun fitInitial(
        viewWidth: Int,
        viewHeight: Int,
        pageWidth: Float,
        margin: Float,
        isWhiteboard: Boolean,
        twoPageSpread: Boolean = false,
        rulerHeightPx: Float = 132f
    ) {
        if (viewWidth <= 0 || viewHeight <= 0) return
        val effectiveW = if (twoPageSpread && !isWhiteboard) pageWidth * 2f + CanvasDocumentModel.SPREAD_INNER_GAP else pageWidth
        zoom = ((viewWidth - margin * 2f) / effectiveW).coerceIn(0.2f, 3f)
        panX = (viewWidth - effectiveW * zoom) * 0.5f
        panY = if (isWhiteboard) viewHeight * 0.25f else margin
        rulerCenterX = viewWidth * 0.5f
        rulerCenterY = viewHeight * 0.48f
        rulerThickness = rulerHeightPx.coerceIn(112f, 180f)
        updateRulerSpan(viewWidth, viewHeight)
    }

    /** Ensures the ruler always spans edge-to-edge across the entire viewport at every angle. */
    fun updateRulerSpan(viewWidth: Int, viewHeight: Int) {
        if (viewWidth <= 0 || viewHeight <= 0) return
        rulerLength = hypot(viewWidth.toDouble(), viewHeight.toDouble()).toFloat() * 2.4f
    }

    fun zoomAround(scaleFactor: Float, focusX: Float, focusY: Float) {
        val newZoom = (zoom * scaleFactor).coerceIn(0.18f, 9f)
        val f = newZoom / zoom
        panX = focusX - (focusX - panX) * f
        panY = focusY - (focusY - panY) * f
        zoom = newZoom
    }

    fun resetPan() {
        isPanning = false
        velocityTracker?.recycle()
        velocityTracker = null
    }

    fun stopFling() {
        scroller?.forceFinished(true)
    }

    fun isFlinging(): Boolean = scroller?.isFinished == false

    fun computeFlingStep(): Boolean {
        val sc = scroller ?: return false
        if (!sc.computeScrollOffset()) return false
        panX = sc.currX.toFloat()
        panY = sc.currY.toFloat()
        return true
    }

    fun handlePan(
        event: MotionEvent,
        context: Context? = null,
        model: CanvasDocumentModel? = null,
        viewWidth: Int = 0,
        viewHeight: Int = 0,
        allowFling: Boolean = false,
        onFlingStarted: (() -> Unit)? = null,
        onViewportChanged: () -> Unit
    ): Boolean {
        val fx = focus(event, true)
        val fy = focus(event, false)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                stopFling()
                isPanning = true; lastFocusX = fx; lastFocusY = fy
                if (allowFling && context != null) {
                    if (scroller == null) {
                        scroller = OverScroller(context)
                        val vc = ViewConfiguration.get(context)
                        minFlingVel = vc.scaledMinimumFlingVelocity.toFloat().coerceAtLeast(150f)
                        maxFlingVel = vc.scaledMaximumFlingVelocity.toFloat().coerceAtLeast(8000f)
                    }
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
                }
            }
            MotionEvent.ACTION_MOVE -> if (isPanning) {
                if (allowFling) velocityTracker?.addMovement(event)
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
                velocityTracker?.clear()
            }
            MotionEvent.ACTION_UP -> {
                val vt = velocityTracker
                velocityTracker = null
                val wasPanning = isPanning
                isPanning = false
                if (wasPanning && allowFling && vt != null && scroller != null) {
                    vt.addMovement(event)
                    vt.computeCurrentVelocity(1000, maxFlingVel)
                    val vx = vt.xVelocity
                    val vy = vt.yVelocity
                    if (hypot(vx.toDouble(), vy.toDouble()) >= minFlingVel) {
                        val (minX, maxX, minY, maxY) = computePanBounds(model, viewWidth, viewHeight)
                        scroller?.fling(
                            panX.roundToInt(), panY.roundToInt(),
                            vx.roundToInt(), vy.roundToInt(),
                            minX, maxX, minY, maxY
                        )
                        onFlingStarted?.invoke()
                    }
                }
                vt?.recycle()
            }
            MotionEvent.ACTION_CANCEL -> {
                isPanning = false
                velocityTracker?.recycle()
                velocityTracker = null
            }
        }
        return false
    }

    private fun computePanBounds(model: CanvasDocumentModel?, viewW: Int, viewH: Int): IntArray {
        val curX = panX.roundToInt()
        val curY = panY.roundToInt()
        if (model == null || model.doc.kind == NoteKind.WHITEBOARD || viewW <= 0 || viewH <= 0) {
            return intArrayOf(curX - 250_000, curX + 250_000, curY - 250_000, curY + 250_000)
        }
        val rects = model.pageLayoutRects()
        if (rects.isEmpty()) return intArrayOf(curX - 5000, curX + 5000, curY - 5000, curY + 5000)
        var wl = Float.MAX_VALUE; var wt = Float.MAX_VALUE
        var wr = -Float.MAX_VALUE; var wb = -Float.MAX_VALUE
        for (r in rects) {
            if (r.left < wl) wl = r.left
            if (r.top < wt) wt = r.top
            if (r.right > wr) wr = r.right
            if (r.bottom > wb) wb = r.bottom
        }
        val rawMinX = (viewW * 0.25f - wr * zoom).roundToInt()
        val rawMaxX = (viewW * 0.75f - wl * zoom).roundToInt()
        val rawMinY = (viewH * 0.25f - wb * zoom).roundToInt()
        val rawMaxY = (viewH * 0.75f - wt * zoom).roundToInt()
        val minX = minOf(rawMinX, rawMaxX, curX)
        val maxX = maxOf(rawMinX, rawMaxX, curX)
        val minY = minOf(rawMinY, rawMaxY, curY)
        val maxY = maxOf(rawMinY, rawMaxY, curY)
        return intArrayOf(minX, maxX, minY, maxY)
    }

    /** Maps a page-local rectangle (e.g. a Text Box or Sticky Note) into View screen coordinates. */
    fun pageToScreenRect(model: CanvasDocumentModel, pageIdx: Int, pageRect: RectF): RectF {
        val offX: Float
        val offY: Float
        if (model.doc.kind == NoteKind.WHITEBOARD) {
            offX = 0f; offY = 0f
        } else {
            val r = model.pageLayoutRects().getOrElse(pageIdx) { RectF() }
            offX = r.left; offY = r.top
        }
        return RectF(
            panX + (offX + pageRect.left) * zoom,
            panY + (offY + pageRect.top) * zoom,
            panX + (offX + pageRect.right) * zoom,
            panY + (offY + pageRect.bottom) * zoom
        )
    }

    // ---- Rotatable Full-Screen Ruler Geometry ----

    fun screenToRulerLocal(sx: Float, sy: Float): Pair<Float, Float> {
        val (rcx, rcy) = effectiveRulerCenter()
        val dx = sx - rcx
        val dy = sy - rcy
        val rad = Math.toRadians((-rulerAngleDeg).toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        return (dx * c - dy * s) to (dx * s + dy * c)
    }

    fun rulerLocalToScreen(lx: Float, ly: Float): Pair<Float, Float> {
        val (rcx, rcy) = effectiveRulerCenter()
        val rad = Math.toRadians(rulerAngleDeg.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        return (rcx + lx * c - ly * s) to (rcy + lx * s + ly * c)
    }

    fun hitTestRulerPinHandle(sx: Float, sy: Float): Boolean {
        val (lx, ly) = screenToRulerLocal(sx, sy)
        return hypot((lx - PIN_HANDLE_LOCAL_X).toDouble(), ly.toDouble()) <= 44.0
    }

    fun hitTestRulerRotateHandle(sx: Float, sy: Float): Boolean {
        val (lx, ly) = screenToRulerLocal(sx, sy)
        return hypot((lx - ROTATE_HANDLE_LOCAL_X).toDouble(), ly.toDouble()) <= 48.0
    }

    fun hitTestRulerBody(sx: Float, sy: Float): Boolean {
        val (lx, ly) = screenToRulerLocal(sx, sy)
        return abs(lx) <= rulerLength * 0.5f && abs(ly) <= rulerThickness * 0.5f + 10f
    }

    fun isInsideRulerBody(sx: Float, sy: Float): Boolean {
        if (!rulerVisible) return false
        val (_, ly) = screenToRulerLocal(sx, sy)
        return abs(ly) <= rulerThickness * 0.5f + 2f
    }

    fun rulerSideForPoint(sx: Float, sy: Float): Int {
        if (!rulerVisible) return 0
        val (_, ly) = screenToRulerLocal(sx, sy)
        return if (ly < 0f) -1 else 1
    }

    /**
     * Strictly clips and snaps a stroke point to the locked side of the ruler
     * (`-1` = top side, `+1` = bottom side). Once started on one side, the
     * stroke snaps cleanly along that edge and can NEVER cross underneath or
     * onto the opposite side of the ruler.
     */
    fun clipAndSnapToRulerSide(sx: Float, sy: Float, side: Int): Pair<Float, Float> {
        if (!rulerVisible || side == 0) return sx to sy
        val (lx, ly) = screenToRulerLocal(sx, sy)
        val halfH = rulerThickness * 0.5f
        return if (side < 0) {
            if (ly > -halfH - 28f) rulerLocalToScreen(lx, -halfH - 2f) else sx to sy
        } else {
            if (ly < halfH + 28f) rulerLocalToScreen(lx, halfH + 2f) else sx to sy
        }
    }

    fun snapPointToRulerEdge(sx: Float, sy: Float): Pair<Float, Float> {
        if (!rulerVisible) return sx to sy
        val (lx, ly) = screenToRulerLocal(sx, sy)
        val halfH = rulerThickness * 0.5f
        return when {
            abs(ly - (-halfH)) < 30f -> rulerLocalToScreen(lx, -halfH - 2f)
            abs(ly - halfH) < 30f -> rulerLocalToScreen(lx, halfH + 2f)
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

    fun rotateHandleOffsetWorld(): Float = (46f / zoom).coerceIn(22f, 96f)

    // ---- Rendering ----

    data class DrawParams(
        val context: Context,
        val onRequestRedraw: () -> Unit,
        val viewWidth: Int,
        val viewHeight: Int,
        val backdropColor: Int,
        val model: CanvasDocumentModel,
        val activePageIdx: Int,
        val current: List<Point>,
        val laserPageIdx: Int,
        val laserStrokes: List<LaserStroke>,
        val laserLife: Float,
        val laserTail: Boolean,
        val activeTool: EditorTool,
        val penColor: Int,
        val penWidth: Float,
        val strokeStyle: StrokeStyle,
        val strokeOpacity: Float,
        val roundCap: Boolean,
        val pencilFeather: Float,
        val tapeDrawMode: TapeDrawMode,
        val tapePattern: TapePattern,
        val highlighterBlendMode: HighlighterBlendMode,
        val lassoBoxMode: Boolean,
        val lassoOrigBounds: RectF?,
        val lassoPreviewRect: RectF?,
        val lassoPreviewRotationDeg: Float,
        val eraserCursor: Point?,
        val eraserRadiusWorld: Float,
        val liveEraseMask: Stroke?,
        val objPreviewRect: RectF?,
        val objPreviewRotationDeg: Float?,
        val shapePreviewObj: PageObject?,
        val editingObjectId: String?,
        val audioReplayClipId: String? = null,
        val audioReplayPosMs: Long? = null,
        val smartDarkPaper: Boolean = false,
        val hideBackgroundPattern: Boolean = false
    )

    fun draw(canvas: Canvas, p: DrawParams) {
        updateRulerSpan(p.viewWidth, p.viewHeight)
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

    // Memoized background Page for active Lasso drags so GPU RenderNode cache stays 100% hot across all 120Hz frames!
    private var cachedLassoSrcPage: Page? = null
    private var cachedLassoStrokesRef: List<Stroke>? = null
    private var cachedLassoObjectsRef: List<PageObject>? = null
    private var cachedLassoBgPage: Page? = null

    private fun getLassoBackgroundPage(page: Page, model: CanvasDocumentModel): Page {
        if (cachedLassoSrcPage === page &&
            cachedLassoStrokesRef === model.selectedStrokes &&
            cachedLassoObjectsRef === model.selectedObjects &&
            cachedLassoBgPage != null
        ) {
            return cachedLassoBgPage!!
        }
        val sSet = model.selectedStrokes.toHashSet()
        val oIds = model.selectedObjects.map { it.id }.toHashSet()
        val filtered = page.copy(
            strokes = page.strokes.filterNot { it in sSet },
            objects = page.objects.filterNot { it.id in oIds }
        )
        cachedLassoSrcPage = page
        cachedLassoStrokesRef = model.selectedStrokes
        cachedLassoObjectsRef = model.selectedObjects
        cachedLassoBgPage = filtered
        return filtered
    }

    private fun drawWhiteboard(canvas: Canvas, p: DrawParams) {
        val page = p.model.pages().firstOrNull() ?: return
        val wl = (-panX) / zoom; val wt = (-panY) / zoom
        val wr = (p.viewWidth - panX) / zoom; val wb = (p.viewHeight - panY) / zoom
        val dark = p.smartDarkPaper
        patternPaint.style = Paint.Style.FILL
        patternPaint.color = if (dark) SmartDarkColors.invertPaper(page.paperColor) else page.paperColor
        canvas.drawRect(wl, wt, wr, wb, patternPaint)
        if (!p.hideBackgroundPattern) {
            val patColor = if (dark) SmartDarkColors.invertInk(page.patternColor) else page.patternColor
            PageRenderer.drawPattern(canvas, page.template, page.patternSpacing, patColor, wl, wt, wr, wb, patternPaint, zoom)
        }
        val liveLassoTransform = p.model.lassoPageIdx == 0 && p.lassoOrigBounds != null && p.lassoPreviewRect != null
        val movingObj = p.model.selectedObjectPageIdx == 0 && (p.objPreviewRect != null || p.objPreviewRotationDeg != null)
        val displayPage = if (liveLassoTransform) getLassoBackgroundPage(page, p.model) else page
        val hideObjId = when {
            p.editingObjectId != null -> p.editingObjectId
            movingObj -> p.model.selectedObjectId
            else -> null
        }
        PageRenderer.drawWhiteboardContent(
            canvas = canvas,
            page = displayPage,
            assetLookup = { k -> p.model.assetBitmap(k) },
            strokePaint = strokePaint,
            bitmapPaint = bitmapPaint,
            smartDarkInversion = dark,
            allTapeRevealed = p.model.doc.allTapeRevealed,
            highlighterBlendMode = p.highlighterBlendMode,
            hiddenObjectId = hideObjId,
            liveEraseMask = if (p.activePageIdx == 0) p.liveEraseMask else null,
            audioReplayClipId = p.audioReplayClipId,
            audioReplayPosMs = p.audioReplayPosMs
        )
        if (movingObj) {
            p.model.selectedObject()?.let { obj ->
                val adjusted = applySelectedObjectPreview(obj, 0, p)
                PageRenderer.drawObject(canvas, adjusted, { k -> p.model.assetBitmap(k) }, strokePaint, bitmapPaint, dark)
            }
        }
        drawPageOverlays(canvas, 0, p)
    }

    private fun drawNotebookPages(canvas: Canvas, p: DrawParams) {
        val pages = p.model.pages()
        val rects = p.model.pageLayoutRects()
        val vl = (-panX) / zoom; val vt = (-panY) / zoom
        val vr = (p.viewWidth - panX) / zoom; val vb = (p.viewHeight - panY) / zoom

        val movingObj = (p.objPreviewRect != null || p.objPreviewRotationDeg != null) && p.model.selectedObjectPageIdx in pages.indices
        val movingLasso = p.lassoOrigBounds != null && p.lassoPreviewRect != null && p.model.lassoPageIdx in pages.indices

        for (i in pages.indices) {
            val r = rects[i]
            if (r.right < vl || r.left > vr || r.bottom < vt || r.top > vb) continue
            val page = pages[i]

            canvas.save()
            canvas.translate(r.left, r.top)
            canvas.drawRect(6f, 8f, page.width + 6f, page.height + 8f, shadowPaint)

            // Keep exact Page identity during object/lasso drags so GPU RenderNode cache hits 100% at 120Hz!
            val displayPage = if (movingLasso && p.model.lassoPageIdx == i) {
                getLassoBackgroundPage(page, p.model)
            } else {
                page
            }
            val effectiveHiddenObjId = when {
                p.editingObjectId != null -> p.editingObjectId
                movingObj && p.model.selectedObjectPageIdx == i -> p.model.selectedObjectId
                else -> null
            }

            // Visually clip all page strokes, objects, live drawing, and laser strictly to page bounds!
            val clipId = canvas.save()
            canvas.clipRect(0f, 0f, page.width, page.height)
            val bgBmp = p.model.pageBackgroundBitmap(p.context, displayPage, p.onRequestRedraw)
            val detailTile = if (displayPage.pdfAssetPath != null && page.width * zoom > 1580f) {
                val visPageRect = RectF(
                    (vl - r.left).coerceIn(0f, page.width),
                    (vt - r.top).coerceIn(0f, page.height),
                    (vr - r.left).coerceIn(0f, page.width),
                    (vb - r.top).coerceIn(0f, page.height)
                )
                p.model.pagePdfDetailTile(p.context, displayPage, visPageRect, zoom, p.onRequestRedraw)
            } else null
            PageRenderer.drawPage(
                canvas, displayPage, bgBmp,
                { path -> p.model.assetBitmap(path) },
                strokePaint, patternPaint, bitmapPaint, zoom,
                smartDarkInversion = p.smartDarkPaper,
                allTapeRevealed = p.model.doc.allTapeRevealed,
                highlighterBlendMode = p.highlighterBlendMode,
                hiddenObjectId = effectiveHiddenObjId,
                liveEraseMask = if (p.activePageIdx == i) p.liveEraseMask else null,
                audioReplayClipId = p.audioReplayClipId,
                audioReplayPosMs = p.audioReplayPosMs,
                pdfDetailTile = detailTile,
                hideBackgroundPattern = p.hideBackgroundPattern
            )
            if (p.activePageIdx == i) drawPreview(canvas, p)
            if (p.laserPageIdx == i && p.laserStrokes.isNotEmpty() && p.laserLife > 0.01f) {
                PageRenderer.drawLaserStrokes(canvas, p.laserStrokes, p.laserLife, p.laserTail, strokePaint)
            }
            canvas.restoreToCount(clipId)

            canvas.drawRect(0f, 0f, page.width, page.height, borderPaint)
            // Draw resting selection frames unclipped so edge handles remain fully visible
            if (!movingLasso && !movingObj) {
                drawRestingSelectionFrame(canvas, i, p)
            }
            canvas.restore()
        }

        // Draw actively dragged/resized/rotated object or Lasso selection in world space so it glides smoothly across pages!
        if (movingLasso) {
            val origRect = rects[p.model.lassoPageIdx]
            canvas.save()
            canvas.translate(origRect.left, origRect.top)
            drawMovingLassoOverlay(canvas, p)
            canvas.restore()
        } else if (movingObj) {
            val origIdx = p.model.selectedObjectPageIdx
            val origRect = rects[origIdx]
            p.model.selectedObject()?.let { obj ->
                val adjusted = applySelectedObjectPreview(obj, origIdx, p)
                canvas.save()
                canvas.translate(origRect.left, origRect.top)
                PageRenderer.drawObject(canvas, adjusted, { k -> p.model.assetBitmap(k) }, strokePaint, bitmapPaint, p.smartDarkPaper)
                drawEightHandleFrame(
                    canvas = canvas,
                    rect = RectF(adjusted.x, adjusted.y, adjusted.x + adjusted.effectiveWidth(), adjusted.y + adjusted.effectiveHeight()),
                    dashed = false,
                    rotationDeg = adjusted.rotation,
                    showRotateHandle = !adjusted.collapsed,
                    showResizeHandles = !adjusted.collapsed,
                    showAngleBadge = p.objPreviewRotationDeg != null
                )
                canvas.restore()
            }
        }
    }

    private fun drawRestingSelectionFrame(canvas: Canvas, pageIdx: Int, p: DrawParams) {
        if (p.model.lassoPageIdx == pageIdx) {
            p.model.selectionBounds()?.let {
                drawEightHandleFrame(canvas, it, dashed = true, rotationDeg = 0f, showRotateHandle = true, showAngleBadge = false)
            }
        }
        if (p.model.selectedObjectPageIdx == pageIdx && p.model.selectedObjectId != p.editingObjectId) {
            p.model.selectedObject()?.let { obj ->
                val adjusted = applySelectedObjectPreview(obj, pageIdx, p)
                drawEightHandleFrame(
                    canvas = canvas,
                    rect = RectF(adjusted.x, adjusted.y, adjusted.x + adjusted.effectiveWidth(), adjusted.y + adjusted.effectiveHeight()),
                    dashed = false,
                    rotationDeg = adjusted.rotation,
                    showRotateHandle = !adjusted.collapsed,
                    showResizeHandles = !adjusted.collapsed,
                    showAngleBadge = p.objPreviewRotationDeg != null
                )
            }
        }
    }

    private fun drawMovingLassoOverlay(canvas: Canvas, p: DrawParams) {
        val orig = p.lassoOrigBounds ?: return
        val prev = p.lassoPreviewRect ?: return
        canvas.save()
        if (abs(p.lassoPreviewRotationDeg) > 0.05f) {
            canvas.rotate(p.lassoPreviewRotationDeg, prev.centerX(), prev.centerY())
        }
        canvas.translate(prev.left, prev.top)
        canvas.scale(prev.width() / orig.width().coerceAtLeast(1f), prev.height() / orig.height().coerceAtLeast(1f))
        canvas.translate(-orig.left, -orig.top)
        p.model.selectedObjects.forEach { obj ->
            PageRenderer.drawObject(canvas, obj, { k -> p.model.assetBitmap(k) }, strokePaint, bitmapPaint, p.smartDarkPaper)
        }
        PageRenderer.drawLayerStrokes(
            canvas = canvas,
            strokes = p.model.selectedStrokes,
            liveMask = null,
            strokePaint = strokePaint,
            smartDarkInversion = p.smartDarkPaper,
            allTapeRevealed = p.model.doc.allTapeRevealed,
            highlighterBlendMode = p.highlighterBlendMode
        )
        canvas.restore()
        drawEightHandleFrame(
            canvas = canvas,
            rect = prev,
            dashed = true,
            rotationDeg = p.lassoPreviewRotationDeg,
            showRotateHandle = true,
            showAngleBadge = abs(p.lassoPreviewRotationDeg) > 0.05f
        )
    }

    private fun applySelectedObjectPreview(obj: PageObject, pageIdx: Int, p: DrawParams): PageObject {
        if (p.model.selectedObjectPageIdx != pageIdx || obj.id != p.model.selectedObjectId) return obj
        val pr = p.objPreviewRect
        val rot = p.objPreviewRotationDeg ?: obj.rotation
        return if (pr != null) {
            val nw = pr.width().coerceAtLeast(48f)
            val nh = pr.height().coerceAtLeast(36f)
            obj.copy(
                x = pr.left,
                y = pr.top,
                width = nw,
                height = nh,
                rotation = rot,
                masks = LassoSelector.transformObjectMasks(obj, pr.left, pr.top, nw, nh, rot)
            )
        } else {
            obj.copy(
                rotation = rot,
                masks = LassoSelector.transformObjectMasks(obj, obj.x, obj.y, obj.width, obj.height, rot)
            )
        }
    }

    private fun drawPageOverlays(canvas: Canvas, pageIdx: Int, p: DrawParams) {
        if (p.model.lassoPageIdx == pageIdx) {
            val orig = p.lassoOrigBounds
            val prev = p.lassoPreviewRect
            if (orig != null && prev != null) {
                // Live transformed preview of Lasso-selected strokes (with their masks!) & objects during drag/resize/stretch/rotate
                canvas.save()
                if (abs(p.lassoPreviewRotationDeg) > 0.05f) {
                    canvas.rotate(p.lassoPreviewRotationDeg, prev.centerX(), prev.centerY())
                }
                canvas.translate(prev.left, prev.top)
                canvas.scale(prev.width() / orig.width().coerceAtLeast(1f), prev.height() / orig.height().coerceAtLeast(1f))
                canvas.translate(-orig.left, -orig.top)
                p.model.selectedObjects.forEach { obj ->
                    PageRenderer.drawObject(canvas, obj, { k -> p.model.assetBitmap(k) }, strokePaint, bitmapPaint, p.model.doc.smartDarkInversion)
                }
                PageRenderer.drawLayerStrokes(
                    canvas = canvas,
                    strokes = p.model.selectedStrokes,
                    liveMask = null,
                    strokePaint = strokePaint,
                    smartDarkInversion = p.model.doc.smartDarkInversion,
                    allTapeRevealed = p.model.doc.allTapeRevealed,
                    highlighterBlendMode = p.highlighterBlendMode
                )
                canvas.restore()
                drawEightHandleFrame(
                    canvas = canvas,
                    rect = prev,
                    dashed = true,
                    rotationDeg = p.lassoPreviewRotationDeg,
                    showRotateHandle = true,
                    showAngleBadge = abs(p.lassoPreviewRotationDeg) > 0.05f
                )
            } else {
                p.model.selectionBounds()?.let {
                    drawEightHandleFrame(canvas, it, dashed = true, rotationDeg = 0f, showRotateHandle = true, showAngleBadge = false)
                }
            }
        }
        if (p.model.selectedObjectPageIdx == pageIdx && p.model.selectedObjectId != p.editingObjectId) {
            p.model.selectedObject()?.let { obj ->
                val adjusted = applySelectedObjectPreview(obj, pageIdx, p)
                drawEightHandleFrame(
                    canvas = canvas,
                    rect = RectF(adjusted.x, adjusted.y, adjusted.x + adjusted.effectiveWidth(), adjusted.y + adjusted.effectiveHeight()),
                    dashed = false,
                    rotationDeg = adjusted.rotation,
                    showRotateHandle = !adjusted.collapsed,
                    showResizeHandles = !adjusted.collapsed,
                    showAngleBadge = p.objPreviewRotationDeg != null
                )
            }
        }
        if (p.activePageIdx == pageIdx) {
            drawPreview(canvas, p)
        }
        if (p.laserPageIdx == pageIdx && p.laserStrokes.isNotEmpty() && p.laserLife > 0.01f) {
            PageRenderer.drawLaserStrokes(canvas, p.laserStrokes, p.laserLife, p.laserTail, strokePaint)
        }
    }

    /** Unified 8-handle + rotate selection frame used for BOTH objects (images/text/stickers/sticky notes) AND Lasso selections. */
    private fun drawEightHandleFrame(
        canvas: Canvas,
        rect: RectF,
        dashed: Boolean,
        rotationDeg: Float = 0f,
        showRotateHandle: Boolean = true,
        showResizeHandles: Boolean = true,
        showAngleBadge: Boolean = false
    ) {
        val strokeW = (2.4f / zoom).coerceIn(1.4f, 6f)
        val framePaint = if (dashed) lassoPaint else objSelPaint
        framePaint.strokeWidth = strokeW
        objSelPaint.strokeWidth = strokeW

        canvas.save()
        if (abs(rotationDeg) > 0.05f) {
            canvas.rotate(rotationDeg, rect.centerX(), rect.centerY())
        }
        canvas.drawRect(rect, framePaint)

        if (showResizeHandles) {
            val cornerR = (10f / zoom).coerceIn(5.5f, 22f)
            val corners = listOf(
                rect.left to rect.top,
                rect.right to rect.top,
                rect.left to rect.bottom,
                rect.right to rect.bottom
            )
            for ((cx, cy) in corners) {
                canvas.drawCircle(cx, cy, cornerR, objHandleFill)
                canvas.drawCircle(cx, cy, cornerR, objSelPaint)
            }

            val pillLong = (16f / zoom).coerceIn(9f, 34f)
            val pillShort = (6.5f / zoom).coerceIn(3.5f, 14f)
            val sideRects = listOf(
                RectF(rect.centerX() - pillLong, rect.top - pillShort, rect.centerX() + pillLong, rect.top + pillShort),
                RectF(rect.centerX() - pillLong, rect.bottom - pillShort, rect.centerX() + pillLong, rect.bottom + pillShort),
                RectF(rect.left - pillShort, rect.centerY() - pillLong, rect.left + pillShort, rect.centerY() + pillLong),
                RectF(rect.right - pillShort, rect.centerY() - pillLong, rect.right + pillShort, rect.centerY() + pillLong)
            )
            for (sr in sideRects) {
                canvas.drawRoundRect(sr, pillShort, pillShort, objHandleFill)
                canvas.drawRoundRect(sr, pillShort, pillShort, objSelPaint)
            }
        }

        if (showRotateHandle) {
            val handleOffset = rotateHandleOffsetWorld()
            val handleR = (15f / zoom).coerceIn(8.5f, 30f)

            // Top Move handle (easy drag-to-move even on tiny selections without accidentally stretching!)
            val moveCx = rect.centerX()
            val moveCy = rect.top - handleOffset
            canvas.drawLine(moveCx, rect.top, moveCx, moveCy + handleR, objSelPaint)
            canvas.drawCircle(moveCx, moveCy, handleR, objHandleFill)
            canvas.drawCircle(moveCx, moveCy, handleR, objSelPaint)
            // Crisp 4-way move arrows icon drawn directly as vector geometry
            val arm = handleR * 0.56f
            val tip = handleR * 0.24f
            val prevW = objSelPaint.strokeWidth
            objSelPaint.strokeWidth = (strokeW * 0.85f).coerceAtLeast(1.2f)
            canvas.drawLine(moveCx - arm, moveCy, moveCx + arm, moveCy, objSelPaint)
            canvas.drawLine(moveCx, moveCy - arm, moveCx, moveCy + arm, objSelPaint)
            // Arrowheads (top, bottom, left, right)
            canvas.drawLine(moveCx - tip, moveCy - arm + tip, moveCx, moveCy - arm, objSelPaint)
            canvas.drawLine(moveCx + tip, moveCy - arm + tip, moveCx, moveCy - arm, objSelPaint)
            canvas.drawLine(moveCx - tip, moveCy + arm - tip, moveCx, moveCy + arm, objSelPaint)
            canvas.drawLine(moveCx + tip, moveCy + arm - tip, moveCx, moveCy + arm, objSelPaint)
            canvas.drawLine(moveCx - arm + tip, moveCy - tip, moveCx - arm, moveCy, objSelPaint)
            canvas.drawLine(moveCx - arm + tip, moveCy + tip, moveCx - arm, moveCy, objSelPaint)
            canvas.drawLine(moveCx + arm - tip, moveCy - tip, moveCx + arm, moveCy, objSelPaint)
            canvas.drawLine(moveCx + arm - tip, moveCy + tip, moveCx + arm, moveCy, objSelPaint)
            objSelPaint.strokeWidth = prevW

            // Bottom Rotate handle
            val rotCx = rect.centerX()
            val rotCy = rect.bottom + handleOffset
            canvas.drawLine(rotCx, rect.bottom, rotCx, rotCy - handleR, objSelPaint)
            canvas.drawCircle(rotCx, rotCy, handleR, objHandleFill)
            canvas.drawCircle(rotCx, rotCy, handleR, objSelPaint)
            rotIconPaint.textSize = handleR * 1.35f
            canvas.drawText("↻", rotCx, rotCy + handleR * 0.45f, rotIconPaint)
        }
        canvas.restore()

        if (showAngleBadge) {
            val deg = "${rotationDeg.roundToInt()}°"
            angleBadgeTextPaint.textSize = (18f / zoom).coerceIn(11f, 36f)
            val padX = (14f / zoom).coerceIn(8f, 28f)
            val padY = (8f / zoom).coerceIn(4f, 16f)
            val tw = angleBadgeTextPaint.measureText(deg)
            val th = angleBadgeTextPaint.textSize
            val bx = rect.centerX()
            val topClearance = if (showRotateHandle) rotateHandleOffsetWorld() + (34f / zoom).coerceIn(18f, 62f) else (26f / zoom).coerceIn(14f, 52f)
            val by = rect.top - topClearance
            val br = RectF(bx - tw * 0.5f - padX, by - th * 0.5f - padY, bx + tw * 0.5f + padX, by + th * 0.5f + padY)
            canvas.drawRoundRect(br, br.height() * 0.5f, br.height() * 0.5f, angleBadgeBgPaint)
            canvas.drawText(deg, bx, by + th * 0.36f, angleBadgeTextPaint)
        }
    }

    private fun drawPreview(canvas: Canvas, p: DrawParams) {
        if (p.activeTool == EditorTool.ERASER) {
            val cur = p.eraserCursor ?: return
            eraserRingPaint.strokeWidth = (2f / zoom).coerceIn(1.2f, 5f)
            canvas.drawCircle(cur.x, cur.y, p.eraserRadiusWorld, eraserFillPaint)
            canvas.drawCircle(cur.x, cur.y, p.eraserRadiusWorld, eraserRingPaint)
            return
        }
        if (p.activeTool == EditorTool.SHAPE) {
            p.shapePreviewObj?.let { obj ->
                PageRenderer.drawObject(canvas, obj, { k -> p.model.assetBitmap(k) }, strokePaint, bitmapPaint, p.smartDarkPaper)
            }
            return
        }
        if (p.current.isEmpty()) return
        when (p.activeTool) {
            EditorTool.FOUNTAIN -> {
                val c = if (p.smartDarkPaper) SmartDarkColors.invertInk(p.penColor) else p.penColor
                PageRenderer.drawPoints(canvas, p.current, c, p.penWidth, Tool.PEN, strokePaint, p.strokeStyle, p.strokeOpacity)
            }
            EditorTool.BALLPOINT -> {
                val c = if (p.smartDarkPaper) SmartDarkColors.invertInk(p.penColor) else p.penColor
                PageRenderer.drawPoints(canvas, p.current, c, p.penWidth, Tool.BALLPOINT, strokePaint, p.strokeStyle, p.strokeOpacity)
            }
            EditorTool.PENCIL -> {
                val c = if (p.smartDarkPaper) SmartDarkColors.invertInk(p.penColor) else p.penColor
                PageRenderer.drawPoints(canvas, p.current, c, p.penWidth, Tool.PENCIL, strokePaint, p.strokeStyle, p.strokeOpacity, feather = p.pencilFeather)
            }
            EditorTool.HIGHLIGHTER -> {
                val c = if (p.smartDarkPaper) SmartDarkColors.invertHighlighter(p.penColor) else p.penColor
                PageRenderer.drawPoints(
                    canvas, p.current, c, p.penWidth, Tool.HIGHLIGHTER, strokePaint,
                    p.strokeStyle, p.strokeOpacity, roundCap = p.roundCap, highlighterBlendMode = p.highlighterBlendMode
                )
            }
            EditorTool.TAPE -> {
                if (p.tapeDrawMode == TapeDrawMode.RECTANGLE && p.current.size >= 2) {
                    val a = p.current.first(); val b = p.current.last()
                    val left = minOf(a.x, b.x); val right = maxOf(a.x, b.x).coerceAtLeast(left + 12f)
                    val top = minOf(a.y, b.y); val bottom = maxOf(a.y, b.y).coerceAtLeast(top + 12f)
                    PageRenderer.drawPoints(
                        canvas,
                        listOf(Point(left, top), Point(right, top), Point(right, bottom), Point(left, bottom)),
                        p.penColor, p.penWidth, Tool.TAPE, strokePaint,
                        roundCap = p.roundCap, tapePattern = p.tapePattern, isRectTape = true
                    )
                } else {
                    PageRenderer.drawPoints(canvas, p.current, p.penColor, p.penWidth, Tool.TAPE, strokePaint, roundCap = p.roundCap, tapePattern = p.tapePattern)
                }
            }
            EditorTool.LASER -> Unit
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
            EditorTool.TEXT, EditorTool.SHAPE, EditorTool.HAND -> Unit
        }
    }

    private fun drawRuler(canvas: Canvas) {
        val halfL = rulerLength * 0.5f
        val halfH = rulerThickness * 0.5f
        val (rcx, rcy) = effectiveRulerCenter()
        canvas.save()
        canvas.translate(rcx, rcy)
        canvas.rotate(rulerAngleDeg)

        val rect = RectF(-halfL, -halfH, halfL, halfH)
        canvas.drawRect(rect, rulerBgPaint)
        canvas.drawLine(-halfL, -halfH, halfL, -halfH, rulerBorderPaint)
        canvas.drawLine(-halfL, halfH, halfL, halfH, rulerBorderPaint)

        // Physically calibrated page-scale ruler (A4 width = 1000 page units = 21.0 cm = 8.268 in):
        // Metric: 1 cm = 47.619 page units (1000 / 21), 1 mm = 4.762 page units
        // Imperial: 1 inch = 120.952 page units (1000 / 8.2677), 1/8" = 15.119 page units
        val unitPx = if (rulerMetric) (1000f / 21f) * zoom else (1000f / 8.2677f) * zoom
        val subDivisions = if (rulerMetric) {
            when {
                unitPx >= 48f -> 10 // 1 mm minor ticks, 5 mm medium, 1 cm major
                unitPx >= 24f -> 5  // 2 mm minor ticks, 1 cm major
                else -> 2           // 5 mm minor ticks, 1 cm major
            }
        } else {
            when {
                unitPx >= 96f -> 16 // 1/16" minor ticks
                unitPx >= 48f -> 8  // 1/8" minor ticks
                else -> 4           // 1/4" minor ticks
            }
        }
        val step = (unitPx / subDivisions).coerceAtLeast(3.5f)
        val maxTicks = (halfL / step).toInt().coerceAtMost(900)
        for (t in -maxTicks..maxTicks) {
            val x = t * step
            val isMajor = t % subDivisions == 0
            val isHalf = !isMajor && subDivisions >= 4 && t % (subDivisions / 2) == 0
            val tickH = when {
                isMajor -> halfH * 0.44f
                isHalf -> halfH * 0.30f
                else -> halfH * 0.17f
            }
            canvas.drawLine(x, -halfH, x, -halfH + tickH, rulerTickPaint)
            canvas.drawLine(x, halfH, x, halfH - tickH * 0.8f, rulerTickPaint)
            if (isMajor && abs(x) > 155f) {
                val unitNum = abs(t / subDivisions)
                val label = if (rulerMetric) "${unitNum}cm" else "$unitNum\""
                rulerTickPaint.textAlign = Paint.Align.CENTER
                canvas.drawText(label, x, -halfH + tickH + 22f, rulerTickPaint)
            }
        }

        // Center degree + unit pill badge
        val unitTag = if (rulerMetric) "cm" else "in"
        val degText = "${rulerAngleDeg.roundToInt()}° · $unitTag"
        val badgeRect = RectF(-62f, -20f, 62f, 20f)
        canvas.drawRoundRect(badgeRect, 20f, 20f, rulerAccentPaint)
        rulerTickPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(degText, 0f, 8f, rulerTickPaint)

        // Pin-to-page toggle handle on the left side of the center badge
        val pinFill = if (rulerPinned) rulerAccentPaint else rulerBgPaint
        canvas.drawCircle(PIN_HANDLE_LOCAL_X, 0f, 26f, pinFill)
        canvas.drawCircle(PIN_HANDLE_LOCAL_X, 0f, 26f, rulerBorderPaint)
        // Draw crisp vector pushpin glyph centered at (PIN_HANDLE_LOCAL_X, 0)
        val px = PIN_HANDLE_LOCAL_X
        canvas.drawLine(px - 8f, -10f, px + 8f, -10f, rulerTickPaint)
        canvas.drawLine(px - 5f, -10f, px - 6f, 2f, rulerTickPaint)
        canvas.drawLine(px + 5f, -10f, px + 6f, 2f, rulerTickPaint)
        canvas.drawLine(px - 10f, 2f, px + 10f, 2f, rulerTickPaint)
        canvas.drawLine(px, 2f, px, 13f, rulerTickPaint)
        if (!rulerPinned) {
            // Diagonal slash indicates unpinned (free screen-anchored)
            canvas.drawLine(px - 11f, -11f, px + 11f, 11f, rulerTickPaint)
        }

        // Reachable circular rotate handle right next to the center badge
        canvas.drawCircle(ROTATE_HANDLE_LOCAL_X, 0f, 26f, rulerAccentPaint)
        canvas.drawCircle(ROTATE_HANDLE_LOCAL_X, 0f, 26f, rulerBorderPaint)
        canvas.drawText("↻", ROTATE_HANDLE_LOCAL_X, 9f, rulerTickPaint)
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

    companion object {
        private const val PIN_HANDLE_LOCAL_X = -104f
        private const val ROTATE_HANDLE_LOCAL_X = 104f
    }
}
