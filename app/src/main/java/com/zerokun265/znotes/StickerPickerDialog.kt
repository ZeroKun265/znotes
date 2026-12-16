package com.zerokun265.znotes

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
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

/**
 * Picker dialog for FOSS procedural vector stickers/stamps.
 */
object StickerPickerDialog {

    fun show(context: Context, onPick: (StickerDef) -> Unit) {
        lateinit var dialog: androidx.appcompat.app.AlertDialog
        val recycler = RecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, 4)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(context, 300))
            val pad = UiUtils.dp(context, 12)
            setPadding(pad, pad, pad, pad)
            adapter = object : RecyclerView.Adapter<Holder>() {
                override fun getItemCount(): Int = StickerRenderer.CATALOG.size
                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
                    val card = MaterialCardView(parent.context).apply {
                        radius = UiUtils.dpF(parent.context, 12f)
                        strokeWidth = UiUtils.dp(parent.context, 1)
                        setStrokeColor(UiUtils.themeColor(parent.context, MaterialR.attr.colorOutlineVariant, Color.LTGRAY))
                        layoutParams = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            val m = UiUtils.dp(parent.context, 4)
                            setMargins(m, m, m, m)
                        }
                    }
                    val col = LinearLayout(parent.context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        val p = UiUtils.dp(parent.context, 8)
                        setPadding(p, p, p, p)
                    }
                    val preview = StickerPreview(parent.context).apply {
                        layoutParams = LinearLayout.LayoutParams(UiUtils.dp(parent.context, 44), UiUtils.dp(parent.context, 44))
                    }
                    val label = TextView(parent.context).apply {
                        textSize = 11f
                        gravity = Gravity.CENTER
                        setPadding(0, UiUtils.dp(parent.context, 4), 0, 0)
                    }
                    col.addView(preview)
                    col.addView(label)
                    card.addView(col)
                    return Holder(card, preview, label)
                }

                override fun onBindViewHolder(holder: Holder, position: Int) {
                    val def = StickerRenderer.CATALOG[position]
                    holder.preview.def = def
                    holder.label.text = def.label
                    holder.card.setOnClickListener {
                        dialog.dismiss()
                        onPick(def)
                    }
                }
            }
        }
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle("Insert Sticker")
            .setView(recycler)
            .setNegativeButton("Cancel", null)
            .show()
    }

    private class Holder(val card: MaterialCardView, val preview: StickerPreview, val label: TextView) :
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
