package com.zerokun265.znotes

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class StickerDef(val id: String, val label: String, val category: String, val defaultColor: Int)

/**
 * Clean FOSS procedural vector stickers/stamps (geometric shapes, math callouts,
 * checkmarks, stars, arrows, badges) with zero proprietary assets.
 */
object StickerRenderer {

    val CATALOG = listOf(
        StickerDef("check_badge", "Done", "Study", 0xFF059669.toInt()),
        StickerDef("star", "Star", "Study", 0xFFF59E0B.toInt()),
        StickerDef("important", "Alert !", "Study", 0xFFDC2626.toInt()),
        StickerDef("question", "Question ?", "Study", 0xFF2563EB.toInt()),
        StickerDef("lightbulb", "Idea", "Study", 0xFFEAB308.toInt()),
        StickerDef("bookmark", "Flag", "Study", 0xFF7C3AED.toInt()),
        StickerDef("arrow_right", "Arrow →", "Arrows", 0xFF334155.toInt()),
        StickerDef("arrow_down", "Arrow ↓", "Arrows", 0xFF334155.toInt()),
        StickerDef("bracket", "Formula Box", "Math", 0xFF0284C7.toInt()),
        StickerDef("axes", "XY Axes", "Math", 0xFF111827.toInt()),
        StickerDef("heart", "Heart", "Badges", 0xFFE11D48.toInt()),
        StickerDef("pin", "Pin", "Badges", 0xFFEA580C.toInt())
    )

    fun drawSticker(canvas: Canvas, stickerId: String, rect: RectF, color: Int, paint: Paint) {
        val cx = rect.centerX()
        val cy = rect.centerY()
        val w = rect.width()
        val h = rect.height()
        val r = minOf(w, h) * 0.42f

        paint.color = color
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND

        when (stickerId) {
            "check_badge" -> {
                paint.style = Paint.Style.FILL
                paint.alpha = 40
                canvas.drawCircle(cx, cy, r, paint)
                paint.alpha = 255
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = r * 0.16f
                canvas.drawCircle(cx, cy, r, paint)
                val p = Path().apply {
                    moveTo(cx - r * 0.42f, cy + r * 0.02f)
                    lineTo(cx - r * 0.10f, cy + r * 0.36f)
                    lineTo(cx + r * 0.48f, cy - r * 0.34f)
                }
                canvas.drawPath(p, paint)
            }
            "star" -> {
                paint.style = Paint.Style.FILL_AND_STROKE
                paint.strokeWidth = r * 0.08f
                val p = Path()
                for (i in 0 until 10) {
                    val rad = if (i % 2 == 0) r else r * 0.44f
                    val a = -PI / 2.0 + i * PI / 5.0
                    val px = cx + (rad * cos(a)).toFloat()
                    val py = cy + (rad * sin(a)).toFloat()
                    if (i == 0) p.moveTo(px, py) else p.lineTo(px, py)
                }
                p.close()
                canvas.drawPath(p, paint)
            }
            "important", "question" -> {
                paint.style = Paint.Style.FILL
                paint.alpha = 38
                canvas.drawRoundRect(rect, r * 0.4f, r * 0.4f, paint)
                paint.alpha = 255
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = r * 0.14f
                canvas.drawRoundRect(rect, r * 0.4f, r * 0.4f, paint)
                paint.style = Paint.Style.FILL
                paint.textAlign = Paint.Align.CENTER
                paint.textSize = r * 1.25f
                paint.isFakeBoldText = true
                canvas.drawText(if (stickerId == "important") "!" else "?", cx, cy + r * 0.42f, paint)
                paint.isFakeBoldText = false
            }
            "lightbulb" -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = r * 0.14f
                canvas.drawCircle(cx, cy - r * 0.15f, r * 0.55f, paint)
                canvas.drawLine(cx - r * 0.28f, cy + r * 0.55f, cx + r * 0.28f, cy + r * 0.55f, paint)
                canvas.drawLine(cx - r * 0.2f, cy + r * 0.78f, cx + r * 0.2f, cy + r * 0.78f, paint)
            }
            "bookmark" -> {
                paint.style = Paint.Style.FILL
                val p = Path().apply {
                    moveTo(cx - r * 0.6f, cy - r * 0.85f)
                    lineTo(cx + r * 0.6f, cy - r * 0.85f)
                    lineTo(cx + r * 0.6f, cy + r * 0.85f)
                    lineTo(cx, cy + r * 0.35f)
                    lineTo(cx - r * 0.6f, cy + r * 0.85f)
                    close()
                }
                canvas.drawPath(p, paint)
            }
            "arrow_right" -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = r * 0.18f
                canvas.drawLine(rect.left + w * 0.12f, cy, rect.right - w * 0.16f, cy, paint)
                canvas.drawLine(rect.right - w * 0.34f, cy - r * 0.45f, rect.right - w * 0.14f, cy, paint)
                canvas.drawLine(rect.right - w * 0.34f, cy + r * 0.45f, rect.right - w * 0.14f, cy, paint)
            }
            "arrow_down" -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = r * 0.18f
                canvas.drawLine(cx, rect.top + h * 0.12f, cx, rect.bottom - h * 0.16f, paint)
                canvas.drawLine(cx - r * 0.45f, rect.bottom - h * 0.34f, cx, rect.bottom - h * 0.14f, paint)
                canvas.drawLine(cx + r * 0.45f, rect.bottom - h * 0.34f, cx, rect.bottom - h * 0.14f, paint)
            }
            "bracket" -> {
                paint.style = Paint.Style.FILL
                paint.alpha = 25
                canvas.drawRoundRect(rect, r * 0.25f, r * 0.25f, paint)
                paint.alpha = 255
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = r * 0.12f
                canvas.drawRoundRect(rect, r * 0.25f, r * 0.25f, paint)
            }
            "axes" -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = r * 0.12f
                val ox = rect.left + w * 0.2f
                val oy = rect.bottom - h * 0.2f
                canvas.drawLine(ox, rect.bottom - h * 0.08f, ox, rect.top + h * 0.1f, paint)
                canvas.drawLine(rect.left + w * 0.08f, oy, rect.right - w * 0.1f, oy, paint)
            }
            "heart" -> {
                paint.style = Paint.Style.FILL
                val p = Path().apply {
                    moveTo(cx, cy + r * 0.72f)
                    cubicTo(cx - r * 1.15f, cy + r * 0.05f, cx - r * 0.85f, cy - r * 0.9f, cx, cy - r * 0.25f)
                    cubicTo(cx + r * 0.85f, cy - r * 0.9f, cx + r * 1.15f, cy + r * 0.05f, cx, cy + r * 0.72f)
                    close()
                }
                canvas.drawPath(p, paint)
            }
            else -> {
                paint.style = Paint.Style.FILL
                canvas.drawCircle(cx, cy - r * 0.25f, r * 0.45f, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = r * 0.16f
                canvas.drawLine(cx, cy + r * 0.2f, cx, cy + r * 0.85f, paint)
            }
        }
        paint.alpha = 255
    }
}
