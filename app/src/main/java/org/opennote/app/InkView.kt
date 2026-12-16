package org.opennote.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.Toast
import org.opennote.core.AppSettings
import org.opennote.core.NoteKind
import org.opennote.core.NotebookDoc
import org.opennote.core.PageItemKind
import org.opennote.core.PageObject
import org.opennote.core.Point
import org.opennote.core.ShapeRecognizer
import org.opennote.core.StrokeStyle
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

enum class EditorTool { FOUNTAIN, BALLPOINT, PENCIL, HIGHLIGHTER, TAPE, ERASER, LASSO, LASER, TEXT, HAND }

/**
 * Interactive handwriting & whiteboard canvas with procedural graphite pencil,
 * stroke styles & opacity, Study Tape tap-to-reveal, clean live eraser (no red
 * line), glowing animated laser fade-out, simultaneous 2-finger zoom+pan,
 * rotatable ruler, direct selection/resize/move for all non-pen objects,
 * freeform/boxed lasso with copy/paste/scale, and multi-finger tap gestures.
 */
class InkView(context: Context) : View(context) {

    var activeTool: EditorTool = EditorTool.FOUNTAIN
        set(value) {
            if (value != EditorTool.ERASER && value != EditorTool.HAND && value != EditorTool.LASSO && value != EditorTool.LASER) {
                previousDrawTool = value
            }
            if (value != EditorTool.LASSO) clearLassoSelection()
            field = value
            invalidate()
        }
    var penColor: Int = Color.BLACK
    var penWidth: Float = 4.5f
    var highlighterWidth: Float = 24f
    var tapeWidth: Float = 40f
    var eraserSize: Float = 24f
    var laserColor: Int = Color.parseColor("#FFEF4444")
    var strokeStyle: StrokeStyle = StrokeStyle.SOLID
    var strokeOpacity: Float = 1f
    var drawStraightLine: Boolean = false
    var lassoBoxMode: Boolean = false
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
    var onObjectSelectedChanged: ((PageObject?) -> Unit)? = null
    var onToolAutoChanged: ((EditorTool) -> Unit)? = null
    var onRequestTextBox: ((pageIdx: Int, wx: Float, wy: Float, existing: PageObject?) -> Unit)? = null
    var onOpenLink: ((PageObject) -> Unit)? = null

    val model = CanvasDocumentModel()
    private val viewport = CanvasViewport()
    private val router = TouchRouter(
        palmSizeStrictPx = UiUtils.dpF(context, 28f),
        palmSizeBalancedPx = UiUtils.dpF(context, 44f)
    )
    private var appSettings = AppSettings()
    private var backdropColor: Int = Color.parseColor("#FFE5E7EB")
    private var previousDrawTool: EditorTool = EditorTool.FOUNTAIN

    private val current = mutableListOf<Point>()
    private val laserTrail = mutableListOf<LaserPoint>()
    private var laserPageIdx = -1
    private var activePageIdx = -1
    private var activeGestureTool = EditorTool.FOUNTAIN
    private var gestureDownScreenX = 0f
    private var gestureDownScreenY = 0f
    private var gestureMaxMovePx = 0f

    // Clean eraser cursor state (no red line!)
    private var eraserCursor: Point? = null
    private var eraserRadiusWorld: Float = 24f

    // Rotatable ruler interaction state
    private enum class RulerMode { NONE, MOVE, ROTATE_HANDLE, TWO_FINGER }
    private var rulerMode = RulerMode.NONE
    private var rulerLastX = 0f
    private var rulerLastY = 0f
    private var rulerStartAngle = 0f
    private var rulerStartTouchAngle = 0f

    // Lasso dragging state
    private var draggingLasso = false
    private var lassoDragStartX = 0f
    private var lassoDragStartY = 0f
    private var lassoDragDx = 0f
    private var lassoDragDy = 0f

    // Direct selected object move/resize state
    private enum class ObjDragMode { NONE, MOVE, RESIZE }
    private var objDragMode = ObjDragMode.NONE
    private var objDragStartX = 0f
    private var objDragStartY = 0f
    private var objDragDx = 0f
    private var objDragDy = 0f
    private var objResizeDw = 0f
    private var objResizeDh = 0f

    // Multi-finger tap (2-finger undo / 3-finger redo) & double-tap zoom tracking
    private var multiTapStartMs = 0L
    private var multiTapMaxPointers = 0
    private var multiTapStartX = 0f
    private var multiTapStartY = 0f
    private var multiTapMaxMove = 0f
    private var handDownX = 0f
    private var handDownY = 0f
    private var handDownMs = 0L
    private var handMoved = false
    private var lastSingleTapMs = 0L
    private var lastSingleTapX = 0f
    private var lastSingleTapY = 0f

    private val handler = Handler(Looper.getMainLooper())
    private val shapeHoldRunnable = Runnable { trySnapShapeLive() }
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
        onObjectSelectedChanged?.invoke(null)
        invalidate()
    }

    fun getDocument(): NotebookDoc = model.snapshot()
    fun canUndo(): Boolean = model.canUndo()
    fun canRedo(): Boolean = model.canRedo()
    fun zoomPercent(): Int = (viewport.zoom * 100f).toInt()
    fun selectedObject(): PageObject? = model.selectedObject()
    fun selectedObjectPageIndex(): Int = model.selectedObjectPageIdx
    fun hasLassoClipboard(): Boolean = model.hasClipboard()

    fun undo() {
        if (model.undo()) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke()
            onLassoStateChanged?.invoke(false); onObjectSelectedChanged?.invoke(null)
            invalidate()
        }
    }

    fun redo() {
        if (model.redo()) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke()
            onLassoStateChanged?.invoke(false); onObjectSelectedChanged?.invoke(null)
            invalidate()
        }
    }

    fun clearCurrentPage() {
        if (model.clearPage(currentPageIndex())) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke()
            onLassoStateChanged?.invoke(false); onObjectSelectedChanged?.invoke(null)
            invalidate()
        }
    }

    // ---- Lasso operations ----

    fun copyLassoSelection(): Boolean = model.copySelection()
    fun cutLassoSelection() {
        if (model.cutSelection()) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke(); onLassoStateChanged?.invoke(false); invalidate()
        }
    }
    fun pasteLassoSelection() {
        if (model.pasteSelection(currentPageIndex())) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke(); onLassoStateChanged?.invoke(true); invalidate()
        }
    }
    fun duplicateLassoSelection() {
        if (model.duplicateSelection()) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke(); onLassoStateChanged?.invoke(true); invalidate()
        }
    }
    fun scaleLassoSelection(factor: Float) {
        if (model.scaleSelection(factor)) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke(); invalidate()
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

    // ---- Direct object selection operations ----

    fun clearObjectSelection() {
        if (model.selectedObjectId != null) {
            model.clearObjectSelection()
            resetObjDrag()
            onObjectSelectedChanged?.invoke(null)
            invalidate()
        }
    }

    fun deleteSelectedObject() {
        if (model.deleteSelectedObject()) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke()
            onObjectSelectedChanged?.invoke(null); invalidate()
        }
    }

    fun duplicateSelectedObject() {
        if (model.duplicateSelectedObject()) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke()
            onObjectSelectedChanged?.invoke(model.selectedObject()); invalidate()
        }
    }

    fun bringSelectedObjectToFront() {
        if (model.bringSelectedObjectToFront()) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke(); invalidate()
        }
    }

    fun setAllTapeRevealed(revealed: Boolean) {
        model.setAllTapeRevealed(revealed)
        onDocChanged?.invoke()
        invalidate()
    }

    fun insertObjectOnCurrentPage(obj: PageObject) {
        val idx = currentPageIndex()
        if (model.addObject(idx, obj)) {
            model.selectObject(idx, obj)
            onHistoryChanged?.invoke(); onDocChanged?.invoke()
            onObjectSelectedChanged?.invoke(model.selectedObject())
            invalidate()
        }
    }

    fun updateObjectOnPage(pageIdx: Int, obj: PageObject) {
        if (model.updateObject(pageIdx, obj)) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke()
            if (model.selectedObjectId == obj.id) onObjectSelectedChanged?.invoke(obj)
            invalidate()
        }
    }

    fun currentPageIndex(): Int =
        if (width == 0) 0 else model.pageAtCenter((width * 0.5f - viewport.panX) / viewport.zoom, (height * 0.5f - viewport.panY) / viewport.zoom)

    fun scrollToPage(index: Int) {
        val pages = model.pages()
        if (index !in pages.indices || width == 0) return
        if (model.doc.kind == NoteKind.WHITEBOARD) { resetView(); return }
        val rects = model.pageLayoutRects()
        val rect = rects[index]
        val margin = UiUtils.dpF(context, 14f)
        val fitWidth = if (model.doc.twoPageSpread && pages.size > 1) rect.width() * 2f + CanvasDocumentModel.SPREAD_INNER_GAP else rect.width()
        viewport.zoom = ((width - margin * 2f) / fitWidth).coerceIn(0.2f, 4f)
        viewport.panX = UiUtils.dpF(context, 14f) - rect.left * viewport.zoom
        viewport.panY = UiUtils.dpF(context, 14f) - rect.top * viewport.zoom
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
        viewport.fitInitial(
            width, height, first.width, UiUtils.dpF(context, 16f),
            isWhiteboard = model.doc.kind == NoteKind.WHITEBOARD,
            twoPageSpread = model.doc.twoPageSpread
        )
        onZoomChanged?.invoke(zoomPercent())
        onActivePageChanged?.invoke(currentPageIndex())
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        router.onGenericHover(event)
        return super.onGenericMotionEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (viewport.rulerVisible && handleRulerTouch(event)) return true

        val stylusIdx = router.findStylusPointerIndex(event)
        if (stylusIdx >= 0) return handleStylusTouch(event, stylusIdx)
        if (router.shouldRejectFingerTouch(event)) { cancelStroke(); return true }

        trackMultiFingerTap(event)

        // Simultaneous 2-finger zoom + pan
        if (event.pointerCount >= 2) {
            cancelStroke()
            scaleDetector.onTouchEvent(event)
            val panned = viewport.handlePan(event) { onActivePageChanged?.invoke(currentPageIndex()) }
            if (panned) invalidate()
            return true
        }

        // Check if multi-finger tap just ended on final ACTION_UP
        if (event.actionMasked == MotionEvent.ACTION_UP && multiTapMaxPointers >= 2) {
            val dt = SystemClock.uptimeMillis() - multiTapStartMs
            val pointers = multiTapMaxPointers
            val moved = multiTapMaxMove
            multiTapMaxPointers = 0
            viewport.handlePan(event) {}
            if (dt < 280L && moved < UiUtils.dpF(context, 24f)) {
                if (pointers == 2 && appSettings.twoFingerTapUndo) {
                    undo(); return true
                } else if (pointers >= 3 && appSettings.threeFingerTapRedo) {
                    redo(); return true
                }
            }
            return true
        }

        scaleDetector.onTouchEvent(event)

        val wantsHand = activeTool == EditorTool.HAND ||
            (router.stylusSeen && router.settings.fingerPanWhenStylus)

        if (wantsHand) {
            // Allow dragging/resizing an already-selected object even in Hand mode!
            if (handleSelectedObjectTouch(event.actionMasked, event.x, event.y)) return true
            cancelStroke()
            handleHandSingleFinger(event)
            return true
        }

        handlePointerTouch(event, 0, activeTool)
        return true
    }

    private fun trackMultiFingerTap(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                multiTapStartMs = SystemClock.uptimeMillis()
                multiTapMaxPointers = 1
                multiTapStartX = event.x; multiTapStartY = event.y; multiTapMaxMove = 0f
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                multiTapMaxPointers = maxOf(multiTapMaxPointers, event.pointerCount)
                if (multiTapMaxPointers == 2) {
                    multiTapStartMs = SystemClock.uptimeMillis()
                    multiTapStartX = (event.getX(0) + event.getX(1)) * 0.5f
                    multiTapStartY = (event.getY(0) + event.getY(1)) * 0.5f
                    multiTapMaxMove = 0f
                }
            }
            MotionEvent.ACTION_MOVE -> if (multiTapMaxPointers >= 2 && event.pointerCount >= 2) {
                val cx = (event.getX(0) + event.getX(1)) * 0.5f
                val cy = (event.getY(0) + event.getY(1)) * 0.5f
                multiTapMaxMove = maxOf(multiTapMaxMove, hypot(cx - multiTapStartX, cy - multiTapStartY))
            }
            MotionEvent.ACTION_CANCEL -> multiTapMaxPointers = 0
        }
    }

    private fun handleHandSingleFinger(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                handDownX = event.x; handDownY = event.y
                handDownMs = SystemClock.uptimeMillis(); handMoved = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(event.x - handDownX, event.y - handDownY) > UiUtils.dpF(context, 10f)) {
                    handMoved = true
                }
            }
            MotionEvent.ACTION_UP -> if (!handMoved && SystemClock.uptimeMillis() - handDownMs < 260L) {
                val handledTap = tryTapSelectOrReveal(event.x, event.y)
                if (!handledTap && appSettings.doubleTapZoom) {
                    val now = SystemClock.uptimeMillis()
                    if (now - lastSingleTapMs < 300L && hypot(event.x - lastSingleTapX, event.y - lastSingleTapY) < UiUtils.dpF(context, 36f)) {
                        lastSingleTapMs = 0L
                        if (viewport.zoom > 1.35f) {
                            resetView()
                        } else if (!zoomLocked) {
                            viewport.zoomAround(1.85f, event.x, event.y)
                            onZoomChanged?.invoke(zoomPercent())
                            invalidate()
                        }
                        viewport.handlePan(event) {}
                        return
                    }
                    lastSingleTapMs = now; lastSingleTapX = event.x; lastSingleTapY = event.y
                }
            }
        }
        if (viewport.handlePan(event) { onActivePageChanged?.invoke(currentPageIndex()) }) invalidate()
    }

    private fun handleRulerTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (viewport.hitTestRulerRotateHandle(event.x, event.y)) {
                    rulerMode = RulerMode.ROTATE_HANDLE
                    rulerStartAngle = viewport.rulerAngleDeg
                    rulerStartTouchAngle = Math.toDegrees(atan2((event.y - viewport.rulerCenterY).toDouble(), (event.x - viewport.rulerCenterX).toDouble())).toFloat()
                    return true
                }
                if (viewport.hitTestRulerBody(event.x, event.y)) {
                    rulerMode = RulerMode.MOVE
                    rulerLastX = event.x; rulerLastY = event.y
                    return true
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (event.pointerCount == 2) {
                val p0Hit = viewport.hitTestRulerBody(event.getX(0), event.getY(0))
                val p1Hit = viewport.hitTestRulerBody(event.getX(1), event.getY(1))
                val midX = (event.getX(0) + event.getX(1)) * 0.5f
                val midY = (event.getY(0) + event.getY(1)) * 0.5f
                if (rulerMode != RulerMode.NONE || p0Hit || p1Hit || viewport.hitTestRulerBody(midX, midY)) {
                    rulerMode = RulerMode.TWO_FINGER
                    rulerLastX = midX; rulerLastY = midY
                    rulerStartAngle = viewport.rulerAngleDeg
                    rulerStartTouchAngle = Math.toDegrees(atan2((event.getY(1) - event.getY(0)).toDouble(), (event.getX(1) - event.getX(0)).toDouble())).toFloat()
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> when (rulerMode) {
                RulerMode.MOVE -> {
                    viewport.rulerCenterX = (viewport.rulerCenterX + (event.x - rulerLastX)).coerceIn(40f, width - 40f)
                    viewport.rulerCenterY = (viewport.rulerCenterY + (event.y - rulerLastY)).coerceIn(40f, height - 40f)
                    rulerLastX = event.x; rulerLastY = event.y
                    invalidate(); return true
                }
                RulerMode.ROTATE_HANDLE -> {
                    val cur = Math.toDegrees(atan2((event.y - viewport.rulerCenterY).toDouble(), (event.x - viewport.rulerCenterX).toDouble())).toFloat()
                    viewport.rulerAngleDeg = viewport.snapRulerAngle(rulerStartAngle + (cur - rulerStartTouchAngle))
                    invalidate(); return true
                }
                RulerMode.TWO_FINGER -> if (event.pointerCount >= 2) {
                    val midX = (event.getX(0) + event.getX(1)) * 0.5f
                    val midY = (event.getY(0) + event.getY(1)) * 0.5f
                    viewport.rulerCenterX = (viewport.rulerCenterX + (midX - rulerLastX)).coerceIn(40f, width - 40f)
                    viewport.rulerCenterY = (viewport.rulerCenterY + (midY - rulerLastY)).coerceIn(40f, height - 40f)
                    rulerLastX = midX; rulerLastY = midY
                    val cur = Math.toDegrees(atan2((event.getY(1) - event.getY(0)).toDouble(), (event.getX(1) - event.getX(0)).toDouble())).toFloat()
                    viewport.rulerAngleDeg = viewport.snapRulerAngle(rulerStartAngle + (cur - rulerStartTouchAngle))
                    invalidate(); return true
                }
                RulerMode.NONE -> Unit
            }
            MotionEvent.ACTION_POINTER_UP -> if (rulerMode == RulerMode.TWO_FINGER) {
                rulerMode = RulerMode.NONE; return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (rulerMode != RulerMode.NONE) {
                rulerMode = RulerMode.NONE; return true
            }
        }
        return false
    }

    private fun handleStylusTouch(event: MotionEvent, stylusIdx: Int): Boolean {
        val effTool = router.resolveStylusTool(event, stylusIdx, activeTool) { undo() }
        if (effTool == EditorTool.HAND) {
            cancelStroke()
            if (viewport.handlePan(event) { onActivePageChanged?.invoke(currentPageIndex()) }) invalidate()
            router.clearStylusPointerIfEnded(event)
            return true
        }
        handlePointerTouch(event, stylusIdx, effTool)
        router.clearStylusPointerIfEnded(event)
        return true
    }

    private fun handlePointerTouch(event: MotionEvent, pIdx: Int, effTool: EditorTool) {
        val rawSx = event.getX(pIdx)
        val rawSy = event.getY(pIdx)
        val (sx, sy) = snapToRulerIfBrush(rawSx, rawSy, effTool)
        val pressure = event.getPressure(pIdx)
        val action = event.actionMasked

        if (handleSelectedObjectTouch(action, rawSx, rawSy)) return
        if (effTool == EditorTool.LASSO && handleLassoDragIfInside(action, rawSx, rawSy)) return

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> if (pIdx == event.actionIndex || action == MotionEvent.ACTION_DOWN) {
                parent?.requestDisallowInterceptTouchEvent(true)
                val wx = (sx - viewport.panX) / viewport.zoom
                val wy = (sy - viewport.panY) / viewport.zoom
                activePageIdx = model.hitTestPage(wx, wy)
                if (activePageIdx < 0) {
                    clearObjectSelection()
                    return
                }

                if (effTool == EditorTool.TEXT) {
                    val pt = toPagePoint(wx, wy, 1f, activePageIdx)
                    val hitObj = model.hitTestObject(activePageIdx, pt)
                    if (hitObj != null && hitObj.kind != PageItemKind.TEXT) {
                        model.selectObject(activePageIdx, hitObj)
                        onObjectSelectedChanged?.invoke(hitObj)
                    } else {
                        onRequestTextBox?.invoke(activePageIdx, pt.x, pt.y, hitObj)
                    }
                    activePageIdx = -1
                    invalidate()
                    return
                }

                if (effTool != EditorTool.LASER && effTool != EditorTool.LASSO && model.isActiveLayerLocked(activePageIdx)) {
                    Toast.makeText(context, "Active layer is locked", Toast.LENGTH_SHORT).show()
                    activePageIdx = -1
                    return
                }

                activeGestureTool = effTool
                shapeSnapped = false
                gestureDownScreenX = rawSx; gestureDownScreenY = rawSy; gestureMaxMovePx = 0f
                lastMotionX = sx; lastMotionY = sy

                val pt = toPagePoint(wx, wy, pressure, activePageIdx)
                onActivePageChanged?.invoke(activePageIdx)

                when (effTool) {
                    EditorTool.ERASER -> {
                        eraserRadiusWorld = (eraserSize / viewport.zoom.coerceAtLeast(0.45f)).coerceIn(10f, 80f)
                        eraserCursor = pt
                        model.beginLiveErase(activePageIdx)
                        model.applyLiveErase(
                            activePageIdx, listOf(pt), eraserRadiusWorld,
                            precision = appSettings.eraserPrecision,
                            highlightOnly = appSettings.eraserHighlightOnly,
                            tapeOnly = appSettings.eraserTapeOnly
                        )
                    }
                    EditorTool.LASER -> {
                        if (laserPageIdx != activePageIdx) {
                            laserTrail.clear()
                            laserPageIdx = activePageIdx
                        }
                        laserTrail.add(LaserPoint(pt.x, pt.y, SystemClock.uptimeMillis(), breakBefore = laserTrail.isNotEmpty()))
                        postInvalidateOnAnimation()
                    }
                    else -> {
                        current.clear()
                        current.add(pt)
                        scheduleShapeCheck(effTool)
                    }
                }
            }

            MotionEvent.ACTION_MOVE -> if (activePageIdx >= 0) {
                activeGestureTool = effTool
                gestureMaxMovePx = maxOf(gestureMaxMovePx, hypot(rawSx - gestureDownScreenX, rawSy - gestureDownScreenY))

                when (effTool) {
                    EditorTool.ERASER -> {
                        val batch = mutableListOf<Point>()
                        for (i in 0 until event.historySize) {
                            val hwx = (event.getHistoricalX(pIdx, i) - viewport.panX) / viewport.zoom
                            val hwy = (event.getHistoricalY(pIdx, i) - viewport.panY) / viewport.zoom
                            batch.add(toPagePoint(hwx, hwy, 1f, activePageIdx))
                        }
                        val pt = toPagePoint((rawSx - viewport.panX) / viewport.zoom, (rawSy - viewport.panY) / viewport.zoom, 1f, activePageIdx)
                        batch.add(pt)
                        eraserCursor = pt
                        model.applyLiveErase(
                            activePageIdx, batch, eraserRadiusWorld,
                            precision = appSettings.eraserPrecision,
                            highlightOnly = appSettings.eraserHighlightOnly,
                            tapeOnly = appSettings.eraserTapeOnly
                        )
                    }
                    EditorTool.LASER -> {
                        val now = SystemClock.uptimeMillis()
                        for (i in 0 until event.historySize) {
                            val hwx = (event.getHistoricalX(pIdx, i) - viewport.panX) / viewport.zoom
                            val hwy = (event.getHistoricalY(pIdx, i) - viewport.panY) / viewport.zoom
                            val hpt = toPagePoint(hwx, hwy, 1f, activePageIdx)
                            laserTrail.add(LaserPoint(hpt.x, hpt.y, now))
                        }
                        val pt = toPagePoint((rawSx - viewport.panX) / viewport.zoom, (rawSy - viewport.panY) / viewport.zoom, 1f, activePageIdx)
                        laserTrail.add(LaserPoint(pt.x, pt.y, now))
                        postInvalidateOnAnimation()
                    }
                    else -> if (current.isNotEmpty() && !shapeSnapped) {
                        val pt = toPagePoint((sx - viewport.panX) / viewport.zoom, (sy - viewport.panY) / viewport.zoom, pressure, activePageIdx)
                        if (drawStraightLine && isBrushTool(effTool)) {
                            val first = current.first()
                            current.clear()
                            current.add(first)
                            current.add(pt)
                        } else if (effTool == EditorTool.LASSO && lassoBoxMode) {
                            val first = current.first()
                            current.clear()
                            current.add(first)
                            current.add(pt)
                        } else {
                            for (i in 0 until event.historySize) {
                                val (hsx, hsy) = snapToRulerIfBrush(event.getHistoricalX(pIdx, i), event.getHistoricalY(pIdx, i), effTool)
                                val hwx = (hsx - viewport.panX) / viewport.zoom
                                val hwy = (hsy - viewport.panY) / viewport.zoom
                                current.add(toPagePoint(hwx, hwy, event.getHistoricalPressure(pIdx, i), activePageIdx))
                            }
                            current.add(pt)
                        }
                        if (hypot(sx - lastMotionX, sy - lastMotionY) > 6f) {
                            lastMotionX = sx; lastMotionY = sy
                            scheduleShapeCheck(effTool)
                        }
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> if (pIdx == event.actionIndex || action == MotionEvent.ACTION_UP) {
                handler.removeCallbacks(shapeHoldRunnable)
                if (activePageIdx >= 0) {
                    finishGesture(activePageIdx, activeGestureTool, rawSx, rawSy)
                    cancelStroke()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(shapeHoldRunnable)
                if (activeGestureTool == EditorTool.ERASER) model.finishLiveErase()
                cancelStroke()
            }
        }
        invalidate()
    }

    private fun handleSelectedObjectTouch(action: Int, sx: Float, sy: Float): Boolean {
        val obj = model.selectedObject() ?: return false
        val pageIdx = model.selectedObjectPageIdx
        if (pageIdx !in model.pages().indices) return false
        val wx = (sx - viewport.panX) / viewport.zoom
        val wy = (sy - viewport.panY) / viewport.zoom
        val pt = toPagePoint(wx, wy, 1f, pageIdx)

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                val handleTol = (26f / viewport.zoom).coerceIn(14f, 48f)
                val hx = obj.x + obj.width
                val hy = obj.y + obj.height
                if (hypot(pt.x - hx, pt.y - hy) <= handleTol) {
                    objDragMode = ObjDragMode.RESIZE
                    objDragStartX = pt.x; objDragStartY = pt.y
                    objResizeDw = 0f; objResizeDh = 0f
                    return true
                }
                if (pt.x in (obj.x - 10f)..(obj.x + obj.width + 10f) && pt.y in (obj.y - 10f)..(obj.y + obj.height + 10f)) {
                    objDragMode = ObjDragMode.MOVE
                    objDragStartX = pt.x; objDragStartY = pt.y
                    objDragDx = 0f; objDragDy = 0f
                    return true
                }
                // Tapped outside the selected object -> deselect and let touch proceed normally!
                clearObjectSelection()
                return false
            }
            MotionEvent.ACTION_MOVE -> when (objDragMode) {
                ObjDragMode.MOVE -> {
                    objDragDx = pt.x - objDragStartX
                    objDragDy = pt.y - objDragStartY
                    invalidate(); return true
                }
                ObjDragMode.RESIZE -> {
                    objResizeDw = pt.x - objDragStartX
                    objResizeDh = pt.y - objDragStartY
                    invalidate(); return true
                }
                ObjDragMode.NONE -> return false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (objDragMode != ObjDragMode.NONE) {
                val mode = objDragMode
                val dx = objDragDx; val dy = objDragDy
                val dw = objResizeDw; val dh = objResizeDh
                resetObjDrag()
                if (mode == ObjDragMode.MOVE && (abs(dx) > 2f || abs(dy) > 2f)) {
                    model.moveSelectedObject(dx, dy)
                    onHistoryChanged?.invoke(); onDocChanged?.invoke()
                } else if (mode == ObjDragMode.RESIZE && (abs(dw) > 2f || abs(dh) > 2f)) {
                    model.resizeSelectedObject(obj.width + dw, obj.height + dh)
                    onHistoryChanged?.invoke(); onDocChanged?.invoke()
                } else if (mode == ObjDragMode.MOVE && obj.kind == PageItemKind.LINK) {
                    // Tapping an already-selected link opens it directly!
                    onOpenLink?.invoke(obj)
                }
                invalidate()
                return true
            }
        }
        return false
    }

    private fun resetObjDrag() {
        objDragMode = ObjDragMode.NONE
        objDragDx = 0f; objDragDy = 0f; objResizeDw = 0f; objResizeDh = 0f
    }

    /** Attempts to toggle a Study Tape strip or select any non-pen object at screen (sx, sy). */
    private fun tryTapSelectOrReveal(sx: Float, sy: Float): Boolean {
        val wx = (sx - viewport.panX) / viewport.zoom
        val wy = (sy - viewport.panY) / viewport.zoom
        val pIdx = model.hitTestPage(wx, wy)
        if (pIdx < 0) return false
        val pt = toPagePoint(wx, wy, 1f, pIdx)

        // 1. Toggle Study Tape if tapped
        if (model.toggleTapeAt(pIdx, pt)) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke(); invalidate()
            return true
        }
        // 2. Select any PageObject (Text, Image, Sticker, Sticky Note, Link)
        val hit = model.hitTestObject(pIdx, pt)
        if (hit != null) {
            model.selectObject(pIdx, hit)
            onObjectSelectedChanged?.invoke(hit)
            invalidate()
            return true
        }
        clearObjectSelection()
        return false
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

    private fun finishGesture(pageIdx: Int, tool: EditorTool, upScreenX: Float, upScreenY: Float) {
        if (tool == EditorTool.ERASER) {
            eraserCursor = null
            if (model.finishLiveErase()) {
                onHistoryChanged?.invoke(); onDocChanged?.invoke()
            }
            if (appSettings.eraserAutoDeselect && activeTool == EditorTool.ERASER) {
                activeTool = previousDrawTool
                onToolAutoChanged?.invoke(previousDrawTool)
            }
            return
        }
        if (tool == EditorTool.LASER) {
            postInvalidateOnAnimation()
            return
        }

        // Short tap on Study Tape or any non-pen object selects/toggles it instead of leaving a stray dot!
        if (gestureMaxMovePx < UiUtils.dpF(context, 10f)) {
            if (tryTapSelectOrReveal(upScreenX, upScreenY)) return
        }

        val pts = current.toList()
        if (pts.isEmpty()) return
        when (tool) {
            EditorTool.LASSO -> {
                val found = if (lassoBoxMode && pts.size >= 2) {
                    val a = pts.first(); val b = pts.last()
                    model.selectByBox(pageIdx, RectF(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y)))
                } else {
                    model.selectByLasso(pageIdx, pts)
                }
                onLassoStateChanged?.invoke(found)
            }
            else -> {
                val prevCount = model.pages().size
                val committed = model.commitGesture(
                    pageIdx = pageIdx,
                    tool = tool,
                    points = pts,
                    penColor = penColor,
                    penWidth = penWidth,
                    highlighterWidth = highlighterWidth,
                    tapeWidth = tapeWidth,
                    strokeStyle = if (tool == EditorTool.TAPE) StrokeStyle.SOLID else strokeStyle,
                    opacity = if (tool == EditorTool.TAPE) 1f else strokeOpacity,
                    smoothingLevel = if (drawStraightLine || shapeSnapped) 0 else appSettings.strokeSmoothing
                )
                if (committed) {
                    onHistoryChanged?.invoke()
                    onDocChanged?.invoke()
                    if (model.pages().size > prevCount) {
                        onActivePageChanged?.invoke(currentPageIndex())
                    }
                }
            }
        }
    }

    private fun isBrushTool(tool: EditorTool): Boolean =
        tool == EditorTool.FOUNTAIN || tool == EditorTool.BALLPOINT ||
            tool == EditorTool.PENCIL || tool == EditorTool.HIGHLIGHTER || tool == EditorTool.TAPE

    private fun scheduleShapeCheck(tool: EditorTool) {
        handler.removeCallbacks(shapeHoldRunnable)
        if (appSettings.shapeRecognition && isBrushTool(tool) && !drawStraightLine && !shapeSnapped) {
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

    private fun snapToRulerIfBrush(sx: Float, sy: Float, tool: EditorTool): Pair<Float, Float> {
        if (!viewport.rulerVisible || !isBrushTool(tool)) return sx to sy
        return viewport.snapPointToRulerEdge(sx, sy)
    }

    private fun cancelStroke() {
        current.clear()
        eraserCursor = null
        activePageIdx = -1
        shapeSnapped = false
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dur = appSettings.laserDurationMs.coerceIn(600L, 6000L)
        if (laserTrail.isNotEmpty()) {
            laserTrail.removeAll { now - it.timeMs > dur }
        }

        viewport.draw(
            canvas,
            CanvasViewport.DrawParams(
                viewWidth = width,
                viewHeight = height,
                backdropColor = backdropColor,
                model = model,
                activePageIdx = activePageIdx,
                current = current,
                laserPageIdx = laserPageIdx,
                laserTrail = laserTrail,
                laserColor = laserColor,
                laserDurationMs = dur,
                nowMs = now,
                activeTool = activeGestureTool,
                penColor = penColor,
                penWidth = penWidth,
                highlighterWidth = highlighterWidth,
                tapeWidth = tapeWidth,
                strokeStyle = strokeStyle,
                strokeOpacity = strokeOpacity,
                highlighterMultiply = appSettings.highlighterProminent,
                lassoBoxMode = lassoBoxMode,
                lassoDragDx = lassoDragDx,
                lassoDragDy = lassoDragDy,
                eraserCursor = eraserCursor,
                eraserRadiusWorld = eraserRadiusWorld,
                objDragDx = objDragDx,
                objDragDy = objDragDy,
                objResizeDw = objResizeDw,
                objResizeDh = objResizeDh
            )
        )

        if (laserTrail.isNotEmpty()) {
            postInvalidateOnAnimation()
        }
    }

    private fun toPagePoint(wx: Float, wy: Float, pressure: Float, pageIdx: Int): Point {
        if (model.doc.kind == NoteKind.WHITEBOARD) return Point(wx, wy, pressure.coerceIn(0.1f, 1f))
        val rect = model.pageLayoutRects()[pageIdx]
        return Point(wx - rect.left, wy - rect.top, pressure.coerceIn(0.1f, 1f))
    }
}
