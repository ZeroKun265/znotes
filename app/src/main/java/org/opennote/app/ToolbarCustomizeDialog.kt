package org.opennote.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import org.opennote.core.DefaultPalettes
import org.opennote.core.EditorToolSlot
import java.util.Collections

/**
 * Drag-to-reorder + show/hide custom toolbar slot configurator.
 */
object ToolbarCustomizeDialog {

    fun show(
        context: Context,
        currentOrder: List<EditorToolSlot>,
        onSave: (List<EditorToolSlot>) -> Unit
    ) {
        val allSlots = EditorToolSlot.entries
        val activeSet = currentOrder.toMutableSet()
        val ordered = (currentOrder + allSlots.filterNot { it in activeSet }).toMutableList()

        lateinit var touchHelper: ItemTouchHelper
        val adapter = SlotAdapter(ordered, activeSet) { vh -> touchHelper.startDrag(vh) }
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
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(context, 320))
        }
        touchHelper.attachToRecyclerView(recycler)

        MaterialAlertDialogBuilder(context)
            .setTitle("Customize Toolbar")
            .setView(recycler)
            .setPositiveButton("Save") { _, _ ->
                val chosen = ordered.filter { it in activeSet }
                onSave(if (chosen.isNotEmpty()) chosen else DefaultPalettes.defaultToolbarOrder())
            }
            .setNeutralButton("Reset") { _, _ -> onSave(DefaultPalettes.defaultToolbarOrder()) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private class SlotAdapter(
        private val items: List<EditorToolSlot>,
        private val active: MutableSet<EditorToolSlot>,
        private val onDrag: (RecyclerView.ViewHolder) -> Unit
    ) : RecyclerView.Adapter<SlotAdapter.Holder>() {

        class Holder(val card: MaterialCardView, val handle: ImageView, val check: CheckBox) : RecyclerView.ViewHolder(card)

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
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(ctx, 24), UiUtils.dp(ctx, 24)).apply { marginEnd = UiUtils.dp(ctx, 10) }
            }
            val check = CheckBox(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(handle)
            row.addView(check)
            card.addView(row)
            return Holder(card, handle, check)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onBindViewHolder(holder: Holder, position: Int) {
            val slot = items[position]
            holder.check.setOnCheckedChangeListener(null)
            holder.check.text = slot.label
            holder.check.isChecked = slot in active
            holder.check.setOnCheckedChangeListener { _, isChecked ->
                if (isChecked) active.add(slot) else if (active.size > 1) active.remove(slot) else holder.check.isChecked = true
            }
            holder.handle.setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_DOWN) onDrag(holder)
                false
            }
        }
    }
}
