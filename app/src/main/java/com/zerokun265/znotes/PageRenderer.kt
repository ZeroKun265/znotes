package com.zerokun265.znotes

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.text.StaticLayout
import android.text.TextPaint
import android.util.LruCache
import java.lang.ref.WeakReference
import com.zerokun265.znotes.core.ColorHex
import com.zerokun265.znotes.core.CoverStyle
import com.zerokun265.znotes.core.EraserMask
import com.zerokun265.znotes.core.EraserTarget
import com.zerokun265.znotes.core.HighlighterBlendMode
import com.zerokun265.znotes.core.Page
import com.zerokun265.znotes.core.PageItemKind
import com.zerokun265.znotes.core.PageObject
import com.zerokun265.znotes.core.PageTemplate
import com.zerokun265.znotes.core.Point
import com.zerokun265.znotes.core.SmartDarkColors
import com.zerokun265.znotes.core.Stroke
import com.zerokun265.znotes.core.StrokeStyle
import com.zerokun265.znotes.core.TapeContourTracer
import com.zerokun265.znotes.core.TapePattern
import com.zerokun265.znotes.core.Tool
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Individual laser beam stroke capturing its own color and thickness when drawn. */
data class LaserStroke(
    val points: MutableList<Point>,
    val color: Int,
    val width: Float
)

/**
 * Renders writable cover pages, regular pages, infinite whiteboards, all 8
 * template patterns, noise-feathered splotchy graphite pencil stamps, rich
 * brush styles, palette-colored patterned study tape (round/flat caps),
 * uniform glowing laser beams, layers, sticky notes, hyperlinks, and rich text.
 */
object PageRenderer {

    private val pencilStampCache = object : LruCache<Long, Array<Bitmap>>(32) {}
    private data class PencilSpriteKey(
        val pointsIdentity: Int,
        val pointCount: Int,
        val argb: Int,
        val widthBits: Int,
        val featherBucket: Int
    )
    private data class CachedPencilSprite(
        val ref: WeakReference<List<Point>>,
        val bounds: RectF,
        val bitmap: Bitmap
    )
    private val pencilSpriteCache = object : LruCache<PencilSpriteKey, CachedPencilSprite>(18 * 1024 * 1024) {
        override fun sizeOf(key: PencilSpriteKey, value: CachedPencilSprite): Int = value.bitmap.byteCount
    }

    /**
     * Reusable O(1) incremental offscreen buffer for the currently active live
     * pencil stroke. Every ACTION_MOVE frame stamps ONLY the 1–3 brand-new dabs
     * onto this buffer using a constant step (zero crawling, zero lag even on
     * huge 5,000px scribbles) and composites it with a single GPU `drawBitmap`.
     */
    private class ActivePencilBuffer {
        var bitmap: Bitmap? = null
        var offCanvas: Canvas? = null
        val worldRect = RectF()
        var pointsRef: WeakReference<List<Point>>? = null
        var firstX = Float.NaN
        var firstY = Float.NaN
        var lastX = Float.NaN
        var lastY = Float.NaN
        var argb = 0
        var width = 0f
        var feather = 0f
        var stampedCount = 0
        var carry = 0f
        var stampIdx = 0
    }
    private val activePencil = ActivePencilBuffer()
    private val clipRectTmp = android.graphics.Rect()
    private val tapeShaderCache = object : LruCache<Long, BitmapShader>(48) {}
    private val tapeOutlineCache = object : LruCache<Int, Path>(64) {}
    private data class CachedSmoothPath(val ref: WeakReference<List<Point>>, val size: Int, val path: Path)
    private val smoothPathCache = object : LruCache<Int, CachedSmoothPath>(1024) {}
    private data class CachedBounds(val ref: WeakReference<List<Point>>, val size: Int, val padBits: Int, val rect: RectF)
    private val boundsCache = object : LruCache<Int, CachedBounds>(1024) {}
    private data class TextLayoutKey(
        val text: String,
        val color: Int,
        val sizeBits: Int,
        val flags: Int,
        val availW: Int
    )
    private val textLayoutCache = object : LruCache<TextLayoutKey, StaticLayout>(128) {}
    private val dashEffectCache = object : LruCache<Long, DashPathEffect>(64) {}
    private val tapeDashEffect = DashPathEffect(floatArrayOf(10f, 7f), 0f)

    private class RenderScratch {
        val fountainScratchPath = Path()
        val bgRectTmp = RectF()
        var patternPtsBuf = FloatArray(4096)
        val layerBlendPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val maskCutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Color.BLACK
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        }
        var lastLatexColor: Int = 0
        var lastLatexFilter: PorterDuffColorFilter? = null

        fun latexColorFilter(color: Int): PorterDuffColorFilter {
            val cached = lastLatexFilter
            if (cached != null && lastLatexColor == color) return cached
            val f = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
            lastLatexColor = color
            lastLatexFilter = f
            return f
        }
    }

    private val threadScratch = object : ThreadLocal<RenderScratch>() {
        override fun initialValue(): RenderScratch = RenderScratch()
    }
    private fun scratch(): RenderScratch = threadScratch.get()!!

    private data class PageNodeKey(
        val pageIdentity: Int,
        val smartDark: Boolean,
        val allTapeRevealed: Boolean,
        val blendOrdinal: Int,
        val hiddenObjectId: String?
    )
    private data class PageNodeEntry(
        val pageRef: WeakReference<Page>,
        val node: Any // android.graphics.RenderNode on API 29+
    )
    private val pageRenderNodeCache = object : LruCache<PageNodeKey, PageNodeEntry>(16) {}

    private val multiplyXfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
    private val screenXfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    private val dstOutXfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    private val stampPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun drawPage(
        canvas: Canvas,
        page: Page,
        bgBitmap: Bitmap?,
        assetLookup: (String) -> Bitmap?,
        strokePaint: Paint,
        patternPaint: Paint,
        bitmapPaint: Paint,
        scaleHint: Float = 1f,
        smartDarkInversion: Boolean = false,
        allTapeRevealed: Boolean = false,
        highlighterBlendMode: HighlighterBlendMode = HighlighterBlendMode.NORMAL,
        hiddenObjectId: String? = null,
        liveEraseMask: Stroke? = null,
        audioReplayClipId: String? = null,
        audioReplayPosMs: Long? = null,
        pdfDetailTile: PdfDetailTile? = null,
        hideBackgroundPattern: Boolean = false
    ) {
        val visibleLayers = page.layers.filter { it.visible }.map { it.id }.toSet()

        if (page.isCover && bgBitmap != null && !bgBitmap.isRecycled) {
            val bgRect = scratch().bgRectTmp
            bgRect.set(0f, 0f, page.width, page.height)
            canvas.drawBitmap(bgBitmap, null, bgRect, bitmapPaint)
        } else if (page.isCover && page.coverStyle != CoverStyle.NONE) {
            drawCoverBackdrop(canvas, page, patternPaint)
        } else {
            patternPaint.style = Paint.Style.FILL
            patternPaint.color = if (smartDarkInversion) SmartDarkColors.invertPaper(page.paperColor) else page.paperColor
            canvas.drawRect(0f, 0f, page.width, page.height, patternPaint)

            if (bgBitmap != null && !bgBitmap.isRecycled) {
                val bgRect = scratch().bgRectTmp
                bgRect.set(0f, 0f, page.width, page.height)
                canvas.drawBitmap(bgBitmap, null, bgRect, bitmapPaint)
            }
            if (pdfDetailTile != null && !pdfDetailTile.bitmap.isRecycled) {
                canvas.drawBitmap(pdfDetailTile.bitmap, null, pdfDetailTile.pageRect, bitmapPaint)
            }

            if (!hideBackgroundPattern) {
                val patColor = if (smartDarkInversion) SmartDarkColors.invertInk(page.patternColor) else page.patternColor
                drawPattern(
                    canvas, page.template, page.patternSpacing, patColor,
                    0f, 0f, page.width, page.height, patternPaint, scaleHint
                )
            }
        }

        if (page.objects.isEmpty() && page.strokes.isEmpty() && liveEraseMask == null) return

        // Hardware GPU RenderNode cache (API 29+): records committed objects & strokes ONCE per
        // immutable Page revision so active 60-120Hz writing replays the page in a single GPU call!
        val canUseRenderNode = Build.VERSION.SDK_INT >= 29 &&
            canvas.isHardwareAccelerated &&
            liveEraseMask == null &&
            audioReplayClipId == null

        if (canUseRenderNode) {
            val key = PageNodeKey(
                pageIdentity = System.identityHashCode(page),
                smartDark = smartDarkInversion,
                allTapeRevealed = allTapeRevealed,
                blendOrdinal = highlighterBlendMode.ordinal,
                hiddenObjectId = hiddenObjectId
            )
            val cached = pageRenderNodeCache.get(key)
            val existingNode = if (cached != null && cached.pageRef.get() === page) cached.node as RenderNode else null
            val node = if (existingNode != null && existingNode.hasDisplayList()) {
                existingNode
            } else {
                val rn = RenderNode("znotes_page_content")
                rn.setPosition(0, 0, page.width.roundToInt().coerceAtLeast(1), page.height.roundToInt().coerceAtLeast(1))
                rn.clipToBounds = false
                val rec = rn.beginRecording()
                try {
                    drawPageContentDirect(
                        canvas = rec,
                        page = page,
                        visibleLayers = visibleLayers,
                        assetLookup = assetLookup,
                        strokePaint = strokePaint,
                        bitmapPaint = bitmapPaint,
                        smartDarkInversion = smartDarkInversion,
                        allTapeRevealed = allTapeRevealed,
                        highlighterBlendMode = highlighterBlendMode,
                        hiddenObjectId = hiddenObjectId,
                        liveEraseMask = null,
                        audioReplayClipId = null,
                        audioReplayPosMs = null
                    )
                } finally {
                    rn.endRecording()
                }
                pageRenderNodeCache.put(key, PageNodeEntry(WeakReference(page), rn))
                rn
            }
            canvas.drawRenderNode(node)
            return
        }

        drawPageContentDirect(
            canvas = canvas,
            page = page,
            visibleLayers = visibleLayers,
            assetLookup = assetLookup,
            strokePaint = strokePaint,
            bitmapPaint = bitmapPaint,
            smartDarkInversion = smartDarkInversion,
            allTapeRevealed = allTapeRevealed,
            highlighterBlendMode = highlighterBlendMode,
            hiddenObjectId = hiddenObjectId,
            liveEraseMask = liveEraseMask,
            audioReplayClipId = audioReplayClipId,
            audioReplayPosMs = audioReplayPosMs
        )
    }

    /**
     * Renders an infinite whiteboard page's committed objects and strokes using
     * an unbounded hardware GPU [RenderNode] (API 29+) when static, falling back
     * seamlessly to direct drawing during live erasing or audio replay.
     */
    fun drawWhiteboardContent(
        canvas: Canvas,
        page: Page,
        assetLookup: (String) -> Bitmap?,
        strokePaint: Paint,
        bitmapPaint: Paint,
        smartDarkInversion: Boolean,
        allTapeRevealed: Boolean,
        highlighterBlendMode: HighlighterBlendMode,
        hiddenObjectId: String?,
        liveEraseMask: Stroke?,
        audioReplayClipId: String?,
        audioReplayPosMs: Long?
    ) {
        if (page.objects.isEmpty() && page.strokes.isEmpty() && liveEraseMask == null) return
        val visibleLayers = page.layers.filter { it.visible }.map { it.id }.toSet()
        val canUseRenderNode = Build.VERSION.SDK_INT >= 29 &&
            canvas.isHardwareAccelerated &&
            liveEraseMask == null &&
            audioReplayClipId == null

        if (canUseRenderNode) {
            val key = PageNodeKey(
                pageIdentity = System.identityHashCode(page),
                smartDark = smartDarkInversion,
                allTapeRevealed = allTapeRevealed,
                blendOrdinal = highlighterBlendMode.ordinal,
                hiddenObjectId = hiddenObjectId
            )
            val cached = pageRenderNodeCache.get(key)
            val existingNode = if (cached != null && cached.pageRef.get() === page) cached.node as RenderNode else null
            val node = if (existingNode != null && existingNode.hasDisplayList()) {
                existingNode
            } else {
                val rn = RenderNode("znotes_whiteboard_content")
                rn.setPosition(0, 0, 1, 1)
                rn.clipToBounds = false
                val rec = rn.beginRecording()
                try {
                    drawPageContentDirect(
                        canvas = rec,
                        page = page,
                        visibleLayers = visibleLayers,
                        assetLookup = assetLookup,
                        strokePaint = strokePaint,
                        bitmapPaint = bitmapPaint,
                        smartDarkInversion = smartDarkInversion,
                        allTapeRevealed = allTapeRevealed,
                        highlighterBlendMode = highlighterBlendMode,
                        hiddenObjectId = hiddenObjectId,
                        liveEraseMask = null,
                        audioReplayClipId = null,
                        audioReplayPosMs = null
                    )
                } finally {
                    rn.endRecording()
                }
                pageRenderNodeCache.put(key, PageNodeEntry(WeakReference(page), rn))
                rn
            }
            canvas.drawRenderNode(node)
            return
        }

        drawPageContentDirect(
            canvas = canvas,
            page = page,
            visibleLayers = visibleLayers,
            assetLookup = assetLookup,
            strokePaint = strokePaint,
            bitmapPaint = bitmapPaint,
            smartDarkInversion = smartDarkInversion,
            allTapeRevealed = allTapeRevealed,
            highlighterBlendMode = highlighterBlendMode,
            hiddenObjectId = hiddenObjectId,
            liveEraseMask = liveEraseMask,
            audioReplayClipId = audioReplayClipId,
            audioReplayPosMs = audioReplayPosMs
        )
    }

    private fun drawPageObjectWithMasks(
        canvas: Canvas,
        obj: PageObject,
        assetLookup: (String) -> Bitmap?,
        strokePaint: Paint,
        bitmapPaint: Paint,
        smartDarkInversion: Boolean,
        liveEraseMask: Stroke?
    ) {
        val liveShapeMask = if (
            obj.kind == PageItemKind.SHAPE &&
            liveEraseMask != null &&
            liveEraseMask.layerId == obj.layerId &&
            (liveEraseMask.eraserTarget == EraserTarget.ALL || liveEraseMask.eraserTarget == EraserTarget.SHAPES)
        ) EraserMask(liveEraseMask.points, liveEraseMask.width) else null

        if (obj.kind == PageItemKind.SHAPE && (obj.masks.isNotEmpty() || liveShapeMask != null)) {
            val pad = obj.strokeWidth + 24f
            val diag = hypot(obj.width, obj.height) * 0.5f + pad
            val cx = obj.x + obj.width * 0.5f
            val cy = obj.y + obj.height * 0.5f
            val bounds = RectF(cx - diag, cy - diag, cx + diag, cy + diag)
            @Suppress("DEPRECATION")
            if (!canvas.quickReject(bounds.left, bounds.top, bounds.right, bounds.bottom, Canvas.EdgeType.AA)) {
                val saveId = canvas.saveLayer(bounds, null)
                drawObject(canvas, obj, assetLookup, strokePaint, bitmapPaint, smartDarkInversion)
                for (m in obj.masks) {
                    drawEraserMaskCutout(canvas, m, cacheable = true)
                }
                if (liveShapeMask != null) {
                    drawEraserMaskCutout(canvas, liveShapeMask, cacheable = false)
                }
                canvas.restoreToCount(saveId)
            }
        } else {
            drawObject(canvas, obj, assetLookup, strokePaint, bitmapPaint, smartDarkInversion)
        }
    }

    private fun drawPageContentDirect(
        canvas: Canvas,
        page: Page,
        visibleLayers: Set<String>,
        assetLookup: (String) -> Bitmap?,
        strokePaint: Paint,
        bitmapPaint: Paint,
        smartDarkInversion: Boolean,
        allTapeRevealed: Boolean,
        highlighterBlendMode: HighlighterBlendMode,
        hiddenObjectId: String?,
        liveEraseMask: Stroke?,
        audioReplayClipId: String?,
        audioReplayPosMs: Long?
    ) {
        // Render layer-by-layer in multi-pass order (back -> front):
        // 1. Images, stickers, shapes, sticky notes, links (!aboveInk)
        // 2. Highlighters (so highlighters never wash out ink, LaTeX, or text boxes)
        // 3. LaTeX & Text boxes (!aboveInk)
        // 4. Ink / pen strokes (fountain, ballpoint, pencil — overlapping in creation order on top)
        // 5. Explicitly above-ink objects (obj.aboveInk)
        // 6. Study Tape (topmost so tape covers answers until revealed)
        page.layers.filter { it.id in visibleLayers }.forEach { layer ->
            val layerObjects = page.objects.filter { it.layerId == layer.id && it.id != hiddenObjectId }
            val layerStrokes = page.strokes.filter { it.layerId == layer.id }
            val liveMask = liveEraseMask?.takeIf { it.layerId == layer.id }

            // Pass 1: Images, stickers, shapes, sticky notes, links
            for (obj in layerObjects) {
                if (!obj.aboveInk && obj.kind != PageItemKind.TEXT && obj.kind != PageItemKind.LATEX) {
                    drawPageObjectWithMasks(canvas, obj, assetLookup, strokePaint, bitmapPaint, smartDarkInversion, liveEraseMask)
                }
            }

            // Pass 2: Highlighters
            val highlighterPass = layerStrokes.filter {
                it.tool == Tool.HIGHLIGHTER ||
                    (it.tool == Tool.ERASER && (it.eraserTarget == EraserTarget.ALL || it.eraserTarget == EraserTarget.HIGHLIGHTER))
            }
            if (highlighterPass.any { it.tool == Tool.HIGHLIGHTER }) {
                drawLayerStrokes(
                    canvas = canvas,
                    strokes = highlighterPass,
                    liveMask = liveMask,
                    strokePaint = strokePaint,
                    smartDarkInversion = smartDarkInversion,
                    allTapeRevealed = allTapeRevealed,
                    highlighterBlendMode = highlighterBlendMode,
                    audioReplayClipId = audioReplayClipId,
                    audioReplayPosMs = audioReplayPosMs
                )
            }

            // Pass 3: LaTeX & Text boxes
            for (obj in layerObjects) {
                if (!obj.aboveInk && (obj.kind == PageItemKind.TEXT || obj.kind == PageItemKind.LATEX)) {
                    drawPageObjectWithMasks(canvas, obj, assetLookup, strokePaint, bitmapPaint, smartDarkInversion, liveEraseMask)
                }
            }

            // Pass 4: Pen / Ink strokes (Fountain, Ballpoint, Pencil)
            val inkPass = layerStrokes.filter {
                (it.tool != Tool.HIGHLIGHTER && it.tool != Tool.TAPE && it.tool != Tool.ERASER) ||
                    (it.tool == Tool.ERASER && it.eraserTarget == EraserTarget.ALL)
            }
            if (inkPass.any { it.tool != Tool.ERASER }) {
                drawLayerStrokes(
                    canvas = canvas,
                    strokes = inkPass,
                    liveMask = liveMask,
                    strokePaint = strokePaint,
                    smartDarkInversion = smartDarkInversion,
                    allTapeRevealed = allTapeRevealed,
                    highlighterBlendMode = highlighterBlendMode,
                    audioReplayClipId = audioReplayClipId,
                    audioReplayPosMs = audioReplayPosMs
                )
            }

            // Pass 5: Explicitly above-ink objects
            for (obj in layerObjects) {
                if (obj.aboveInk) {
                    drawPageObjectWithMasks(canvas, obj, assetLookup, strokePaint, bitmapPaint, smartDarkInversion, liveEraseMask)
                }
            }

            // Pass 6: Study Tape (topmost)
            val tapePass = layerStrokes.filter {
                it.tool == Tool.TAPE || (it.tool == Tool.ERASER && it.eraserTarget == EraserTarget.TAPE)
            }
            if (tapePass.any { it.tool == Tool.TAPE }) {
                drawLayerStrokes(
                    canvas = canvas,
                    strokes = tapePass,
                    liveMask = liveMask,
                    strokePaint = strokePaint,
                    smartDarkInversion = smartDarkInversion,
                    allTapeRevealed = allTapeRevealed,
                    highlighterBlendMode = highlighterBlendMode,
                    audioReplayClipId = audioReplayClipId,
                    audioReplayPosMs = audioReplayPosMs
                )
            }
        }
    }

    /**
     * Renders a layer's strokes cleanly, applying any attached [EraserMask]s
     * and live eraser cutouts via tight per-stroke `saveLayer` + `DST_OUT`.
     * Heavily optimized for 120Hz live rendering: O(1) cached stroke/mask bounds,
     * O(N) non-legacy path (no O(N²) inner scans), single prebuilt live-mask Path
     * per frame, and fast viewport quickReject culling for all strokes.
     */
    fun drawLayerStrokes(
        canvas: Canvas,
        strokes: List<Stroke>,
        liveMask: Stroke?,
        strokePaint: Paint,
        smartDarkInversion: Boolean,
        allTapeRevealed: Boolean,
        highlighterBlendMode: HighlighterBlendMode,
        audioReplayClipId: String? = null,
        audioReplayPosMs: Long? = null
    ) {
        val visibleStrokes = if (audioReplayClipId != null && audioReplayPosMs != null) {
            strokes.filter { s ->
                s.tool == Tool.ERASER || s.audioClipId != audioReplayClipId || (s.audioTimeMs ?: 0L) <= audioReplayPosMs
            }
        } else strokes
        if (visibleStrokes.isEmpty()) return

        var hasLegacyErasers = false
        var hasAnyMaskOrRevealed = liveMask != null
        for (i in visibleStrokes.indices) {
            val s = visibleStrokes[i]
            if (s.tool == Tool.ERASER) {
                hasLegacyErasers = true
                hasAnyMaskOrRevealed = true
            } else if (!hasAnyMaskOrRevealed && (s.masks.isNotEmpty() || (s.tool == Tool.TAPE && (s.revealed || allTapeRevealed)))) {
                hasAnyMaskOrRevealed = true
            }
        }

        if (!hasAnyMaskOrRevealed) {
            for (i in visibleStrokes.indices) {
                val s = visibleStrokes[i]
                val b = strokeBounds(s)
                if (b != null && canvas.quickReject(b.left, b.top, b.right, b.bottom, Canvas.EdgeType.AA)) continue
                drawStroke(canvas, s, strokePaint, smartDarkInversion, allTapeRevealed, highlighterBlendMode)
            }
            return
        }

        // Precompute liveMask bounds & Path ONCE per frame instead of once per overlapping stroke!
        val liveMaskBounds = liveMask?.let { strokeBounds(it) }
        val liveMaskPath = if (liveMask != null && liveMask.points.size >= 2) {
            buildSmoothPath(liveMask.points, cacheable = false)
        } else null
        val liveMaskObj = liveMask?.let { EraserMask(it.points, it.width) }

        for (i in visibleStrokes.indices) {
            val s = visibleStrokes[i]
            if (s.tool == Tool.ERASER) continue

            val bounds = strokeBounds(s)
            if (bounds != null && canvas.quickReject(bounds.left, bounds.top, bounds.right, bounds.bottom, Canvas.EdgeType.AA)) continue

            val isRevealedTape = s.tool == Tool.TAPE && (s.revealed || allTapeRevealed)
            if (isRevealedTape) {
                val committedMasks = if (!hasLegacyErasers) {
                    s.masks
                } else {
                    val tmp = ArrayList<EraserMask>(s.masks.size + 1)
                    tmp.addAll(s.masks)
                    for (j in (i + 1) until visibleStrokes.size) {
                        val m = visibleStrokes[j]
                        if (m.tool == Tool.ERASER && m.eraserTarget == EraserTarget.TAPE) {
                            tmp.add(EraserMask(m.points, m.width))
                        }
                    }
                    tmp
                }
                val intersectingCommitted = if (bounds != null && committedMasks.isNotEmpty()) {
                    committedMasks.filter { m ->
                        val mb = maskBounds(m)
                        mb != null && RectF.intersects(bounds, mb)
                    }
                } else emptyList()
                val liveHitsTape = liveMask != null && liveMask.eraserTarget == EraserTarget.TAPE &&
                    bounds != null && liveMaskBounds != null && RectF.intersects(bounds, liveMaskBounds)
                if (liveHitsTape && bounds != null && liveMaskObj != null) {
                    val saveId = canvas.saveLayer(bounds, null)
                    drawRevealedTapeWithPerimeter(canvas, s, intersectingCommitted, strokePaint)
                    drawEraserMaskCutoutPrebuilt(canvas, liveMaskObj, liveMaskPath)
                    canvas.restoreToCount(saveId)
                } else {
                    drawRevealedTapeWithPerimeter(canvas, s, intersectingCommitted, strokePaint)
                }
                continue
            }

            val liveApplies = liveMask != null && liveMaskBounds != null && bounds != null &&
                RectF.intersects(bounds, liveMaskBounds) &&
                when (liveMask.eraserTarget) {
                    EraserTarget.ALL -> s.tool != Tool.TAPE
                    EraserTarget.HIGHLIGHTER -> s.tool == Tool.HIGHLIGHTER
                    EraserTarget.TAPE -> s.tool == Tool.TAPE
                    EraserTarget.SHAPES -> false
                }

            // Ultra-fast zero-allocation path: stroke has no attached masks, no legacy masks, and live eraser doesn't overlap!
            if (s.masks.isEmpty() && !hasLegacyErasers && !liveApplies) {
                drawStroke(canvas, s, strokePaint, smartDarkInversion, allTapeRevealed, highlighterBlendMode)
                continue
            }

            if (bounds == null) continue

            // Check if any committed mask overlaps this stroke
            var anyMaskHits = liveApplies
            if (!anyMaskHits && s.masks.isNotEmpty()) {
                for (k in s.masks.indices) {
                    val mb = maskBounds(s.masks[k])
                    if (mb != null && RectF.intersects(bounds, mb)) { anyMaskHits = true; break }
                }
            }
            var legacyMasks: ArrayList<EraserMask>? = null
            if (hasLegacyErasers) {
                for (j in (i + 1) until visibleStrokes.size) {
                    val m = visibleStrokes[j]
                    if (m.tool != Tool.ERASER) continue
                    val applies = when (m.eraserTarget) {
                        EraserTarget.ALL -> s.tool != Tool.TAPE
                        EraserTarget.HIGHLIGHTER -> s.tool == Tool.HIGHLIGHTER
                        EraserTarget.TAPE -> s.tool == Tool.TAPE
                        EraserTarget.SHAPES -> false
                    }
                    if (applies) {
                        val mb = strokeBounds(m)
                        if (mb != null && RectF.intersects(bounds, mb)) {
                            if (legacyMasks == null) legacyMasks = ArrayList(2)
                            legacyMasks.add(EraserMask(m.points, m.width))
                            anyMaskHits = true
                        }
                    }
                }
            }

            if (!anyMaskHits) {
                drawStroke(canvas, s, strokePaint, smartDarkInversion, allTapeRevealed, highlighterBlendMode)
            } else {
                val savePaint = if (s.tool == Tool.HIGHLIGHTER && highlighterBlendMode != HighlighterBlendMode.NORMAL) {
                    scratch().layerBlendPaint.apply {
                        xfermode = if (highlighterBlendMode == HighlighterBlendMode.MULTIPLY) multiplyXfermode else screenXfermode
                    }
                } else null
                val saveId = canvas.saveLayer(bounds, savePaint)
                drawStroke(canvas, s, strokePaint, smartDarkInversion, allTapeRevealed, HighlighterBlendMode.NORMAL)
                for (k in s.masks.indices) {
                    val m = s.masks[k]
                    val mb = maskBounds(m)
                    if (mb != null && RectF.intersects(bounds, mb)) {
                        drawEraserMaskCutout(canvas, m, cacheable = true)
                    }
                }
                legacyMasks?.forEach { m -> drawEraserMaskCutout(canvas, m, cacheable = true) }
                if (liveApplies && liveMaskObj != null) {
                    drawEraserMaskCutoutPrebuilt(canvas, liveMaskObj, liveMaskPath)
                }
                canvas.restoreToCount(saveId)
            }
        }
    }

    private fun drawEraserMaskCutout(canvas: Canvas, mask: EraserMask, cacheable: Boolean = true) {
        if (mask.points.isEmpty()) return
        val mcp = scratch().maskCutPaint
        mcp.strokeWidth = mask.width.coerceAtLeast(4f)
        mcp.xfermode = dstOutXfermode
        if (mask.points.size == 1) {
            canvas.drawPoint(mask.points[0].x, mask.points[0].y, mcp)
        } else {
            canvas.drawPath(buildSmoothPath(mask.points, cacheable = cacheable), mcp)
        }
    }

    private fun drawEraserMaskCutoutPrebuilt(canvas: Canvas, mask: EraserMask, prebuiltPath: Path?) {
        if (mask.points.isEmpty()) return
        val mcp = scratch().maskCutPaint
        mcp.strokeWidth = mask.width.coerceAtLeast(4f)
        mcp.xfermode = dstOutXfermode
        if (mask.points.size == 1 || prebuiltPath == null) {
            canvas.drawPoint(mask.points[0].x, mask.points[0].y, mcp)
        } else {
            canvas.drawPath(prebuiltPath, mcp)
        }
    }

    private fun strokeBounds(s: Stroke): RectF? = pointsBounds(s.points, s.width * 1.4f + 16f)

    private fun maskBounds(m: EraserMask): RectF? = pointsBounds(m.points, m.width * 1.4f + 16f)

    private fun pointsBounds(points: List<Point>, pad: Float): RectF? {
        if (points.isEmpty()) return null
        val key = System.identityHashCode(points)
        val padBits = pad.toBits()
        val hit = boundsCache.get(key)
        if (hit != null && hit.ref.get() === points && hit.size == points.size && hit.padBits == padBits) {
            return hit.rect
        }
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (i in points.indices) {
            val p = points[i]
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
        }
        val r = RectF(minX - pad, minY - pad, maxX + pad, maxY + pad)
        boundsCache.put(key, CachedBounds(WeakReference(points), points.size, padBits, r))
        return r
    }

    private fun drawCoverBackdrop(canvas: Canvas, page: Page, paint: Paint) {
        val mainColor = runCatching { ColorHex.parse(page.coverStyle.colorHex) }.getOrDefault(page.paperColor)
        val accentColor = runCatching { ColorHex.parse(page.coverStyle.accentHex) }.getOrDefault(darkenColor(mainColor, 0.72f))

        paint.reset(); paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = mainColor
        canvas.drawRect(0f, 0f, page.width, page.height, paint)

        val spineW = (page.width * 0.085f).coerceIn(50f, 110f)
        paint.color = accentColor
        canvas.drawRect(0f, 0f, spineW, page.height, paint)

        paint.color = Color.argb(45, 0, 0, 0)
        canvas.drawRect(spineW, 0f, spineW + 6f, page.height, paint)
        paint.color = Color.argb(45, 255, 255, 255)
        canvas.drawRect(spineW + 6f, 0f, spineW + 10f, page.height, paint)

        val plateL = spineW + (page.width - spineW) * 0.14f
        val plateR = page.width - (page.width - spineW) * 0.14f
        val plateT = page.height * 0.22f
        val plateB = page.height * 0.42f
        val lum = (Color.red(mainColor) * 299 + Color.green(mainColor) * 587 + Color.blue(mainColor) * 114) / 1000
        paint.color = if (lum < 130) Color.argb(26, 255, 255, 255) else Color.argb(95, 255, 255, 255)
        canvas.drawRoundRect(RectF(plateL, plateT, plateR, plateB), 24f, 24f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        paint.color = Color.argb(90, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
        canvas.drawRoundRect(RectF(plateL, plateT, plateR, plateB), 24f, 24f, paint)
    }

    fun drawPattern(
        canvas: Canvas,
        template: PageTemplate,
        spacing: Float,
        color: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        paint: Paint,
        scaleHint: Float = 1f
    ) {
        if (template == PageTemplate.PLAIN) return
        val step = spacing.coerceAtLeast(8f)
        val effectiveStep = if (step * scaleHint < 6f) step * ceil(6f / (step * scaleHint)) else step

        paint.color = color
        val strokeW = (1.1f / scaleHint.coerceAtLeast(0.25f)).coerceIn(0.6f, 3.5f)
        paint.strokeWidth = strokeW

        when (template) {
            PageTemplate.PLAIN -> Unit
            PageTemplate.DOTS -> {
                // Single batched Skia drawPoints(Cap.ROUND) call instead of ~875 individual drawCircle JNI calls!
                val radius = (1.6f / scaleHint.coerceAtLeast(0.35f)).coerceIn(1.2f, 4f)
                paint.style = Paint.Style.STROKE
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeWidth = radius * 2f
                val startY = ceil(top / effectiveStep) * effectiveStep
                val startX = ceil(left / effectiveStep) * effectiveStep
                val cols = if (startX <= right) ((right - startX) / effectiveStep).toInt() + 1 else 0
                val rows = if (startY <= bottom) ((bottom - startY) / effectiveStep).toInt() + 1 else 0
                val needed = cols * rows * 2
                if (needed > 0) {
                    val sc = scratch()
                    if (sc.patternPtsBuf.size < needed) sc.patternPtsBuf = FloatArray(needed.coerceAtLeast(sc.patternPtsBuf.size * 2))
                    val buf = sc.patternPtsBuf
                    var idx = 0
                    var y = startY
                    while (y <= bottom && idx + 1 < buf.size) {
                        var x = startX
                        while (x <= right && idx + 1 < buf.size) {
                            buf[idx++] = x
                            buf[idx++] = y
                            x += effectiveStep
                        }
                        y += effectiveStep
                    }
                    canvas.drawPoints(buf, 0, idx, paint)
                }
            }
            PageTemplate.GRID -> drawGridLines(canvas, left, top, right, bottom, effectiveStep, paint)
            PageTemplate.RULE -> drawRuleLines(canvas, left, top, right, bottom, effectiveStep, paint)
            PageTemplate.CORNELL_RULE -> {
                val cueX = left + (right - left) * 0.26f
                val summaryY = bottom - (bottom - top) * 0.16f
                val headerY = top + (bottom - top) * 0.08f
                drawRuleLines(canvas, left, headerY, right, summaryY, effectiveStep, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = strokeW * 1.8f
                canvas.drawLine(cueX, headerY, cueX, summaryY, paint)
                canvas.drawLine(left, headerY, right, headerY, paint)
                canvas.drawLine(left, summaryY, right, summaryY, paint)
            }
            PageTemplate.CORNELL_GRID -> {
                val cueX = left + (right - left) * 0.26f
                val summaryY = bottom - (bottom - top) * 0.16f
                val headerY = top + (bottom - top) * 0.08f
                drawGridLines(canvas, left, headerY, right, summaryY, effectiveStep, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = strokeW * 1.8f
                canvas.drawLine(cueX, headerY, cueX, summaryY, paint)
                canvas.drawLine(left, headerY, right, headerY, paint)
                canvas.drawLine(left, summaryY, right, summaryY, paint)
            }
            PageTemplate.STAFF -> {
                paint.style = Paint.Style.STROKE
                val lineGap = (effectiveStep * 0.38f).coerceAtLeast(8f)
                val staffGap = lineGap * 8.5f
                val sc = scratch()
                var idx = 0
                var y = top + staffGap * 0.55f
                while (y + lineGap * 4 <= bottom - 20f) {
                    if (sc.patternPtsBuf.size < idx + 20) sc.patternPtsBuf = sc.patternPtsBuf.copyOf(sc.patternPtsBuf.size * 2)
                    for (s in 0 until 5) {
                        val ly = y + s * lineGap
                        sc.patternPtsBuf[idx++] = left + 32f; sc.patternPtsBuf[idx++] = ly
                        sc.patternPtsBuf[idx++] = right - 32f; sc.patternPtsBuf[idx++] = ly
                    }
                    y += staffGap
                }
                if (idx > 0) canvas.drawLines(sc.patternPtsBuf, 0, idx, paint)
            }
            PageTemplate.WEEKLY -> {
                paint.style = Paint.Style.STROKE
                val cols = 2
                val rows = 4
                val cw = (right - left) / cols
                val rh = (bottom - top) / rows
                for (c in 1 until cols) canvas.drawLine(left + c * cw, top, left + c * cw, bottom, paint)
                for (r in 1 until rows) canvas.drawLine(left, top + r * rh, right, top + r * rh, paint)
                drawRuleLines(canvas, left, top, right, bottom, effectiveStep, paint)
            }
        }
    }

    private fun drawGridLines(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, step: Float, paint: Paint) {
        paint.style = Paint.Style.STROKE
        val startX = ceil(left / step) * step
        val startY = ceil(top / step) * step
        val vCount = if (startX <= right) ((right - startX) / step).toInt() + 1 else 0
        val hCount = if (startY <= bottom) ((bottom - startY) / step).toInt() + 1 else 0
        val needed = (vCount + hCount) * 4
        if (needed <= 0) return
        val sc = scratch()
        if (sc.patternPtsBuf.size < needed) sc.patternPtsBuf = FloatArray(needed.coerceAtLeast(sc.patternPtsBuf.size * 2))
        val buf = sc.patternPtsBuf
        var idx = 0
        var x = startX
        while (x <= right && idx + 3 < buf.size) {
            buf[idx++] = x; buf[idx++] = top; buf[idx++] = x; buf[idx++] = bottom
            x += step
        }
        var y = startY
        while (y <= bottom && idx + 3 < buf.size) {
            buf[idx++] = left; buf[idx++] = y; buf[idx++] = right; buf[idx++] = y
            y += step
        }
        if (idx > 0) canvas.drawLines(buf, 0, idx, paint)
    }

    private fun drawRuleLines(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, step: Float, paint: Paint) {
        paint.style = Paint.Style.STROKE
        val firstY = maxOf(floor(top / step) * step, top + step * 0.5f)
        val startY = ceil(firstY / step) * step
        val hCount = if (startY <= bottom) ((bottom - startY) / step).toInt() + 1 else 0
        val needed = hCount * 4
        if (needed <= 0) return
        val sc = scratch()
        if (sc.patternPtsBuf.size < needed) sc.patternPtsBuf = FloatArray(needed.coerceAtLeast(sc.patternPtsBuf.size * 2))
        val buf = sc.patternPtsBuf
        var idx = 0
        var y = startY
        while (y <= bottom && idx + 3 < buf.size) {
            buf[idx++] = left; buf[idx++] = y; buf[idx++] = right; buf[idx++] = y
            y += step
        }
        if (idx > 0) canvas.drawLines(buf, 0, idx, paint)
    }

    fun drawObject(
        canvas: Canvas,
        obj: PageObject,
        assetLookup: (String) -> Bitmap?,
        paint: Paint,
        bitmapPaint: Paint,
        smartDarkInversion: Boolean = false
    ) {
        val ew = obj.effectiveWidth()
        val eh = obj.effectiveHeight()
        val rect = RectF(obj.x, obj.y, obj.x + ew, obj.y + eh)
        val rotated = abs(obj.rotation) > 0.05f
        if (rotated) {
            canvas.save()
            canvas.rotate(obj.rotation, rect.centerX(), rect.centerY())
        }
        when (obj.kind) {
            PageItemKind.IMAGE -> {
                val bmp = obj.assetPath?.let(assetLookup)
                if (bmp != null && !bmp.isRecycled) {
                    canvas.drawBitmap(bmp, null, rect, bitmapPaint)
                }
            }
            PageItemKind.STICKER -> {
                val bmp = obj.assetPath?.let(assetLookup)
                if (bmp != null && !bmp.isRecycled) {
                    canvas.drawBitmap(bmp, null, rect, bitmapPaint)
                } else {
                    val c = if (smartDarkInversion) SmartDarkColors.invertInk(obj.color) else obj.color
                    StickerRenderer.drawSticker(canvas, obj.stickerId ?: "star", rect, c, paint)
                }
            }
            PageItemKind.TEXT -> {
                if (obj.bgColor != 0) {
                    paint.reset(); paint.isAntiAlias = true
                    paint.style = Paint.Style.FILL; paint.color = obj.bgColor
                    canvas.drawRoundRect(rect, 10f, 10f, paint)
                }
                val c = if (smartDarkInversion && obj.bgColor == 0) SmartDarkColors.invertInk(obj.color) else obj.color
                val pad = if (obj.bgColor != 0) 12f else 0f
                val availW = (ew - pad * 2f).toInt().coerceAtLeast(40)
                val layout = getOrBuildTextLayout(obj.text, c, obj.fontSize, obj.bold, obj.italic, obj.underline, obj.strikethrough, availW)
                canvas.save()
                canvas.translate(obj.x + pad, obj.y + pad)
                layout.draw(canvas)
                canvas.restore()
            }
            PageItemKind.STICKY_NOTE -> {
                val bg = if (obj.bgColor != 0) obj.bgColor else Color.parseColor("#FFFFF59D")
                paint.reset(); paint.isAntiAlias = true
                if (obj.isBookmark) {
                    // Arrow-shaped bookmark sticky tag pointing right
                    val tip = (eh * 0.44f).coerceAtMost(ew * 0.34f)
                    fun arrowPath(dx: Float, dy: Float) = Path().apply {
                        moveTo(rect.left + dx, rect.top + dy)
                        lineTo(rect.right - tip + dx, rect.top + dy)
                        lineTo(rect.right + dx, rect.centerY() + dy)
                        lineTo(rect.right - tip + dx, rect.bottom + dy)
                        lineTo(rect.left + dx, rect.bottom + dy)
                        close()
                    }
                    paint.style = Paint.Style.FILL
                    paint.color = Color.argb(42, 0, 0, 0)
                    canvas.drawPath(arrowPath(3f, 5f), paint)
                    paint.color = bg
                    canvas.drawPath(arrowPath(0f, 0f), paint)
                    // Darker left tab strip
                    paint.color = darkenColor(bg, 0.82f)
                    canvas.drawRect(rect.left, rect.top, rect.left + (ew * 0.08f).coerceIn(10f, 18f), rect.bottom, paint)
                    paint.style = Paint.Style.STROKE; paint.strokeWidth = 2f; paint.color = darkenColor(bg, 0.68f)
                    canvas.drawPath(arrowPath(0f, 0f), paint)
                    if (!obj.collapsed && obj.text.isNotBlank()) {
                        val leftPad = (ew * 0.08f).coerceIn(10f, 18f) + 10f
                        val availW = (ew - leftPad - tip - 6f).toInt().coerceAtLeast(32)
                        val layout = getOrBuildTextLayout(obj.text, obj.color, obj.fontSize.coerceAtLeast(14f), obj.bold, obj.italic, obj.underline, obj.strikethrough, availW)
                        canvas.save()
                        canvas.clipRect(rect.left + leftPad, rect.top + 6f, rect.right - tip, rect.bottom - 6f)
                        canvas.translate(rect.left + leftPad, rect.top + ((eh - layout.height) * 0.5f).coerceAtLeast(8f))
                        layout.draw(canvas)
                        canvas.restore()
                    }
                } else if (obj.collapsed) {
                    // Compact colored rectangle with folded corner & no text
                    paint.style = Paint.Style.FILL
                    paint.color = Color.argb(40, 0, 0, 0)
                    canvas.drawRoundRect(RectF(rect.left + 3f, rect.top + 4f, rect.right + 3f, rect.bottom + 4f), 8f, 8f, paint)
                    paint.color = bg
                    canvas.drawRoundRect(rect, 8f, 8f, paint)
                    paint.color = darkenColor(bg, 0.85f)
                    canvas.drawRoundRect(RectF(rect.left, rect.top, rect.right, rect.top + 11f), 8f, 8f, paint)
                    paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.8f; paint.color = darkenColor(bg, 0.68f)
                    canvas.drawRoundRect(rect, 8f, 8f, paint)
                } else {
                    paint.style = Paint.Style.FILL
                    paint.color = Color.argb(42, 0, 0, 0)
                    canvas.drawRoundRect(RectF(rect.left + 4f, rect.top + 6f, rect.right + 4f, rect.bottom + 6f), 14f, 14f, paint)
                    paint.color = bg
                    canvas.drawRoundRect(rect, 14f, 14f, paint)
                    val headerColor = darkenColor(bg, 0.88f)
                    paint.color = headerColor
                    canvas.drawRoundRect(RectF(rect.left, rect.top, rect.right, rect.top + 26f), 14f, 14f, paint)
                    canvas.drawRect(rect.left, rect.top + 13f, rect.right, rect.top + 26f, paint)
                    paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.6f; paint.color = darkenColor(bg, 0.72f)
                    canvas.drawRoundRect(rect, 14f, 14f, paint)
                    val layout = getOrBuildTextLayout(obj.text, obj.color, obj.fontSize.coerceAtLeast(14f), obj.bold, obj.italic, obj.underline, obj.strikethrough, (ew - 28f).toInt().coerceAtLeast(40))
                    canvas.save()
                    canvas.clipRect(rect.left + 10f, rect.top + 30f, rect.right - 10f, rect.bottom - 10f)
                    canvas.translate(rect.left + 14f, rect.top + 34f)
                    layout.draw(canvas)
                    canvas.restore()
                }
            }
            PageItemKind.LINK -> {
                val accent = if (obj.color != 0) obj.color else Color.parseColor("#FF2563EB")
                val fill = Color.argb(28, Color.red(accent), Color.green(accent), Color.blue(accent))
                paint.reset(); paint.isAntiAlias = true
                paint.style = Paint.Style.FILL; paint.color = fill
                canvas.drawRoundRect(rect, 14f, 14f, paint)
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 2f; paint.color = accent
                canvas.drawRoundRect(rect, 14f, 14f, paint)
                val prefix = if (obj.linkPageIndex != null) "📄 " else "↗ "
                val label = prefix + obj.text.ifBlank { obj.linkUrl ?: "Link" }
                val layout = getOrBuildTextLayout(label, accent, obj.fontSize.coerceIn(16f, 34f), bold = true, italic = false, underline = true, strikethrough = false, (obj.width - 24f).toInt().coerceAtLeast(40))
                canvas.save()
                canvas.translate(rect.left + 12f, rect.top + ((rect.height() - layout.height) * 0.5f).coerceAtLeast(6f))
                layout.draw(canvas)
                canvas.restore()
            }
            PageItemKind.SHAPE -> {
                drawStyledShapeObject(canvas, obj, rect, paint, smartDarkInversion)
            }
            PageItemKind.LATEX -> {
                val bmp = obj.assetPath?.let(assetLookup)
                val drawColor = if (smartDarkInversion) SmartDarkColors.invertInk(obj.color) else obj.color
                if (bmp != null && !bmp.isRecycled) {
                    val preserveMultiColor = !smartDarkInversion && obj.text.contains("\\color")
                    if (preserveMultiColor) {
                        canvas.drawBitmap(bmp, null, rect, bitmapPaint)
                    } else {
                        val prevFilter = bitmapPaint.colorFilter
                        bitmapPaint.colorFilter = scratch().latexColorFilter(drawColor)
                        canvas.drawBitmap(bmp, null, rect, bitmapPaint)
                        bitmapPaint.colorFilter = prevFilter
                    }
                } else if (obj.text.isNotBlank()) {
                    val layout = getOrBuildTextLayout(obj.text, drawColor, obj.fontSize.coerceIn(16f, 34f), false, false, false, false, ew.toInt().coerceAtLeast(40))
                    canvas.save()
                    canvas.translate(rect.left, rect.top)
                    layout.draw(canvas)
                    canvas.restore()
                }
            }
        }
        if (rotated) {
            canvas.restore()
        }
    }

    private fun drawStyledShapeObject(
        canvas: Canvas,
        obj: PageObject,
        rect: RectF,
        paint: Paint,
        smartDarkInversion: Boolean
    ) {
        val kind = obj.shapeType ?: "rectangle"
        val shapePath = buildShapeObjectPath(kind, rect)
        paint.reset()
        paint.isAntiAlias = true

        // Soft drop shadow rendered strictly BELOW / OUTSIDE the shape (never overlapping transparent fills!)
        if (obj.hasShadow) {
            val hasFill = obj.fillColor != 0 || obj.gradientEndColor != 0
            canvas.save()
            if (hasFill) {
                canvas.clipOutPath(shapePath)
                canvas.translate(7f, 9f)
                paint.style = Paint.Style.FILL
                paint.color = Color.argb(46, 0, 0, 0)
                canvas.drawPath(shapePath, paint)
            } else if (obj.strokeWidth > 0.2f) {
                canvas.translate(5f, 7f)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = obj.strokeWidth + 2f
                paint.strokeJoin = Paint.Join.ROUND
                paint.strokeCap = Paint.Cap.ROUND
                paint.color = Color.argb(44, 0, 0, 0)
                canvas.drawPath(shapePath, paint)
            }
            canvas.restore()
        }

        // Solid fill OR angled LinearGradient fill
        if (obj.fillColor != 0 || obj.gradientEndColor != 0) {
            paint.style = Paint.Style.FILL
            if (obj.gradientEndColor != 0) {
                val startC = if (obj.fillColor != 0) obj.fillColor else obj.color
                paint.shader = angledLinearGradient(rect, obj.fillGradientAngle, startC, obj.gradientEndColor)
                paint.color = Color.WHITE
            } else {
                paint.shader = null
                paint.color = obj.fillColor
            }
            canvas.drawPath(shapePath, paint)
            paint.shader = null
        }

        // Border stroke (solid OR angled LinearGradient!)
        if (obj.strokeWidth > 0.2f) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = obj.strokeWidth
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeCap = Paint.Cap.ROUND
            val startBorder = if (smartDarkInversion) SmartDarkColors.invertInk(obj.color) else obj.color
            if (obj.borderGradientEndColor != 0) {
                val endBorder = if (smartDarkInversion) SmartDarkColors.invertInk(obj.borderGradientEndColor) else obj.borderGradientEndColor
                paint.shader = angledLinearGradient(rect, obj.borderGradientAngle, startBorder, endBorder)
                paint.color = Color.WHITE
            } else {
                paint.shader = null
                paint.color = startBorder
            }
            canvas.drawPath(shapePath, paint)
            paint.shader = null
        }
    }

    private fun angledLinearGradient(rect: RectF, angleDeg: Float, startColor: Int, endColor: Int): LinearGradient {
        val rad = Math.toRadians(angleDeg.toDouble())
        val dx = cos(rad).toFloat()
        val dy = sin(rad).toFloat()
        val halfSpan = hypot(rect.width() * 0.5f, rect.height() * 0.5f)
        val cx = rect.centerX()
        val cy = rect.centerY()
        return LinearGradient(
            cx - dx * halfSpan, cy - dy * halfSpan,
            cx + dx * halfSpan, cy + dy * halfSpan,
            startColor, endColor, Shader.TileMode.CLAMP
        )
    }

    private fun buildShapeObjectPath(type: String, rect: RectF): Path = Path().apply {
        val cx = rect.centerX()
        val cy = rect.centerY()
        val rx = rect.width() * 0.5f
        val ry = rect.height() * 0.5f
        when (type.lowercase()) {
            "rectangle" -> addRect(rect, Path.Direction.CW)
            "rounded_rect" -> {
                val r = (minOf(rect.width(), rect.height()) * 0.18f).coerceIn(8f, 44f)
                addRoundRect(rect, r, r, Path.Direction.CW)
            }
            "circle" -> {
                val r = minOf(rx, ry)
                addCircle(cx, cy, r, Path.Direction.CW)
            }
            "ellipse" -> addOval(rect, Path.Direction.CW)
            "triangle" -> {
                moveTo(cx, rect.top)
                lineTo(rect.right, rect.bottom)
                lineTo(rect.left, rect.bottom)
                close()
            }
            "diamond" -> {
                moveTo(cx, rect.top)
                lineTo(rect.right, cy)
                lineTo(cx, rect.bottom)
                lineTo(rect.left, cy)
                close()
            }
            "pentagon", "hexagon" -> {
                val sides = if (type.lowercase() == "pentagon") 5 else 6
                for (i in 0 until sides) {
                    val a = -PI / 2.0 + i * (2.0 * PI / sides)
                    val px = cx + (rx * cos(a)).toFloat()
                    val py = cy + (ry * sin(a)).toFloat()
                    if (i == 0) moveTo(px, py) else lineTo(px, py)
                }
                close()
            }
            "star" -> {
                for (i in 0 until 10) {
                    val a = -PI / 2.0 + i * (PI / 5.0)
                    val f = if (i % 2 == 0) 1f else 0.40f
                    val px = cx + (rx * f * cos(a)).toFloat()
                    val py = cy + (ry * f * sin(a)).toFloat()
                    if (i == 0) moveTo(px, py) else lineTo(px, py)
                }
                close()
            }
            "arrow" -> {
                val shaftTop = cy - ry * 0.35f
                val shaftBot = cy + ry * 0.35f
                val headX = rect.left + rect.width() * 0.62f
                moveTo(rect.left, shaftTop)
                lineTo(headX, shaftTop)
                lineTo(headX, rect.top)
                lineTo(rect.right, cy)
                lineTo(headX, rect.bottom)
                lineTo(headX, shaftBot)
                lineTo(rect.left, shaftBot)
                close()
            }
            else -> addRect(rect, Path.Direction.CW)
        }
    }

    private fun getOrBuildTextLayout(
        text: String,
        color: Int,
        size: Float,
        bold: Boolean,
        italic: Boolean,
        underline: Boolean,
        strikethrough: Boolean,
        availW: Int
    ): StaticLayout {
        val flags = (if (bold) 1 else 0) or (if (italic) 2 else 0) or (if (underline) 4 else 0) or (if (strikethrough) 8 else 0)
        val key = TextLayoutKey(text, color, size.toBits(), flags, availW)
        textLayoutCache.get(key)?.let { return it }
        val tp = makeTextPaint(color, size, bold, italic, underline, strikethrough)
        return StaticLayout.Builder.obtain(text, 0, text.length, tp, availW).build().also {
            textLayoutCache.put(key, it)
        }
    }

    private fun getCachedDashEffect(dashed: Boolean, width: Float): DashPathEffect {
        val wBucket = (width * 4f).roundToInt().coerceAtLeast(1)
        val key = (if (dashed) 1L shl 32 else 0L) or wBucket.toLong()
        dashEffectCache.get(key)?.let { return it }
        val eff = if (dashed) {
            DashPathEffect(floatArrayOf(width * 3.2f, width * 2.1f), 0f)
        } else {
            DashPathEffect(floatArrayOf(0.5f, width * 2.2f), 0f)
        }
        dashEffectCache.put(key, eff)
        return eff
    }

    private fun makeTextPaint(
        color: Int,
        size: Float,
        bold: Boolean,
        italic: Boolean,
        underline: Boolean,
        strikethrough: Boolean
    ): TextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textSize = size
        val style = when {
            bold && italic -> Typeface.BOLD_ITALIC
            bold -> Typeface.BOLD
            italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        typeface = Typeface.create(Typeface.DEFAULT, style)
        isUnderlineText = underline
        isStrikeThruText = strikethrough
    }

    fun drawStroke(
        canvas: Canvas,
        stroke: Stroke,
        paint: Paint,
        smartDarkInversion: Boolean = false,
        allTapeRevealed: Boolean = false,
        highlighterBlendMode: HighlighterBlendMode = HighlighterBlendMode.NORMAL
    ) {
        val c = when {
            !smartDarkInversion -> stroke.color
            stroke.tool == Tool.HIGHLIGHTER -> SmartDarkColors.invertHighlighter(stroke.color)
            stroke.tool == Tool.LASER || stroke.tool == Tool.TAPE -> stroke.color
            else -> SmartDarkColors.invertInk(stroke.color)
        }
        drawPoints(
            canvas = canvas,
            points = stroke.points,
            color = c,
            width = stroke.width,
            tool = stroke.tool,
            paint = paint,
            style = stroke.style,
            opacity = stroke.opacity,
            revealed = stroke.revealed || allTapeRevealed,
            roundCap = stroke.roundCap,
            feather = stroke.feather,
            tapePattern = stroke.tapePattern,
            isRectTape = stroke.isRectTape,
            highlighterBlendMode = highlighterBlendMode,
            cacheablePoints = true
        )
    }

    fun drawPoints(
        canvas: Canvas,
        points: List<Point>,
        color: Int,
        width: Float,
        tool: Tool,
        paint: Paint,
        style: StrokeStyle = StrokeStyle.SOLID,
        opacity: Float = 1f,
        revealed: Boolean = false,
        roundCap: Boolean = true,
        feather: Float = 0.5f,
        tapePattern: TapePattern = TapePattern.STRIPED,
        isRectTape: Boolean = false,
        highlighterBlendMode: HighlighterBlendMode = HighlighterBlendMode.NORMAL,
        cacheablePoints: Boolean = false
    ) {
        if (points.isEmpty()) return
        paint.pathEffect = null
        paint.shader = null
        paint.xfermode = null

        if (tool == Tool.TAPE) {
            drawTapeStroke(canvas, points, color, width, revealed, roundCap, tapePattern, isRectTape, paint)
            return
        }

        val clampedOp = opacity.coerceIn(0.08f, 1f)
        val isHighlighter = tool == Tool.HIGHLIGHTER
        val isPencil = tool == Tool.PENCIL
        val isLaser = tool == Tool.LASER

        // Feathered splotchy graphite pencil rendering (fast tiled shader core + sparse feathered edge speckles)
        if (isPencil && style == StrokeStyle.SOLID) {
            drawFeatheredPencil(canvas, points, color, width, clampedOp, feather.coerceIn(0f, 1f), paint, cacheablePoints)
            return
        }

        paint.style = Paint.Style.STROKE
        paint.strokeCap = when {
            isHighlighter -> if (roundCap) Paint.Cap.ROUND else Paint.Cap.BUTT
            else -> Paint.Cap.ROUND
        }
        paint.strokeJoin = Paint.Join.ROUND

        val baseAlpha = when {
            isHighlighter -> (220f * clampedOp).toInt().coerceIn(24, 215)
            isPencil -> (215f * clampedOp).toInt().coerceIn(30, 235)
            isLaser -> 230
            else -> (Color.alpha(color) * clampedOp).toInt().coerceIn(18, 255)
        }
        val effectiveColor = Color.argb(baseAlpha, Color.red(color), Color.green(color), Color.blue(color))
        paint.color = effectiveColor

        if (isHighlighter) {
            paint.xfermode = when (highlighterBlendMode) {
                HighlighterBlendMode.NORMAL -> null
                HighlighterBlendMode.MULTIPLY -> multiplyXfermode
                HighlighterBlendMode.SCREEN -> screenXfermode
            }
        }

        when (style) {
            StrokeStyle.DASHED -> paint.pathEffect = getCachedDashEffect(dashed = true, width = width)
            StrokeStyle.DOTTED -> {
                paint.strokeCap = Paint.Cap.ROUND
                paint.pathEffect = getCachedDashEffect(dashed = false, width = width)
            }
            StrokeStyle.SOLID, StrokeStyle.WAVY, StrokeStyle.ZIGZAG, StrokeStyle.DOUBLE -> Unit
        }

        if (points.size == 1) {
            paint.strokeWidth = width
            canvas.drawPoint(points[0].x, points[0].y, paint)
            clearPaintEffects(paint)
            return
        }

        if (style == StrokeStyle.WAVY || style == StrokeStyle.ZIGZAG) {
            val decorative = buildDecorativePath(points, width, zigzag = (style == StrokeStyle.ZIGZAG))
            paint.strokeWidth = width
            canvas.drawPath(decorative, paint)
            clearPaintEffects(paint)
            return
        }

        if (style == StrokeStyle.DOUBLE) {
            val (p1, p2) = buildDoublePaths(points, width * 0.68f)
            paint.strokeWidth = (width * 0.48f).coerceAtLeast(1.4f)
            canvas.drawPath(p1, paint)
            canvas.drawPath(p2, paint)
            clearPaintEffects(paint)
            return
        }

        if (isHighlighter || tool == Tool.BALLPOINT || isLaser || isPencil || style != StrokeStyle.SOLID || points.size == 2) {
            val path = buildSmoothPath(points, cacheable = cacheablePoints)
            paint.strokeWidth = if (isLaser) width * 1.4f else width
            canvas.drawPath(path, paint)
            clearPaintEffects(paint)
            return
        }

        // Fountain pen: pressure-sensitive smooth segments batched into quantized width runs
        // using per-thread reusable scratch Path (zero Path allocations & thread-safe!).
        var prevMidX = points[0].x
        var prevMidY = points[0].y
        val batch = scratch().fountainScratchPath
        batch.rewind()
        var currentBucket = -1
        var currentWidth = width
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            val midX = (a.x + b.x) * 0.5f
            val midY = (a.y + b.y) * 0.5f
            val segW = width * (0.48f + b.pressure * 0.82f)
            val bucket = (segW * 2f).roundToInt() // 0.5px width quantization
            if (bucket != currentBucket) {
                if (currentBucket >= 0) {
                    paint.strokeWidth = currentWidth
                    canvas.drawPath(batch, paint)
                    batch.rewind()
                }
                batch.moveTo(prevMidX, prevMidY)
                currentBucket = bucket
                currentWidth = bucket * 0.5f
            }
            batch.quadTo(a.x, a.y, midX, midY)
            prevMidX = midX
            prevMidY = midY
        }
        if (currentBucket >= 0) {
            paint.strokeWidth = currentWidth
            canvas.drawPath(batch, paint)
        }
        paint.strokeWidth = width * (0.48f + points.last().pressure * 0.82f)
        canvas.drawLine(prevMidX, prevMidY, points.last().x, points.last().y, paint)
        clearPaintEffects(paint)
    }

    /**
     * Renders organic noise-feathered graphite pencil strokes (matching the exact
     * splotchy papery look of v0.3-rc3) with ZERO lag and ZERO dab-crawling:
     * - Committed strokes bake ONCE into a tight-bounded sprite in [pencilSpriteCache]
     *   (1 GPU draw call per stroke forever after).
     * - Active live strokes stamp incrementally into [activePencil] (only the 1–3
     *   brand-new dabs per frame at a 100% constant step -> flat O(1) 120Hz frame time
     *   regardless of stroke length!).
     */
    private fun drawFeatheredPencil(
        canvas: Canvas,
        points: List<Point>,
        color: Int,
        width: Float,
        opacity: Float,
        feather: Float,
        @Suppress("UNUSED_PARAMETER") paint: Paint,
        cacheablePoints: Boolean
    ) {
        val alpha = (210f * opacity).toInt().coerceIn(28, 235)
        val argb = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
        val fBucket = (feather * 10f).roundToInt().coerceIn(0, 10)

        if (cacheablePoints && points.size >= 2) {
            val key = PencilSpriteKey(System.identityHashCode(points), points.size, argb, width.toBits(), fBucket)
            val hit = pencilSpriteCache.get(key)
            if (hit != null && hit.ref.get() === points && !hit.bitmap.isRecycled) {
                canvas.drawBitmap(hit.bitmap, null, hit.bounds, stampPaint)
                return
            }
            val sprite = bakePencilSprite(points, argb, width, feather)
            if (sprite != null) {
                pencilSpriteCache.put(key, sprite)
                canvas.drawBitmap(sprite.bitmap, null, sprite.bounds, stampPaint)
                return
            }
        }

        if (!cacheablePoints && points.size >= 2) {
            if (drawActivePencilIncremental(canvas, points, argb, width, feather)) {
                return
            }
        }

        // Single-point tap or OOM fallback
        val seed = ((points[0].x.toInt() * 31) xor (points[0].y.toInt() * 17)) and 0x7fffffff
        stampPencilRange(canvas, points, 0, argb, width, feather, 0f, seed)
    }

    private fun drawActivePencilIncremental(
        canvas: Canvas,
        points: List<Point>,
        argb: Int,
        width: Float,
        feather: Float
    ): Boolean {
        val pad = pencilDabPad(width, feather)
        val buf = activePencil
        val sameStroke = buf.bitmap?.let { !it.isRecycled } == true &&
            buf.pointsRef?.get() === points &&
            buf.argb == argb &&
            buf.width == width &&
            buf.feather == feather &&
            buf.firstX == points[0].x &&
            buf.firstY == points[0].y &&
            buf.stampedCount in 1..points.size &&
            points[buf.stampedCount - 1].x == buf.lastX &&
            points[buf.stampedCount - 1].y == buf.lastY

        var fitsInBuffer = false
        if (sameStroke) {
            fitsInBuffer = true
            val wr = buf.worldRect
            for (i in (buf.stampedCount - 1).coerceAtLeast(0) until points.size) {
                val p = points[i]
                if (p.x - pad < wr.left || p.x + pad > wr.right || p.y - pad < wr.top || p.y + pad > wr.bottom) {
                    fitsInBuffer = false
                    break
                }
            }
        }

        if (sameStroke && fitsInBuffer) {
            if (points.size > buf.stampedCount) {
                val off = buf.offCanvas ?: return false
                val (nextCarry, nextIdx) = stampPencilRange(
                    off, points, buf.stampedCount, argb, width, feather, buf.carry, buf.stampIdx
                )
                buf.carry = nextCarry
                buf.stampIdx = nextIdx
                buf.stampedCount = points.size
                buf.lastX = points.last().x
                buf.lastY = points.last().y
            }
            canvas.drawBitmap(buf.bitmap!!, null, buf.worldRect, stampPaint)
            return true
        }

        // Initialize or expand buffer to cover visible clip bounds unioned with current stroke bounds
        val strokeBounds = pointsBounds(points, pad) ?: return false
        val targetRect = RectF(strokeBounds)
        if (canvas.getClipBounds(clipRectTmp) && !clipRectTmp.isEmpty) {
            targetRect.union(
                clipRectTmp.left.toFloat() - pad,
                clipRectTmp.top.toFloat() - pad,
                clipRectTmp.right.toFloat() + pad,
                clipRectTmp.bottom.toFloat() + pad
            )
        }
        // Add small extra margin around stroke so drawing near edges doesn't immediately re-allocate
        targetRect.inset(-64f, -64f)

        val rw = targetRect.width().coerceAtLeast(32f)
        val rh = targetRect.height().coerceAtLeast(32f)
        var scale = 1.25f
        val maxEdge = 1024f
        if (maxOf(rw, rh) * scale > maxEdge) scale = maxEdge / maxOf(rw, rh)
        val maxPixels = 850_000f
        if (rw * rh * scale * scale > maxPixels) scale = kotlin.math.sqrt(maxPixels / (rw * rh))
        scale = scale.coerceAtLeast(0.25f)

        val bmpW = ceil((rw * scale).toDouble()).toInt().coerceIn(32, 1024)
        val bmpH = ceil((rh * scale).toDouble()).toInt().coerceIn(32, 1024)
        val existing = buf.bitmap
        val bmp = if (existing != null && !existing.isRecycled && existing.width == bmpW && existing.height == bmpH) {
            existing.eraseColor(Color.TRANSPARENT)
            existing
        } else {
            existing?.recycle()
            try {
                Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            } catch (_: OutOfMemoryError) {
                buf.bitmap = null
                buf.offCanvas = null
                return false
            }
        }

        val off = if (bmp === existing && buf.offCanvas != null) {
            buf.offCanvas!!.also { it.setMatrix(null) }
        } else {
            Canvas(bmp)
        }
        off.scale(bmpW / rw, bmpH / rh)
        off.translate(-targetRect.left, -targetRect.top)

        val seed = ((points[0].x.toInt() * 31) xor (points[0].y.toInt() * 17)) and 0x7fffffff
        val (nextCarry, nextIdx) = stampPencilRange(off, points, 0, argb, width, feather, 0f, seed)

        buf.bitmap = bmp
        buf.offCanvas = off
        buf.worldRect.set(targetRect)
        buf.pointsRef = WeakReference(points)
        buf.firstX = points[0].x
        buf.firstY = points[0].y
        buf.lastX = points.last().x
        buf.lastY = points.last().y
        buf.argb = argb
        buf.width = width
        buf.feather = feather
        buf.stampedCount = points.size
        buf.carry = nextCarry
        buf.stampIdx = nextIdx

        canvas.drawBitmap(bmp, null, buf.worldRect, stampPaint)
        return true
    }

    private fun pencilDabPad(width: Float, feather: Float): Float {
        val maxDiam = width * 1.35f * (1.15f + feather * 0.95f)
        val jitterAmp = width * feather * 0.24f
        return maxDiam * 0.55f + jitterAmp + 4f
    }

    private fun bakePencilSprite(
        points: List<Point>,
        argb: Int,
        width: Float,
        feather: Float
    ): CachedPencilSprite? {
        val pad = pencilDabPad(width, feather)
        val bounds = pointsBounds(points, pad) ?: return null
        val bw = bounds.width().coerceAtLeast(8f)
        val bh = bounds.height().coerceAtLeast(8f)

        // Render at 1.5x page resolution for crispness, capped to keep memory & bake time tiny
        var scale = 1.5f
        val maxEdge = 960f
        if (maxOf(bw, bh) * scale > maxEdge) {
            scale = maxEdge / maxOf(bw, bh)
        }
        val maxPixels = 520_000f
        if (bw * bh * scale * scale > maxPixels) {
            scale = kotlin.math.sqrt(maxPixels / (bw * bh))
        }
        scale = scale.coerceAtLeast(0.25f)

        val bmpW = ceil((bw * scale).toDouble()).toInt().coerceIn(8, 960)
        val bmpH = ceil((bh * scale).toDouble()).toInt().coerceIn(8, 960)
        val bmp = try {
            Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            return null
        }
        val off = Canvas(bmp)
        off.scale(bmpW / bw, bmpH / bh)
        off.translate(-bounds.left, -bounds.top)
        val seed = ((points[0].x.toInt() * 31) xor (points[0].y.toInt() * 17)) and 0x7fffffff
        stampPencilRange(off, points, 0, argb, width, feather, 0f, seed)
        return CachedPencilSprite(WeakReference(points), bounds, bmp)
    }

    /**
     * Stamps organic feathered graphite dabs for points from [startIdx] to `points.lastIndex`
     * using a strictly CONSTANT [step] (never rescaled by total stroke length, so dabs stay
     * 100% locked in place as you draw!). Returns `(carry, nextStampIdx)` for incremental continuation.
     */
    private fun stampPencilRange(
        canvas: Canvas,
        points: List<Point>,
        startIdx: Int,
        argb: Int,
        width: Float,
        feather: Float,
        initialCarry: Float,
        initialStampIdx: Int
    ): Pair<Float, Int> {
        val stamps = getPencilStamps(argb, feather)
        val step = (width * (0.34f - feather * 0.08f)).coerceIn(2.0f, maxOf(12f, width * 0.34f))
        val dest = RectF()
        var stampIdx = initialStampIdx
        var carry = initialCarry

        fun drawDab(x: Float, y: Float, pressure: Float, seed: Int) {
            val diam = width * (0.78f + pressure * 0.55f) * (1.15f + feather * 0.95f)
            val half = diam * 0.5f
            val jitterAmp = width * feather * 0.24f
            val jx = (hash1d(seed * 3 + 1) - 0.5f) * 2f * jitterAmp
            val jy = (hash1d(seed * 3 + 2) - 0.5f) * 2f * jitterAmp
            dest.set(x + jx - half, y + jy - half, x + jx + half, y + jy + half)
            canvas.drawBitmap(stamps[seed and 3], null, dest, stampPaint)
        }

        if (points.size == 1) {
            if (startIdx == 0) drawDab(points[0].x, points[0].y, points[0].pressure, stampIdx++)
            return 0f to stampIdx
        }

        val firstSeg = if (startIdx <= 0) {
            drawDab(points[0].x, points[0].y, points[0].pressure, stampIdx++)
            1
        } else {
            startIdx
        }

        for (i in firstSeg until points.size) {
            val a = points[i - 1]
            val b = points[i]
            val dx = b.x - a.x
            val dy = b.y - a.y
            val dist = hypot(dx, dy)
            if (dist < 0.25f) continue
            var pos = step - carry
            while (pos <= dist) {
                val t = pos / dist
                drawDab(a.x + dx * t, a.y + dy * t, a.pressure + (b.pressure - a.pressure) * t, stampIdx++)
                pos += step
            }
            carry = dist - (pos - step)
        }
        return carry to stampIdx
    }

    /** Generates 4 distinct 48x48 organic graphite splotch variants with feathered noisy edges. */
    private fun getPencilStamps(argbColor: Int, feather: Float): Array<Bitmap> {
        val fBucket = (feather * 10f).roundToInt().coerceIn(0, 10)
        val key = (argbColor.toLong() shl 8) or fBucket.toLong()
        pencilStampCache.get(key)?.let { return it }

        val f = fBucket / 10f
        val size = 48
        val half = (size - 1) * 0.5f
        val r = Color.red(argbColor)
        val g = Color.green(argbColor)
        val b = Color.blue(argbColor)
        val baseA = Color.alpha(argbColor)

        val variants = Array(4) { v ->
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val pixels = IntArray(size * size)
            val ox = v * 97
            val oy = v * 53
            val coreR = (0.76f - f * 0.48f).coerceIn(0.24f, 0.80f)
            for (y in 0 until size) {
                for (x in 0 until size) {
                    val nx = (x - half) / half
                    val ny = (y - half) / half
                    val d = hypot(nx, ny)
                    if (d >= 1f) {
                        pixels[y * size + x] = 0
                        continue
                    }
                    // Multi-scale organic blotch + paper-tooth noise
                    val fine = hash2d(x + ox, y + oy)
                    val med = hash2d((x + ox) / 2, (y + oy) / 2)
                    val coarse = hash2d((x + ox) / 4, (y + oy) / 4)
                    val grain = fine * 0.48f + med * 0.34f + coarse * 0.18f

                    // Distort radial silhouette organically so border is splotchy, never a clean circle
                    val warpedD = d + (coarse - 0.5f) * (0.18f + f * 0.36f)
                    if (warpedD >= 1f) {
                        pixels[y * size + x] = 0
                        continue
                    }
                    val radialMask = if (warpedD <= coreR) {
                        1f
                    } else {
                        ((1f - warpedD) / (1f - coreR).coerceAtLeast(0.08f)).coerceIn(0f, 1f)
                    }

                    // Splotchy threshold: outer region breaks into isolated graphite marks & specks
                    val threshold = 1f - radialMask * (0.90f - f * 0.18f)
                    val a = if (grain < threshold) {
                        0
                    } else {
                        val intensity = ((grain - threshold) / (1f - threshold).coerceAtLeast(0.08f)).coerceIn(0f, 1f)
                        (baseA * radialMask * (0.35f + 0.65f * intensity)).toInt().coerceIn(0, baseA)
                    }
                    pixels[y * size + x] = if (a > 0) Color.argb(a, r, g, b) else 0
                }
            }
            bmp.setPixels(pixels, 0, size, 0, 0, size, size)
            bmp
        }
        pencilStampCache.put(key, variants)
        return variants
    }

    /**
     * Draws one or more laser strokes as UNIFORM continuous smooth paths with
     * glowing neon bloom—each stroke retains its OWN color and width individually!
     */
    fun drawLaserStrokes(
        canvas: Canvas,
        strokes: List<LaserStroke>,
        life: Float,
        tailMode: Boolean,
        paint: Paint
    ) {
        if (strokes.isEmpty() || life <= 0.01f) return
        paint.reset()
        paint.isAntiAlias = true
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        val ease = life * life

        if (tailMode) {
            paint.style = Paint.Style.STROKE
            strokes.forEach { ls ->
                if (ls.points.size < 2) return@forEach
                val path = buildSmoothPath(ls.points)
                val r = Color.red(ls.color); val g = Color.green(ls.color); val b = Color.blue(ls.color)
                val w = ls.width.coerceIn(3f, 22f)

                paint.color = Color.argb((44 * ease).toInt().coerceIn(0, 255), r, g, b)
                paint.strokeWidth = w * 4.2f
                canvas.drawPath(path, paint)

                paint.color = Color.argb((105 * ease).toInt().coerceIn(0, 255), r, g, b)
                paint.strokeWidth = w * 2.4f
                canvas.drawPath(path, paint)

                paint.color = Color.argb((225 * life).toInt().coerceIn(0, 255), r, g, b)
                paint.strokeWidth = w * 1.35f
                canvas.drawPath(path, paint)

                paint.color = Color.argb((245 * life).toInt().coerceIn(0, 255), 255, 255, 255)
                paint.strokeWidth = w * 0.55f
                canvas.drawPath(path, paint)
            }
        }

        val lastLaser = strokes.lastOrNull() ?: return
        val tip = lastLaser.points.lastOrNull() ?: return
        val r = Color.red(lastLaser.color); val g = Color.green(lastLaser.color); val b = Color.blue(lastLaser.color)
        val w = lastLaser.width.coerceIn(3f, 22f)
        paint.style = Paint.Style.FILL
        paint.color = Color.argb((68 * ease).toInt().coerceIn(0, 255), r, g, b)
        canvas.drawCircle(tip.x, tip.y, w * 2.6f, paint)
        paint.color = Color.argb((205 * life).toInt().coerceIn(0, 255), r, g, b)
        canvas.drawCircle(tip.x, tip.y, w * 1.25f, paint)
        paint.color = Color.argb((255 * life).toInt().coerceIn(0, 255), 255, 255, 255)
        canvas.drawCircle(tip.x, tip.y, w * 0.58f, paint)
    }

    private fun drawTapeStroke(
        canvas: Canvas,
        points: List<Point>,
        color: Int,
        width: Float,
        revealed: Boolean,
        roundCap: Boolean,
        tapePattern: TapePattern,
        isRectTape: Boolean,
        paint: Paint
    ) {
        // True 4-corner rounded rectangle study tape (supports moving, stretching, and rotation!)
        if (isRectTape && points.size >= 4) {
            val tl = points[0]
            val tr = points[1]
            val bl = points[3]
            val w = hypot(tr.x - tl.x, tr.y - tl.y).coerceAtLeast(12f)
            val h = hypot(bl.x - tl.x, bl.y - tl.y).coerceAtLeast(12f)
            val angleDeg = Math.toDegrees(atan2((tr.y - tl.y).toDouble(), (tr.x - tl.x).toDouble())).toFloat()
            val cornerR = if (roundCap) (minOf(w, h) * 0.16f).coerceIn(6f, 18f) else 0f
            val localRect = RectF(0f, 0f, w, h)

            canvas.save()
            canvas.translate(tl.x, tl.y)
            if (abs(angleDeg) > 0.05f) canvas.rotate(angleDeg)
            if (revealed) {
                paint.style = Paint.Style.FILL
                paint.color = Color.argb(22, Color.red(color), Color.green(color), Color.blue(color))
                canvas.drawRoundRect(localRect, cornerR, cornerR, paint)
                paint.style = Paint.Style.STROKE
                paint.color = Color.argb(185, Color.red(color), Color.green(color), Color.blue(color))
                paint.strokeWidth = 3.0f
                paint.pathEffect = tapeDashEffect
                canvas.drawRoundRect(localRect, cornerR, cornerR, paint)
            } else {
                // Soft outer drop shadow underneath opaque tape
                paint.shader = null
                paint.style = Paint.Style.FILL
                paint.color = Color.argb(20, 0, 0, 0)
                canvas.drawRoundRect(RectF(-0.5f, 2.2f, w + 2.0f, h + 4.4f), cornerR + 1.2f, cornerR + 1.2f, paint)
                paint.color = Color.argb(38, 0, 0, 0)
                canvas.drawRoundRect(RectF(0.2f, 1.4f, w + 1.1f, h + 2.8f), cornerR + 0.4f, cornerR + 0.4f, paint)

                // Crisp 4x-supersampled upright tiled pattern (0.25f scale baked once in getTapeShader)
                paint.color = Color.rgb(Color.red(color), Color.green(color), Color.blue(color))
                paint.shader = getTapeShader(color, tapePattern)
                canvas.drawRoundRect(localRect, cornerR, cornerR, paint)
            }
            canvas.restore()
            clearPaintEffects(paint)
            return
        }

        val path = buildSmoothPath(points)
        val tapeW = width.coerceAtLeast(22f)
        paint.style = Paint.Style.STROKE
        paint.strokeCap = if (roundCap) Paint.Cap.ROUND else Paint.Cap.BUTT
        paint.strokeJoin = Paint.Join.ROUND

        if (revealed) {
            val clean = buildCleanTapeSilhouette(points, tapeW, roundCap, isRectTape = false, masks = emptyList(), paint = paint)
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(22, Color.red(color), Color.green(color), Color.blue(color))
            canvas.drawPath(clean, paint)
            paint.style = Paint.Style.STROKE
            paint.color = Color.argb(185, Color.red(color), Color.green(color), Color.blue(color))
            paint.strokeWidth = 3.0f
            paint.pathEffect = tapeDashEffect
            canvas.drawPath(clean, paint)
            clearPaintEffects(paint)
            return
        }

        // Soft outer drop shadow drawn first; the 100% opaque tape covers interior overlaps cleanly
        paint.shader = null
        canvas.save()
        canvas.translate(1.2f, 3.2f)
        paint.color = Color.argb(20, 0, 0, 0)
        paint.strokeWidth = tapeW + 2.8f
        if (points.size == 1) {
            paint.style = Paint.Style.FILL
            canvas.drawCircle(points[0].x, points[0].y, (tapeW + 2.8f) * 0.5f, paint)
            paint.style = Paint.Style.STROKE
        } else {
            canvas.drawPath(path, paint)
        }
        canvas.restore()

        canvas.save()
        canvas.translate(0.7f, 1.9f)
        paint.color = Color.argb(38, 0, 0, 0)
        paint.strokeWidth = tapeW + 0.8f
        if (points.size == 1) {
            paint.style = Paint.Style.FILL
            canvas.drawCircle(points[0].x, points[0].y, (tapeW + 0.8f) * 0.5f, paint)
            paint.style = Paint.Style.STROKE
        } else {
            canvas.drawPath(path, paint)
        }
        canvas.restore()

        // Crisp 4x-supersampled page-aligned pattern (0.25f scale baked once in getTapeShader!)
        paint.color = Color.rgb(Color.red(color), Color.green(color), Color.blue(color))
        paint.shader = getTapeShader(color, tapePattern)
        paint.strokeWidth = tapeW
        if (points.size == 1) {
            paint.style = Paint.Style.FILL
            canvas.drawCircle(points[0].x, points[0].y, tapeW * 0.5f, paint)
        } else {
            canvas.drawPath(path, paint)
        }
        clearPaintEffects(paint)
    }

    /**
     * Renders a revealed Study Tape with a clean non-intersecting outer perimeter
     * that removes internal overlapping passes (e.g. a filled-in circle) AND
     * recalculates the dotted boundary around any partial eraser cutouts.
     */
    private fun drawRevealedTapeWithPerimeter(
        canvas: Canvas,
        stroke: Stroke,
        masks: List<EraserMask>,
        paint: Paint
    ) {
        if (stroke.points.isEmpty()) return
        val tapeW = stroke.width.coerceAtLeast(22f)
        val cacheKey = computeTapeCacheKey(stroke, masks)
        val silhouette = tapeOutlineCache.get(cacheKey) ?: buildCleanTapeSilhouette(
            points = stroke.points,
            tapeW = tapeW,
            roundCap = stroke.roundCap,
            isRectTape = stroke.isRectTape,
            masks = masks,
            paint = paint
        ).also { tapeOutlineCache.put(cacheKey, it) }

        if (silhouette.isEmpty) return
        val color = stroke.color
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(22, Color.red(color), Color.green(color), Color.blue(color))
        canvas.drawPath(silhouette, paint)
        paint.style = Paint.Style.STROKE
        paint.color = Color.argb(185, Color.red(color), Color.green(color), Color.blue(color))
        paint.strokeWidth = 3.0f
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.pathEffect = tapeDashEffect
        canvas.drawPath(silhouette, paint)
        clearPaintEffects(paint)
    }

    private fun computeTapeCacheKey(stroke: Stroke, masks: List<EraserMask>): Int {
        var h = stroke.points.size
        if (stroke.points.isNotEmpty()) {
            h = 31 * h + stroke.points.first().x.toBits()
            h = 31 * h + stroke.points.first().y.toBits()
            h = 31 * h + stroke.points.last().x.toBits()
            h = 31 * h + stroke.points.last().y.toBits()
            h = 31 * h + stroke.points[stroke.points.size / 2].x.toBits()
        }
        h = 31 * h + stroke.width.toBits()
        h = 31 * h + (if (stroke.roundCap) 1 else 0)
        h = 31 * h + (if (stroke.isRectTape) 2 else 0)
        h = 31 * h + masks.size
        for (m in masks) {
            h = 31 * h + m.points.size
            h = 31 * h + m.width.toBits()
            if (m.points.isNotEmpty()) {
                h = 31 * h + m.points.first().x.toBits()
                h = 31 * h + m.points.last().x.toBits()
                h = 31 * h + m.points.last().y.toBits()
            }
        }
        return h
    }

    /**
     * Ultra-fast (~1–2 ms) raster alpha-mask + Marching Squares contour builder for
     * Study Tape silhouettes. Replaces O(N²) Skia `Path.op` so opening notes with
     * tapes is instant and revealed filled-in or partially erased tapes show a clean,
     * non-intersecting dotted outer perimeter.
     */
    private fun buildCleanTapeSilhouette(
        points: List<Point>,
        tapeW: Float,
        roundCap: Boolean,
        isRectTape: Boolean,
        masks: List<EraserMask>,
        paint: Paint
    ): Path {
        val clean = Path()
        if (points.isEmpty()) return clean

        // Fast exact path for unmasked rectangle tape (0.01ms!)
        if (isRectTape && points.size >= 4 && masks.isEmpty()) {
            val tl = points[0]; val tr = points[1]; val bl = points[3]
            val w = hypot(tr.x - tl.x, tr.y - tl.y).coerceAtLeast(12f)
            val h = hypot(bl.x - tl.x, bl.y - tl.y).coerceAtLeast(12f)
            val angleDeg = Math.toDegrees(atan2((tr.y - tl.y).toDouble(), (tr.x - tl.x).toDouble())).toFloat()
            val cornerR = if (roundCap) (minOf(w, h) * 0.16f).coerceIn(6f, 18f) else 0f
            clean.addRoundRect(RectF(0f, 0f, w, h), cornerR, cornerR, Path.Direction.CW)
            val m = Matrix()
            if (abs(angleDeg) > 0.05f) m.postRotate(angleDeg)
            m.postTranslate(tl.x, tl.y)
            clean.transform(m)
            return clean
        }

        // Compute tight bounding box in page units
        val pad = tapeW * 0.65f + 10f
        val bounds = pointsBounds(points, pad) ?: return clean
        val bw = bounds.width().coerceAtLeast(16f)
        val bh = bounds.height().coerceAtLeast(16f)

        // Compact grid capped at 148px on longest side (~15–22 KB total, traced in ~1ms!)
        val maxDim = 148f
        val gridScale = minOf(maxDim / maxOf(bw, bh), 0.55f).coerceAtLeast(0.08f)
        val borderPx = 3
        val gw = (bw * gridScale).roundToInt().coerceIn(12, 160) + borderPx * 2
        val gh = (bh * gridScale).roundToInt().coerceIn(12, 160) + borderPx * 2
        val originX = bounds.left - borderPx / gridScale
        val originY = bounds.top - borderPx / gridScale

        val maskBmp = Bitmap.createBitmap(gw, gh, Bitmap.Config.ALPHA_8)
        try {
            val mc = Canvas(maskBmp)
            mc.scale(gridScale, gridScale)
            mc.translate(-originX, -originY)

            val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                alpha = 255
            }
            if (isRectTape && points.size >= 4) {
                val tl = points[0]; val tr = points[1]; val bl = points[3]
                val w = hypot(tr.x - tl.x, tr.y - tl.y).coerceAtLeast(12f)
                val h = hypot(bl.x - tl.x, bl.y - tl.y).coerceAtLeast(12f)
                val angleDeg = Math.toDegrees(atan2((tr.y - tl.y).toDouble(), (tr.x - tl.x).toDouble())).toFloat()
                val cornerR = if (roundCap) (minOf(w, h) * 0.16f).coerceIn(6f, 18f) else 0f
                fillP.style = Paint.Style.FILL
                mc.save()
                mc.translate(tl.x, tl.y)
                if (abs(angleDeg) > 0.05f) mc.rotate(angleDeg)
                mc.drawRoundRect(RectF(0f, 0f, w, h), cornerR, cornerR, fillP)
                mc.restore()
            } else if (points.size == 1) {
                fillP.style = Paint.Style.FILL
                mc.drawCircle(points[0].x, points[0].y, tapeW * 0.5f, fillP)
            } else {
                fillP.style = Paint.Style.STROKE
                fillP.strokeWidth = tapeW
                fillP.strokeCap = if (roundCap) Paint.Cap.ROUND else Paint.Cap.BUTT
                fillP.strokeJoin = Paint.Join.ROUND
                mc.drawPath(buildSmoothPath(points), fillP)
            }

            // Punch out all committed eraser masks directly on the raster mask (O(N), ~0.05ms!)
            if (masks.isNotEmpty()) {
                val clearP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                }
                for (m in masks) {
                    if (m.points.isEmpty()) continue
                    val mw = m.width.coerceAtLeast(4f)
                    if (m.points.size == 1) {
                        clearP.style = Paint.Style.FILL
                        mc.drawCircle(m.points[0].x, m.points[0].y, mw * 0.5f, clearP)
                    } else {
                        clearP.style = Paint.Style.STROKE
                        clearP.strokeWidth = mw
                        mc.drawPath(buildSmoothPath(m.points), clearP)
                    }
                }
            }

            val buf = java.nio.ByteBuffer.allocate(gw * gh)
            maskBmp.copyPixelsToBuffer(buf)
            val loops = TapeContourTracer.extractLoops(buf.array(), gw, gh, originX, originY, gridScale)
            clean.fillType = Path.FillType.EVEN_ODD
            for (loop in loops) {
                if (loop.size < 3) continue
                clean.moveTo(loop[0].x, loop[0].y)
                for (i in 1 until loop.size) {
                    clean.lineTo(loop[i].x, loop[i].y)
                }
                clean.close()
            }
        } finally {
            maskBmp.recycle()
        }
        return clean
    }

    /**
     * Generates a razor-sharp 4x-supersampled (256x256, scaled 0.25x -> 64 page-unit tile)
     * 100% opaque Study Tape shader tinted from the selected palette color.
     */
    private fun getTapeShader(color: Int, pattern: TapePattern): BitmapShader {
        val key = (color.toLong() shl 8) or pattern.ordinal.toLong()
        tapeShaderCache.get(key)?.let { return it }

        val size = 256
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        val base = Color.rgb(r, g, b)
        c.drawColor(base)

        val lum = (r * 299 + g * 587 + b * 114) / 1000
        // Crisp bright white/pastel motif contrast (like real washi tape); gently darken only if base is nearly white
        fun blendTowardWhite(t: Float): Int = Color.rgb(
            (r + (255 - r) * t).roundToInt().coerceIn(0, 255),
            (g + (255 - g) * t).roundToInt().coerceIn(0, 255),
            (b + (255 - b) * t).roundToInt().coerceIn(0, 255)
        )
        val motifColor = when {
            lum > 235 -> darkenColor(base, 0.84f)
            pattern == TapePattern.CHECKER -> blendTowardWhite(0.68f)
            pattern == TapePattern.STRIPED -> blendTowardWhite(0.86f)
            else -> blendTowardWhite(0.76f)
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = motifColor }

        when (pattern) {
            TapePattern.SOLID -> Unit
            TapePattern.STRIPED -> {
                // Crisp 45-degree diagonal stripes extended well beyond [0, size] on both ends
                // so perpendicular stroke caps NEVER notch the y=0 / y=size tile boundaries!
                p.style = Paint.Style.STROKE
                p.strokeWidth = 18f
                val ext = 64f
                for (offset in -size * 2..size * 2 step 64) {
                    c.drawLine(offset - ext, size + ext, offset + size + ext, -ext, p)
                }
            }
            TapePattern.DOTS -> {
                // Crisp staggered polka dots inside 64x64 cells (16 page units)
                p.style = Paint.Style.FILL
                for (row in 0 until 4) {
                    val cy = row * 64f + 32f
                    for (col in 0 until 4) {
                        val cx = col * 64f + if (row % 2 == 1) 48f else 16f
                        c.drawCircle(cx, cy, 13.5f, p)
                    }
                }
            }
            TapePattern.GRID -> {
                // Crisp fine grid lines extended past tile bounds so junctions stay uniform
                p.style = Paint.Style.STROKE
                p.strokeWidth = 8f
                for (k in 0 until 4) {
                    val pos = k * 64f + 32f
                    c.drawLine(pos, -32f, pos, size + 32f, p)
                    c.drawLine(-32f, pos, size + 32f, pos, p)
                }
            }
            TapePattern.CHECKER -> {
                // Crisp bold 2x2 gingham/checker squares (128px = 32 page units each, just like FreeNotes!)
                p.style = Paint.Style.FILL
                val cell = 128f
                for (row in 0 until 2) {
                    for (col in 0 until 2) {
                        if ((row + col) % 2 == 0) {
                            c.drawRect(col * cell, row * cell, (col + 1) * cell, (row + 1) * cell, p)
                        }
                    }
                }
            }
            TapePattern.WAVY -> {
                // Smooth 4x-supersampled sine waves extended past x=0 and x=size so curves cross
                // tile boundaries at exact continuous tangent with zero pinched caps!
                p.style = Paint.Style.STROKE
                p.strokeWidth = 14f
                p.strokeCap = Paint.Cap.BUTT
                p.strokeJoin = Paint.Join.ROUND
                for (baseY in listOf(64f, 192f)) {
                    val wave = Path()
                    for (x in -64..(size + 64) step 2) {
                        val y = baseY + sin(x / 128.0 * 2.0 * PI).toFloat() * 20f
                        if (x == -64) wave.moveTo(x.toFloat(), y) else wave.lineTo(x.toFloat(), y)
                    }
                    c.drawPath(wave, p)
                }
            }
        }
        return BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).also { shader ->
            val m = Matrix()
            m.setScale(0.25f, 0.25f)
            shader.setLocalMatrix(m)
            tapeShaderCache.put(key, shader)
        }
    }

    private fun buildSmoothPath(points: List<Point>, cacheable: Boolean = false): Path {
        if (cacheable) {
            val key = System.identityHashCode(points)
            val hit = smoothPathCache.get(key)
            if (hit != null && hit.ref.get() === points && hit.size == points.size) return hit.path
            val built = buildSmoothPathUncached(points)
            smoothPathCache.put(key, CachedSmoothPath(WeakReference(points), points.size, built))
            return built
        }
        return buildSmoothPathUncached(points)
    }

    private fun buildSmoothPathUncached(points: List<Point>): Path = Path().apply {
        moveTo(points[0].x, points[0].y)
        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val cur = points[i]
            quadTo(prev.x, prev.y, (prev.x + cur.x) * 0.5f, (prev.y + cur.y) * 0.5f)
        }
        lineTo(points.last().x, points.last().y)
    }

    private fun buildDecorativePath(points: List<Point>, width: Float, zigzag: Boolean): Path {
        val path = Path()
        if (points.size < 2) return path
        val step = maxOf(3f, width * 0.7f)
        val waveLen = maxOf(16f, width * 4.2f)
        val amp = maxOf(3.2f, width * 0.85f)
        var accDist = 0f
        var started = false

        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            val dx = b.x - a.x
            val dy = b.y - a.y
            val segLen = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (segLen < 0.5f) continue
            val nx = -dy / segLen
            val ny = dx / segLen
            val steps = ceil((segLen / step).toDouble()).toInt().coerceAtLeast(1)
            for (s in 0..steps) {
                val t = s.toFloat() / steps
                val bx = a.x + dx * t
                val by = a.y + dy * t
                val d = accDist + segLen * t
                val phase = (d / waveLen) % 1f
                val offset = if (zigzag) {
                    (if (phase < 0.5f) (phase * 4f - 1f) else (3f - phase * 4f)) * amp
                } else {
                    sin(phase * 2.0 * PI).toFloat() * amp
                }
                val px = bx + nx * offset
                val py = by + ny * offset
                if (!started) { path.moveTo(px, py); started = true } else path.lineTo(px, py)
            }
            accDist += segLen
        }
        return path
    }

    private fun buildDoublePaths(points: List<Point>, offset: Float): Pair<Path, Path> {
        val p1 = Path(); val p2 = Path()
        if (points.size < 2) return p1 to p2
        for (i in points.indices) {
            val prev = points[(i - 1).coerceAtLeast(0)]
            val next = points[(i + 1).coerceAtMost(points.lastIndex)]
            val dx = next.x - prev.x
            val dy = next.y - prev.y
            val len = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(0.01f)
            val nx = -dy / len
            val ny = dx / len
            val x1 = points[i].x + nx * offset
            val y1 = points[i].y + ny * offset
            val x2 = points[i].x - nx * offset
            val y2 = points[i].y - ny * offset
            if (i == 0) { p1.moveTo(x1, y1); p2.moveTo(x2, y2) } else { p1.lineTo(x1, y1); p2.lineTo(x2, y2) }
        }
        return p1 to p2
    }

    private fun hash1d(seed: Int): Float {
        var n = seed * 374761393 + 668265263
        n = (n xor (n ushr 13)) * 1274126177
        n = n xor (n ushr 16)
        return ((n and 0x7fffffff) % 10000) / 10000f
    }

    private fun hash2d(x: Int, y: Int): Float {
        var n = x * 374761393 + y * 668265263
        n = (n xor (n ushr 13)) * 1274126177
        n = n xor (n ushr 16)
        return ((n and 0x7fffffff) % 10000) / 10000f
    }

    private fun clearPaintEffects(paint: Paint) {
        paint.pathEffect = null
        paint.shader = null
        paint.xfermode = null
    }

    private fun darkenColor(color: Int, factor: Float): Int = Color.argb(
        Color.alpha(color),
        (Color.red(color) * factor).toInt().coerceIn(0, 255),
        (Color.green(color) * factor).toInt().coerceIn(0, 255),
        (Color.blue(color) * factor).toInt().coerceAtMost(255)
    )
}
