package com.zerokun265.znotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Two-section sticker picker dialog:
 * - **Built-in**: FOSS procedural vector stickers ([StickerRenderer.CATALOG]).
 * - **Custom**: User-imported SVG & image stickers stored locally via [CustomStickerStore]
 *   with an import button and long-press delete.
 */
object StickerPickerDialog {

    fun show(
        context: Context,
        startOnCustom: Boolean = false,
        onPickBuiltIn: (StickerDef) -> Unit,
        onPickCustom: (CustomSticker) -> Unit,
        onImportCustom: () -> Unit
    ) {
        lateinit var dialog: androidx.appcompat.app.AlertDialog
        var showingCustom = startOnCustom
        var customList = CustomStickerStore.list(context)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = UiUtils.dp(context, 14)
            setPadding(pad, UiUtils.dp(context, 8), pad, UiUtils.dp(context, 4))
        }

        val tabs = ChipGroup(context).apply {
            isSingleSelection = true
            isSelectionRequired = true
            chipSpacingHorizontal = UiUtils.dp(context, 8)
        }
        val builtInChip = Chip(context).apply {
            id = View.generateViewId()
            text = context.getString(R.string.stickers_builtin_tab)
            isCheckable = true
            isChecked = !showingCustom
        }
        val customChip = Chip(context).apply {
            id = View.generateViewId()
            text = context.getString(R.string.stickers_custom_tab)
            isCheckable = true
            isChecked = showingCustom
        }
        tabs.addView(builtInChip)
        tabs.addView(customChip)
        root.addView(tabs)

        val importBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiUtils.dp(context, 6), 0, UiUtils.dp(context, 6))
        }
        val importBtn = MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.stickers_import_btn)
            textSize = 12f
            setOnClickListener {
                dialog.dismiss()
                onImportCustom()
            }
        }
        val hintText = TextView(context).apply {
            text = context.getString(R.string.stickers_custom_longpress_hint)
            textSize = 11f
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
            setPadding(UiUtils.dp(context, 10), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        importBar.addView(importBtn)
        importBar.addView(hintText)
        root.addView(importBar)

        val emptyLabel = TextView(context).apply {
            text = context.getString(R.string.stickers_custom_empty)
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
            setPadding(UiUtils.dp(context, 12), UiUtils.dp(context, 36), UiUtils.dp(context, 12), UiUtils.dp(context, 36))
        }
        root.addView(emptyLabel)

        val widthDp = context.resources.displayMetrics.widthPixels / context.resources.displayMetrics.density
        val cols = (widthDp / 95f).toInt().coerceIn(4, 6)
        val recycler = RecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, cols)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiUtils.responsiveHeightPx(context, 0.48f, 180, 340)
            )
            setPadding(0, UiUtils.dp(context, 4), 0, UiUtils.dp(context, 4))
        }
        root.addView(recycler)

        val builtInAdapter = object : RecyclerView.Adapter<BuiltInHolder>() {
            override fun getItemCount(): Int = StickerRenderer.CATALOG.size
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): BuiltInHolder {
                val card = makeCard(parent.context)
                val col = makeCol(parent.context)
                val preview = StickerPreview(parent.context).apply {
                    layoutParams = LinearLayout.LayoutParams(UiUtils.dp(parent.context, 44), UiUtils.dp(parent.context, 44))
                }
                val label = makeLabel(parent.context)
                col.addView(preview); col.addView(label); card.addView(col)
                return BuiltInHolder(card, preview, label)
            }

            override fun onBindViewHolder(holder: BuiltInHolder, position: Int) {
                val def = StickerRenderer.CATALOG[position]
                holder.preview.def = def
                holder.label.text = LocalizedLabels.stickerLabel(holder.label.context, def.id, def.label)
                holder.card.setOnClickListener {
                    dialog.dismiss()
                    onPickBuiltIn(def)
                }
            }
        }

        lateinit var refreshView: () -> Unit
        val customAdapter = object : RecyclerView.Adapter<CustomHolder>() {
            override fun getItemCount(): Int = customList.size
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CustomHolder {
                val card = makeCard(parent.context)
                val col = makeCol(parent.context)
                val preview = ImageView(parent.context).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(UiUtils.dp(parent.context, 48), UiUtils.dp(parent.context, 48))
                }
                val label = makeLabel(parent.context)
                col.addView(preview); col.addView(label); card.addView(col)
                return CustomHolder(card, preview, label)
            }

            override fun onBindViewHolder(holder: CustomHolder, position: Int) {
                val item = customList[position]
                val bmp: Bitmap? = CustomStickerStore.loadBitmap(item)
                holder.preview.setImageBitmap(bmp)
                holder.label.text = item.label
                holder.card.setOnClickListener {
                    dialog.dismiss()
                    onPickCustom(item)
                }
                holder.card.setOnLongClickListener {
                    MaterialAlertDialogBuilder(context)
                        .setTitle(context.getString(R.string.stickers_delete_title))
                        .setMessage(context.getString(R.string.stickers_delete_msg, item.label))
                        .setPositiveButton(R.string.action_delete) { _, _ ->
                            CustomStickerStore.delete(item)
                            customList = CustomStickerStore.list(context)
                            refreshView()
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .show()
                    true
                }
            }
        }

        refreshView = {
            importBar.visibility = if (showingCustom) View.VISIBLE else View.GONE
            if (showingCustom) {
                emptyLabel.visibility = if (customList.isEmpty()) View.VISIBLE else View.GONE
                recycler.visibility = if (customList.isEmpty()) View.GONE else View.VISIBLE
                recycler.adapter = customAdapter
                customAdapter.notifyDataSetChanged()
            } else {
                emptyLabel.visibility = View.GONE
                recycler.visibility = View.VISIBLE
                recycler.adapter = builtInAdapter
            }
        }

        builtInChip.setOnClickListener { showingCustom = false; refreshView() }
        customChip.setOnClickListener {
            showingCustom = true
            customList = CustomStickerStore.list(context)
            refreshView()
        }
        refreshView()

        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.stickers_dialog_title))
            .setView(root)
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun makeCard(ctx: Context) = MaterialCardView(ctx).apply {
        radius = UiUtils.dpF(ctx, 12f)
        strokeWidth = UiUtils.dp(ctx, 1)
        setStrokeColor(UiUtils.themeColor(ctx, MaterialR.attr.colorOutlineVariant, Color.LTGRAY))
        layoutParams = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            val m = UiUtils.dp(ctx, 4)
            setMargins(m, m, m, m)
        }
    }

    private fun makeCol(ctx: Context) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        val p = UiUtils.dp(ctx, 8)
        setPadding(p, p, p, p)
    }

    private fun makeLabel(ctx: Context) = TextView(ctx).apply {
        textSize = 11f
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setPadding(0, UiUtils.dp(ctx, 4), 0, 0)
    }

    private class BuiltInHolder(val card: MaterialCardView, val preview: StickerPreview, val label: TextView) :
        RecyclerView.ViewHolder(card)

    private class CustomHolder(val card: MaterialCardView, val preview: ImageView, val label: TextView) :
        RecyclerView.ViewHolder(card)

    private class StickerPreview(context: Context) : View(context) {
        var def: StickerDef? = null; set(v) { field = v; invalidate() }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            val d = def ?: return
            val pad = width * 0.12f
            StickerRenderer.drawSticker(canvas, d.id, RectF(pad, pad, width - pad, height - pad), d.defaultColor, paint)
        }
    }
}
