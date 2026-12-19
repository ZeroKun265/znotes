package com.zerokun265.znotes

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.ColorHex
import com.zerokun265.znotes.core.CoverStyle

/**
 * Visual Material 3 notebook cover selector rendering miniature book covers
 * with their real color, spine band, decorative label plate, and selection badge.
 */
object CoverPickerDialog {

    fun show(
        context: Context,
        title: String,
        current: CoverStyle,
        includeNone: Boolean = true,
        onSelected: (CoverStyle) -> Unit
    ) {
        val items = if (includeNone) CoverStyle.entries else CoverStyle.entries.filter { it != CoverStyle.NONE }
        lateinit var dialog: androidx.appcompat.app.AlertDialog

        val widthDp = context.resources.displayMetrics.widthPixels / context.resources.displayMetrics.density
        val cols = (widthDp / 120f).toInt().coerceIn(3, 5)
        val recycler = RecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, cols)
            val p = UiUtils.dp(context, 12)
            setPadding(p, UiUtils.dp(context, 8), p, UiUtils.dp(context, 4))
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiUtils.responsiveHeightPx(context, 0.56f, 200, 380)
            )
            adapter = CoverGridAdapter(items, current) { chosen ->
                dialog.dismiss()
                onSelected(chosen)
            }
        }

        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(recycler)
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    private class CoverGridAdapter(
        private val items: List<CoverStyle>,
        private val selected: CoverStyle,
        private val onPick: (CoverStyle) -> Unit
    ) : RecyclerView.Adapter<CoverGridAdapter.Holder>() {

        class Holder(val card: MaterialCardView, val preview: CoverSwatchView, val label: TextView) : RecyclerView.ViewHolder(card)

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val ctx = parent.context
            val card = MaterialCardView(ctx).apply {
                radius = UiUtils.dpF(ctx, 12f)
                layoutParams = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    val m = UiUtils.dp(ctx, 5)
                    setMargins(m, m, m, m)
                }
            }
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                val p = UiUtils.dp(ctx, 8)
                setPadding(p, p, p, UiUtils.dp(ctx, 6))
            }
            val preview = CoverSwatchView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(ctx, 68), UiUtils.dp(ctx, 90))
            }
            val label = TextView(ctx).apply {
                textSize = 11.5f
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, UiUtils.dp(ctx, 5), 0, 0)
            }
            col.addView(preview)
            col.addView(label)
            card.addView(col)
            return Holder(card, preview, label)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val style = items[position]
            val ctx = holder.card.context
            val isSel = style == selected
            holder.preview.style = style
            holder.preview.isSelectedCover = isSel
            holder.preview.invalidate()
            holder.label.text = if (style == CoverStyle.NONE) "No Cover" else style.label
            holder.label.setTypeface(null, if (isSel) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            holder.label.setTextColor(
                if (isSel) UiUtils.colorPrimary(ctx)
                else UiUtils.themeColor(ctx, MaterialR.attr.colorOnSurface, Color.BLACK)
            )
            holder.card.strokeWidth = UiUtils.dp(ctx, if (isSel) 2 else 1)
            holder.card.setStrokeColor(
                if (isSel) UiUtils.colorPrimary(ctx)
                else UiUtils.themeColor(ctx, MaterialR.attr.colorOutlineVariant, Color.LTGRAY)
            )
            holder.card.setOnClickListener { onPick(style) }
        }
    }

    private class CoverSwatchView(context: Context) : View(context) {
        var style: CoverStyle = CoverStyle.NONE
        var isSelectedCover: Boolean = false
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val pad = UiUtils.dpF(context, 2f)
            val rad = UiUtils.dpF(context, 7f)
            rect.set(pad, pad, w - pad, h - pad)

            if (style == CoverStyle.NONE) {
                paint.style = Paint.Style.FILL
                paint.color = UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerLow, Color.LTGRAY)
                canvas.drawRoundRect(rect, rad, rad, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = UiUtils.dpF(context, 1.5f)
                paint.color = UiUtils.themeColor(context, MaterialR.attr.colorOutline, Color.GRAY)
                paint.pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
                canvas.drawRoundRect(rect, rad, rad, paint)
                paint.pathEffect = null
                paint.style = Paint.Style.FILL
                paint.textAlign = Paint.Align.CENTER
                paint.textSize = UiUtils.dpF(context, 18f)
                canvas.drawText("✕", w * 0.5f, h * 0.55f, paint)
                return
            }

            val baseColor = runCatching { ColorHex.parse(style.colorHex) }.getOrDefault(Color.parseColor("#FF1E3A5F"))
            val spineColor = Color.argb(
                255,
                (Color.red(baseColor) * 0.72f).toInt().coerceIn(0, 255),
                (Color.green(baseColor) * 0.72f).toInt().coerceIn(0, 255),
                (Color.blue(baseColor) * 0.72f).toInt().coerceIn(0, 255)
            )

            // Main cover body
            paint.style = Paint.Style.FILL
            paint.color = baseColor
            canvas.drawRoundRect(rect, rad, rad, paint)

            // Left bookbinding spine strip
            val spineW = rect.width() * 0.17f
            paint.color = spineColor
            canvas.save()
            canvas.clipRect(rect.left, rect.top, rect.left + spineW, rect.bottom)
            canvas.drawRoundRect(rect, rad, rad, paint)
            canvas.restore()

            // Subtle vertical crease beside spine
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = UiUtils.dpF(context, 1f)
            paint.color = Color.argb(60, 255, 255, 255)
            canvas.drawLine(rect.left + spineW + 1f, rect.top + 3f, rect.left + spineW + 1f, rect.bottom - 3f, paint)

            // Decorative title plate
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(225, 255, 255, 255)
            val plateL = rect.left + spineW + rect.width() * 0.11f
            val plateR = rect.right - rect.width() * 0.11f
            val plateT = rect.top + rect.height() * 0.24f
            val plateB = rect.top + rect.height() * 0.44f
            canvas.drawRoundRect(RectF(plateL, plateT, plateR, plateB), UiUtils.dpF(context, 4f), UiUtils.dpF(context, 4f), paint)

            // Subtle border
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = UiUtils.dpF(context, 1f)
            paint.color = Color.argb(55, 0, 0, 0)
            canvas.drawRoundRect(rect, rad, rad, paint)

            if (isSelectedCover) {
                val badgeR = UiUtils.dpF(context, 10f)
                val bx = rect.right - badgeR - UiUtils.dpF(context, 3f)
                val by = rect.bottom - badgeR - UiUtils.dpF(context, 3f)
                paint.style = Paint.Style.FILL
                paint.color = UiUtils.colorPrimary(context)
                canvas.drawCircle(bx, by, badgeR, paint)
                paint.color = Color.WHITE
                paint.textAlign = Paint.Align.CENTER
                paint.textSize = UiUtils.dpF(context, 12f)
                paint.isFakeBoldText = true
                canvas.drawText("✓", bx, by + UiUtils.dpF(context, 4.5f), paint)
                paint.isFakeBoldText = false
            }
        }
    }
}
