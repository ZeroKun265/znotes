package org.opennote.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import org.opennote.core.Page
import org.opennote.core.PageTemplate
import org.opennote.core.Point
import org.opennote.core.Stroke
import org.opennote.core.Tool
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Stateless rendering routines for pages, infinite whiteboard backgrounds,
 * template patterns (plain/dots/grid/rule), and strokes.
 */
object PageRenderer {

    fun drawPage(
        canvas: Canvas,
        page: Page,
        bgBitmap: Bitmap?,
        strokePaint: Paint,
        patternPaint: Paint,
        bitmapPaint: Paint,
        scaleHint: Float = 1f
    ) {
        val bgPaint = patternPaint
        bgPaint.style = Paint.Style.FILL
        bgPaint.color = page.paperColor
        canvas.drawRect(0f, 0f, page.width, page.height, bgPaint)

        if (bgBitmap != null && !bgBitmap.isRecycled) {
            canvas.drawBitmap(bgBitmap, null, RectF(0f, 0f, page.width, page.height), bitmapPaint)
        }

        drawPattern(
            canvas = canvas,
            template = page.template,
            spacing = page.patternSpacing,
            color = page.patternColor,
            left = 0f,
            top = 0f,
            right = page.width,
            bottom = page.height,
            paint = patternPaint,
            scaleHint = scaleHint
        )

        page.strokes.forEach { drawStroke(canvas, it, strokePaint) }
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
        // Avoid drawing tens of thousands of lines when zoomed far out on a whiteboard.
        val effectiveStep = if (step * scaleHint < 6f) step * ceil(6f / (step * scaleHint)) else step

        paint.color = color
        val strokeW = (1.1f / scaleHint.coerceAtLeast(0.25f)).coerceIn(0.6f, 3.5f)
        paint.strokeWidth = strokeW

        when (template) {
            PageTemplate.PLAIN -> Unit
            PageTemplate.DOTS -> {
                paint.style = Paint.Style.FILL
                val radius = (1.6f / scaleHint.coerceAtLeast(0.35f)).coerceIn(1.2f, 4f)
                val startX = ceil(left / effectiveStep) * effectiveStep
                val startY = ceil(top / effectiveStep) * effectiveStep
                var y = startY
                while (y <= bottom) {
                    var x = startX
                    while (x <= right) {
                        canvas.drawCircle(x, y, radius, paint)
                        x += effectiveStep
                    }
                    y += effectiveStep
                }
            }
            PageTemplate.GRID -> {
                paint.style = Paint.Style.STROKE
                var x = ceil(left / effectiveStep) * effectiveStep
                while (x <= right) {
                    canvas.drawLine(x, top, x, bottom, paint)
                    x += effectiveStep
                }
                var y = ceil(top / effectiveStep) * effectiveStep
                while (y <= bottom) {
                    canvas.drawLine(left, y, right, y, paint)
                    y += effectiveStep
                }
            }
            PageTemplate.RULE -> {
                paint.style = Paint.Style.STROKE
                val firstY = maxOf(floor(top / effectiveStep) * effectiveStep, top + effectiveStep * 0.5f)
                var y = ceil(firstY / effectiveStep) * effectiveStep
                while (y <= bottom) {
                    canvas.drawLine(left, y, right, y, paint)
                    y += effectiveStep
                }
            }
        }
    }

    fun drawStroke(canvas: Canvas, stroke: Stroke, paint: Paint) {
        drawPoints(canvas, stroke.points, stroke.color, stroke.width, stroke.tool, paint)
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
        val isHighlighter = tool == Tool.HIGHLIGHTER
        paint.style = Paint.Style.STROKE
        paint.strokeCap = if (isHighlighter) Paint.Cap.SQUARE else Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = if (isHighlighter) {
            Color.argb(96, Color.red(color), Color.green(color), Color.blue(color))
        } else {
            color
        }

        if (points.size == 1) {
            paint.strokeWidth = width
            canvas.drawPoint(points[0].x, points[0].y, paint)
            return
        }

        if (isHighlighter || points.size == 2) {
            val path = Path()
            path.moveTo(points[0].x, points[0].y)
            for (i in 1 until points.size) {
                val prev = points[i - 1]
                val cur = points[i]
                path.quadTo(prev.x, prev.y, (prev.x + cur.x) * 0.5f, (prev.y + cur.y) * 0.5f)
            }
            path.lineTo(points.last().x, points.last().y)
            paint.strokeWidth = width
            canvas.drawPath(path, paint)
            return
        }

        // Smooth variable-pressure pen segments using midpoints.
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
            paint.strokeWidth = width * (0.55f + b.pressure * 0.7f)
            canvas.drawPath(seg, paint)
            prevMidX = midX
            prevMidY = midY
        }
        paint.strokeWidth = width * (0.55f + points.last().pressure * 0.7f)
        canvas.drawLine(prevMidX, prevMidY, points.last().x, points.last().y, paint)
    }
}
