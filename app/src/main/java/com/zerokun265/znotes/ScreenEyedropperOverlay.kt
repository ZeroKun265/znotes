package com.zerokun265.znotes

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Full-screen hardware PixelCopy eyedropper overlay.
 * Lets the user touch/drag anywhere on the screen (canvas, PDF, images, stickers,
 * split screen, or UI) with a live 9×9 pixel magnifier loupe + hex readout,
 * then copies the sampled `#RRGGBB` hex color straight to the Android clipboard.
 */
object ScreenEyedropperOverlay {

    fun start(activity: Activity, onColorPicked: ((color: Int, hex: String) -> Unit)? = null) {
        val decor = activity.window?.decorView as? ViewGroup ?: return
        val w = decor.width
        val h = decor.height
        if (w <= 0 || h <= 0) return

        val snapshot = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)

        fun showOverlay() {
            if (activity.isFinishing || activity.isDestroyed) {
                snapshot.recycle()
                return
            }
            val overlay = FrameLayout(activity).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }

            fun dismiss() {
                decor.removeView(overlay)
                if (!snapshot.isRecycled) snapshot.recycle()
            }

            val loupeView = EyedropperLoupeView(activity, snapshot) { pickedColor ->
                val hex = String.format(Locale.US, "#%06X", pickedColor and 0xFFFFFF)
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("Color", hex))
                Toast.makeText(activity, activity.getString(R.string.eyedropper_copied, hex), Toast.LENGTH_SHORT).show()
                dismiss()
                onColorPicked?.invoke(pickedColor, hex)
            }
            overlay.addView(
                loupeView,
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            )

            // Floating top hint + Cancel button
            val banner = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(UiUtils.dp(activity, 14), UiUtils.dp(activity, 8), UiUtils.dp(activity, 10), UiUtils.dp(activity, 8))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = UiUtils.dpF(activity, 20f)
                    setColor(Color.argb(225, 24, 24, 27))
                }
                addView(TextView(activity).apply {
                    text = activity.getString(R.string.eyedropper_hint)
                    textSize = 12.5f
                    setTextColor(Color.WHITE)
                })
                addView(TextView(activity).apply {
                    text = activity.getString(R.string.cancel)
                    textSize = 12.5f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(Color.parseColor("#FF93C5FD"))
                    setPadding(UiUtils.dp(activity, 14), UiUtils.dp(activity, 2), UiUtils.dp(activity, 6), UiUtils.dp(activity, 2))
                    setOnClickListener { dismiss() }
                })
            }
            overlay.addView(
                banner,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.CENTER_HORIZONTAL
                ).apply {
                    topMargin = UiUtils.dp(activity, 44)
                }
            )
            decor.addView(overlay)
        }

        runCatching {
            PixelCopy.request(
                activity.window,
                snapshot,
                { result ->
                    if (result != PixelCopy.SUCCESS) {
                        val c = Canvas(snapshot)
                        decor.draw(c)
                    }
                    showOverlay()
                },
                Handler(Looper.getMainLooper())
            )
        }.onFailure {
            val c = Canvas(snapshot)
            decor.draw(c)
            showOverlay()
        }
    }

    private class EyedropperLoupeView(
        context: Context,
        private val snapshot: Bitmap,
        private val onCommit: (Int) -> Unit
    ) : View(context) {

        private var touchX = -1f
        private var touchY = -1f
        private var active = false
        private var sampledColor = Color.WHITE

        private val loupeRadius = UiUtils.dpF(context, 44f)
        private val ringStroke = UiUtils.dpF(context, 8f)
        private val clipPath = Path()
        private val srcRect = Rect()
        private val dstRect = RectF()
        private val bmpPaint = Paint().apply { isFilterBitmap = false }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = ringStroke
        }
        private val outerOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UiUtils.dpF(context, 1.5f)
            color = Color.argb(180, 0, 0, 0)
        }
        private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UiUtils.dpF(context, 1.5f)
            color = Color.WHITE
        }
        private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(232, 24, 24, 27)
        }
        private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = UiUtils.dpF(context, 12.5f)
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }

        private fun sampleAt(x: Float, y: Float) {
            if (snapshot.isRecycled) return
            val px = x.roundToInt().coerceIn(0, snapshot.width - 1)
            val py = y.roundToInt().coerceIn(0, snapshot.height - 1)
            sampledColor = snapshot.getPixel(px, py) or (0xFF shl 24)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    active = true
                    touchX = event.x.coerceIn(0f, width.toFloat())
                    touchY = event.y.coerceIn(0f, height.toFloat())
                    sampleAt(touchX, touchY)
                    invalidate()
                }
                MotionEvent.ACTION_UP -> {
                    if (active) {
                        touchX = event.x.coerceIn(0f, width.toFloat())
                        touchY = event.y.coerceIn(0f, height.toFloat())
                        sampleAt(touchX, touchY)
                        active = false
                        onCommit(sampledColor)
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    active = false
                    invalidate()
                }
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            if (!active || snapshot.isRecycled) return
            val offsetY = UiUtils.dpF(context, 78f)
            val cx = touchX.coerceIn(loupeRadius + 16f, (width - loupeRadius - 16f).coerceAtLeast(loupeRadius + 16f))
            val cy = if (touchY - offsetY - loupeRadius > UiUtils.dpF(context, 24f)) {
                touchY - offsetY
            } else {
                (touchY + offsetY).coerceAtMost(height - loupeRadius - UiUtils.dpF(context, 42f))
            }

            // Magnified 9×9 pixel region around (touchX, touchY)
            val halfSample = 5
            val px = touchX.roundToInt().coerceIn(0, snapshot.width - 1)
            val py = touchY.roundToInt().coerceIn(0, snapshot.height - 1)
            srcRect.set(
                (px - halfSample).coerceAtLeast(0),
                (py - halfSample).coerceAtLeast(0),
                (px + halfSample + 1).coerceAtMost(snapshot.width),
                (py + halfSample + 1).coerceAtMost(snapshot.height)
            )
            dstRect.set(cx - loupeRadius, cy - loupeRadius, cx + loupeRadius, cy + loupeRadius)

            canvas.save()
            clipPath.reset()
            clipPath.addCircle(cx, cy, loupeRadius, Path.Direction.CW)
            canvas.clipPath(clipPath)
            canvas.drawBitmap(snapshot, srcRect, dstRect, bmpPaint)
            canvas.restore()

            // Center pixel reticle square
            val cellSize = (loupeRadius * 2f) / (halfSample * 2 + 1)
            val halfCell = cellSize * 0.5f
            crossPaint.color = Color.BLACK
            canvas.drawRect(cx - halfCell - 1f, cy - halfCell - 1f, cx + halfCell + 1f, cy + halfCell + 1f, crossPaint)
            crossPaint.color = Color.WHITE
            canvas.drawRect(cx - halfCell, cy - halfCell, cx + halfCell, cy + halfCell, crossPaint)

            // Colored preview ring
            ringPaint.color = sampledColor
            canvas.drawCircle(cx, cy, loupeRadius + ringStroke * 0.5f, ringPaint)
            canvas.drawCircle(cx, cy, loupeRadius + ringStroke, outerOutlinePaint)
            canvas.drawCircle(cx, cy, loupeRadius, outerOutlinePaint)

            // Live Hex pill below the loupe
            val hex = String.format(Locale.US, "#%06X", sampledColor and 0xFFFFFF)
            val tw = badgeTextPaint.measureText(hex)
            val padX = UiUtils.dpF(context, 12f)
            val pillH = UiUtils.dpF(context, 24f)
            val pillTop = cy + loupeRadius + ringStroke + UiUtils.dpF(context, 6f)
            val pillRect = RectF(cx - tw * 0.5f - padX, pillTop, cx + tw * 0.5f + padX, pillTop + pillH)
            canvas.drawRoundRect(pillRect, pillH * 0.5f, pillH * 0.5f, badgeBgPaint)
            canvas.drawText(hex, cx, pillRect.centerY() + badgeTextPaint.textSize * 0.35f, badgeTextPaint)
        }
    }
}
