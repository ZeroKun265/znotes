package org.opennote.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.StaticLayout
import android.text.TextPaint
import org.opennote.core.Page
import org.opennote.core.PageItemKind
import org.opennote.core.PageObject
import org.opennote.core.PageTemplate
import org.opennote.core.Point
import org.opennote.core.Stroke
import org.opennote.core.Tool
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Renders pages, infinite whiteboards, all 8 template patterns, brush types
 * (fountain, ballpoint, pencil, highlighter, laser), layers, and embedded objects.
 */
object PageRenderer {

    fun drawPage(
        canvas: Canvas,
        page: Page,
        bgBitmap: Bitmap?,
        assetLookup: (String) -> Bitmap?,
        strokePaint: Paint,
        patternPaint: Paint,
        bitmapPaint: Paint,
        scaleHint: Float = 1f,
        smartDarkInversion: Boolean = false
    ) {
        val visibleLayers = page.layers.filter { it.visible }.map { it.id }.toSet()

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

        page.objects.forEach { obj ->
            if (obj.layerId in visibleLayers) {
                drawObject(canvas, obj, assetLookup, strokePaint, bitmapPaint, smartDarkInversion)
            }
        }

        page.strokes.forEach { stroke ->
            if (stroke.layerId in visibleLayers) {
                drawStroke(canvas, stroke, strokePaint, smartDarkInversion)
            }
        }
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
                val c = if (smartDarkInversion) invertInkColor(obj.color) else obj.color
                val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = c; textSize = obj.fontSize }
                val layout = StaticLayout.Builder.obtain(obj.text, 0, obj.text.length, tp, obj.width.toInt().coerceAtLeast(40)).build()
                canvas.save()
                canvas.translate(obj.x, obj.y)
                layout.draw(canvas)
                canvas.restore()
            }
        }
    }

    fun drawStroke(canvas: Canvas, stroke: Stroke, paint: Paint, smartDarkInversion: Boolean = false) {
        val c = if (smartDarkInversion && stroke.tool != Tool.HIGHLIGHTER && stroke.tool != Tool.LASER) {
            invertInkColor(stroke.color)
        } else stroke.color
        drawPoints(canvas, stroke.points, c, stroke.width, stroke.tool, paint)
    }

    fun drawPoints(
        canvas: Canvas,
        points: List<Point>,
        color: Int,
        width: Float,
        tool: Tool,
        paint: Paint
    ) {
        if (points.isEmpty()) return
        paint.pathEffect = null
        val isHighlighter = tool == Tool.HIGHLIGHTER
        val isPencil = tool == Tool.PENCIL
        val isLaser = tool == Tool.LASER
        paint.style = Paint.Style.STROKE
        paint.strokeCap = if (isHighlighter) Paint.Cap.SQUARE else Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = when {
            isHighlighter -> Color.argb(96, Color.red(color), Color.green(color), Color.blue(color))
            isPencil -> Color.argb(185, Color.red(color), Color.green(color), Color.blue(color))
            isLaser -> Color.argb(220, 239, 68, 68)
            else -> color
        }
        if (isPencil) paint.pathEffect = DashPathEffect(floatArrayOf(2.5f, 1.2f), 0f)

        if (points.size == 1) {
            paint.strokeWidth = width
            canvas.drawPoint(points[0].x, points[0].y, paint)
            paint.pathEffect = null
            return
        }

        if (isHighlighter || tool == Tool.BALLPOINT || isLaser || points.size == 2) {
            val path = Path()
            path.moveTo(points[0].x, points[0].y)
            for (i in 1 until points.size) {
                val prev = points[i - 1]
                val cur = points[i]
                path.quadTo(prev.x, prev.y, (prev.x + cur.x) * 0.5f, (prev.y + cur.y) * 0.5f)
            }
            path.lineTo(points.last().x, points.last().y)
            paint.strokeWidth = if (isLaser) width * 1.4f else width
            canvas.drawPath(path, paint)
            paint.pathEffect = null
            return
        }

        // Fountain pen & pencil: pressure-sensitive smooth segments.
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
            paint.strokeWidth = width * (0.52f + b.pressure * 0.78f)
            canvas.drawPath(seg, paint)
            prevMidX = midX
            prevMidY = midY
        }
        paint.strokeWidth = width * (0.52f + points.last().pressure * 0.78f)
        canvas.drawLine(prevMidX, prevMidY, points.last().x, points.last().y, paint)
        paint.pathEffect = null
    }

    private fun invertPaperColor(color: Int): Int {
        val lum = (Color.red(color) * 299 + Color.green(color) * 587 + Color.blue(color) * 114) / 1000
        return if (lum > 140) Color.parseColor("#FF16181D") else color
    }

    private fun invertInkColor(color: Int): Int {
        val lum = (Color.red(color) * 299 + Color.green(color) * 587 + Color.blue(color) * 114) / 1000
        return if (lum < 85) Color.parseColor("#FFE5E7EB") else color
    }
}
