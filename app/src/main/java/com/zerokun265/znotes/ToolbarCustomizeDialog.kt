package com.zerokun265.znotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.DefaultPalettes
import com.zerokun265.znotes.core.EditorToolSlot
import com.zerokun265.znotes.core.ToolPreset
import java.util.Collections

/**
 * Drag-to-reorder + show/hide custom toolbar configurator operating directly
 * on individual [ToolPreset] instances (including multiple copies of the same
 * brush with distinct colors/settings).
 */
object ToolbarCustomizeDialog {

    fun show(
        context: Context,
        currentPresets: List<ToolPreset>,
        onSave: (List<ToolPreset>) -> Unit
    ) {
        val existing = currentPresets.ifEmpty { DefaultPalettes.defaultToolPresets() }
        val presentSlots = existing.map { it.slot }.toSet()
        val missingDefaults = EditorToolSlot.entries
            .filterNot { it in presentSlots }
            .map { DefaultPalettes.defaultPresetFor(it, "preset_${it.name.lowercase()}") }
        val ordered = (existing + missingDefaults).toMutableList()
        val activeIds = existing.map { it.id }.toMutableSet()

        lateinit var touchHelper: ItemTouchHelper
        val adapter = PresetAdapter(ordered, activeIds) { vh -> touchHelper.startDrag(vh) }
        touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            override fun onMove(rv: RecyclerView, s: RecyclerView.ViewHolder, t: RecyclerView.ViewHolder): Boolean {
                val from = s.bindingAdapterPosition
                val to = t.bindingAdapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                Collections.swap(ordered, from, to)
                adapter.notifyItemMoved(from, to)
                return true
            }
            override fun onSwiped(vh: RecyclerView.ViewHolder, dir: Int) = Unit
        })

        val recycler = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            this.adapter = adapter
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiUtils.responsiveHeightPx(context, 0.54f, 180, 380)
            )
        }
        touchHelper.attachToRecyclerView(recycler)

        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.customize_toolbar_title))
            .setView(recycler)
            .setPositiveButton(context.getString(R.string.save)) { _, _ ->
                val chosen = ordered.filter { it.id in activeIds }
                onSave(if (chosen.isNotEmpty()) chosen else DefaultPalettes.defaultToolPresets())
            }
            .setNeutralButton(context.getString(R.string.reset)) { _, _ -> onSave(DefaultPalettes.defaultToolPresets()) }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    private class PresetAdapter(
        private val items: List<ToolPreset>,
        private val activeIds: MutableSet<String>,
        private val onDrag: (RecyclerView.ViewHolder) -> Unit
    ) : RecyclerView.Adapter<PresetAdapter.Holder>() {

        class Holder(val card: MaterialCardView, val handle: ImageView, val dot: View, val check: CheckBox) : RecyclerView.ViewHolder(card)

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val ctx = parent.context
            val card = MaterialCardView(ctx).apply {
                radius = UiUtils.dpF(ctx, 10f)
                strokeWidth = UiUtils.dp(ctx, 1)
                setStrokeColor(UiUtils.themeColor(ctx, MaterialR.attr.colorOutlineVariant, Color.LTGRAY))
                layoutParams = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(UiUtils.dp(ctx, 16), UiUtils.dp(ctx, 3), UiUtils.dp(ctx, 16), UiUtils.dp(ctx, 3))
                }
            }
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 4), UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 4))
            }
            val handle = ImageView(ctx).apply {
                setImageDrawable(ContextCompat.getDrawable(ctx, R.drawable.ic_drag))
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(ctx, 24), UiUtils.dp(ctx, 24)).apply { marginEnd = UiUtils.dp(ctx, 8) }
            }
            val dot = View(ctx).apply {
                val sz = UiUtils.dp(ctx, 14)
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = UiUtils.dp(ctx, 8) }
            }
            val check = CheckBox(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(handle)
            row.addView(dot)
            row.addView(check)
            card.addView(row)
            return Holder(card, handle, dot, check)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onBindViewHolder(holder: Holder, position: Int) {
            val preset = items[position]
            val dotColor = if (preset.iconColor != 0) preset.iconColor else preset.color
            holder.dot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(dotColor)
                setStroke(UiUtils.dp(holder.dot.context, 1), Color.argb(90, 128, 128, 128))
            }
            holder.check.setOnCheckedChangeListener(null)
            holder.check.text = "${LocalizedLabels.toolSlot(holder.check.context, preset.slot)} (${preset.width.toInt()}pt)"
            holder.check.isChecked = preset.id in activeIds
            holder.check.setOnCheckedChangeListener { _, isChecked ->
                if (isChecked) activeIds.add(preset.id)
                else if (activeIds.size > 1) activeIds.remove(preset.id)
                else holder.check.isChecked = true
            }
            holder.handle.setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_DOWN) onDrag(holder)
                false
            }
        }
    }
}
