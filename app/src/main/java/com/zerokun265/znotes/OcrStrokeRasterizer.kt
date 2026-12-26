package com.zerokun265.znotes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import com.zerokun265.znotes.core.LassoSelector
import com.zerokun265.znotes.core.Stroke
import com.zerokun265.znotes.core.Tool
import kotlin.math.ceil

/**
 * Renders lasso-selected ZNotes vector strokes into a clean, high-contrast black-on-white
 * bitmap for OCR and Math-to-LaTeX recognition. Stripping dot/grid paper backgrounds and
 * pastel highlighters consistently improves neural OCR accuracy by ~20–30%.
 */
object OcrStrokeRasterizer {

    /**
     * Rasterizes [strokes] onto a crisp white background with pure black ink, respecting
     * precision [com.zerokun265.znotes.core.EraserMask] cutouts.
     *
     * @param forMath if true, slightly thickens thin strokes so small symbols (`\nabla`,
     *   `\partial`, hats, arrows, dots) survive 384×384 encoder downsampling cleanly.
     */
    fun renderStrokesBlackOnWhite(
        strokes: List<Stroke>,
        forMath: Boolean,
        maxDimension: Int = if (forMath) 1024 else 1600
    ): Bitmap? {
        // Filter out highlighters, study tapes, and legacy eraser strokes so only ink remains
        val inkStrokes = strokes.filter {
            it.tool != Tool.ERASER && it.tool != Tool.HIGHLIGHTER && it.tool != Tool.TAPE && it.points.isNotEmpty()
        }.ifEmpty {
            // If user explicitly selected only highlighter strokes, fall back to rendering them
            strokes.filter { it.tool != Tool.ERASER && it.points.isNotEmpty() }
        }
        if (inkStrokes.isEmpty()) return null

        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (s in inkStrokes) {
            val runs = if (s.masks.isEmpty()) listOf(s.points) else LassoSelector.visibleStrokeRuns(s)
            val hw = (s.width * 0.6f).coerceAtLeast(3f)
            for (run in runs) {
                for (p in run) {
                    if (p.x - hw < minX) minX = p.x - hw
                    if (p.y - hw < minY) minY = p.y - hw
                    if (p.x + hw > maxX) maxX = p.x + hw
                    if (p.y + hw > maxY) maxY = p.y + hw
                }
            }
        }
        if (minX >= maxX || minY >= maxY) return null

        val srcW = (maxX - minX).coerceAtLeast(8f)
        val srcH = (maxY - minY).coerceAtLeast(8f)
        val padWorld = (minOf(srcW, srcH) * 0.12f).coerceIn(14f, 44f)
        val totalW = srcW + padWorld * 2f
        val totalH = srcH + padWorld * 2f

        val targetScale = (maxDimension.toFloat() / maxOf(totalW, totalH)).coerceIn(0.4f, 3.0f)
        val bmpW = ceil(totalW * targetScale).toInt().coerceIn(64, maxDimension)
        val bmpH = ceil(totalH * targetScale).toInt().coerceIn(64, maxDimension)

        val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        canvas.save()
        canvas.scale(targetScale, targetScale)
        canvas.translate(-(minX - padWorld), -(minY - padWorld))

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        }
        val path = Path()
        val widthBoost = if (forMath) 1.28f else 1.12f

        for (s in inkStrokes) {
            val w = (s.width * widthBoost).coerceIn(if (forMath) 2.6f else 2.0f, 36f)
            strokePaint.strokeWidth = w

            if (s.masks.isEmpty()) {
                drawSmoothStroke(canvas, s.points, strokePaint, path)
            } else {
                val layerBounds = RectF(minX - padWorld, minY - padWorld, maxX + padWorld, maxY + padWorld)
                val saveId = canvas.saveLayer(layerBounds, null)
                drawSmoothStroke(canvas, s.points, strokePaint, path)
                for (m in s.masks) {
                    if (m.points.isEmpty()) continue
                    maskPaint.strokeWidth = m.width.coerceAtLeast(4f)
                    drawSmoothStroke(canvas, m.points, maskPaint, path)
                }
                canvas.restoreToCount(saveId)
            }
        }
        canvas.restore()
        return bmp
    }

    /** Composites an arbitrary (possibly transparent) image bitmap onto solid white for OCR. */
    fun flattenOnWhite(src: Bitmap, maxDimension: Int = 1600): Bitmap {
        val scale = (maxDimension.toFloat() / maxOf(src.width, src.height)).coerceAtMost(1f)
        val w = (src.width * scale).toInt().coerceAtLeast(16)
        val h = (src.height * scale).toInt().coerceAtLeast(16)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(src, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), p)
        return out
    }

    private fun drawSmoothStroke(
        canvas: Canvas,
        pts: List<com.zerokun265.znotes.core.Point>,
        paint: Paint,
        path: Path
    ) {
        if (pts.isEmpty()) return
        if (pts.size == 1) {
            canvas.drawPoint(pts[0].x, pts[0].y, paint)
            return
        }
        path.rewind()
        path.moveTo(pts[0].x, pts[0].y)
        if (pts.size == 2) {
            path.lineTo(pts[1].x, pts[1].y)
        } else {
            for (i in 1 until pts.size - 1) {
                val p = pts[i]
                val next = pts[i + 1]
                path.quadTo(p.x, p.y, (p.x + next.x) * 0.5f, (p.y + next.y) * 0.5f)
            }
            path.lineTo(pts.last().x, pts.last().y)
        }
        canvas.drawPath(path, paint)
    }
}
