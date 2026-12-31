package com.zerokun265.znotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Interactive Material 3 image cropping dialog supporting:
 *  - **Rectangle crop** from any of the 4 sides, 4 corners, or by dragging inside the box.
 *  - **Freehand crop** where everything outside the closed lasso loop becomes transparent,
 *    then the visible non-transparent pixels are tight-bounded into the smallest rectangle PNG.
 */
object ImageCropDialog {

    enum class CropMode { RECTANGLE, FREEHAND }

    data class CropResult(
        val pngBytes: ByteArray,
        val normLeft: Float,
        val normTop: Float,
        val normRight: Float,
        val normBottom: Float
    )

    fun show(
        context: Context,
        sourceBitmap: Bitmap,
        recycleSourceOnDismiss: Boolean = false,
        onCropped: (CropResult) -> Unit
    ) {
        val primary = UiUtils.themeColor(context, androidx.appcompat.R.attr.colorPrimary, 0xFF2563EB.toInt())
        val onPrimary = UiUtils.themeColor(context, com.google.android.material.R.attr.colorOnPrimary, Color.WHITE)
        val surfaceVar = UiUtils.themeColor(context, com.google.android.material.R.attr.colorSurfaceContainerHigh, 0xFFE5E7EB.toInt())
        val onSurface = UiUtils.themeColor(context, com.google.android.material.R.attr.colorOnSurface, 0xFF111827.toInt())
        val onSurfaceVar = UiUtils.themeColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF6B7280.toInt())

        val cropView = ImageCropCanvasView(context, sourceBitmap, primary)
        val hintLabel = TextView(context).apply {
            text = context.getString(R.string.crop_hint_rect)
            textSize = 12.5f
            setTextColor(onSurfaceVar)
            gravity = Gravity.CENTER
            setPadding(0, UiUtils.dp(context, 4), 0, UiUtils.dp(context, 6))
        }

        val rectBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.crop_mode_rect)
            isAllCaps = false
            textSize = 13f
            minHeight = UiUtils.dp(context, 38)
            minimumHeight = UiUtils.dp(context, 38)
            insetTop = 0; insetBottom = 0
            cornerRadius = UiUtils.dp(context, 18)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = UiUtils.dp(context, 6)
            }
        }
        val freehandBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.crop_mode_freehand)
            isAllCaps = false
            textSize = 13f
            minHeight = UiUtils.dp(context, 38)
            minimumHeight = UiUtils.dp(context, 38)
            insetTop = 0; insetBottom = 0
            cornerRadius = UiUtils.dp(context, 18)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = UiUtils.dp(context, 6)
            }
        }
        val resetBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.crop_reset)
            isAllCaps = false
            textSize = 12.5f
            strokeWidth = 0
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.TRANSPARENT)
            minWidth = 0; minimumWidth = 0
            minHeight = UiUtils.dp(context, 38); minimumHeight = UiUtils.dp(context, 38)
            insetTop = 0; insetBottom = 0
            setPadding(UiUtils.dp(context, 10), 0, UiUtils.dp(context, 10), 0)
            setTextColor(onSurfaceVar)
        }

        fun styleModeButtons(mode: CropMode) {
            val isRect = mode == CropMode.RECTANGLE
            rectBtn.backgroundTintList = android.content.res.ColorStateList.valueOf(if (isRect) primary else surfaceVar)
            rectBtn.setTextColor(if (isRect) onPrimary else onSurface)
            rectBtn.strokeWidth = 0
            freehandBtn.backgroundTintList = android.content.res.ColorStateList.valueOf(if (!isRect) primary else surfaceVar)
            freehandBtn.setTextColor(if (!isRect) onPrimary else onSurface)
            freehandBtn.strokeWidth = 0
            hintLabel.text = context.getString(if (isRect) R.string.crop_hint_rect else R.string.crop_hint_freehand)
        }
        styleModeButtons(CropMode.RECTANGLE)

        rectBtn.setOnClickListener {
            cropView.setMode(CropMode.RECTANGLE)
            styleModeButtons(CropMode.RECTANGLE)
        }
        freehandBtn.setOnClickListener {
            cropView.setMode(CropMode.FREEHAND)
            styleModeButtons(CropMode.FREEHAND)
        }
        resetBtn.setOnClickListener { cropView.resetCrop() }

        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiUtils.dp(context, 16), UiUtils.dp(context, 10), UiUtils.dp(context, 12), UiUtils.dp(context, 2))
            addView(rectBtn)
            addView(freehandBtn)
            addView(resetBtn)
        }

        val dm = context.resources.displayMetrics
        val canvasHeight = (dm.heightPixels * 0.50f).toInt().coerceIn(UiUtils.dp(context, 260), UiUtils.dp(context, 520))
        cropView.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, canvasHeight)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(modeRow)
            addView(hintLabel)
            addView(cropView)
        }

        val dlg = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.crop_image_title))
            .setView(root)
            .setNegativeButton(context.getString(R.string.cancel), null)
            .setPositiveButton(context.getString(R.string.crop_apply), null)
            .create()

        dlg.setOnShowListener {
            val posBtn = dlg.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
            posBtn.setOnClickListener {
                val res = cropView.buildCroppedResult()
                if (res == null) {
                    Toast.makeText(
                        context,
                        context.getString(
                            if (cropView.currentMode() == CropMode.FREEHAND) R.string.crop_freehand_draw_first
                            else R.string.crop_failed
                        ),
                        Toast.LENGTH_SHORT
                    ).show()
                    return@setOnClickListener
                }
                dlg.dismiss()
                onCropped(res)
            }
        }
        if (recycleSourceOnDismiss) {
            dlg.setOnDismissListener {
                if (!sourceBitmap.isRecycled) sourceBitmap.recycle()
            }
        }
        dlg.show()
    }

    private class ImageCropCanvasView(
        context: Context,
        private val bitmap: Bitmap,
        private val accentColor: Int
    ) : View(context) {

        private enum class RectHandle { NONE, MOVE, LEFT, TOP, RIGHT, BOTTOM, TL, TR, BL, BR }

        private var mode: CropMode = CropMode.RECTANGLE
        private val fitRect = RectF()
        private val cropNorm = RectF(0f, 0f, 1f, 1f)
        private val freehandNorm = mutableListOf<PointF>()
        private var freehandClosed = false

        private var activeHandle = RectHandle.NONE
        private var lastTouchX = 0f
        private var lastTouchY = 0f

        private val dp = resources.displayMetrics.density
        private val paddingPx = 22f * dp
        private val handleHitPx = 26f * dp

        private val checkerLight = Paint().apply { color = 0xFFE5E7EB.toInt(); style = Paint.Style.FILL }
        private val checkerDark = Paint().apply { color = 0xFFCBD5E1.toInt(); style = Paint.Style.FILL }
        private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99000000.toInt(); style = Paint.Style.FILL }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2f * dp
        }
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x77FFFFFF; style = Paint.Style.STROKE; strokeWidth = 1f * dp
        }
        private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor; style = Paint.Style.STROKE; strokeWidth = 4.5f * dp; strokeCap = Paint.Cap.ROUND
        }
        private val handleHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 6.8f * dp; strokeCap = Paint.Cap.ROUND
        }
        private val freehandStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor; style = Paint.Style.STROKE; strokeWidth = 2.8f * dp
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        private val freehandOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 4.8f * dp
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        private val dashedBoundsPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCCFFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 1.4f * dp
            pathEffect = DashPathEffect(floatArrayOf(6f * dp, 5f * dp), 0f)
        }
        private val reusableDimPath = Path()
        private val reusableFreePath = Path()

        fun currentMode(): CropMode = mode

        fun setMode(newMode: CropMode) {
            if (mode == newMode) return
            mode = newMode
            activeHandle = RectHandle.NONE
            invalidate()
        }

        fun resetCrop() {
            if (mode == CropMode.RECTANGLE) {
                cropNorm.set(0f, 0f, 1f, 1f)
            } else {
                freehandNorm.clear()
                freehandClosed = false
            }
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            computeFitRect(w, h)
        }

        private fun computeFitRect(w: Int, h: Int) {
            val availW = (w - paddingPx * 2f).coerceAtLeast(16f)
            val availH = (h - paddingPx * 2f).coerceAtLeast(16f)
            val bw = bitmap.width.coerceAtLeast(1).toFloat()
            val bh = bitmap.height.coerceAtLeast(1).toFloat()
            val scale = min(availW / bw, availH / bh)
            val drawW = bw * scale
            val drawH = bh * scale
            val left = (w - drawW) * 0.5f
            val top = (h - drawH) * 0.5f
            fitRect.set(left, top, left + drawW, top + drawH)
        }

        private fun cropScreenRect(): RectF = RectF(
            fitRect.left + cropNorm.left * fitRect.width(),
            fitRect.top + cropNorm.top * fitRect.height(),
            fitRect.left + cropNorm.right * fitRect.width(),
            fitRect.top + cropNorm.bottom * fitRect.height()
        )

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (fitRect.isEmpty) computeFitRect(width, height)
            if (fitRect.isEmpty) return

            // Subtle checkerboard behind image so transparent areas are clearly visible
            canvas.save()
            canvas.clipRect(fitRect)
            val tile = (10f * dp).coerceAtLeast(8f)
            var y = fitRect.top
            var row = 0
            while (y < fitRect.bottom) {
                var x = fitRect.left
                var col = row and 1
                while (x < fitRect.right) {
                    canvas.drawRect(x, y, min(x + tile, fitRect.right), min(y + tile, fitRect.bottom), if ((col and 1) == 0) checkerLight else checkerDark)
                    x += tile; col++
                }
                y += tile; row++
            }
            canvas.restore()

            // Source image
            canvas.drawBitmap(bitmap, null, fitRect, bmpPaint)

            if (mode == CropMode.RECTANGLE) {
                drawRectangleOverlay(canvas)
            } else {
                drawFreehandOverlay(canvas)
            }
        }

        private fun drawRectangleOverlay(canvas: Canvas) {
            val r = cropScreenRect()
            // Dim outside crop rect
            canvas.drawRect(fitRect.left, fitRect.top, fitRect.right, r.top, dimPaint)
            canvas.drawRect(fitRect.left, r.bottom, fitRect.right, fitRect.bottom, dimPaint)
            canvas.drawRect(fitRect.left, r.top, r.left, r.bottom, dimPaint)
            canvas.drawRect(r.right, r.top, fitRect.right, r.bottom, dimPaint)

            // Rule-of-thirds gridlines
            val thirdW = r.width() / 3f
            val thirdH = r.height() / 3f
            canvas.drawLine(r.left + thirdW, r.top, r.left + thirdW, r.bottom, gridPaint)
            canvas.drawLine(r.left + thirdW * 2f, r.top, r.left + thirdW * 2f, r.bottom, gridPaint)
            canvas.drawLine(r.left, r.top + thirdH, r.right, r.top + thirdH, gridPaint)
            canvas.drawLine(r.left, r.top + thirdH * 2f, r.right, r.top + thirdH * 2f, gridPaint)

            // White frame
            canvas.drawRect(r, borderPaint)

            // 4 corner L-brackets + 4 centered side bars
            val cornerLen = min(20f * dp, min(r.width(), r.height()) * 0.28f)
            val sideHalf = min(14f * dp, min(r.width(), r.height()) * 0.18f)

            fun drawHandles(p: Paint) {
                // Corners
                canvas.drawLine(r.left, r.top, r.left + cornerLen, r.top, p)
                canvas.drawLine(r.left, r.top, r.left, r.top + cornerLen, p)
                canvas.drawLine(r.right, r.top, r.right - cornerLen, r.top, p)
                canvas.drawLine(r.right, r.top, r.right, r.top + cornerLen, p)
                canvas.drawLine(r.left, r.bottom, r.left + cornerLen, r.bottom, p)
                canvas.drawLine(r.left, r.bottom, r.left, r.bottom - cornerLen, p)
                canvas.drawLine(r.right, r.bottom, r.right - cornerLen, r.bottom, p)
                canvas.drawLine(r.right, r.bottom, r.right, r.bottom - cornerLen, p)
                // Side bars (any side!)
                val cx = r.centerX()
                val cy = r.centerY()
                canvas.drawLine(cx - sideHalf, r.top, cx + sideHalf, r.top, p)
                canvas.drawLine(cx - sideHalf, r.bottom, cx + sideHalf, r.bottom, p)
                canvas.drawLine(r.left, cy - sideHalf, r.left, cy + sideHalf, p)
                canvas.drawLine(r.right, cy - sideHalf, r.right, cy + sideHalf, p)
            }
            drawHandles(handleHaloPaint)
            drawHandles(handlePaint)
        }

        private fun drawFreehandOverlay(canvas: Canvas) {
            if (freehandNorm.size < 2) return
            reusableFreePath.reset()
            var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
            for (i in freehandNorm.indices) {
                val sx = fitRect.left + freehandNorm[i].x * fitRect.width()
                val sy = fitRect.top + freehandNorm[i].y * fitRect.height()
                if (i == 0) reusableFreePath.moveTo(sx, sy) else reusableFreePath.lineTo(sx, sy)
                minX = min(minX, sx); minY = min(minY, sy)
                maxX = max(maxX, sx); maxY = max(maxY, sy)
            }
            if (freehandClosed && freehandNorm.size >= 3) {
                reusableFreePath.close()
                // Dim everything outside the freehand shape using EVEN_ODD fill
                reusableDimPath.reset()
                reusableDimPath.fillType = Path.FillType.EVEN_ODD
                reusableDimPath.addRect(fitRect, Path.Direction.CW)
                reusableDimPath.addPath(reusableFreePath)
                canvas.drawPath(reusableDimPath, dimPaint)
                // Show tight-fit bounding rectangle preview
                canvas.drawRect(minX, minY, maxX, maxY, dashedBoundsPaint)
            }
            canvas.drawPath(reusableFreePath, freehandOutlinePaint)
            canvas.drawPath(reusableFreePath, freehandStrokePaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (fitRect.isEmpty) return false
            parent?.requestDisallowInterceptTouchEvent(true)
            val x = event.x
            val y = event.y
            return if (mode == CropMode.RECTANGLE) {
                handleRectTouch(event.actionMasked, x, y)
            } else {
                handleFreehandTouch(event.actionMasked, x, y)
            }
        }

        private fun handleRectTouch(action: Int, x: Float, y: Float): Boolean {
            when (action) {
                MotionEvent.ACTION_DOWN -> {
                    activeHandle = hitTestRectHandle(x, y)
                    lastTouchX = x; lastTouchY = y
                    return activeHandle != RectHandle.NONE
                }
                MotionEvent.ACTION_MOVE -> {
                    if (activeHandle == RectHandle.NONE) return false
                    val dxN = (x - lastTouchX) / fitRect.width().coerceAtLeast(1f)
                    val dyN = (y - lastTouchY) / fitRect.height().coerceAtLeast(1f)
                    lastTouchX = x; lastTouchY = y
                    val minW = max(0.04f, 16f / bitmap.width.coerceAtLeast(16))
                    val minH = max(0.04f, 16f / bitmap.height.coerceAtLeast(16))
                    when (activeHandle) {
                        RectHandle.MOVE -> {
                            val w = cropNorm.width()
                            val h = cropNorm.height()
                            val nl = (cropNorm.left + dxN).coerceIn(0f, 1f - w)
                            val nt = (cropNorm.top + dyN).coerceIn(0f, 1f - h)
                            cropNorm.set(nl, nt, nl + w, nt + h)
                        }
                        RectHandle.LEFT -> cropNorm.left = (cropNorm.left + dxN).coerceIn(0f, cropNorm.right - minW)
                        RectHandle.RIGHT -> cropNorm.right = (cropNorm.right + dxN).coerceIn(cropNorm.left + minW, 1f)
                        RectHandle.TOP -> cropNorm.top = (cropNorm.top + dyN).coerceIn(0f, cropNorm.bottom - minH)
                        RectHandle.BOTTOM -> cropNorm.bottom = (cropNorm.bottom + dyN).coerceIn(cropNorm.top + minH, 1f)
                        RectHandle.TL -> {
                            cropNorm.left = (cropNorm.left + dxN).coerceIn(0f, cropNorm.right - minW)
                            cropNorm.top = (cropNorm.top + dyN).coerceIn(0f, cropNorm.bottom - minH)
                        }
                        RectHandle.TR -> {
                            cropNorm.right = (cropNorm.right + dxN).coerceIn(cropNorm.left + minW, 1f)
                            cropNorm.top = (cropNorm.top + dyN).coerceIn(0f, cropNorm.bottom - minH)
                        }
                        RectHandle.BL -> {
                            cropNorm.left = (cropNorm.left + dxN).coerceIn(0f, cropNorm.right - minW)
                            cropNorm.bottom = (cropNorm.bottom + dyN).coerceIn(cropNorm.top + minH, 1f)
                        }
                        RectHandle.BR -> {
                            cropNorm.right = (cropNorm.right + dxN).coerceIn(cropNorm.left + minW, 1f)
                            cropNorm.bottom = (cropNorm.bottom + dyN).coerceIn(cropNorm.top + minH, 1f)
                        }
                        RectHandle.NONE -> Unit
                    }
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    activeHandle = RectHandle.NONE
                    return true
                }
            }
            return false
        }

        private fun hitTestRectHandle(x: Float, y: Float): RectHandle {
            val r = cropScreenRect()
            // Corners first (highest priority)
            if (hypot((x - r.left).toDouble(), (y - r.top).toDouble()) <= handleHitPx) return RectHandle.TL
            if (hypot((x - r.right).toDouble(), (y - r.top).toDouble()) <= handleHitPx) return RectHandle.TR
            if (hypot((x - r.left).toDouble(), (y - r.bottom).toDouble()) <= handleHitPx) return RectHandle.BL
            if (hypot((x - r.right).toDouble(), (y - r.bottom).toDouble()) <= handleHitPx) return RectHandle.BR
            // Any of the 4 sides along their full length
            if (abs(x - r.left) <= handleHitPx && y in (r.top - handleHitPx)..(r.bottom + handleHitPx)) return RectHandle.LEFT
            if (abs(x - r.right) <= handleHitPx && y in (r.top - handleHitPx)..(r.bottom + handleHitPx)) return RectHandle.RIGHT
            if (abs(y - r.top) <= handleHitPx && x in (r.left - handleHitPx)..(r.right + handleHitPx)) return RectHandle.TOP
            if (abs(y - r.bottom) <= handleHitPx && x in (r.left - handleHitPx)..(r.right + handleHitPx)) return RectHandle.BOTTOM
            // Inside rect moves the crop window
            if (r.contains(x, y)) return RectHandle.MOVE
            return RectHandle.NONE
        }

        private fun handleFreehandTouch(action: Int, x: Float, y: Float): Boolean {
            val nx = ((x - fitRect.left) / fitRect.width().coerceAtLeast(1f)).coerceIn(0f, 1f)
            val ny = ((y - fitRect.top) / fitRect.height().coerceAtLeast(1f)).coerceIn(0f, 1f)
            when (action) {
                MotionEvent.ACTION_DOWN -> {
                    freehandNorm.clear()
                    freehandClosed = false
                    freehandNorm.add(PointF(nx, ny))
                    lastTouchX = x; lastTouchY = y
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dist = hypot((x - lastTouchX).toDouble(), (y - lastTouchY).toDouble()).toFloat()
                    if (dist >= 2.5f * dp) {
                        freehandNorm.add(PointF(nx, ny))
                        lastTouchX = x; lastTouchY = y
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (freehandNorm.size >= 3) {
                        freehandClosed = true
                    } else {
                        freehandNorm.clear()
                        freehandClosed = false
                    }
                    invalidate()
                    return true
                }
            }
            return false
        }

        fun buildCroppedResult(): CropResult? {
            val bw = bitmap.width
            val bh = bitmap.height
            if (bw <= 0 || bh <= 0) return null
            return if (mode == CropMode.RECTANGLE) {
                buildRectangleCrop(bw, bh)
            } else {
                buildFreehandCrop(bw, bh)
            }
        }

        private fun buildRectangleCrop(bw: Int, bh: Int): CropResult? {
            val pxL = floor((cropNorm.left * bw).toDouble()).toInt().coerceIn(0, bw - 1)
            val pxT = floor((cropNorm.top * bh).toDouble()).toInt().coerceIn(0, bh - 1)
            val pxR = ceil((cropNorm.right * bw).toDouble()).toInt().coerceIn(pxL + 1, bw)
            val pxB = ceil((cropNorm.bottom * bh).toDouble()).toInt().coerceIn(pxT + 1, bh)
            val cw = pxR - pxL
            val ch = pxB - pxT
            if (cw <= 0 || ch <= 0) return null
            val out = Bitmap.createBitmap(bitmap, pxL, pxT, cw, ch)
            val bytes = encodePng(out)
            if (out !== bitmap) out.recycle()
            return CropResult(
                pngBytes = bytes,
                normLeft = pxL.toFloat() / bw,
                normTop = pxT.toFloat() / bh,
                normRight = pxR.toFloat() / bw,
                normBottom = pxB.toFloat() / bh
            )
        }

        private fun buildFreehandCrop(bw: Int, bh: Int): CropResult? {
            if (!freehandClosed || freehandNorm.size < 3) return null
            val pxPath = Path()
            freehandNorm.forEachIndexed { idx, p ->
                val px = p.x * bw
                val py = p.y * bh
                if (idx == 0) pxPath.moveTo(px, py) else pxPath.lineTo(px, py)
            }
            pxPath.close()

            val boundsF = RectF()
            pxPath.computeBounds(boundsF, true)
            val pxL = floor(boundsF.left.toDouble() - 1.0).toInt().coerceIn(0, bw - 1)
            val pxT = floor(boundsF.top.toDouble() - 1.0).toInt().coerceIn(0, bh - 1)
            val pxR = ceil(boundsF.right.toDouble() + 1.0).toInt().coerceIn(pxL + 1, bw)
            val pxB = ceil(boundsF.bottom.toDouble() + 1.0).toInt().coerceIn(pxT + 1, bh)
            val rw = pxR - pxL
            val rh = pxB - pxT
            if (rw < 2 || rh < 2) return null

            val masked = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888)
            val c = Canvas(masked)
            c.translate(-pxL.toFloat(), -pxT.toFloat())
            val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            c.drawPath(pxPath, maskPaint)
            val srcInPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            }
            val srcRect = Rect(pxL, pxT, pxR, pxB)
            c.drawBitmap(bitmap, srcRect, srcRect, srcInPaint)

            // Tight-fit visible non-transparent alpha bounds so zero wasted transparent margin remains
            val pixels = IntArray(rw * rh)
            masked.getPixels(pixels, 0, rw, 0, 0, rw, rh)
            var visL = rw; var visT = rh; var visR = -1; var visB = -1
            for (y in 0 until rh) {
                val rowOff = y * rw
                for (x in 0 until rw) {
                    if ((pixels[rowOff + x] ushr 24) > 0) {
                        if (x < visL) visL = x
                        if (x > visR) visR = x
                        if (y < visT) visT = y
                        if (y > visB) visB = y
                    }
                }
            }
            if (visR < visL || visB < visT) {
                masked.recycle()
                return null
            }
            val finalW = visR - visL + 1
            val finalH = visB - visT + 1
            val tight = if (visL == 0 && visT == 0 && finalW == rw && finalH == rh) {
                masked
            } else {
                Bitmap.createBitmap(masked, visL, visT, finalW, finalH).also { masked.recycle() }
            }
            val bytes = encodePng(tight)
            tight.recycle()

            val absL = pxL + visL
            val absT = pxT + visT
            val absR = absL + finalW
            val absB = absT + finalH
            return CropResult(
                pngBytes = bytes,
                normLeft = absL.toFloat() / bw,
                normTop = absT.toFloat() / bh,
                normRight = absR.toFloat() / bw,
                normBottom = absB.toFloat() / bh
            )
        }

        private fun encodePng(bmp: Bitmap): ByteArray {
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            return out.toByteArray()
        }
    }
}
