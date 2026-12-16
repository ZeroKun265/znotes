package org.opennote.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import org.opennote.core.AppSettings
import org.opennote.core.NoteKind
import org.opennote.core.NotebookDoc
import org.opennote.core.Point

enum class EditorTool { PEN, HIGHLIGHTER, ERASER, HAND }

/**
 * Interactive handwriting & whiteboard canvas with pinch-to-zoom, 2-finger pan,
 * hardware-aware palm rejection, stylus button remapping, and multi-page support.
 */
class InkView(context: Context) : View(context) {

    var activeTool: EditorTool = EditorTool.PEN
        set(value) { field = value; invalidate() }
    var penColor: Int = Color.BLACK
    var penWidth: Float = 4.5f
    var highlighterWidth: Float = 24f

    var onDocChanged: (() -> Unit)? = null
    var onHistoryChanged: (() -> Unit)? = null
    var onActivePageChanged: ((Int) -> Unit)? = null

    private val model = CanvasDocumentModel()
    private val viewport = CanvasViewport()
    private val router = TouchRouter(
        palmSizeStrictPx = UiUtils.dpF(context, 28f),
        palmSizeBalancedPx = UiUtils.dpF(context, 44f)
    )
    private var backdropColor: Int = Color.parseColor("#FFE5E7EB")

    private val current = mutableListOf<Point>()
    private var activePageIdx = -1
    private var activeGestureTool = EditorTool.PEN

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            viewport.zoomAround(detector.scaleFactor, detector.focusX, detector.focusY)
            invalidate()
            return true
        }
    })

    fun applySettings(settings: AppSettings) {
        router.settings = settings
        backdropColor = ThemeHelper.canvasBackdropColor(settings)
        invalidate()
    }

    fun setDocument(newDoc: NotebookDoc, preserveViewport: Boolean = false) {
        model.setDocument(newDoc)
        if (!preserveViewport && width > 0) fitInitialView()
        onHistoryChanged?.invoke()
        onActivePageChanged?.invoke(currentPageIndex())
        invalidate()
    }

    fun getDocument(): NotebookDoc = model.snapshot()
    fun canUndo(): Boolean = model.canUndo()
    fun canRedo(): Boolean = model.canRedo()

    fun undo() {
        if (model.undo()) {
            onHistoryChanged?.invoke()
            onDocChanged?.invoke()
            invalidate()
        }
    }

    fun redo() {
        if (model.redo()) {
            onHistoryChanged?.invoke()
            onDocChanged?.invoke()
            invalidate()
        }
    }

    fun clearCurrentPage() {
        if (model.clearPage(currentPageIndex())) {
            onHistoryChanged?.invoke()
            onDocChanged?.invoke()
            invalidate()
        }
    }

    fun currentPageIndex(): Int =
        if (width == 0) 0 else model.pageAtCenter((height * 0.5f - viewport.panY) / viewport.zoom)

    fun scrollToPage(index: Int) {
        val pages = model.doc.pages
        if (index !in pages.indices || width == 0) return
        if (model.doc.kind == NoteKind.WHITEBOARD) {
            resetView()
            return
        }
        val tops = model.pageTops()
        val page = pages[index]
        val margin = UiUtils.dpF(context, 14f)
        viewport.zoom = ((width - margin * 2f) / page.width).coerceIn(0.25f, 4f)
        viewport.panX = (width - page.width * viewport.zoom) * 0.5f
        viewport.panY = UiUtils.dpF(context, 16f) - tops[index] * viewport.zoom
        onActivePageChanged?.invoke(index)
        invalidate()
    }

    fun resetView() {
        fitInitialView()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (!viewport.ready && w > 0 && h > 0) {
            viewport.ready = true
            fitInitialView()
        }
    }

    private fun fitInitialView() {
        val first = model.doc.pages.firstOrNull() ?: return
        viewport.fitInitial(
            viewWidth = width,
            viewHeight = height,
            pageWidth = first.width,
            margin = UiUtils.dpF(context, 16f),
            isWhiteboard = model.doc.kind == NoteKind.WHITEBOARD
        )
        onActivePageChanged?.invoke(currentPageIndex())
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        router.onGenericHover(event)
        return super.onGenericMotionEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val stylusIdx = router.findStylusPointerIndex(event)
        if (stylusIdx >= 0) {
            return handleStylusTouch(event, stylusIdx)
        }
        if (router.shouldRejectFingerTouch(event)) {
            cancelStroke()
            return true
        }

        scaleDetector.onTouchEvent(event)
        val wantsHand = activeTool == EditorTool.HAND ||
            event.pointerCount >= 2 ||
            (router.stylusSeen && router.settings.fingerPanWhenStylus)

        if (event.pointerCount >= 2 || wantsHand) {
            cancelStroke()
            if (viewport.handlePan(event, scaleDetector.isInProgress) { onActivePageChanged?.invoke(currentPageIndex()) }) {
                invalidate()
            }
            return true
        }

        handleDrawingTouch(event, 0, activeTool)
        return true
    }

    private fun handleStylusTouch(event: MotionEvent, stylusIdx: Int): Boolean {
        val effTool = router.resolveStylusTool(event, stylusIdx, activeTool) { undo() }
        if (effTool == EditorTool.HAND) {
            cancelStroke()
            if (viewport.handlePan(event, false) { onActivePageChanged?.invoke(currentPageIndex()) }) invalidate()
            router.clearStylusPointerIfEnded(event)
            return true
        }
        handleDrawingTouch(event, stylusIdx, effTool)
        router.clearStylusPointerIfEnded(event)
        return true
    }

    private fun handleDrawingTouch(event: MotionEvent, pointerIdx: Int, effTool: EditorTool) {
        val x = event.getX(pointerIdx)
        val y = event.getY(pointerIdx)
        val pressure = event.getPressure(pointerIdx)
        val action = event.actionMasked

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> if (pointerIdx == event.actionIndex || action == MotionEvent.ACTION_DOWN) {
                parent?.requestDisallowInterceptTouchEvent(true)
                activeGestureTool = effTool
                val wx = (x - viewport.panX) / viewport.zoom
                val wy = (y - viewport.panY) / viewport.zoom
                activePageIdx = model.hitTestPage(wx, wy)
                if (activePageIdx >= 0) {
                    current.clear()
                    current.add(toPagePoint(wx, wy, pressure, activePageIdx))
                    onActivePageChanged?.invoke(activePageIdx)
                }
            }
            MotionEvent.ACTION_MOVE -> if (activePageIdx >= 0 && current.isNotEmpty()) {
                activeGestureTool = effTool
                for (i in 0 until event.historySize) {
                    val hwx = (event.getHistoricalX(pointerIdx, i) - viewport.panX) / viewport.zoom
                    val hwy = (event.getHistoricalY(pointerIdx, i) - viewport.panY) / viewport.zoom
                    current.add(toPagePoint(hwx, hwy, event.getHistoricalPressure(pointerIdx, i), activePageIdx))
                }
                current.add(toPagePoint((x - viewport.panX) / viewport.zoom, (y - viewport.panY) / viewport.zoom, pressure, activePageIdx))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> if (pointerIdx == event.actionIndex || action == MotionEvent.ACTION_UP) {
                if (activePageIdx >= 0 && current.isNotEmpty()) {
                    if (model.commitGesture(activePageIdx, activeGestureTool, current.toList(), penColor, penWidth, highlighterWidth, viewport.zoom)) {
                        onHistoryChanged?.invoke()
                        onDocChanged?.invoke()
                    }
                    cancelStroke()
                }
            }
            MotionEvent.ACTION_CANCEL -> cancelStroke()
        }
        invalidate()
    }

    private fun cancelStroke() {
        current.clear()
        activePageIdx = -1
    }

    override fun onDraw(canvas: Canvas) {
        viewport.draw(
            canvas, width, height, backdropColor, model, activePageIdx, current,
            activeGestureTool, penColor, penWidth, highlighterWidth
        )
    }

    private fun toPagePoint(wx: Float, wy: Float, pressure: Float, pageIdx: Int): Point {
        val top = if (model.doc.kind == NoteKind.WHITEBOARD) 0f else model.pageTops()[pageIdx]
        return Point(wx, wy - top, pressure.coerceIn(0.1f, 1f))
    }
}
