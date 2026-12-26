package com.zerokun265.znotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.ColorHex
import com.zerokun265.znotes.core.CoverStyle

private sealed class CoverOption {
    data class BuiltIn(val style: CoverStyle) : CoverOption()
    data class Custom(val item: CustomMediaItem) : CoverOption()
}

/**
 * Visual Material 3 notebook cover selector rendering built-in book covers
 * AND user-imported custom image/PDF covers (with live thumbnails, import button,
 * and long-press delete).
 */
object CoverPickerDialog {

    fun show(
        context: Context,
        title: String,
        current: CoverStyle,
        includeNone: Boolean = true,
        currentCustomCoverId: String? = null,
        onSelected: (style: CoverStyle, customCoverId: String?) -> Unit
    ) {
        lateinit var dialog: androidx.appcompat.app.AlertDialog

        val widthDp = context.resources.displayMetrics.widthPixels / context.resources.displayMetrics.density
        val cols = (widthDp / 120f).toInt().coerceIn(3, 5)

        fun buildOptions(): List<CoverOption> {
            val builtIns = (if (includeNone) CoverStyle.entries else CoverStyle.entries.filter { it != CoverStyle.NONE })
                .map { CoverOption.BuiltIn(it) }
            val customs = CustomMediaStore.list(context, CustomMediaKind.COVER)
                .map { CoverOption.Custom(it) }
            return builtIns + customs
        }

        val recycler = RecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, cols)
            val p = UiUtils.dp(context, 12)
            setPadding(p, UiUtils.dp(context, 6), p, UiUtils.dp(context, 4))
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiUtils.responsiveHeightPx(context, 0.52f, 200, 380)
            )
        }

        fun refreshGrid(selectedBuiltIn: CoverStyle = current, selectedCustomId: String? = currentCustomCoverId) {
            recycler.adapter = CoverGridAdapter(
                context = context,
                items = buildOptions(),
                selectedBuiltIn = selectedBuiltIn,
                selectedCustomId = selectedCustomId,
                onPickBuiltIn = { chosen ->
                    dialog.dismiss()
                    onSelected(chosen, null)
                },
                onPickCustom = { item ->
                    dialog.dismiss()
                    onSelected(CoverStyle.NONE, item.id)
                },
                onDeleteCustom = { item ->
                    MaterialAlertDialogBuilder(context)
                        .setTitle(context.getString(R.string.custom_cover_delete_title))
                        .setMessage(context.getString(R.string.custom_media_delete_msg, item.name))
                        .setPositiveButton(context.getString(R.string.action_delete)) { _, _ ->
                            CustomMediaStore.delete(context, CustomMediaKind.COVER, item.id)
                            refreshGrid(selectedBuiltIn, if (selectedCustomId == item.id) null else selectedCustomId)
                        }
                        .setNegativeButton(context.getString(R.string.cancel), null)
                        .show()
                }
            )
        }

        val importRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiUtils.dp(context, 14), UiUtils.dp(context, 8), UiUtils.dp(context, 14), UiUtils.dp(context, 4))
        }
        importRow.addView(MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
            text = context.getString(R.string.custom_cover_import_btn)
            textSize = 12.5f
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnClickListener {
                val ok = CustomMediaStore.launchImportPicker(context, CustomMediaKind.COVER) { imported ->
                    if (imported == null) {
                        Toast.makeText(context, context.getString(R.string.custom_media_import_failed), Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, context.getString(R.string.custom_cover_imported, imported.name), Toast.LENGTH_SHORT).show()
                        refreshGrid(CoverStyle.NONE, imported.id)
                    }
                }
                if (!ok) {
                    Toast.makeText(context, context.getString(R.string.custom_media_import_failed), Toast.LENGTH_SHORT).show()
                }
            }
        })

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(importRow)
            addView(recycler)
        }
        refreshGrid()

        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(container)
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    private class CoverGridAdapter(
        private val context: Context,
        private val items: List<CoverOption>,
        private val selectedBuiltIn: CoverStyle,
        private val selectedCustomId: String?,
        private val onPickBuiltIn: (CoverStyle) -> Unit,
        private val onPickCustom: (CustomMediaItem) -> Unit,
        private val onDeleteCustom: (CustomMediaItem) -> Unit
    ) : RecyclerView.Adapter<CoverGridAdapter.Holder>() {

        class Holder(
            val card: MaterialCardView,
            val preview: CoverSwatchView,
            val customImg: ImageView,
            val label: TextView
        ) : RecyclerView.ViewHolder(card)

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
            val box = android.widget.FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(ctx, 68), UiUtils.dp(ctx, 90))
            }
            val preview = CoverSwatchView(ctx).apply {
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            val customImg = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                visibility = View.GONE
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            box.addView(preview)
            box.addView(customImg)
            val label = TextView(ctx).apply {
                textSize = 11.5f
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, UiUtils.dp(ctx, 5), 0, 0)
            }
            col.addView(box)
            col.addView(label)
            card.addView(col)
            return Holder(card, preview, customImg, label)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val ctx = holder.card.context
            when (val opt = items[position]) {
                is CoverOption.BuiltIn -> {
                    val style = opt.style
                    val isSel = selectedCustomId == null && style == selectedBuiltIn
                    holder.preview.visibility = View.VISIBLE
                    holder.customImg.visibility = View.GONE
                    holder.preview.style = style
                    holder.preview.isSelectedCover = isSel
                    holder.preview.invalidate()
                    holder.label.text = LocalizedLabels.coverStyle(ctx, style)
                    styleSelection(holder, ctx, isSel)
                    holder.card.setOnClickListener { onPickBuiltIn(style) }
                    holder.card.setOnLongClickListener(null)
                }
                is CoverOption.Custom -> {
                    val item = opt.item
                    val isSel = selectedCustomId == item.id
                    holder.preview.visibility = View.GONE
                    holder.customImg.visibility = View.VISIBLE
                    val bmp: Bitmap? = CustomMediaStore.loadThumbnail(context, CustomMediaKind.COVER, item.id, maxPx = 220)
                    holder.customImg.setImageBitmap(bmp)
                    holder.label.text = item.name
                    styleSelection(holder, ctx, isSel)
                    holder.card.setOnClickListener { onPickCustom(item) }
                    holder.card.setOnLongClickListener { onDeleteCustom(item); true }
                }
            }
        }

        private fun styleSelection(holder: Holder, ctx: Context, isSel: Boolean) {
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

            paint.style = Paint.Style.FILL
            paint.color = baseColor
            canvas.drawRoundRect(rect, rad, rad, paint)

            val spineW = rect.width() * 0.17f
            paint.color = spineColor
            canvas.save()
            canvas.clipRect(rect.left, rect.top, rect.left + spineW, rect.bottom)
            canvas.drawRoundRect(rect, rad, rad, paint)
            canvas.restore()

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = UiUtils.dpF(context, 1f)
            paint.color = Color.argb(60, 255, 255, 255)
            canvas.drawLine(rect.left + spineW + 1f, rect.top + 3f, rect.left + spineW + 1f, rect.bottom - 3f, paint)

            paint.style = Paint.Style.FILL
            paint.color = Color.argb(225, 255, 255, 255)
            val plateL = rect.left + spineW + rect.width() * 0.11f
            val plateR = rect.right - rect.width() * 0.11f
            val plateT = rect.top + rect.height() * 0.24f
            val plateB = rect.top + rect.height() * 0.44f
            canvas.drawRoundRect(RectF(plateL, plateT, plateR, plateB), UiUtils.dpF(context, 4f), UiUtils.dpF(context, 4f), paint)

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
