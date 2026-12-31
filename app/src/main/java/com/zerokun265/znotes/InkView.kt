package com.zerokun265.znotes

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.Toast
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.DefaultPalettes
import com.zerokun265.znotes.core.EditorToolSlot
import com.zerokun265.znotes.core.EraserTarget
import com.zerokun265.znotes.core.LassoSelector
import com.zerokun265.znotes.core.NoteKind
import com.zerokun265.znotes.core.NotebookDoc
import com.zerokun265.znotes.core.PageItemKind
import com.zerokun265.znotes.core.PageObject
import com.zerokun265.znotes.core.Point
import com.zerokun265.znotes.core.RecognizedShape
import com.zerokun265.znotes.core.ShapeKind
import com.zerokun265.znotes.core.ShapeRecognizer
import com.zerokun265.znotes.core.Stroke
import com.zerokun265.znotes.core.StrokeSmoother
import com.zerokun265.znotes.core.TapeDrawMode
import com.zerokun265.znotes.core.Tool
import com.zerokun265.znotes.core.ToolPreset
import com.zerokun265.znotes.core.ViewportBookmark
import com.zerokun265.znotes.core.ZOrderAction
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

enum class EditorTool { FOUNTAIN, BALLPOINT, PENCIL, HIGHLIGHTER, TAPE, ERASER, LASSO, LASER, TEXT, SHAPE, HAND }

/**
 * Interactive handwriting & whiteboard canvas driven by per-tool [ToolPreset]s,
 * featuring hold-to-persist fading laser beams (resetting fade on subsequent
 * touches), taller edge-to-edge rotatable ruler, 8-handle object resizing
 * (4 corners aspect-locked + 4 sides stretched), direct inline text editing
 * hooks, Study Tape show/hide/draw modes, live eraser, and multi-finger gestures.
 */
class InkView(context: Context) : View(context) {

    private var currentPreset: ToolPreset = DefaultPalettes.defaultPresetFor(EditorToolSlot.FOUNTAIN, "preset_fountain")
    private var previousDrawPreset: ToolPreset = currentPreset

    val activeTool: EditorTool get() = slotToEditorTool(currentPreset.slot)

    var zoomLocked: Boolean = false
        set(value) { field = value; invalidate() }
    var rulerVisible: Boolean
        get() = viewport.rulerVisible
        set(value) { viewport.rulerVisible = value; invalidate() }
    var editingObjectId: String? = null
        set(value) { field = value; invalidate() }
    var readingMode: Boolean = false
        set(value) {
            field = value
            if (value) {
                clearObjectSelection()
                clearLassoSelection()
                cancelStroke()
            }
            invalidate()
        }
    /**
     * When true (inactive pane in split-screen), this canvas only allows panning & zooming.
     * A clean short tap (finger or stylus) fires [onTapInPanOnlyMode] to promote this pane to active.
     */
    var panOnlyMode: Boolean = false
        set(value) {
            field = value
            if (value) {
                clearObjectSelection()
                clearLassoSelection()
                cancelStroke()
                cancelFingerLongPress()
            }
            invalidate()
        }
    var onTapInPanOnlyMode: (() -> Unit)? = null
    private var panOnlyDownX = 0f
    private var panOnlyDownY = 0f
    private var panOnlyDownMs = 0L
    private var panOnlyMoved = false
    private var panOnlyMultiTouch = false

    var onDocChanged: (() -> Unit)? = null
    var onHistoryChanged: (() -> Unit)? = null
    var onActivePageChanged: ((Int) -> Unit)? = null
    var onZoomChanged: ((Int) -> Unit)? = null
    var onViewportChanged: (() -> Unit)? = null
    var onLassoStateChanged: ((Boolean) -> Unit)? = null
    var onObjectSelectedChanged: ((PageObject?) -> Unit)? = null
    var onPresetAutoChanged: ((ToolPreset) -> Unit)? = null
    var onRequestInlineText: ((pageIdx: Int, wx: Float, wy: Float, existing: PageObject?) -> Unit)? = null
    var onRequestEditLatex: ((pageIdx: Int, existing: PageObject) -> Unit)? = null
    var onOpenLink: ((PageObject) -> Unit)? = null
    var onResolveLatestEraserPreset: (() -> ToolPreset?)? = null
    var onFingerLongPressCanvas: ((pageIdx: Int, pageX: Float, pageY: Float, screenX: Float, screenY: Float) -> Unit)? = null
    var onFirstStylusDetected: (() -> Unit)? = null
    var stylusInputHandler: StylusInputHandler? = null

    // Live audio stroke tagging (during recording) & synchronized stroke replay (during playback)
    var activeAudioClipId: String? = null
    var activeAudioElapsedMsProvider: (() -> Long)? = null
    private var audioReplayClipId: String? = null
    private var audioReplayPosMs: Long? = null

    val model = CanvasDocumentModel()
    private val viewport = CanvasViewport()
    private val router = TouchRouter(
        palmSizeStrictPx = UiUtils.dpF(context, 64f),
        palmSizeBalancedPx = UiUtils.dpF(context, 90f)
    ).apply {
        onFirstStylusDetected = { this@InkView.onFirstStylusDetected?.invoke() }
    }
    private var appSettings = AppSettings()
    private var backdropColor: Int = Color.parseColor("#FFE5E7EB")

    private val current = mutableListOf<Point>()
    private var activePageIdx = -1
    private var activeGestureTool = EditorTool.FOUNTAIN
    private var gestureDownScreenX = 0f
    private var gestureDownScreenY = 0f
    private var gestureMaxMovePx = 0f

    // Laser pointer state: persists while held down, fades smoothly after lift,
    // resets fade timer & effect immediately if pen goes down again!
    // Each LaserStroke preserves its own color and width permanently.
    private val laserStrokes = mutableListOf<LaserStroke>()
    private var laserPageIdx = -1
    private var laserPenDown = false
    private var laserLiftMs = 0L

    // Strict ruler side lock (-1 = top side, +1 = bottom side, 0 = unlocked)
    private var rulerLockSide = 0

    // Live Shape Tool drag-to-create preview state
    private var shapeStartPt: Point? = null
    private var shapePreviewObj: PageObject? = null

    // Clean eraser cursor + live precision mask state (no red line!)
    private var eraserCursor: Point? = null
    private var eraserRadiusWorld: Float = 24f
    private val liveEraseMaskPts = mutableListOf<Point>()

    // Rotatable ruler state
    private enum class RulerMode { NONE, MOVE, ROTATE_HANDLE, TWO_FINGER }
    private var rulerMode = RulerMode.NONE
    private var rulerLastX = 0f
    private var rulerLastY = 0f
    private var rulerStartAngle = 0f
    private var rulerStartTouchAngle = 0f

    // Unified 8-handle + rotate transform enum (used for BOTH objects AND Lasso selections!)
    private enum class TransformHandle { NONE, MOVE, ROTATE, TL, TR, BL, BR, TOP, BOTTOM, LEFT, RIGHT }

    // Lasso 8-handle + rotate transform state
    private var lassoHandle = TransformHandle.NONE
    private var lassoOrigBounds: RectF? = null
    private var lassoPreviewRect: RectF? = null
    private var lassoPreviewRotationDeg = 0f
    private var lassoRotateStartTouchAngle = 0f
    private var lassoDragStartX = 0f
    private var lassoDragStartY = 0f

    // 8-handle + rotate object move / aspect-locked corner resize / side stretch / rotate state
    private var objHandle = TransformHandle.NONE
    private var objOrigRect = RectF()
    private var objOrigRotation = 0f
    private var objPreviewRect: RectF? = null
    private var objPreviewRotationDeg: Float? = null
    private var objRotateStartTouchAngle = 0f
    private var objDragStartX = 0f
    private var objDragStartY = 0f

    // Multi-finger tap & double-tap zoom tracking
    private var multiTapStartMs = 0L
    private var multiTapMaxPointers = 0
    private var multiTapStartX = 0f
    private var multiTapStartY = 0f
    private var multiTapMaxMove = 0f
    private var handDownX = 0f
    private var handDownY = 0f
    private var handDownMs = 0L
    private var handMoved = false
    private var handSingleFingerDown = false
    private var fingerLongPressFired = false
    private var lastTouchPointerCount = 1
    private var oneFingerQuickScaling = false
    private var lastSingleTapMs = 0L
    private var lastSingleTapX = 0f
    private var lastSingleTapY = 0f

    // Edge auto-pan while dragging a selected object or Lasso selection near screen edges
    private var dragScreenX = 0f
    private var dragScreenY = 0f
    private var edgeAutoPanRunning = false
    private val edgeAutoPanRunnable = object : Runnable {
        override fun run() {
            val draggingObj = objHandle == TransformHandle.MOVE
            val draggingLasso = lassoHandle == TransformHandle.MOVE
            if ((!draggingObj && !draggingLasso) || width <= 0 || height <= 0) {
                edgeAutoPanRunning = false
                return
            }
            val edge = UiUtils.dpF(context, 64f)
            val maxStep = UiUtils.dpF(context, 18f)
            var panDx = 0f
            var panDy = 0f
            if (dragScreenX < edge) {
                panDx = maxStep * ((edge - dragScreenX) / edge).coerceIn(0f, 1f)
            } else if (dragScreenX > width - edge) {
                panDx = -maxStep * ((dragScreenX - (width - edge)) / edge).coerceIn(0f, 1f)
            }
            if (dragScreenY < edge) {
                panDy = maxStep * ((edge - dragScreenY) / edge).coerceIn(0f, 1f)
            } else if (dragScreenY > height - edge) {
                panDy = -maxStep * ((dragScreenY - (height - edge)) / edge).coerceIn(0f, 1f)
            }
            if (panDx != 0f || panDy != 0f) {
                viewport.panX += panDx
                viewport.panY += panDy
                val wx = (dragScreenX - viewport.panX) / viewport.zoom
                val wy = (dragScreenY - viewport.panY) / viewport.zoom
                if (draggingObj) {
                    val pIdx = model.selectedObjectPageIdx
                    if (pIdx in model.pages().indices) {
                        val pt = toPagePoint(wx, wy, 1f, pIdx)
                        objPreviewRect = computeEightHandleRect(TransformHandle.MOVE, objOrigRect, pt.x - objDragStartX, pt.y - objDragStartY)
                    }
                } else if (draggingLasso) {
                    val orig = lassoOrigBounds
                    val pIdx = model.lassoPageIdx
                    if (orig != null && pIdx in model.pages().indices) {
                        val pt = toPagePoint(wx, wy, 1f, pIdx)
                        lassoPreviewRect = computeEightHandleRect(TransformHandle.MOVE, orig, pt.x - lassoDragStartX, pt.y - lassoDragStartY)
                    }
                }
                onActivePageChanged?.invoke(currentPageIndex())
                onViewportChanged?.invoke()
                invalidate()
            }
            postOnAnimation(this)
        }
    }

    private var flingRunning = false
    private val flingRunnable = object : Runnable {
        override fun run() {
            if (viewport.computeFlingStep()) {
                onActivePageChanged?.invoke(currentPageIndex())
                onViewportChanged?.invoke()
                invalidate()
                postOnAnimation(this)
            } else {
                flingRunning = false
            }
        }
    }

    private fun startFlingLoop() {
        if (!flingRunning && viewport.isFlinging()) {
            flingRunning = true
            postOnAnimation(flingRunnable)
        }
    }

    private fun stopFlingLoop() {
        viewport.stopFling()
        flingRunning = false
        removeCallbacks(flingRunnable)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val shapeHoldRunnable = Runnable { trySnapShapeLive() }
    private val holdToEraseRunnable = Runnable { activateHoldToErase() }
    private val fingerLongPressRunnable = Runnable { triggerFingerLongPress() }
    private var shapeSnapped = false
    private var snappedShape: RecognizedShape? = null
    private var shapeSnapInitialDist = 1f
    private var holdToEraseActive = false
    private var savedPreHoldPreset: ToolPreset? = null
    private var holdSpotPagePt: Point? = null
    private var lastMotionX = 0f
    private var lastMotionY = 0f

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            if (zoomLocked) return false
            stopFlingLoop()
            if (lastTouchPointerCount <= 1) {
                if (model.selectedObjectId != null || model.selectionBounds() != null) {
                    return false
                }
                oneFingerQuickScaling = true
                cancelFingerLongPress()
                viewport.resetPan()
            }
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            if (zoomLocked) return false
            viewport.zoomAround(detector.scaleFactor, detector.focusX, detector.focusY)
            onZoomChanged?.invoke((viewport.zoom * 100f).toInt())
            onViewportChanged?.invoke()
            invalidate()
            return true
        }

        override fun onScaleEnd(detector: ScaleGestureDetector) {
            oneFingerQuickScaling = false
            viewport.resetPan()
        }
    })

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun activePreset(): ToolPreset = currentPreset

    fun applyPreset(preset: ToolPreset) {
        val tool = slotToEditorTool(preset.slot)
        if (tool != EditorTool.ERASER && tool != EditorTool.HAND && tool != EditorTool.LASSO && tool != EditorTool.LASER) {
            previousDrawPreset = preset
        }
        if (tool != EditorTool.LASSO) clearLassoSelection()
        if (isBrushTool(tool) || tool == EditorTool.ERASER || tool == EditorTool.LASER) {
            clearObjectSelection()
        }
        currentPreset = preset
        invalidate()
    }

    fun setAudioReplay(clipId: String?, posMs: Long?) {
        audioReplayClipId = clipId
        audioReplayPosMs = posMs
        invalidate()
    }

    private var pendingViewportBookmark: ViewportBookmark? = null

    fun applySettings(settings: AppSettings) {
        val layoutChanged = appSettings.turnHorizontal != settings.turnHorizontal ||
            appSettings.twoPageSpread != settings.twoPageSpread
        appSettings = settings
        router.settings = settings
        viewport.rulerMetric = settings.rulerMetric
        backdropColor = ThemeHelper.canvasBackdropColor(settings)
        model.globalAutoAddPage = settings.autoAddPage
        model.globalTurnHorizontal = settings.turnHorizontal
        model.globalTwoPageSpread = settings.twoPageSpread
        if (layoutChanged && width > 0) fitInitialView()
        invalidate()
    }

    fun setDocument(newDoc: NotebookDoc, preserveViewport: Boolean = false, restoreBookmark: ViewportBookmark? = null) {
        model.setDocument(newDoc)
        if (restoreBookmark != null) {
            pendingViewportBookmark = restoreBookmark
            if (width > 0 && height > 0) applyPendingBookmark()
        } else if (!preserveViewport && width > 0) {
            pendingViewportBookmark = null
            fitInitialView()
        }
        onHistoryChanged?.invoke()
        onActivePageChanged?.invoke(currentPageIndex())
        onLassoStateChanged?.invoke(false)
        onObjectSelectedChanged?.invoke(null)
        invalidate()
    }

    /** Live-mirrors edits from the paired duplicate split pane without wiping undo history or asset cache. */
    fun syncDocumentFromMirror(newDoc: NotebookDoc) {
        model.syncDocumentFromMirror(newDoc)
        onActivePageChanged?.invoke(currentPageIndex())
        onLassoStateChanged?.invoke(false)
        onObjectSelectedChanged?.invoke(null)
        invalidate()
    }

    /** Captures exact scroll/zoom position so this notebook reopens where the user left off. */
    fun captureViewportBookmark(): ViewportBookmark = ViewportBookmark(
        pageIndex = currentPageIndex(),
        zoom = viewport.zoom,
        panX = viewport.panX,
        panY = viewport.panY
    )

    private fun applyPendingBookmark() {
        val bm = pendingViewportBookmark ?: return
        pendingViewportBookmark = null
        viewport.ready = true
        val safeZoom = bm.zoom.coerceIn(0.18f, 9f)
        viewport.zoom = safeZoom
        viewport.panX = bm.panX
        viewport.panY = bm.panY
        // Sanity check: if pan was never saved (all 0 and pageIndex > 0), scroll to that page cleanly
        if (bm.panX == 0f && bm.panY == 0f && bm.pageIndex > 0) {
            fitInitialView()
            scrollToPage(bm.pageIndex.coerceIn(0, (model.pages().size - 1).coerceAtLeast(0)))
            return
        }
        onZoomChanged?.invoke(zoomPercent())
        onActivePageChanged?.invoke(currentPageIndex())
        onViewportChanged?.invoke()
    }

    fun getDocument(): NotebookDoc = model.snapshot()
    fun canUndo(): Boolean = model.canUndo()
    fun canRedo(): Boolean = model.canRedo()
    fun zoomPercent(): Int = (viewport.zoom * 100f).toInt()
    fun currentZoom(): Float = viewport.zoom
    fun zoomBy(factor: Float) {
        if (zoomLocked || width <= 0 || height <= 0) return
        stopFlingLoop()
        viewport.zoomAround(factor, width * 0.5f, height * 0.5f)
        onZoomChanged?.invoke(zoomPercent())
        onViewportChanged?.invoke()
        invalidate()
    }
    fun selectedObject(): PageObject? = model.selectedObject()
    fun selectedObjectPageIndex(): Int = model.selectedObjectPageIdx
    fun hasLassoClipboard(): Boolean = model.hasClipboard()

    fun pageObjectToScreenRect(pageIdx: Int, obj: PageObject): RectF =
        viewport.pageToScreenRect(model, pageIdx, RectF(obj.x, obj.y, obj.x + obj.width, obj.y + obj.height))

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

    fun showAllTape() {
        if (model.setAllTapeState(revealed = true)) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke(); invalidate()
        }
    }

    fun hideAllTape() {
        if (model.setAllTapeState(revealed = false)) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke(); invalidate()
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
    fun pasteSnippetAt(
        pageIdx: Int,
        pageX: Float,
        pageY: Float,
        strokes: List<Stroke>,
        objects: List<PageObject>
    ): Boolean {
        val ok = model.pasteItemsAt(pageIdx, pageX, pageY, strokes, objects)
        if (ok) {
            onHistoryChanged?.invoke()
            onDocChanged?.invoke()
            val selObj = model.selectedObject()
            if (selObj != null) {
                onLassoStateChanged?.invoke(false)
                onObjectSelectedChanged?.invoke(selObj)
            } else {
                onObjectSelectedChanged?.invoke(null)
                onLassoStateChanged?.invoke(true)
            }
            invalidate()
        }
        return ok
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
    fun lassoSelectionSnapshot(): Triple<Int, List<Stroke>, RectF>? {
        val pIdx = model.lassoPageIdx
        val strokes = model.selectedStrokes
        val bounds = model.selectionBounds() ?: return null
        if (pIdx < 0 || strokes.isEmpty()) return null
        return Triple(pIdx, strokes.toList(), RectF(bounds))
    }
    fun replaceLassoWithObject(pageIdx: Int, obj: PageObject, assetPath: String? = null, assetBytes: ByteArray? = null) {
        if (assetPath != null && assetBytes != null) {
            model.addAsset(assetPath, assetBytes)
        }
        if (model.replaceSelectionWithObject(pageIdx, obj)) {
            onHistoryChanged?.invoke()
            onDocChanged?.invoke()
            onLassoStateChanged?.invoke(false)
            onObjectSelectedChanged?.invoke(model.selectedObject())
            invalidate()
        } else {
            Toast.makeText(context, context.getString(R.string.active_layer_locked), Toast.LENGTH_SHORT).show()
        }
    }
    fun recolorLassoSelection(color: Int) {
        if (model.recolorSelection(color)) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke(); invalidate()
        }
    }
    fun clearLassoSelection() {
        model.clearSelection()
        resetLassoTransform()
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

    fun toggleSelectedObjectCollapsed() {
        if (model.toggleSelectedObjectCollapsed()) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke()
            onObjectSelectedChanged?.invoke(model.selectedObject()); invalidate()
        }
    }

    fun toggleSelectedObjectBookmark() {
        if (model.toggleSelectedObjectBookmark()) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke()
            onObjectSelectedChanged?.invoke(model.selectedObject()); invalidate()
        }
    }

    fun deleteSelectedObject() {
        if (model.deleteSelectedObject()) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke()
            onObjectSelectedChanged?.invoke(null); invalidate()
        }
    }

    fun deleteObjectById(pageIdx: Int, objId: String) {
        if (model.deleteObjectById(pageIdx, objId)) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke()
            onObjectSelectedChanged?.invoke(model.selectedObject()); invalidate()
        }
    }

    fun duplicateSelectedObject() {
        if (model.duplicateSelectedObject()) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke()
            onObjectSelectedChanged?.invoke(model.selectedObject()); invalidate()
        }
    }

    fun copySelectedObject(): Boolean = model.copySelectedObject()

    fun pasteClipboardAt(pageIdx: Int, pageX: Float, pageY: Float): Boolean {
        if (!model.pasteClipboardAt(pageIdx, pageX, pageY)) return false
        onHistoryChanged?.invoke(); onDocChanged?.invoke()
        onObjectSelectedChanged?.invoke(model.selectedObject())
        onLassoStateChanged?.invoke(model.selectionBounds() != null)
        invalidate()
        return true
    }

    fun insertObjectOnPage(pageIdx: Int, obj: PageObject) {
        if (model.addObject(pageIdx, obj)) {
            model.selectObject(pageIdx, obj)
            onHistoryChanged?.invoke(); onDocChanged?.invoke()
            onObjectSelectedChanged?.invoke(model.selectedObject())
            invalidate()
        }
    }

    fun bringSelectedObjectToFront() = reorderSelectedObject(ZOrderAction.BRING_TO_FRONT)

    fun reorderSelectedObject(action: ZOrderAction): Boolean {
        if (!model.reorderSelectedObject(action)) return false
        onHistoryChanged?.invoke(); onDocChanged?.invoke()
        onObjectSelectedChanged?.invoke(model.selectedObject())
        invalidate()
        return true
    }

    fun reorderLassoSelection(action: ZOrderAction): Boolean {
        if (!model.reorderSelection(action)) return false
        onHistoryChanged?.invoke(); onDocChanged?.invoke()
        invalidate()
        return true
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

    /** Returns `(pageIdx, pageX, pageY)` corresponding to the exact center of the current screen viewport. */
    fun viewportCenterOnPage(): Triple<Int, Float, Float> {
        val pages = model.pages()
        if (pages.isEmpty() || width <= 0 || height <= 0) return Triple(0, 300f, 300f)
        val wx = (width * 0.5f - viewport.panX) / viewport.zoom
        val wy = (height * 0.5f - viewport.panY) / viewport.zoom
        if (model.doc.kind == NoteKind.WHITEBOARD) {
            return Triple(0, wx, wy)
        }
        val idx = model.pageAtCenter(wx, wy).coerceIn(0, pages.lastIndex)
        val rect = model.pageLayoutRects()[idx]
        val px = (wx - rect.left).coerceIn(24f, (rect.width() - 24f).coerceAtLeast(24f))
        val py = (wy - rect.top).coerceIn(24f, (rect.height() - 24f).coerceAtLeast(24f))
        return Triple(idx, px, py)
    }

    fun scrollToPage(index: Int) {
        stopFlingLoop()
        val pages = model.pages()
        if (index !in pages.indices || width == 0) return
        if (model.doc.kind == NoteKind.WHITEBOARD) { resetView(); return }
        val rects = model.pageLayoutRects()
        val rect = rects[index]
        val margin = UiUtils.dpF(context, 14f)
        val fitWidth = if (model.globalTwoPageSpread && pages.size > 1) rect.width() * 2f + CanvasDocumentModel.SPREAD_INNER_GAP else rect.width()
        viewport.zoom = ((width - margin * 2f) / fitWidth).coerceIn(0.2f, 4f)
        viewport.panX = UiUtils.dpF(context, 14f) - rect.left * viewport.zoom
        viewport.panY = UiUtils.dpF(context, 14f) - rect.top * viewport.zoom
        onZoomChanged?.invoke(zoomPercent())
        onActivePageChanged?.invoke(index)
        onViewportChanged?.invoke()
        invalidate()
    }

    /** Jumps directly to an exact `(pageX, pageY)` coordinate on [pageIdx] and centers it on screen. */
    fun scrollToPoint(pageIdx: Int, pageX: Float, pageY: Float, selectObjectId: String? = null) {
        stopFlingLoop()
        val pages = model.pages()
        if (pageIdx !in pages.indices || width == 0 || height == 0) return
        val worldX: Float
        val worldY: Float
        if (model.doc.kind == NoteKind.WHITEBOARD) {
            worldX = pageX; worldY = pageY
        } else {
            val rect = model.pageLayoutRects()[pageIdx]
            worldX = rect.left + pageX
            worldY = rect.top + pageY
        }
        viewport.zoom = maxOf(viewport.zoom, 1.35f).coerceIn(0.6f, 3.2f)
        viewport.panX = width * 0.5f - worldX * viewport.zoom
        viewport.panY = height * 0.5f - worldY * viewport.zoom
        if (selectObjectId != null) {
            pages[pageIdx].objects.firstOrNull { it.id == selectObjectId }?.let { obj ->
                model.selectObject(pageIdx, obj)
                onObjectSelectedChanged?.invoke(obj)
            }
        }
        onZoomChanged?.invoke(zoomPercent())
        onActivePageChanged?.invoke(pageIdx)
        onViewportChanged?.invoke()
        invalidate()
    }

    fun resetView() { stopFlingLoop(); fitInitialView(); invalidate() }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        viewport.updateRulerSpan(w, h)
        if (w > 0 && h > 0) {
            if (pendingViewportBookmark != null) {
                applyPendingBookmark()
            } else if (!viewport.ready) {
                viewport.ready = true
                fitInitialView()
            }
        }
    }

    private fun fitInitialView() {
        val first = model.pages().firstOrNull() ?: return
        viewport.fitInitial(
            width, height, first.width, UiUtils.dpF(context, 16f),
            isWhiteboard = model.doc.kind == NoteKind.WHITEBOARD,
            twoPageSpread = model.globalTwoPageSpread,
            rulerHeightPx = UiUtils.dpF(context, 50f)
        )
        onZoomChanged?.invoke(zoomPercent())
        onActivePageChanged?.invoke(currentPageIndex())
        onViewportChanged?.invoke()
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        router.onGenericHover(event)
        if (stylusInputHandler?.onGenericMotionEvent(event) == true) return true
        return super.onGenericMotionEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            stopFlingLoop()
        }
        if (panOnlyMode) {
            return handlePanOnlyTouch(event)
        }
        if (viewport.rulerVisible && handleRulerTouch(event)) {
            cancelFingerLongPress()
            return true
        }

        val stylusIdx = router.findStylusPointerIndex(event)
        if (stylusIdx >= 0) {
            cancelFingerLongPress()
            return handleStylusTouch(event, stylusIdx)
        }
        if (router.shouldRejectFingerTouch(event)) {
            cancelFingerLongPress()
            cancelStroke()
            return true
        }

        trackMultiFingerTap(event)

        lastTouchPointerCount = event.pointerCount
        val hasActiveSelection = model.selectedObjectId != null || model.selectionBounds() != null
        scaleDetector.isQuickScaleEnabled = !hasActiveSelection && !zoomLocked

        // Simultaneous 2-finger zoom + pan
        if (event.pointerCount >= 2) {
            oneFingerQuickScaling = false
            cancelFingerLongPress()
            cancelStroke()
            resetObjDrag()
            resetLassoTransform()
            scaleDetector.onTouchEvent(event)
            val panned = viewport.handlePan(event) {
                onActivePageChanged?.invoke(currentPageIndex())
                onViewportChanged?.invoke()
            }
            if (panned) invalidate()
            return true
        }

        if (event.actionMasked == MotionEvent.ACTION_UP && multiTapMaxPointers >= 2) {
            oneFingerQuickScaling = false
            cancelFingerLongPress()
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

        // Disable one-finger double-tap quick-scale when an object or Lasso selection is active
        if (!hasActiveSelection) {
            scaleDetector.onTouchEvent(event)
        } else {
            oneFingerQuickScaling = false
        }

        if (readingMode) {
            handleHandSingleFinger(event)
            return true
        }

        val wantsHand = activeTool == EditorTool.HAND ||
            (router.stylusSeen && router.settings.fingerPanWhenStylus)

        if (wantsHand) {
            if (oneFingerQuickScaling || scaleDetector.isInProgress) {
                cancelFingerLongPress()
                viewport.resetPan()
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    oneFingerQuickScaling = false
                }
                return true
            }
            if (handleSelectedObjectTouch(event.actionMasked, event.x, event.y, deselectOnOutsideDown = false)) {
                cancelFingerLongPress(); return true
            }
            if (handleLassoTransformTouch(event.actionMasked, event.x, event.y, deselectOnOutsideDown = false)) {
                cancelFingerLongPress(); return true
            }
            cancelStroke()
            handleHandSingleFinger(event)
            return true
        }

        handlePointerTouch(event, 0, activeTool, isStylus = false)
        return true
    }

    private fun handlePanOnlyTouch(event: MotionEvent): Boolean {
        lastTouchPointerCount = event.pointerCount
        scaleDetector.isQuickScaleEnabled = !zoomLocked
        if (event.pointerCount >= 2) {
            panOnlyMultiTouch = true
            panOnlyMoved = true
            oneFingerQuickScaling = false
            scaleDetector.onTouchEvent(event)
            val panned = viewport.handlePan(event) {
                onActivePageChanged?.invoke(currentPageIndex())
                onViewportChanged?.invoke()
            }
            if (panned) invalidate()
            return true
        }
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                panOnlyDownX = event.x
                panOnlyDownY = event.y
                panOnlyDownMs = SystemClock.uptimeMillis()
                panOnlyMoved = false
                panOnlyMultiTouch = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(event.x - panOnlyDownX, event.y - panOnlyDownY) > UiUtils.dpF(context, 10f)) {
                    panOnlyMoved = true
                }
            }
            MotionEvent.ACTION_UP -> {
                val dt = SystemClock.uptimeMillis() - panOnlyDownMs
                val wasTap = !panOnlyMoved && !panOnlyMultiTouch && !oneFingerQuickScaling && !scaleDetector.isInProgress && dt < 360L
                viewport.handlePan(event) {
                    onActivePageChanged?.invoke(currentPageIndex())
                    onViewportChanged?.invoke()
                }
                if (wasTap) {
                    onTapInPanOnlyMode?.invoke()
                }
                oneFingerQuickScaling = false
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                oneFingerQuickScaling = false
                viewport.resetPan()
                return true
            }
        }
        if (!oneFingerQuickScaling && !scaleDetector.isInProgress) {
            val panned = viewport.handlePan(event) {
                onActivePageChanged?.invoke(currentPageIndex())
                onViewportChanged?.invoke()
            }
            if (panned) invalidate()
        }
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

    private fun cancelFingerLongPress() {
        handSingleFingerDown = false
        handler.removeCallbacks(fingerLongPressRunnable)
    }

    private fun handleHandSingleFinger(event: MotionEvent) {
        if (oneFingerQuickScaling || scaleDetector.isInProgress) {
            cancelFingerLongPress()
            viewport.resetPan()
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                oneFingerQuickScaling = false
            }
            return
        }
        if (event.pointerCount != 1) {
            cancelFingerLongPress()
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                handDownX = event.x; handDownY = event.y
                handDownMs = SystemClock.uptimeMillis(); handMoved = false; fingerLongPressFired = false
                handSingleFingerDown = (event.pointerCount == 1 && !scaleDetector.isInProgress)
                handler.removeCallbacks(fingerLongPressRunnable)
                if (!readingMode && handSingleFingerDown) {
                    handler.postDelayed(fingerLongPressRunnable, 560L)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(event.x - handDownX, event.y - handDownY) > UiUtils.dpF(context, 7f)) {
                    handMoved = true
                    cancelFingerLongPress()
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                cancelFingerLongPress()
            }
            MotionEvent.ACTION_UP -> {
                cancelFingerLongPress()
                if (fingerLongPressFired) {
                    fingerLongPressFired = false
                    viewport.handlePan(event) {}
                    return
                }
                if (!handMoved && SystemClock.uptimeMillis() - handDownMs < 400L) {
                    val hadSelectionBeforeTap = model.selectedObjectId != null || model.selectionBounds() != null
                    val handledTap = tryTapSelectOrReveal(event.x, event.y)
                    val hasSelectionAfterTap = model.selectedObjectId != null || model.selectionBounds() != null
                    if (!handledTap && !hadSelectionBeforeTap && !hasSelectionAfterTap && appSettings.doubleTapZoom) {
                        val now = SystemClock.uptimeMillis()
                        if (now - lastSingleTapMs < 300L && hypot(event.x - lastSingleTapX, event.y - lastSingleTapY) < UiUtils.dpF(context, 36f)) {
                            lastSingleTapMs = 0L
                            if (viewport.zoom > 1.35f) {
                                resetView()
                            } else if (!zoomLocked) {
                                viewport.zoomAround(1.85f, event.x, event.y)
                                onZoomChanged?.invoke(zoomPercent())
                                onViewportChanged?.invoke()
                                invalidate()
                            }
                            viewport.handlePan(event) {}
                            return
                        }
                        lastSingleTapMs = now; lastSingleTapX = event.x; lastSingleTapY = event.y
                    }
                }
            }
        }
        if (viewport.handlePan(
                event = event,
                context = context,
                model = model,
                viewWidth = width,
                viewHeight = height,
                allowFling = true,
                onFlingStarted = { startFlingLoop() }
            ) {
                onActivePageChanged?.invoke(currentPageIndex())
                onViewportChanged?.invoke()
            }
        ) invalidate()
    }

    private fun triggerFingerLongPress() {
        if (!handSingleFingerDown || readingMode || handMoved || scaleDetector.isInProgress || multiTapMaxPointers > 1) return
        val wx = (handDownX - viewport.panX) / viewport.zoom
        val wy = (handDownY - viewport.panY) / viewport.zoom
        val pIdx = model.hitTestPage(wx, wy)
        if (pIdx < 0) return
        val pt = toPagePoint(wx, wy, 1f, pIdx)
        handSingleFingerDown = false
        fingerLongPressFired = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onFingerLongPressCanvas?.invoke(pIdx, pt.x, pt.y, handDownX, handDownY)
    }

    private fun handleRulerTouch(event: MotionEvent): Boolean {
        val isStylus = event.pointerCount > 0 &&
            (event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS || event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (viewport.hitTestRulerPinHandle(event.x, event.y)) {
                    val pinned = viewport.toggleRulerPinned()
                    android.widget.Toast.makeText(
                        context,
                        context.getString(if (pinned) R.string.ruler_pinned_toast else R.string.ruler_unpinned_toast),
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                    invalidate()
                    return true
                }
                if (viewport.hitTestRulerRotateHandle(event.x, event.y)) {
                    val (rcx, rcy) = viewport.effectiveRulerCenter()
                    rulerMode = RulerMode.ROTATE_HANDLE
                    rulerStartAngle = viewport.rulerAngleDeg
                    rulerStartTouchAngle = Math.toDegrees(atan2((event.y - rcy).toDouble(), (event.x - rcx).toDouble())).toFloat()
                    return true
                }
                val bodyHit = if (isStylus) {
                    val (_, ly) = viewport.screenToRulerLocal(event.x, event.y)
                    abs(ly) <= viewport.rulerThickness * 0.5f - 2f
                } else {
                    viewport.hitTestRulerBody(event.x, event.y)
                }
                if (bodyHit) {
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
                    viewport.moveRulerByScreenDelta(event.x - rulerLastX, event.y - rulerLastY, width, height)
                    rulerLastX = event.x; rulerLastY = event.y
                    invalidate(); return true
                }
                RulerMode.ROTATE_HANDLE -> {
                    val (rcx, rcy) = viewport.effectiveRulerCenter()
                    val cur = Math.toDegrees(atan2((event.y - rcy).toDouble(), (event.x - rcx).toDouble())).toFloat()
                    viewport.rulerAngleDeg = viewport.snapRulerAngle(rulerStartAngle + (cur - rulerStartTouchAngle))
                    invalidate(); return true
                }
                RulerMode.TWO_FINGER -> if (event.pointerCount >= 2) {
                    val midX = (event.getX(0) + event.getX(1)) * 0.5f
                    val midY = (event.getY(0) + event.getY(1)) * 0.5f
                    viewport.moveRulerByScreenDelta(midX - rulerLastX, midY - rulerLastY, width, height)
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
        if (readingMode) {
            handleHandSingleFinger(event)
            router.clearStylusPointerIfEnded(event)
            return true
        }
        stylusInputHandler?.onStylusTouchEvent(event)
        val effTool = if (holdToEraseActive) EditorTool.ERASER else router.resolveStylusTool(event, stylusIdx, activeTool) { undo() }
        if (effTool == EditorTool.HAND) {
            cancelStroke()
            if (viewport.handlePan(event) {
                    onActivePageChanged?.invoke(currentPageIndex())
                    onViewportChanged?.invoke()
                }
            ) invalidate()
            router.clearStylusPointerIfEnded(event)
            return true
        }
        handlePointerTouch(event, stylusIdx, effTool, isStylus = true)
        router.clearStylusPointerIfEnded(event)
        return true
    }

    private fun handlePointerTouch(event: MotionEvent, pIdx: Int, effTool: EditorTool, isStylus: Boolean) {
        val rawSx = event.getX(pIdx)
        val rawSy = event.getY(pIdx)
        val action = event.actionMasked

        // Only allow active selection handles to hijack touch if we are NOT actively using a brush/eraser/laser
        val allowObjectHandles = !isBrushTool(effTool) && effTool != EditorTool.ERASER && effTool != EditorTool.LASER
        if (allowObjectHandles && handleSelectedObjectTouch(action, rawSx, rawSy, deselectOnOutsideDown = true)) return
        if (allowObjectHandles && handleLassoTransformTouch(action, rawSx, rawSy, deselectOnOutsideDown = true)) return

        // Strict ruler guard: never start drawing underneath the ruler body, and lock to the starting side!
        if ((action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) &&
            (pIdx == event.actionIndex || action == MotionEvent.ACTION_DOWN)
        ) {
            if (viewport.rulerVisible && isBrushTool(effTool)) {
                if (viewport.isInsideRulerBody(rawSx, rawSy)) {
                    rulerLockSide = 0
                    return
                }
                rulerLockSide = viewport.rulerSideForPoint(rawSx, rawSy)
            } else {
                rulerLockSide = 0
            }
        }

        val (sx, sy) = snapToRulerIfBrush(rawSx, rawSy, effTool)
        val pressure = event.getPressure(pIdx)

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

                if (effTool != EditorTool.LASER && model.isActiveLayerLocked(activePageIdx)) {
                    Toast.makeText(context, context.getString(R.string.active_layer_locked), Toast.LENGTH_SHORT).show()
                    activePageIdx = -1
                    return
                }

                if (effTool == EditorTool.TEXT) {
                    val pt = toPagePoint(wx, wy, 1f, activePageIdx)
                    val hitObj = model.hitTestObject(activePageIdx, pt)
                    val editable = hitObj?.takeIf { it.kind == PageItemKind.TEXT || it.kind == PageItemKind.STICKY_NOTE }
                    onRequestInlineText?.invoke(activePageIdx, pt.x, pt.y, editable)
                    activePageIdx = -1
                    invalidate()
                    return
                }

                activeGestureTool = effTool
                shapeSnapped = false
                snappedShape = null
                gestureDownScreenX = rawSx; gestureDownScreenY = rawSy; gestureMaxMovePx = 0f
                lastMotionX = sx; lastMotionY = sy

                val pt = toPagePoint(wx, wy, pressure, activePageIdx)
                holdSpotPagePt = pt
                onActivePageChanged?.invoke(activePageIdx)

                when (effTool) {
                    EditorTool.ERASER -> {
                        val size = currentPreset.width
                        eraserRadiusWorld = (size * 1.8f).coerceIn(3f, 120f)
                        eraserCursor = pt
                        liveEraseMaskPts.clear()
                        if (currentPreset.eraserPrecision) {
                            liveEraseMaskPts.add(pt)
                        } else {
                            model.beginLiveErase(activePageIdx)
                            model.applyLiveErase(
                                activePageIdx, listOf(pt), eraserRadiusWorld,
                                precision = false,
                                highlightOnly = currentPreset.eraserHighlightOnly,
                                tapeOnly = currentPreset.eraserTapeOnly,
                                shapesOnly = currentPreset.eraserShapesOnly
                            )
                        }
                    }
                    EditorTool.LASER -> {
                        if (laserPageIdx != activePageIdx) {
                            laserStrokes.clear()
                            laserPageIdx = activePageIdx
                        }
                        // Putting the pen down resets any in-progress fade back to 100% brightness!
                        laserPenDown = true
                        if (!currentPreset.laserTail) {
                            laserStrokes.clear()
                        }
                        laserStrokes.add(LaserStroke(mutableListOf(pt), currentPreset.color, currentPreset.width))
                    }
                    EditorTool.SHAPE -> {
                        shapeStartPt = pt
                        shapePreviewObj = null
                    }
                    else -> {
                        current.clear()
                        current.add(pt)
                        scheduleShapeCheck(effTool)
                        // Hold STYLUS still in the same spot -> temporarily switch to latest used Eraser (when enabled in Writing settings!)
                        handler.removeCallbacks(holdToEraseRunnable)
                        if (isStylus && appSettings.holdSpotForEraser && isBrushTool(effTool)) {
                            handler.postDelayed(holdToEraseRunnable, 520L)
                        }
                    }
                }
            }

            MotionEvent.ACTION_MOVE -> if (activePageIdx >= 0) {
                activeGestureTool = effTool
                gestureMaxMovePx = maxOf(gestureMaxMovePx, hypot(rawSx - gestureDownScreenX, rawSy - gestureDownScreenY))
                if (!holdToEraseActive && gestureMaxMovePx > UiUtils.dpF(context, 12f)) {
                    handler.removeCallbacks(holdToEraseRunnable)
                }

                when (effTool) {
                    EditorTool.ERASER -> {
                        val prevCursor = eraserCursor
                        val pt = toPagePoint((rawSx - viewport.panX) / viewport.zoom, (rawSy - viewport.panY) / viewport.zoom, 1f, activePageIdx)
                        eraserCursor = pt
                        if (currentPreset.eraserPrecision) {
                            fun addMaskPt(p: Point) {
                                val prev = liveEraseMaskPts.lastOrNull()
                                if (prev == null) {
                                    liveEraseMaskPts.add(p)
                                } else {
                                    val dx = p.x - prev.x; val dy = p.y - prev.y
                                    if (dx * dx + dy * dy >= 6.25f) liveEraseMaskPts.add(p)
                                }
                            }
                            for (i in 0 until event.historySize) {
                                val hwx = (event.getHistoricalX(pIdx, i) - viewport.panX) / viewport.zoom
                                val hwy = (event.getHistoricalY(pIdx, i) - viewport.panY) / viewport.zoom
                                addMaskPt(toPagePoint(hwx, hwy, 1f, activePageIdx))
                            }
                            addMaskPt(pt)
                        } else {
                            // Fast lag-free full-stroke / shape erase: test only the clean segment [prevCursor -> pt]
                            val seg = if (prevCursor != null && hypot(pt.x - prevCursor.x, pt.y - prevCursor.y) > 0.5f) {
                                listOf(prevCursor, pt)
                            } else {
                                listOf(pt)
                            }
                            model.applyLiveErase(
                                activePageIdx, seg, eraserRadiusWorld,
                                precision = false,
                                highlightOnly = currentPreset.eraserHighlightOnly,
                                tapeOnly = currentPreset.eraserTapeOnly,
                                shapesOnly = currentPreset.eraserShapesOnly
                            )
                        }
                    }
                    EditorTool.LASER -> {
                        val activeList = laserStrokes.lastOrNull()?.points
                            ?: mutableListOf<Point>().also { laserStrokes.add(LaserStroke(it, currentPreset.color, currentPreset.width)) }
                        if (!currentPreset.laserTail) {
                            activeList.clear()
                            activeList.add(toPagePoint((rawSx - viewport.panX) / viewport.zoom, (rawSy - viewport.panY) / viewport.zoom, 1f, activePageIdx))
                        } else {
                            for (i in 0 until event.historySize) {
                                val hwx = (event.getHistoricalX(pIdx, i) - viewport.panX) / viewport.zoom
                                val hwy = (event.getHistoricalY(pIdx, i) - viewport.panY) / viewport.zoom
                                activeList.add(toPagePoint(hwx, hwy, 1f, activePageIdx))
                            }
                            activeList.add(toPagePoint((rawSx - viewport.panX) / viewport.zoom, (rawSy - viewport.panY) / viewport.zoom, 1f, activePageIdx))
                        }
                    }
                    EditorTool.SHAPE -> {
                        val start = shapeStartPt
                        if (start != null) {
                            val curPt = toPagePoint((rawSx - viewport.panX) / viewport.zoom, (rawSy - viewport.panY) / viewport.zoom, 1f, activePageIdx)
                            shapePreviewObj = buildShapePreviewObject(start, curPt, activePageIdx)
                        }
                    }
                    else -> if (current.isNotEmpty()) {
                        val rawPt = toPagePoint((sx - viewport.panX) / viewport.zoom, (sy - viewport.panY) / viewport.zoom, pressure, activePageIdx)
                        if (shapeSnapped && snappedShape != null) {
                            val shape = snappedShape!!
                            if (shape.kind == ShapeKind.LINE) {
                                current.clear()
                                current.addAll(ShapeRecognizer.rebuildLine(shape.anchorStart, rawPt, shape.anchorStart.pressure))
                            } else {
                                val curDist = hypot(rawPt.x - shape.center.x, rawPt.y - shape.center.y)
                                val scale = (curDist / shapeSnapInitialDist).coerceIn(0.20f, 5.5f)
                                current.clear()
                                current.addAll(ShapeRecognizer.scaleShape(shape, scale))
                            }
                        } else {
                            val forceTwoPoint = (effTool == EditorTool.LASSO && currentPreset.lassoBoxMode) ||
                                (effTool == EditorTool.TAPE && currentPreset.tapeDrawMode != TapeDrawMode.DRAW) ||
                                (isBrushTool(effTool) && effTool != EditorTool.TAPE && currentPreset.straightLine)
                            if (forceTwoPoint) {
                                val first = current.first()
                                current.clear()
                                current.add(first)
                                current.add(rawPt)
                            } else {
                                val smoothLvl = if (isBrushTool(effTool) && effTool != EditorTool.TAPE) currentPreset.smoothing else 0
                                val minDistSq = if (effTool == EditorTool.LASSO) {
                                    val d = (3.0f / viewport.zoom.coerceAtLeast(0.5f)).coerceIn(0.4f, 4.0f)
                                    d * d
                                } else {
                                    val brushStep = (currentPreset.width * 0.14f).coerceIn(0.06f, 1.2f)
                                    val zoomStep = (0.75f / viewport.zoom.coerceAtLeast(0.5f)).coerceIn(0.05f, 1.2f)
                                    val d = minOf(brushStep, zoomStep).coerceAtLeast(0.05f)
                                    d * d
                                }
                                fun appendIfMoved(candidate: Point) {
                                    val prev = current.last()
                                    val dx = candidate.x - prev.x
                                    val dy = candidate.y - prev.y
                                    if (dx * dx + dy * dy >= minDistSq) {
                                        current.add(if (smoothLvl > 0) StrokeSmoother.smoothLivePoint(prev, candidate, smoothLvl) else candidate)
                                    }
                                }
                                for (i in 0 until event.historySize) {
                                    val (hsx, hsy) = snapToRulerIfBrush(event.getHistoricalX(pIdx, i), event.getHistoricalY(pIdx, i), effTool)
                                    val hwx = (hsx - viewport.panX) / viewport.zoom
                                    val hwy = (hsy - viewport.panY) / viewport.zoom
                                    appendIfMoved(toPagePoint(hwx, hwy, event.getHistoricalPressure(pIdx, i), activePageIdx))
                                }
                                appendIfMoved(rawPt)
                            }
                            if (hypot(sx - lastMotionX, sy - lastMotionY) > 6f) {
                                lastMotionX = sx; lastMotionY = sy
                                scheduleShapeCheck(effTool)
                            }
                        }
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> if (pIdx == event.actionIndex || action == MotionEvent.ACTION_UP) {
                handler.removeCallbacks(shapeHoldRunnable)
                handler.removeCallbacks(holdToEraseRunnable)
                if (activePageIdx >= 0) {
                    finishGesture(activePageIdx, activeGestureTool, rawSx, rawSy)
                    cancelStroke()
                }
                restorePreHoldToolIfNeeded()
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(shapeHoldRunnable)
                handler.removeCallbacks(holdToEraseRunnable)
                if (activeGestureTool == EditorTool.ERASER) model.finishLiveErase()
                if (activeGestureTool == EditorTool.LASER) {
                    laserPenDown = false
                    laserLiftMs = SystemClock.uptimeMillis()
                    postInvalidateOnAnimation()
                }
                cancelStroke()
                restorePreHoldToolIfNeeded()
            }
        }
        invalidate()
    }

    private fun hitTestEightHandle(r: RectF, pt: Point, rotationDeg: Float = 0f, includeRotate: Boolean = true): TransformHandle {
        val localPt = if (abs(rotationDeg) > 0.05f) {
            LassoSelector.rotatePoint(pt, r.centerX(), r.centerY(), -rotationDeg)
        } else pt
        val tol = (34f / viewport.zoom).coerceIn(18f, 64f)
        if (includeRotate) {
            val offset = viewport.rotateHandleOffsetWorld()
            val knobTol = minOf(tol * 1.10f, offset * 0.68f)
            val moveCy = r.top - offset
            if (hypot(localPt.x - r.centerX(), localPt.y - moveCy) <= knobTol) {
                return TransformHandle.MOVE
            }
            val rotCy = r.bottom + offset
            if (hypot(localPt.x - r.centerX(), localPt.y - rotCy) <= knobTol) {
                return TransformHandle.ROTATE
            }
        }
        return when {
            hypot(localPt.x - r.left, localPt.y - r.top) <= tol -> TransformHandle.TL
            hypot(localPt.x - r.right, localPt.y - r.top) <= tol -> TransformHandle.TR
            hypot(localPt.x - r.left, localPt.y - r.bottom) <= tol -> TransformHandle.BL
            hypot(localPt.x - r.right, localPt.y - r.bottom) <= tol -> TransformHandle.BR
            hypot(localPt.x - r.centerX(), localPt.y - r.top) <= tol -> TransformHandle.TOP
            hypot(localPt.x - r.centerX(), localPt.y - r.bottom) <= tol -> TransformHandle.BOTTOM
            hypot(localPt.x - r.left, localPt.y - r.centerY()) <= tol -> TransformHandle.LEFT
            hypot(localPt.x - r.right, localPt.y - r.centerY()) <= tol -> TransformHandle.RIGHT
            localPt.x in (r.left - 8f)..(r.right + 8f) && localPt.y in (r.top - 8f)..(r.bottom + 8f) -> TransformHandle.MOVE
            else -> TransformHandle.NONE
        }
    }

    private fun computeEightHandleRect(handle: TransformHandle, o: RectF, dx: Float, dy: Float): RectF {
        val ow = o.width().coerceAtLeast(1f)
        val oh = o.height().coerceAtLeast(1f)
        val minW = 48f; val minH = 36f
        val minScale = maxOf(minW / ow, minH / oh)
        return when (handle) {
            TransformHandle.MOVE -> RectF(o.left + dx, o.top + dy, o.right + dx, o.bottom + dy)
            TransformHandle.BR -> {
                val rawW = (ow + dx).coerceAtLeast(minW)
                val rawH = (oh + dy).coerceAtLeast(minH)
                val scale = maxOf(rawW / ow, rawH / oh).coerceAtLeast(minScale)
                RectF(o.left, o.top, o.left + ow * scale, o.top + oh * scale)
            }
            TransformHandle.TL -> {
                val rawW = (ow - dx).coerceAtLeast(minW)
                val rawH = (oh - dy).coerceAtLeast(minH)
                val scale = maxOf(rawW / ow, rawH / oh).coerceAtLeast(minScale)
                val nw = ow * scale; val nh = oh * scale
                RectF(o.right - nw, o.bottom - nh, o.right, o.bottom)
            }
            TransformHandle.TR -> {
                val rawW = (ow + dx).coerceAtLeast(minW)
                val rawH = (oh - dy).coerceAtLeast(minH)
                val scale = maxOf(rawW / ow, rawH / oh).coerceAtLeast(minScale)
                val nw = ow * scale; val nh = oh * scale
                RectF(o.left, o.bottom - nh, o.left + nw, o.bottom)
            }
            TransformHandle.BL -> {
                val rawW = (ow - dx).coerceAtLeast(minW)
                val rawH = (oh + dy).coerceAtLeast(minH)
                val scale = maxOf(rawW / ow, rawH / oh).coerceAtLeast(minScale)
                val nw = ow * scale; val nh = oh * scale
                RectF(o.right - nw, o.top, o.right, o.top + nh)
            }
            TransformHandle.LEFT -> RectF((o.left + dx).coerceAtMost(o.right - minW), o.top, o.right, o.bottom)
            TransformHandle.RIGHT -> RectF(o.left, o.top, (o.right + dx).coerceAtLeast(o.left + minW), o.bottom)
            TransformHandle.TOP -> RectF(o.left, (o.top + dy).coerceAtMost(o.bottom - minH), o.right, o.bottom)
            TransformHandle.BOTTOM -> RectF(o.left, o.top, o.right, (o.bottom + dy).coerceAtLeast(o.top + minH))
            TransformHandle.ROTATE, TransformHandle.NONE -> RectF(o)
        }
    }

    /**
     * Handles moving, rotating, OR resizing any selected object via all 8 handles + rotate knob:
     * - 4 corners (`TL`, `TR`, `BL`, `BR`): maintains aspect ratio while anchoring opposite corner.
     * - 4 sides (`TOP`, `BOTTOM`, `LEFT`, `RIGHT`): stretches independently along that axis.
     * - `ROTATE`: rotates smoothly around center with gentle cardinal/45° snapping.
     */
    private fun handleSelectedObjectTouch(action: Int, sx: Float, sy: Float, deselectOnOutsideDown: Boolean): Boolean {
        val obj = model.selectedObject() ?: return false
        val pageIdx = model.selectedObjectPageIdx
        if (pageIdx !in model.pages().indices) return false
        val wx = (sx - viewport.panX) / viewport.zoom
        val wy = (sy - viewport.panY) / viewport.zoom
        val pt = toPagePoint(wx, wy, 1f, pageIdx)

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                val r = RectF(obj.x, obj.y, obj.x + obj.effectiveWidth(), obj.y + obj.effectiveHeight())
                val hit = if (obj.collapsed) {
                    val localPt = if (abs(obj.rotation) > 0.05f) LassoSelector.rotatePoint(pt, r.centerX(), r.centerY(), -obj.rotation) else pt
                    if (localPt.x in (r.left - 10f)..(r.right + 10f) && localPt.y in (r.top - 10f)..(r.bottom + 10f)) TransformHandle.MOVE else TransformHandle.NONE
                } else {
                    hitTestEightHandle(r, pt, rotationDeg = obj.rotation, includeRotate = true)
                }
                if (hit != TransformHandle.NONE) {
                    objHandle = hit
                    objOrigRect.set(r)
                    objOrigRotation = obj.rotation
                    objPreviewRect = RectF(r)
                    objPreviewRotationDeg = if (hit == TransformHandle.ROTATE) obj.rotation else null
                    objDragStartX = pt.x; objDragStartY = pt.y
                    dragScreenX = sx; dragScreenY = sy
                    if (hit == TransformHandle.MOVE) startEdgeAutoPan()
                    if (hit == TransformHandle.ROTATE) {
                        objRotateStartTouchAngle = Math.toDegrees(atan2((pt.y - r.centerY()).toDouble(), (pt.x - r.centerX()).toDouble())).toFloat()
                    }
                    return true
                }
                if (deselectOnOutsideDown) clearObjectSelection()
                return false
            }

            MotionEvent.ACTION_MOVE -> if (objHandle != TransformHandle.NONE) {
                dragScreenX = sx; dragScreenY = sy
                when (objHandle) {
                    TransformHandle.ROTATE -> {
                        val curAngle = Math.toDegrees(atan2((pt.y - objOrigRect.centerY()).toDouble(), (pt.x - objOrigRect.centerX()).toDouble())).toFloat()
                        objPreviewRotationDeg = viewport.snapRulerAngle(objOrigRotation + (curAngle - objRotateStartTouchAngle))
                    }
                    TransformHandle.MOVE -> {
                        objPreviewRect = computeEightHandleRect(TransformHandle.MOVE, objOrigRect, pt.x - objDragStartX, pt.y - objDragStartY)
                    }
                    else -> {
                        if (abs(objOrigRotation) > 0.05f) {
                            val localPt = LassoSelector.rotatePoint(pt, objOrigRect.centerX(), objOrigRect.centerY(), -objOrigRotation)
                            val localStart = LassoSelector.rotatePoint(Point(objDragStartX, objDragStartY), objOrigRect.centerX(), objOrigRect.centerY(), -objOrigRotation)
                            val localRect = computeEightHandleRect(objHandle, objOrigRect, localPt.x - localStart.x, localPt.y - localStart.y)
                            val worldCenter = LassoSelector.rotatePoint(
                                Point(localRect.centerX(), localRect.centerY()),
                                objOrigRect.centerX(), objOrigRect.centerY(),
                                objOrigRotation
                            )
                            val hw = localRect.width() * 0.5f; val hh = localRect.height() * 0.5f
                            objPreviewRect = RectF(worldCenter.x - hw, worldCenter.y - hh, worldCenter.x + hw, worldCenter.y + hh)
                        } else {
                            objPreviewRect = computeEightHandleRect(objHandle, objOrigRect, pt.x - objDragStartX, pt.y - objDragStartY)
                        }
                    }
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (objHandle != TransformHandle.NONE) {
                val mode = objHandle
                val finalRect = objPreviewRect
                val finalRot = objPreviewRotationDeg
                val moved = finalRect != null && (
                    abs(finalRect.left - objOrigRect.left) > 2f ||
                        abs(finalRect.top - objOrigRect.top) > 2f ||
                        abs(finalRect.width() - objOrigRect.width()) > 2f ||
                        abs(finalRect.height() - objOrigRect.height()) > 2f
                    )
                val rotated = finalRot != null && abs(finalRot - objOrigRotation) > 0.25f
                resetObjDrag()
                if (rotated && finalRot != null) {
                    model.transformSelectedObject(obj.x, obj.y, obj.width, obj.height, newRotation = finalRot)
                    onHistoryChanged?.invoke(); onDocChanged?.invoke()
                } else if (moved && finalRect != null) {
                    val finalW = if (obj.collapsed) obj.width else finalRect.width()
                    val finalH = if (obj.collapsed) obj.height else finalRect.height()
                    if (mode == TransformHandle.MOVE && model.doc.kind == NoteKind.NOTEBOOK) {
                        val rects = model.pageLayoutRects()
                        val origPR = rects[pageIdx]
                        val dropWorldCx = origPR.left + finalRect.centerX()
                        val dropWorldCy = origPR.top + finalRect.centerY()
                        val dstIdx = model.hitTestPage(dropWorldCx, dropWorldCy)
                        if (dstIdx >= 0 && dstIdx != pageIdx) {
                            val dstPR = rects[dstIdx]
                            val movedPage = model.moveSelectedObjectToPage(
                                targetPageIdx = dstIdx,
                                newX = finalRect.left + origPR.left - dstPR.left,
                                newY = finalRect.top + origPR.top - dstPR.top,
                                newWidth = finalW,
                                newHeight = finalH
                            )
                            if (movedPage) {
                                onActivePageChanged?.invoke(dstIdx)
                                onHistoryChanged?.invoke(); onDocChanged?.invoke()
                            } else {
                                Toast.makeText(context, context.getString(R.string.active_layer_locked), Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            if (model.transformSelectedObject(finalRect.left, finalRect.top, finalW, finalH)) {
                                onHistoryChanged?.invoke(); onDocChanged?.invoke()
                            }
                        }
                    } else {
                        if (model.transformSelectedObject(finalRect.left, finalRect.top, finalW, finalH)) {
                            onHistoryChanged?.invoke(); onDocChanged?.invoke()
                        }
                    }
                } else if (mode == TransformHandle.MOVE) {
                    when {
                        obj.kind == PageItemKind.LINK -> onOpenLink?.invoke(obj)
                        obj.kind == PageItemKind.STICKY_NOTE && obj.collapsed -> toggleSelectedObjectCollapsed()
                        obj.kind == PageItemKind.TEXT || obj.kind == PageItemKind.STICKY_NOTE -> onRequestInlineText?.invoke(pageIdx, obj.x, obj.y, obj)
                        obj.kind == PageItemKind.LATEX -> onRequestEditLatex?.invoke(pageIdx, obj)
                    }
                }
                invalidate()
                return true
            }
        }
        return false
    }

    private fun startEdgeAutoPan() {
        if (!edgeAutoPanRunning) {
            edgeAutoPanRunning = true
            postOnAnimation(edgeAutoPanRunnable)
        }
    }

    private fun stopEdgeAutoPan() {
        edgeAutoPanRunning = false
        removeCallbacks(edgeAutoPanRunnable)
    }

    private fun resetObjDrag() {
        objHandle = TransformHandle.NONE
        objPreviewRect = null
        objPreviewRotationDeg = null
        if (lassoHandle != TransformHandle.MOVE) stopEdgeAutoPan()
    }

    private fun resetLassoTransform() {
        lassoHandle = TransformHandle.NONE
        lassoOrigBounds = null
        lassoPreviewRect = null
        lassoPreviewRotationDeg = 0f
        if (objHandle != TransformHandle.MOVE) stopEdgeAutoPan()
    }

    /** Handles moving, rotating, 4-corner aspect-locked scaling, and 4-side stretching for Lasso selections (both stylus & finger). */
    private fun handleLassoTransformTouch(action: Int, sx: Float, sy: Float, deselectOnOutsideDown: Boolean): Boolean {
        val bounds = lassoOrigBounds ?: model.selectionBounds() ?: return false
        val pageIdx = model.lassoPageIdx
        if (pageIdx !in model.pages().indices) return false
        val wx = (sx - viewport.panX) / viewport.zoom
        val wy = (sy - viewport.panY) / viewport.zoom
        val pt = toPagePoint(wx, wy, 1f, pageIdx)

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                val hit = hitTestEightHandle(bounds, pt, rotationDeg = 0f, includeRotate = true)
                if (hit != TransformHandle.NONE) {
                    lassoHandle = hit
                    lassoOrigBounds = RectF(bounds)
                    lassoPreviewRect = RectF(bounds)
                    lassoPreviewRotationDeg = 0f
                    lassoDragStartX = pt.x; lassoDragStartY = pt.y
                    dragScreenX = sx; dragScreenY = sy
                    if (hit == TransformHandle.MOVE) startEdgeAutoPan()
                    if (hit == TransformHandle.ROTATE) {
                        lassoRotateStartTouchAngle = Math.toDegrees(atan2((pt.y - bounds.centerY()).toDouble(), (pt.x - bounds.centerX()).toDouble())).toFloat()
                    }
                    return true
                }
                if (deselectOnOutsideDown) clearLassoSelection()
                return false
            }
            MotionEvent.ACTION_MOVE -> if (lassoHandle != TransformHandle.NONE) {
                dragScreenX = sx; dragScreenY = sy
                val orig = lassoOrigBounds ?: return false
                if (lassoHandle == TransformHandle.ROTATE) {
                    val curAngle = Math.toDegrees(atan2((pt.y - orig.centerY()).toDouble(), (pt.x - orig.centerX()).toDouble())).toFloat()
                    lassoPreviewRotationDeg = viewport.snapRulerAngle(curAngle - lassoRotateStartTouchAngle)
                } else {
                    lassoPreviewRect = computeEightHandleRect(lassoHandle, orig, pt.x - lassoDragStartX, pt.y - lassoDragStartY)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (lassoHandle != TransformHandle.NONE) {
                val orig = lassoOrigBounds
                val finalRect = lassoPreviewRect
                val finalRot = lassoPreviewRotationDeg
                val mode = lassoHandle
                resetLassoTransform()
                if (orig != null && mode == TransformHandle.ROTATE) {
                    if (abs(finalRot) > 0.25f) {
                        model.rotateSelection(orig.centerX(), orig.centerY(), finalRot)
                        onHistoryChanged?.invoke(); onDocChanged?.invoke()
                    }
                } else if (orig != null && finalRect != null) {
                    val changed = abs(finalRect.left - orig.left) > 2f ||
                        abs(finalRect.top - orig.top) > 2f ||
                        abs(finalRect.width() - orig.width()) > 2f ||
                        abs(finalRect.height() - orig.height()) > 2f
                    if (changed) {
                        if (mode == TransformHandle.MOVE) {
                            val dx = finalRect.left - orig.left
                            val dy = finalRect.top - orig.top
                            if (model.doc.kind == NoteKind.NOTEBOOK) {
                                val rects = model.pageLayoutRects()
                                val origPR = rects[pageIdx]
                                val dstIdx = model.hitTestPage(origPR.left + finalRect.centerX(), origPR.top + finalRect.centerY())
                                if (dstIdx >= 0 && dstIdx != pageIdx) {
                                    val dstPR = rects[dstIdx]
                                    if (model.moveSelectionToPage(dstIdx, dx + origPR.left - dstPR.left, dy + origPR.top - dstPR.top)) {
                                        onActivePageChanged?.invoke(dstIdx)
                                        onHistoryChanged?.invoke(); onDocChanged?.invoke()
                                    } else {
                                        Toast.makeText(context, context.getString(R.string.active_layer_locked), Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    if (model.moveSelection(dx, dy)) {
                                        onHistoryChanged?.invoke(); onDocChanged?.invoke()
                                    }
                                }
                            } else {
                                if (model.moveSelection(dx, dy)) {
                                    onHistoryChanged?.invoke(); onDocChanged?.invoke()
                                }
                            }
                        } else {
                            if (model.transformSelection(orig, finalRect)) {
                                onHistoryChanged?.invoke(); onDocChanged?.invoke()
                            }
                        }
                    }
                }
                invalidate()
                return true
            }
        }
        return false
    }

    private fun tryTapSelectOrReveal(sx: Float, sy: Float): Boolean {
        val hadSelection = model.selectedObjectId != null || model.selectionBounds() != null
        val wx = (sx - viewport.panX) / viewport.zoom
        val wy = (sy - viewport.panY) / viewport.zoom
        val pIdx = model.hitTestPage(wx, wy)
        if (pIdx < 0) {
            if (hadSelection) {
                clearObjectSelection()
                clearLassoSelection()
                return true
            }
            return false
        }
        val pt = toPagePoint(wx, wy, 1f, pIdx)

        if (model.toggleTapeAt(pIdx, pt)) {
            onHistoryChanged?.invoke(); onDocChanged?.invoke(); invalidate()
            return true
        }
        val hit = model.hitTestObject(pIdx, pt)
        if (hit != null) {
            if (readingMode) {
                if (hit.kind == PageItemKind.LINK) onOpenLink?.invoke(hit)
                return true
            }
            clearLassoSelection()
            model.selectObject(pIdx, hit)
            onObjectSelectedChanged?.invoke(hit)
            invalidate()
            return true
        }
        if (hadSelection) {
            clearObjectSelection()
            clearLassoSelection()
            return true
        }
        return false
    }

    private fun finishGesture(pageIdx: Int, tool: EditorTool, upScreenX: Float, upScreenY: Float) {
        if (tool == EditorTool.ERASER) {
            eraserCursor = null
            val changed = if (currentPreset.eraserPrecision) {
                val pts = liveEraseMaskPts.toList()
                liveEraseMaskPts.clear()
                model.commitPrecisionEraseMask(
                    pageIdx = pageIdx,
                    points = pts,
                    diameter = eraserRadiusWorld * 2f,
                    highlightOnly = currentPreset.eraserHighlightOnly,
                    tapeOnly = currentPreset.eraserTapeOnly,
                    shapesOnly = currentPreset.eraserShapesOnly
                )
            } else {
                model.finishLiveErase()
            }
            if (changed) {
                onHistoryChanged?.invoke(); onDocChanged?.invoke()
            }
            if (currentPreset.eraserAutoDeselect && activeTool == EditorTool.ERASER && !holdToEraseActive) {
                applyPreset(previousDrawPreset)
                onPresetAutoChanged?.invoke(previousDrawPreset)
            }
            return
        }
        if (tool == EditorTool.LASER) {
            // Start fading smoothly ONLY once the pen is lifted!
            laserPenDown = false
            laserLiftMs = SystemClock.uptimeMillis()
            postInvalidateOnAnimation()
            return
        }

        if (tool == EditorTool.SHAPE) {
            val preview = shapePreviewObj
            shapeStartPt = null
            shapePreviewObj = null
            if (gestureMaxMovePx < UiUtils.dpF(context, 10f)) {
                val wx = (upScreenX - viewport.panX) / viewport.zoom
                val wy = (upScreenY - viewport.panY) / viewport.zoom
                val pt = toPagePoint(wx, wy, 1f, pageIdx)
                val hit = model.hitTestObject(pageIdx, pt)
                if (hit != null && hit.kind == PageItemKind.SHAPE) {
                    clearLassoSelection()
                    model.selectObject(pageIdx, hit)
                    onObjectSelectedChanged?.invoke(hit)
                } else {
                    clearObjectSelection()
                }
                invalidate()
            } else if (preview != null && preview.width >= 16f && preview.height >= 16f) {
                insertObjectOnPage(pageIdx, preview)
            }
            return
        }

        // Tool-scoped selection: drawing with a brush (pen/pencil/highlighter/tape) NEVER selects
        // images/objects underneath; only Hand/Finger, Lasso, or the matching object tool selects objects!
        if (gestureMaxMovePx < UiUtils.dpF(context, 10f)) {
            if (tool == EditorTool.LASSO) {
                if (tryTapSelectOrReveal(upScreenX, upScreenY)) return
            } else if (tool == EditorTool.TAPE) {
                val wx = (upScreenX - viewport.panX) / viewport.zoom
                val wy = (upScreenY - viewport.panY) / viewport.zoom
                val pt = toPagePoint(wx, wy, 1f, pageIdx)
                if (model.toggleTapeAt(pageIdx, pt)) {
                    onHistoryChanged?.invoke(); onDocChanged?.invoke(); invalidate()
                    return
                }
            }
        }

        val pts = current.toList()
        if (pts.isEmpty()) return
        when (tool) {
            EditorTool.LASSO -> {
                val found = if (currentPreset.lassoBoxMode && pts.size >= 2) {
                    val a = pts.first(); val b = pts.last()
                    model.selectByBox(
                        pageIdx, RectF(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y)),
                        selectInk = currentPreset.lassoSelectInk,
                        selectHighlighter = currentPreset.lassoSelectHighlighter,
                        selectTape = currentPreset.lassoSelectTape,
                        selectObjects = currentPreset.lassoSelectObjects
                    )
                } else {
                    model.selectByLasso(
                        pageIdx, pts,
                        selectInk = currentPreset.lassoSelectInk,
                        selectHighlighter = currentPreset.lassoSelectHighlighter,
                        selectTape = currentPreset.lassoSelectTape,
                        selectObjects = currentPreset.lassoSelectObjects
                    )
                }
                onLassoStateChanged?.invoke(found)
            }
            else -> {
                val prevCount = model.pages().size
                val tagClipId = activeAudioClipId
                val tagTimeMs = if (tagClipId != null) activeAudioElapsedMsProvider?.invoke() else null
                val committed = model.commitGesture(
                    pageIdx = pageIdx,
                    tool = tool,
                    points = pts,
                    penColor = currentPreset.color,
                    width = currentPreset.width,
                    strokeStyle = if (tool == EditorTool.TAPE) com.zerokun265.znotes.core.StrokeStyle.SOLID else currentPreset.style,
                    opacity = if (tool == EditorTool.TAPE) 1f else currentPreset.opacity,
                    roundCap = currentPreset.roundCap,
                    smoothingLevel = if (currentPreset.straightLine || shapeSnapped || tool == EditorTool.TAPE) 0 else currentPreset.smoothing,
                    feather = currentPreset.feather,
                    tapeDrawMode = currentPreset.tapeDrawMode,
                    tapePattern = currentPreset.tapePattern,
                    audioClipId = tagClipId,
                    audioTimeMs = tagTimeMs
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

    private fun buildShapePreviewObject(start: Point, end: Point, pageIdx: Int): PageObject {
        val rawLeft = minOf(start.x, end.x)
        val rawTop = minOf(start.y, end.y)
        val rawW = abs(end.x - start.x).coerceAtLeast(16f)
        val rawH = abs(end.y - start.y).coerceAtLeast(16f)
        val (w, h) = if (currentPreset.shapeType == "circle") {
            val side = maxOf(rawW, rawH)
            side to side
        } else {
            rawW to rawH
        }
        val left = if (end.x >= start.x) start.x else start.x - w
        val top = if (end.y >= start.y) start.y else start.y - h
        val layerId = model.pages().getOrNull(pageIdx)?.activeLayerId ?: "layer_1"
        return PageObject(
            id = "shape_${System.currentTimeMillis()}_${(Math.random() * 9999).toInt()}",
            kind = PageItemKind.SHAPE,
            x = left,
            y = top,
            width = w,
            height = h,
            color = currentPreset.color,
            fillColor = currentPreset.shapeFillColor,
            gradientEndColor = currentPreset.shapeGradientEndColor,
            fillGradientAngle = currentPreset.shapeFillGradientAngle,
            borderGradientEndColor = currentPreset.shapeBorderGradientEndColor,
            borderGradientAngle = currentPreset.shapeBorderGradientAngle,
            strokeWidth = currentPreset.width.coerceIn(0f, 36f),
            shapeType = currentPreset.shapeType,
            hasShadow = currentPreset.shapeHasShadow,
            layerId = layerId
        )
    }

    private fun isBrushTool(tool: EditorTool): Boolean =
        tool == EditorTool.FOUNTAIN || tool == EditorTool.BALLPOINT ||
            tool == EditorTool.PENCIL || tool == EditorTool.HIGHLIGHTER || tool == EditorTool.TAPE

    private fun scheduleShapeCheck(tool: EditorTool) {
        handler.removeCallbacks(shapeHoldRunnable)
        val allowSnap = isBrushTool(tool) && !currentPreset.straightLine && !shapeSnapped &&
            (tool != EditorTool.TAPE || currentPreset.tapeDrawMode == TapeDrawMode.DRAW)
        if (appSettings.shapeRecognition && allowSnap) {
            handler.postDelayed(shapeHoldRunnable, 420L)
        }
    }

    private fun trySnapShapeLive() {
        if (current.size < 4 || shapeSnapped || holdToEraseActive) return
        val res = if (activeGestureTool == EditorTool.TAPE) {
            ShapeRecognizer.recognizeLineOnly(current)
        } else {
            ShapeRecognizer.recognizeDetailed(current)
        } ?: return
        val lastPt = current.last()
        snappedShape = res
        shapeSnapInitialDist = hypot(lastPt.x - res.center.x, lastPt.y - res.center.y).coerceAtLeast(16f)
        current.clear()
        current.addAll(res.points)
        shapeSnapped = true
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        invalidate()
    }

    private fun activateHoldToErase() {
        if (activePageIdx < 0 || shapeSnapped || holdToEraseActive || !isBrushTool(activeGestureTool)) return
        if (gestureMaxMovePx > UiUtils.dpF(context, 12f)) return
        val pt = holdSpotPagePt ?: return

        handler.removeCallbacks(shapeHoldRunnable)
        current.clear()
        savedPreHoldPreset = currentPreset
        val eraserPreset = onResolveLatestEraserPreset?.invoke()
            ?: DefaultPalettes.defaultPresetFor(EditorToolSlot.ERASER, "tmp_hold_eraser")
        currentPreset = eraserPreset
        holdToEraseActive = true
        activeGestureTool = EditorTool.ERASER

        eraserRadiusWorld = (eraserPreset.width * 1.8f).coerceIn(3f, 120f)
        eraserCursor = pt
        liveEraseMaskPts.clear()
        if (eraserPreset.eraserPrecision) {
            liveEraseMaskPts.add(pt)
        } else {
            model.beginLiveErase(activePageIdx)
            model.applyLiveErase(
                activePageIdx, listOf(pt), eraserRadiusWorld,
                precision = false,
                highlightOnly = eraserPreset.eraserHighlightOnly,
                tapeOnly = eraserPreset.eraserTapeOnly,
                shapesOnly = eraserPreset.eraserShapesOnly
            )
        }
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }

    private fun restorePreHoldToolIfNeeded() {
        if (!holdToEraseActive) return
        savedPreHoldPreset?.let { currentPreset = it }
        savedPreHoldPreset = null
        holdToEraseActive = false
        invalidate()
    }

    private fun snapToRulerIfBrush(sx: Float, sy: Float, tool: EditorTool): Pair<Float, Float> {
        if (!viewport.rulerVisible || !isBrushTool(tool)) return sx to sy
        if (rulerLockSide != 0) {
            return viewport.clipAndSnapToRulerSide(sx, sy, rulerLockSide)
        }
        return viewport.snapPointToRulerEdge(sx, sy)
    }

    private fun cancelStroke() {
        handler.removeCallbacks(shapeHoldRunnable)
        handler.removeCallbacks(holdToEraseRunnable)
        current.clear()
        liveEraseMaskPts.clear()
        eraserCursor = null
        activePageIdx = -1
        shapeSnapped = false
        snappedShape = null
        holdSpotPagePt = null
        rulerLockSide = 0
        shapeStartPt = null
        shapePreviewObj = null
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dur = currentPreset.laserDurationMs.coerceIn(600L, 6000L).toFloat()
        val laserLife = when {
            laserStrokes.isEmpty() -> 0f
            laserPenDown -> 1f
            else -> (1f - (now - laserLiftMs).coerceAtLeast(0L) / dur).coerceIn(0f, 1f)
        }
        if (!laserPenDown && laserLife <= 0.01f) {
            laserStrokes.clear()
        }

        val activeLiveMask = if (activePageIdx in model.pages().indices && liveEraseMaskPts.isNotEmpty()) {
            val target = when {
                currentPreset.eraserShapesOnly -> EraserTarget.SHAPES
                currentPreset.eraserHighlightOnly -> EraserTarget.HIGHLIGHTER
                currentPreset.eraserTapeOnly -> EraserTarget.TAPE
                else -> EraserTarget.ALL
            }
            Stroke(
                points = liveEraseMaskPts,
                color = 0,
                width = eraserRadiusWorld * 2f,
                tool = Tool.ERASER,
                layerId = model.pages()[activePageIdx].activeLayerId,
                eraserTarget = target
            )
        } else null

        viewport.draw(
            canvas,
            CanvasViewport.DrawParams(
                context = context,
                onRequestRedraw = { postInvalidate() },
                viewWidth = width,
                viewHeight = height,
                backdropColor = backdropColor,
                model = model,
                activePageIdx = activePageIdx,
                current = current,
                laserPageIdx = laserPageIdx,
                laserStrokes = laserStrokes,
                laserLife = laserLife,
                laserTail = currentPreset.laserTail,
                activeTool = activeGestureTool,
                penColor = currentPreset.color,
                penWidth = currentPreset.width,
                strokeStyle = currentPreset.style,
                strokeOpacity = currentPreset.opacity,
                roundCap = currentPreset.roundCap,
                pencilFeather = currentPreset.feather,
                tapeDrawMode = currentPreset.tapeDrawMode,
                tapePattern = currentPreset.tapePattern,
                highlighterBlendMode = appSettings.highlighterBlendMode,
                lassoBoxMode = currentPreset.lassoBoxMode,
                lassoOrigBounds = lassoOrigBounds,
                lassoPreviewRect = lassoPreviewRect,
                lassoPreviewRotationDeg = lassoPreviewRotationDeg,
                eraserCursor = eraserCursor,
                eraserRadiusWorld = eraserRadiusWorld,
                liveEraseMask = activeLiveMask,
                objPreviewRect = objPreviewRect,
                objPreviewRotationDeg = objPreviewRotationDeg,
                shapePreviewObj = shapePreviewObj,
                editingObjectId = editingObjectId,
                audioReplayClipId = audioReplayClipId,
                audioReplayPosMs = audioReplayPosMs,
                smartDarkPaper = appSettings.smartDarkPaper,
                hideBackgroundPattern = appSettings.hideBackgroundPattern
            )
        )

        if (!laserPenDown && laserStrokes.isNotEmpty()) {
            postInvalidateOnAnimation()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.removeCallbacks(shapeHoldRunnable)
        handler.removeCallbacks(holdToEraseRunnable)
        handler.removeCallbacks(fingerLongPressRunnable)
        stopFlingLoop()
        stopEdgeAutoPan()
        viewport.resetPan()
    }

    private fun toPagePoint(wx: Float, wy: Float, pressure: Float, pageIdx: Int): Point {
        if (model.doc.kind == NoteKind.WHITEBOARD) return Point(wx, wy, pressure.coerceIn(0.1f, 1f))
        val rect = model.pageLayoutRects()[pageIdx]
        return Point(wx - rect.left, wy - rect.top, pressure.coerceIn(0.1f, 1f))
    }

    private fun slotToEditorTool(slot: EditorToolSlot): EditorTool = when (slot) {
        EditorToolSlot.FOUNTAIN -> EditorTool.FOUNTAIN
        EditorToolSlot.BALLPOINT -> EditorTool.BALLPOINT
        EditorToolSlot.PENCIL -> EditorTool.PENCIL
        EditorToolSlot.HIGHLIGHTER -> EditorTool.HIGHLIGHTER
        EditorToolSlot.TAPE -> EditorTool.TAPE
        EditorToolSlot.ERASER -> EditorTool.ERASER
        EditorToolSlot.LASSO -> EditorTool.LASSO
        EditorToolSlot.LASER -> EditorTool.LASER
        EditorToolSlot.TEXT -> EditorTool.TEXT
        EditorToolSlot.SHAPE -> EditorTool.SHAPE
        else -> EditorTool.HAND
    }
}
