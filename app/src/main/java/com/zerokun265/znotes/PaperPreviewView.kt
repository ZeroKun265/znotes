package com.zerokun265.znotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import com.zerokun265.znotes.core.PageTemplate
import com.zerokun265.znotes.core.TemplateSpec

/**
 * Lightweight miniature paper view for notebook creation dialogs and library cards.
 * Draws paperColor, template pattern at scaled spacing, and optional subtle border.
 */
class PaperPreviewView(context: Context) : View(context) {
    var spec: TemplateSpec = TemplateSpec()
        set(value) {
            field = value
            invalidate()
        }

    var customBitmap: Bitmap? = null
        set(value) {
            field = value
            invalidate()
        }

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    var cornerRadiusPx: Float = UiUtils.dpF(context, 10f)
    var showSampleDoodle: Boolean = false

    private val patternPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiUtils.dpF(context, 1f)
        color = Color.argb(40, 0, 0, 0)
    }
    private val clipPath = Path()
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        rect.set(0f, 0f, w, h)
        clipPath.reset()
        clipPath.addRoundRect(rect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)

        canvas.save()
        canvas.clipPath(clipPath)

        patternPaint.style = Paint.Style.FILL
        patternPaint.color = spec.paperColor
        canvas.drawRect(rect, patternPaint)

        val custom = customBitmap
        if (custom != null && !custom.isRecycled) {
            canvas.drawBitmap(custom, null, rect, bitmapPaint)
        } else {
            val (pw, ph) = spec.dimensions()
            val scale = w / pw
            canvas.save()
            canvas.scale(scale, scale)
            PageRenderer.drawPattern(
                canvas = canvas,
                template = spec.template,
                spacing = spec.spacing,
                color = spec.patternColor,
                left = 0f,
                top = 0f,
                right = pw,
                bottom = h / scale,
                paint = patternPaint,
                scaleHint = scale.coerceAtLeast(0.25f)
            )
            canvas.restore()

            if (showSampleDoodle && spec.template == PageTemplate.PLAIN) {
                patternPaint.style = Paint.Style.STROKE
                patternPaint.color = Color.argb(36, 100, 116, 139)
                patternPaint.strokeWidth = UiUtils.dpF(context, 1.5f)
                canvas.drawLine(w * 0.2f, h * 0.32f, w * 0.78f, h * 0.32f, patternPaint)
                canvas.drawLine(w * 0.2f, h * 0.45f, w * 0.65f, h * 0.45f, patternPaint)
            }
        }

        canvas.restore()
        canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, borderPaint)
    }
}
