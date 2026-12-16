package org.opennote.app

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import android.util.LruCache
import org.opennote.core.ColorHex
import org.opennote.core.CoverStyle
import org.opennote.core.Page
import org.opennote.core.PageItemKind
import org.opennote.core.PageObject
import org.opennote.core.PageTemplate
import org.opennote.core.Point
import org.opennote.core.Stroke
import org.opennote.core.StrokeStyle
import org.opennote.core.Tool
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Renders writable cover pages, regular pages, infinite whiteboards, all 8
 * template patterns, procedural graphite pencil texture, rich brush styles,
 * round/flat caps for highlighter & study tape, uniform glowing laser beams,
 * layers, sticky notes, hyperlinks, and rich text objects.
 */
object PageRenderer {

    private val pencilShaderCache = object : LruCache<Int, BitmapShader>(24) {}
    private val multiplyXfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)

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
        highlighterMultiply: Boolean = false,
        hiddenObjectId: String? = null
    ) {
        val visibleLayers = page.layers.filter { it.visible }.map { it.id }.toSet()

        if (page.isCover && page.coverStyle != CoverStyle.NONE) {
            drawCoverBackdrop(canvas, page, patternPaint)
        } else {
            patternPaint.style = Paint.Style.FILL
            patternPaint.color = if (smartDarkInversion) invertPaperColor(page.paperColor) else page.paperColor
            canvas.drawRect(0f, 0f, page.width, page.height, patternPaint)

            if (bgBitmap != null && !bgBitmap.isRecycled) {
                canvas.drawBitmap(bgBitmap, null, RectF(0f, 0f, page.width, page.height), bitmapPaint)
            }

            val patColor = if (smartDarkInversion) invertInkColor(page.patternColor) else page.patternColor
            drawPattern(
                canvas, page.template, page.patternSpacing, patColor,
                0f, 0f, page.width, page.height, patternPaint, scaleHint
            )
        }

        page.objects.forEach { obj ->
            if (obj.layerId in visibleLayers && obj.id != hiddenObjectId) {
                drawObject(canvas, obj, assetLookup, strokePaint, bitmapPaint, smartDarkInversion)
            }
        }

        page.strokes.forEach { stroke ->
            if (stroke.layerId in visibleLayers) {
                drawStroke(
                    canvas, stroke, strokePaint, smartDarkInversion,
                    allTapeRevealed = allTapeRevealed,
                    highlighterMultiply = highlighterMultiply
                )
            }
        }
    }

    /** Renders a writable notebook cover page (spine, subtle binding groove, and label plate). */
    private fun drawCoverBackdrop(canvas: Canvas, page: Page, paint: Paint) {
        val mainColor = runCatching { ColorHex.parse(page.coverStyle.colorHex) }.getOrDefault(page.paperColor)
        val accentColor = runCatching { ColorHex.parse(page.coverStyle.accentHex) }.getOrDefault(darkenColor(mainColor, 0.72f))

        paint.reset(); paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = mainColor
        canvas.drawRect(0f, 0f, page.width, page.height, paint)

        // Binding spine strip on the left
        val spineW = (page.width * 0.085f).coerceIn(50f, 110f)
        paint.color = accentColor
        canvas.drawRect(0f, 0f, spineW, page.height, paint)

        // Subtle binding crease shadow
        paint.color = Color.argb(45, 0, 0, 0)
        canvas.drawRect(spineW, 0f, spineW + 6f, page.height, paint)
        paint.color = Color.argb(45, 255, 255, 255)
        canvas.drawRect(spineW + 6f, 0f, spineW + 10f, page.height, paint)

        // Decorative title label frame (users can write or place text right inside it!)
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
                paint.style = Paint.Style.FILL
                val radius = (1.6f / scaleHint.coerceAtLeast(0.35f)).coerceIn(1.2f, 4f)
                var y = ceil(top / effectiveStep) * effectiveStep
                while (y <= bottom) {
                    var x = ceil(left / effectiveStep) * effectiveStep
                    while (x <= right) { canvas.drawCircle(x, y, radius, paint); x += effectiveStep }
                    y += effectiveStep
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
                var y = top + staffGap * 0.55f
                while (y + lineGap * 4 <= bottom - 20f) {
                    for (s in 0 until 5) {
                        val ly = y + s * lineGap
                        canvas.drawLine(left + 32f, ly, right - 32f, ly, paint)
                    }
                    y += staffGap
                }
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
        var x = ceil(left / step) * step
        while (x <= right) { canvas.drawLine(x, top, x, bottom, paint); x += step }
        var y = ceil(top / step) * step
        while (y <= bottom) { canvas.drawLine(left, y, right, y, paint); y += step }
    }

    private fun drawRuleLines(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, step: Float, paint: Paint) {
        paint.style = Paint.Style.STROKE
        val firstY = maxOf(floor(top / step) * step, top + step * 0.5f)
        var y = ceil(firstY / step) * step
        while (y <= bottom) { canvas.drawLine(left, y, right, y, paint); y += step }
    }

    fun drawObject(
        canvas: Canvas,
        obj: PageObject,
        assetLookup: (String) -> Bitmap?,
        paint: Paint,
        bitmapPaint: Paint,
        smartDarkInversion: Boolean = false
    ) {
        val rect = RectF(obj.x, obj.y, obj.x + obj.width, obj.y + obj.height)
        when (obj.kind) {
            PageItemKind.IMAGE -> {
                val bmp = obj.assetPath?.let(assetLookup)
                if (bmp != null && !bmp.isRecycled) {
                    canvas.drawBitmap(bmp, null, rect, bitmapPaint)
                }
            }
            PageItemKind.STICKER -> {
                val c = if (smartDarkInversion) invertInkColor(obj.color) else obj.color
                StickerRenderer.drawSticker(canvas, obj.stickerId ?: "star", rect, c, paint)
            }
            PageItemKind.TEXT -> {
                if (obj.bgColor != 0) {
                    paint.reset(); paint.isAntiAlias = true
                    paint.style = Paint.Style.FILL; paint.color = obj.bgColor
                    canvas.drawRoundRect(rect, 10f, 10f, paint)
                }
                val c = if (smartDarkInversion && obj.bgColor == 0) invertInkColor(obj.color) else obj.color
                val tp = makeTextPaint(c, obj.fontSize, obj.bold, obj.italic, obj.underline, obj.strikethrough)
                val pad = if (obj.bgColor != 0) 12f else 0f
                val availW = (obj.width - pad * 2f).toInt().coerceAtLeast(40)
                val layout = StaticLayout.Builder.obtain(obj.text, 0, obj.text.length, tp, availW).build()
                canvas.save()
                canvas.translate(obj.x + pad, obj.y + pad)
                layout.draw(canvas)
                canvas.restore()
            }
            PageItemKind.STICKY_NOTE -> {
                val bg = if (obj.bgColor != 0) obj.bgColor else Color.parseColor("#FFFFF59D")
                paint.reset(); paint.isAntiAlias = true
                paint.style = Paint.Style.FILL
                paint.color = Color.argb(42, 0, 0, 0)
                canvas.drawRoundRect(RectF(rect.left + 4f, rect.top + 6f, rect.right + 4f, rect.bottom + 6f), 14f, 14f, paint)
                paint.color = bg
                canvas.drawRoundRect(rect, 14f, 14f, paint)
                val headerColor = darkenColor(bg, 0.88f)
                paint.color = headerColor
                canvas.drawRoundRect(RectF(rect.left, rect.top, rect.right, rect.top + 28f), 14f, 14f, paint)
                canvas.drawRect(rect.left, rect.top + 14f, rect.right, rect.top + 28f, paint)
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.6f; paint.color = darkenColor(bg, 0.72f)
                canvas.drawRoundRect(rect, 14f, 14f, paint)
                val tp = makeTextPaint(obj.color, obj.fontSize.coerceAtLeast(18f), obj.bold, obj.italic, obj.underline, obj.strikethrough)
                val layout = StaticLayout.Builder.obtain(obj.text, 0, obj.text.length, tp, (obj.width - 28f).toInt().coerceAtLeast(40)).build()
                canvas.save()
                canvas.clipRect(RectF(rect.left + 10f, rect.top + 32f, rect.right - 10f, rect.bottom - 10f))
                canvas.translate(rect.left + 14f, rect.top + 36f)
                layout.draw(canvas)
                canvas.restore()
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
                val tp = makeTextPaint(accent, obj.fontSize.coerceIn(16f, 34f), bold = true, italic = false, underline = true, strikethrough = false)
                val layout = StaticLayout.Builder.obtain(label, 0, label.length, tp, (obj.width - 24f).toInt().coerceAtLeast(40)).build()
                canvas.save()
                canvas.translate(rect.left + 12f, rect.top + ((rect.height() - layout.height) * 0.5f).coerceAtLeast(6f))
                layout.draw(canvas)
                canvas.restore()
            }
        }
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
        highlighterMultiply: Boolean = false
    ) {
        val c = if (smartDarkInversion && stroke.tool != Tool.HIGHLIGHTER && stroke.tool != Tool.LASER && stroke.tool != Tool.TAPE) {
            invertInkColor(stroke.color)
        } else stroke.color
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
            highlighterMultiply = highlighterMultiply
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
        highlighterMultiply: Boolean = false
    ) {
        if (points.isEmpty()) return
        paint.pathEffect = null
        paint.shader = null
        paint.xfermode = null

        if (tool == Tool.TAPE) {
            drawTapeStroke(canvas, points, color, width, revealed, roundCap, paint)
            return
        }

        val clampedOp = opacity.coerceIn(0.08f, 1f)
        val isHighlighter = tool == Tool.HIGHLIGHTER
        val isPencil = tool == Tool.PENCIL
        val isLaser = tool == Tool.LASER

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

        if (isHighlighter && highlighterMultiply) {
            paint.xfermode = multiplyXfermode
        }
        if (isPencil) {
            paint.shader = getPencilShader(effectiveColor)
        }

        when (style) {
            StrokeStyle.DASHED -> paint.pathEffect = DashPathEffect(floatArrayOf(width * 3.2f, width * 2.1f), 0f)
            StrokeStyle.DOTTED -> {
                paint.strokeCap = Paint.Cap.ROUND
                paint.pathEffect = DashPathEffect(floatArrayOf(0.5f, width * 2.2f), 0f)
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

        if (isHighlighter || tool == Tool.BALLPOINT || isLaser || style != StrokeStyle.SOLID || points.size == 2) {
            val path = buildSmoothPath(points)
            paint.strokeWidth = if (isLaser) width * 1.4f else width
            canvas.drawPath(path, paint)
            clearPaintEffects(paint)
            return
        }

        if (isPencil) {
            val path = buildSmoothPath(points)
            val avgPressure = points.map { it.pressure }.average().toFloat().coerceIn(0.2f, 1f)
            paint.strokeWidth = width * (0.68f + avgPressure * 0.52f)
            canvas.drawPath(path, paint)
            val coreColor = Color.argb((baseAlpha * 0.55f).toInt().coerceIn(15, 190), Color.red(color), Color.green(color), Color.blue(color))
            paint.color = coreColor
            paint.shader = getPencilShader(coreColor)
            paint.strokeWidth = (paint.strokeWidth * 0.58f).coerceAtLeast(1.2f)
            canvas.drawPath(path, paint)
            clearPaintEffects(paint)
            return
        }

        // Fountain pen: pressure-sensitive smooth segments.
        var prevMidX = points[0].x
        var prevMidY = points[0].y
        val seg = Path()
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            val midX = (a.x + b.x) * 0.5f
            val midY = (a.y + b.y) * 0.5f
            seg.reset()
            seg.moveTo(prevMidX, prevMidY)
            seg.quadTo(a.x, a.y, midX, midY)
            paint.strokeWidth = width * (0.48f + b.pressure * 0.82f)
            canvas.drawPath(seg, paint)
            prevMidX = midX
            prevMidY = midY
        }
        paint.strokeWidth = width * (0.48f + points.last().pressure * 0.82f)
        canvas.drawLine(prevMidX, prevMidY, points.last().x, points.last().y, paint)
        clearPaintEffects(paint)
    }

    /**
     * Draws one or more laser strokes as UNIFORM continuous smooth paths with
     * glowing neon bloom (no dotted segments!). All strokes fade smoothly
     * together according to [life] (1.0 while held down -> 0.0 after lift).
     */
    fun drawLaserStrokes(
        canvas: Canvas,
        strokes: List<List<Point>>,
        color: Int,
        baseWidth: Float,
        life: Float,
        tailMode: Boolean,
        paint: Paint
    ) {
        if (strokes.isEmpty() || life <= 0.01f) return
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND

        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        val w = baseWidth.coerceIn(3f, 18f)
        val ease = life * life

        if (tailMode) {
            val paths = strokes.mapNotNull { pts ->
                if (pts.size >= 2) buildSmoothPath(pts) else null
            }
            if (paths.isNotEmpty()) {
                // Pass 1: Wide outer bloom halo
                paint.color = Color.argb((44 * ease).toInt().coerceIn(0, 255), r, g, b)
                paint.strokeWidth = w * 4.2f
                paths.forEach { canvas.drawPath(it, paint) }

                // Pass 2: Mid neon bloom
                paint.color = Color.argb((105 * ease).toInt().coerceIn(0, 255), r, g, b)
                paint.strokeWidth = w * 2.4f
                paths.forEach { canvas.drawPath(it, paint) }

                // Pass 3: Solid uniform neon beam
                paint.color = Color.argb((225 * life).toInt().coerceIn(0, 255), r, g, b)
                paint.strokeWidth = w * 1.35f
                paths.forEach { canvas.drawPath(it, paint) }

                // Pass 4: Uniform white-hot inner laser core
                paint.color = Color.argb((245 * life).toInt().coerceIn(0, 255), 255, 255, 255)
                paint.strokeWidth = w * 0.55f
                paths.forEach { canvas.drawPath(it, paint) }
            }
        }

        // Glowing tip orb at the newest laser point
        val tip = strokes.lastOrNull()?.lastOrNull() ?: return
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
        paint: Paint
    ) {
        val path = buildSmoothPath(points)
        val tapeW = width.coerceAtLeast(22f)
        paint.style = Paint.Style.STROKE
        paint.strokeCap = if (roundCap) Paint.Cap.ROUND else Paint.Cap.BUTT
        paint.strokeJoin = Paint.Join.ROUND

        if (revealed) {
            paint.color = Color.argb(46, Color.red(color), Color.green(color), Color.blue(color))
            paint.strokeWidth = tapeW
            canvas.drawPath(path, paint)
            paint.color = Color.argb(135, Color.red(color), Color.green(color), Color.blue(color))
            paint.strokeWidth = 2.4f
            paint.pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
            canvas.drawPath(path, paint)
            clearPaintEffects(paint)
            return
        }

        // Solid opaque masking tape body
        paint.color = Color.argb(246, Color.red(color), Color.green(color), Color.blue(color))
        paint.strokeWidth = tapeW
        canvas.drawPath(path, paint)

        // Subtle contrasting dashed center stripe so tape reads clearly as study cover
        val lum = (Color.red(color) * 299 + Color.green(color) * 587 + Color.blue(color) * 114) / 1000
        paint.color = if (lum > 140) Color.argb(65, 0, 0, 0) else Color.argb(75, 255, 255, 255)
        paint.strokeWidth = (tapeW * 0.14f).coerceIn(2f, 6f)
        paint.pathEffect = DashPathEffect(floatArrayOf(14f, 12f), 0f)
        canvas.drawPath(path, paint)
        clearPaintEffects(paint)
    }

    private fun buildSmoothPath(points: List<Point>): Path = Path().apply {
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

    private fun getPencilShader(argbColor: Int): BitmapShader {
        pencilShaderCache.get(argbColor)?.let { return it }
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val r = Color.red(argbColor)
        val g = Color.green(argbColor)
        val b = Color.blue(argbColor)
        val baseA = Color.alpha(argbColor)
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val h1 = hash2d(x, y)
                val h2 = hash2d(x / 2, y / 2)
                val tooth = (h1 * 0.62f + h2 * 0.38f)
                val grainAlpha = when {
                    tooth < 0.24f -> (baseA * 0.14f).toInt()
                    tooth < 0.45f -> (baseA * 0.52f).toInt()
                    else -> (baseA * (0.72f + (tooth - 0.45f) * 0.5f)).toInt().coerceAtMost(baseA)
                }
                pixels[y * size + x] = Color.argb(grainAlpha.coerceIn(0, 255), r, g, b)
            }
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        return BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).also {
            pencilShaderCache.put(argbColor, it)
        }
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

    private fun invertPaperColor(color: Int): Int {
        val lum = (Color.red(color) * 299 + Color.green(color) * 587 + Color.blue(color) * 114) / 1000
        return if (lum > 140) Color.parseColor("#FF16181D") else color
    }

    private fun invertInkColor(color: Int): Int {
        val lum = (Color.red(color) * 299 + Color.green(color) * 587 + Color.blue(color) * 114) / 1000
        return if (lum < 85) Color.parseColor("#FFE5E7EB") else color
    }
}
