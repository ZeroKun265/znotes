package org.opennote.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.Toast
import org.opennote.core.AppSettings
import org.opennote.core.NoteKind
import org.opennote.core.NotebookDoc
import org.opennote.core.PageObject
import org.opennote.core.Point
import org.opennote.core.ShapeRecognizer
import kotlin.math.abs
import kotlin.math.hypot

enum class EditorTool { FOUNTAIN, BALLPOINT, PENCIL, HIGHLIGHTER, ERASER, LASSO, LASER, TEXT, HAND }

/**
 * Interactive handwriting & whiteboard canvas with multiple brush types,
 * 420ms hold-to-snap shape recognition, lasso selection & moving, laser pointer,
 * ruler overlay, zoom lock, hardware palm rejection, and multi-page support.
 */
class InkView(context: Context) : View(context) {

    var activeTool: EditorTool = EditorTool.FOUNTAIN
        set(value) {
            if (value != EditorTool.LASSO) clearLassoSelection()
            field = value
            invalidate()
        }
    var penColor: Int = Color.BLACK
    var penWidth: Float = 4.5f
    var highlighterWidth: Float = 24f
    var zoomLocked: Boolean = false
        set(value) { field = value; invalidate() }
    var rulerVisible: Boolean
        get() = viewport.rulerVisible
        set(value) { viewport.rulerVisible = value; invalidate() }

    var onDocChanged: (() -> Unit)? = null
    var onHistoryChanged: (() -> Unit)? = null
    var onActivePageChanged: ((Int) -> Unit)? = null
    var onZoomChanged: ((Int) -> Unit)? = null
    var onLassoStateChanged: ((Boolean) -> Unit)? = null
    var onRequestTextBox: ((pageIdx: Int, wx: Float, wy: Float, existing: PageObject?) -> Unit)? = null

    val model = CanvasDocumentModel()
    private val viewport = CanvasViewport()
    private val router = TouchRouter(
        palmSizeStrictPx = UiUtils.dpF(context, 28f),
        palmSizeBalancedPx = UiUtils.dpF(context, 44f)
    )
    private var appSettings = AppSettings()
    private var backdropColor: Int = Color.parseColor("#FFE5E7EB")

    private val current = mutableListOf<Point>()
    private val laserTrail = mutableListOf<Point>()
    private var activePageIdx = -1
    private var activeGestureTool = EditorTool.FOUNTAIN
    private var draggingRuler = false
    private var rulerDragLastY = 0f
    private var draggingLasso = false
    private var lassoDragStartX = 0f
    private var lassoDragStartY = 0f
    private var lassoDragDx = 0f
    private var lassoDragDy = 0f

    private val handler = Handler(Looper.getMainLooper())
    private val shapeHoldRunnable = Runnable { trySnapShapeLive() }
    private val laserClearRunnable = Runnable { laserTrail.clear(); invalidate() }
    private var shapeSnapped = false
    private var lastMotionX = 0f
    private var lastMotionY = 0f

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            if (zoomLocked) return false
            viewport.zoomAround(detector.scaleFactor, detector.focusX, detector.focusY)
            onZoomChanged?.invoke((viewport.zoom * 100f).toInt())
            invalidate()
            return true
        }
    })

    fun applySettings(settings: AppSettings) {
        appSettings = settings
        router.settings = settings
        viewport.rulerMetric = settings.rulerMetric
        backdropColor = ThemeHelper.canvasBackdropColor(settings)
        invalidate()
    }

    fun setDocument(newDoc: NotebookDoc, preserveViewport: Boolean = false) {
        model.setDocument(newDoc)
        if (!preserveViewport && width > 0) fitInitialView()
        onHistoryChanged?.invoke()
        onActivePageChanged?.invoke(currentPageIndex())
        onLassoStateChanged?.invoke(false)
        invalidate()
    }

    fun getDocument(): NotebookDoc = model.snapshot()
    fun canUndo(): Boolean = model.canUndo()
    fun canRedo(): Boolean = model.canRedo()
    fun zoomPercent(): Int = (viewport.zoom * 100f).toInt()

    fun undo() {
        if (model.undo()) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke(); onLassoStateChanged?.invoke(false); invalidate()
        }
    }

    fun redo() {
        if (model.redo()) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke(); onLassoStateChanged?.invoke(false); invalidate()
        }
    }

    fun clearCurrentPage() {
        if (model.clearPage(currentPageIndex())) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke(); onLassoStateChanged?.invoke(false); invalidate()
        }
    }

    fun deleteLassoSelection() {
        if (model.deleteSelection()) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke(); onLassoStateChanged?.invoke(false); invalidate()
        }
    }

    fun recolorLassoSelection(color: Int) {
        if (model.recolorSelection(color)) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke(); invalidate()
        }
    }

    fun clearLassoSelection() {
        model.clearSelection()
        lassoDragDx = 0f; lassoDragDy = 0f; draggingLasso = false
        onLassoStateChanged?.invoke(false)
        invalidate()
    }

    fun insertObjectOnCurrentPage(obj: PageObject) {
        val idx = currentPageIndex()
        if (model.addObject(idx, obj)) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke(); invalidate()
        }
    }

    fun updateObjectOnPage(pageIdx: Int, obj: PageObject) {
        if (model.updateObject(pageIdx, obj)) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke(); invalidate()
        }
    }

    fun currentPageIndex(): Int =
        if (width == 0) 0 else model.pageAtCenter((width * 0.5f - viewport.panX) / viewport.zoom, (height * 0.5f - viewport.panY) / viewport.zoom)

    fun scrollToPage(index: Int) {
        val pages = model.pages()
        if (index !in pages.indices || width == 0) return
        if (model.doc.kind == NoteKind.WHITEBOARD) { resetView(); return }
        val offsets = model.pageOffsets()
        val page = pages[index]
        val margin = UiUtils.dpF(context, 14f)
        viewport.zoom = ((width - margin * 2f) / page.width).coerceIn(0.25f, 4f)
        if (model.doc.turnHorizontal) {
            viewport.panX = UiUtils.dpF(context, 16f) - offsets[index] * viewport.zoom
            viewport.panY = (height - page.height * viewport.zoom).coerceAtLeast(margin) * 0.5f
        } else {
            viewport.panX = (width - page.width * viewport.zoom) * 0.5f
            viewport.panY = UiUtils.dpF(context, 16f) - offsets[index] * viewport.zoom
        }
        onZoomChanged?.invoke(zoomPercent())
        onActivePageChanged?.invoke(index)
        invalidate()
    }

    fun resetView() { fitInitialView(); invalidate() }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (!viewport.ready && w > 0 && h > 0) { viewport.ready = true; fitInitialView() }
    }

    private fun fitInitialView() {
        val first = model.pages().firstOrNull() ?: return
        viewport.fitInitial(width, height, first.width, UiUtils.dpF(context, 16f), model.doc.kind == NoteKind.WHITEBOARD)
        onZoomChanged?.invoke(zoomPercent())
        onActivePageChanged?.invoke(currentPageIndex())
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        router.onGenericHover(event)
        return super.onGenericMotionEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (viewport.rulerVisible && handleRulerDrag(event)) return true

        val stylusIdx = router.findStylusPointerIndex(event)
        if (stylusIdx >= 0) return handleStylusTouch(event, stylusIdx)
        if (router.shouldRejectFingerTouch(event)) { cancelStroke(); return true }

        scaleDetector.onTouchEvent(event)
        val wantsHand = activeTool == EditorTool.HAND ||
            event.pointerCount >= 2 ||
            (router.stylusSeen && router.settings.fingerPanWhenStylus)

        if (event.pointerCount >= 2 || wantsHand) {
            cancelStroke()
            if (viewport.handlePan(event, scaleDetector.isInProgress) { onActivePageChanged?.invoke(currentPageIndex()) }) invalidate()
            return true
        }
        handlePointerTouch(event, 0, activeTool)
        return true
    }

    private fun handleRulerDrag(event: MotionEvent): Boolean {
        val top = viewport.rulerYScreen
        val hitRuler = event.y in top..(top + 74f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> if (hitRuler && event.pointerCount == 1) {
                draggingRuler = true; rulerDragLastY = event.y; return true
            }
            MotionEvent.ACTION_MOVE -> if (draggingRuler) {
                viewport.rulerYScreen = (viewport.rulerYScreen + (event.y - rulerDragLastY)).coerceIn(20f, height - 90f)
                rulerDragLastY = event.y; invalidate(); return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (draggingRuler) {
                draggingRuler = false; return true
            }
        }
        return false
    }

    private fun handleStylusTouch(event: MotionEvent, stylusIdx: Int): Boolean {
        val effTool = router.resolveStylusTool(event, stylusIdx, activeTool) { undo() }
        if (effTool == EditorTool.HAND) {
            cancelStroke()
            if (viewport.handlePan(event, false) { onActivePageChanged?.invoke(currentPageIndex()) }) invalidate()
            router.clearStylusPointerIfEnded(event)
            return true
        }
        handlePointerTouch(event, stylusIdx, effTool)
        router.clearStylusPointerIfEnded(event)
        return true
    }

    private fun handlePointerTouch(event: MotionEvent, pIdx: Int, effTool: EditorTool) {
        val sx = event.getX(pIdx)
        val sy = snapYToRulerIfNear(event.getY(pIdx), effTool)
        val pressure = event.getPressure(pIdx)
        val action = event.actionMasked

        if (effTool == EditorTool.LASSO && handleLassoDragIfInside(action, sx, sy)) return

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> if (pIdx == event.actionIndex || action == MotionEvent.ACTION_DOWN) {
                parent?.requestDisallowInterceptTouchEvent(true)
                val wx = (sx - viewport.panX) / viewport.zoom
                val wy = (sy - viewport.panY) / viewport.zoom
                activePageIdx = model.hitTestPage(wx, wy)
                if (activePageIdx < 0) return

                if (effTool == EditorTool.TEXT) {
                    val pt = toPagePoint(wx, wy, 1f, activePageIdx)
                    val hitObj = model.pages()[activePageIdx].objects.lastOrNull { o ->
                        pt.x in o.x..(o.x + o.width) && pt.y in o.y..(o.y + o.height)
                    }
                    onRequestTextBox?.invoke(activePageIdx, pt.x, pt.y, hitObj)
                    activePageIdx = -1
                    return
                }

                if (effTool != EditorTool.LASER && effTool != EditorTool.LASSO && model.isActiveLayerLocked(activePageIdx)) {
                    Toast.makeText(context, "Active layer is locked", Toast.LENGTH_SHORT).show()
                    activePageIdx = -1
                    return
                }

                activeGestureTool = effTool
                shapeSnapped = false
                lastMotionX = sx; lastMotionY = sy
                current.clear()
                current.add(toPagePoint(wx, wy, pressure, activePageIdx))
                onActivePageChanged?.invoke(activePageIdx)
                scheduleShapeCheck(effTool)
            }
            MotionEvent.ACTION_MOVE -> if (activePageIdx >= 0 && current.isNotEmpty() && !shapeSnapped) {
                activeGestureTool = effTool
                for (i in 0 until event.historySize) {
                    val hwx = (event.getHistoricalX(pIdx, i) - viewport.panX) / viewport.zoom
                    val hwy = (snapYToRulerIfNear(event.getHistoricalY(pIdx, i), effTool) - viewport.panY) / viewport.zoom
                    current.add(toPagePoint(hwx, hwy, event.getHistoricalPressure(pIdx, i), activePageIdx))
                }
                current.add(toPagePoint((sx - viewport.panX) / viewport.zoom, (sy - viewport.panY) / viewport.zoom, pressure, activePageIdx))
                if (hypot(sx - lastMotionX, sy - lastMotionY) > 6f) {
                    lastMotionX = sx; lastMotionY = sy
                    scheduleShapeCheck(effTool)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> if (pIdx == event.actionIndex || action == MotionEvent.ACTION_UP) {
                handler.removeCallbacks(shapeHoldRunnable)
                if (activePageIdx >= 0 && current.isNotEmpty()) {
                    finishGesture(activePageIdx, activeGestureTool)
                    cancelStroke()
                }
            }
            MotionEvent.ACTION_CANCEL -> { handler.removeCallbacks(shapeHoldRunnable); cancelStroke() }
        }
        invalidate()
    }

    private fun handleLassoDragIfInside(action: Int, sx: Float, sy: Float): Boolean {
        val bounds = model.selectionBounds() ?: return false
        val pageIdx = model.lassoPageIdx
        if (pageIdx !in model.pages().indices) return false
        val wx = (sx - viewport.panX) / viewport.zoom
        val wy = (sy - viewport.panY) / viewport.zoom
        val pt = toPagePoint(wx, wy, 1f, pageIdx)

        when (action) {
            MotionEvent.ACTION_DOWN -> if (bounds.contains(pt.x, pt.y)) {
                draggingLasso = true; lassoDragStartX = pt.x; lassoDragStartY = pt.y
                lassoDragDx = 0f; lassoDragDy = 0f; return true
            }
            MotionEvent.ACTION_MOVE -> if (draggingLasso) {
                lassoDragDx = pt.x - lassoDragStartX; lassoDragDy = pt.y - lassoDragStartY
                invalidate(); return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (draggingLasso) {
                draggingLasso = false
                if (abs(lassoDragDx) > 2f || abs(lassoDragDy) > 2f) {
                    model.moveSelection(lassoDragDx, lassoDragDy)
                    onHistoryChanged?.invoke(); onDocChanged?.invoke()
                }
                lassoDragDx = 0f; lassoDragDy = 0f; invalidate(); return true
            }
        }
        return false
    }

    private fun finishGesture(pageIdx: Int, tool: EditorTool) {
        val pts = current.toList()
        when (tool) {
            EditorTool.LASER -> {
                laserTrail.clear(); laserTrail.addAll(pts)
                handler.removeCallbacks(laserClearRunnable)
                handler.postDelayed(laserClearRunnable, 1500L)
            }
            EditorTool.LASSO -> {
                val found = model.selectByLasso(pageIdx, pts)
                onLassoStateChanged?.invoke(found)
            }
            else -> {
                val prevCount = model.pages().size
                if (model.commitGesture(pageIdx, tool, pts, penColor, penWidth, highlighterWidth, viewport.zoom)) {
                    onHistoryChanged?.invoke()
                    onDocChanged?.invoke()
                    if (model.pages().size > prevCount) {
                        onActivePageChanged?.invoke(currentPageIndex())
                    }
                }
            }
        }
    }

    private fun scheduleShapeCheck(tool: EditorTool) {
        handler.removeCallbacks(shapeHoldRunnable)
        val isBrush = tool == EditorTool.FOUNTAIN || tool == EditorTool.BALLPOINT || tool == EditorTool.PENCIL || tool == EditorTool.HIGHLIGHTER
        if (appSettings.shapeRecognition && isBrush && !shapeSnapped) {
            handler.postDelayed(shapeHoldRunnable, 420L)
        }
    }

    private fun trySnapShapeLive() {
        if (current.size < 4 || shapeSnapped) return
        val snapped = ShapeRecognizer.recognize(current) ?: return
        current.clear()
        current.addAll(snapped)
        shapeSnapped = true
        invalidate()
    }

    private fun snapYToRulerIfNear(sy: Float, tool: EditorTool): Float {
        if (!viewport.rulerVisible) return sy
        val isBrush = tool == EditorTool.FOUNTAIN || tool == EditorTool.BALLPOINT || tool == EditorTool.PENCIL || tool == EditorTool.HIGHLIGHTER
        if (!isBrush) return sy
        val top = viewport.rulerYScreen
        val bottom = top + 74f
        if (abs(sy - top) < 26f) return top - 2f
        if (abs(sy - bottom) < 26f) return bottom + 2f
        return sy
    }

    private fun cancelStroke() { current.clear(); activePageIdx = -1; shapeSnapped = false }

    override fun onDraw(canvas: Canvas) {
        viewport.draw(
            canvas, width, height, backdropColor, model, activePageIdx, current, laserTrail,
            activeGestureTool, penColor, penWidth, highlighterWidth, lassoDragDx, lassoDragDy
        )
    }

    private fun toPagePoint(wx: Float, wy: Float, pressure: Float, pageIdx: Int): Point {
        if (model.doc.kind == NoteKind.WHITEBOARD) return Point(wx, wy, pressure.coerceIn(0.1f, 1f))
        val off = model.pageOffsets()[pageIdx]
        return if (model.doc.turnHorizontal) Point(wx - off, wy, pressure.coerceIn(0.1f, 1f))
        else Point(wx, wy - off, pressure.coerceIn(0.1f, 1f))
    }
}
