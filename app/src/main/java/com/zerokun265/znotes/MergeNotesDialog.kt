package com.zerokun265.znotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.Library
import com.zerokun265.znotes.core.Note
import java.util.Collections

/**
 * Dialog that lets the user reorder selected notes by dragging, pick a merged
 * notebook name, and choose the destination folder via the folder-tree picker
 * before merging into a single note.
 */
object MergeNotesDialog {

    fun show(
        context: Context,
        notes: List<Note>,
        library: Library,
        settings: AppSettings,
        initialFolderId: String?,
        onMerge: (ordered: List<Note>, title: String, targetFolderId: String?) -> Unit
    ) {
        val ordered = notes.toMutableList()
        var targetFolderId = initialFolderId

        val nameInput = EditText(context).apply {
            hint = context.getString(R.string.merged_name_hint)
            setSingleLine(true)
            setText(context.getString(R.string.merged_notebook_default))
            selectAll()
        }

        val folderBtn = MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
            fun updateText() {
                val path = library.folderPath(targetFolderId).joinToString(" / ") { it.name }
                val fname = path.ifEmpty { context.getString(R.string.all_notes) }
                text = context.getString(R.string.save_to_folder_label, fname)
            }
            updateText()
            setOnClickListener {
                NoteBrowserPickerDialog.showFolderPicker(
                    context = context,
                    library = library,
                    settings = settings,
                    title = context.getString(R.string.save_merged_in_title),
                    initialFolderId = targetFolderId,
                    confirmLabel = context.getString(R.string.select_folder)
                ) { picked ->
                    targetFolderId = picked
                    updateText()
                }
            }
        }

        lateinit var touchHelper: ItemTouchHelper
        val adapter = ReorderAdapter(ordered) { vh -> touchHelper.startDrag(vh) }
        touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0
        ) {
            override fun onMove(
                rv: RecyclerView,
                source: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val from = source.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                Collections.swap(ordered, from, to)
                adapter.notifyItemMoved(from, to)
                return true
            }

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) = Unit
        })

        val recycler = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            this.adapter = adapter
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.responsiveHeightPx(context, 0.36f, 150, 260)
            )
        }
        touchHelper.attachToRecyclerView(recycler)

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20)
            setPadding(p, UiUtils.dp(context, 12), p, UiUtils.dp(context, 8))
            addView(nameInput)
            addView(folderBtn.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = UiUtils.dp(context, 8); bottomMargin = UiUtils.dp(context, 10) }
            })
            addView(TextView(context).apply {
                text = context.getString(R.string.merge_order_hint)
                textSize = 12f
                setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
                setPadding(0, 0, 0, UiUtils.dp(context, 6))
            })
            addView(recycler)
        }

        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.merge_notes_title, notes.size))
            .setView(body)
            .setPositiveButton(context.getString(R.string.action_merge)) { _, _ ->
                val title = nameInput.text.toString().trim().ifEmpty { context.getString(R.string.merged_notebook_default) }
                onMerge(ordered.toList(), title, targetFolderId)
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    private class ReorderAdapter(
        private val items: List<Note>,
        private val onStartDrag: (RecyclerView.ViewHolder) -> Unit
    ) : RecyclerView.Adapter<ReorderAdapter.Holder>() {

        class Holder(val card: MaterialCardView, val title: TextView, val meta: TextView, val handle: ImageView) :
            RecyclerView.ViewHolder(card)

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val ctx = parent.context
            val card = MaterialCardView(ctx).apply {
                radius = UiUtils.dpF(ctx, 10f)
                strokeWidth = UiUtils.dp(ctx, 1)
                setStrokeColor(UiUtils.themeColor(ctx, MaterialR.attr.colorOutlineVariant, Color.LTGRAY))
                layoutParams = ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = UiUtils.dp(ctx, 6) }
            }
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(UiUtils.dp(ctx, 12), UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 10))
            }
            val handle = ImageView(ctx).apply {
                setImageDrawable(ContextCompat.getDrawable(ctx, R.drawable.ic_drag))
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(ctx, 24), UiUtils.dp(ctx, 24)).apply {
                    marginEnd = UiUtils.dp(ctx, 12)
                }
            }
            val title = TextView(ctx).apply {
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val meta = TextView(ctx).apply {
                textSize = 12f
                setTextColor(UiUtils.themeColor(ctx, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
                setPadding(UiUtils.dp(ctx, 8), 0, UiUtils.dp(ctx, 6), 0)
            }
            row.addView(handle)
            row.addView(title)
            row.addView(meta)
            card.addView(row)
            return Holder(card, title, meta, handle)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onBindViewHolder(holder: Holder, position: Int) {
            val note = items[position]
            val ctx = holder.card.context
            holder.title.text = note.title
            holder.meta.text = if (note.pageCount == 1) ctx.getString(R.string.page_count_short_one) else ctx.getString(R.string.page_count_short_many, note.pageCount)
            holder.handle.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) onStartDrag(holder)
                false
            }
        }
    }
}
