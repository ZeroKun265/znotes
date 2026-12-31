package com.zerokun265.znotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.NotebookDoc
import com.zerokun265.znotes.core.OutlineEditor
import com.zerokun265.znotes.core.OutlineEntry
import com.zerokun265.znotes.core.Page
import com.zerokun265.znotes.core.PageItemKind
import com.zerokun265.znotes.core.PageObject

private enum class BrowserTab { THUMBNAILS, BOOKMARKS, NOTES, OUTLINES }

private sealed class BookmarkRow {
    data class StickyMark(val pageIdx: Int, val obj: PageObject) : BookmarkRow()
    data class BookmarkedPage(val pageIdx: Int, val isCover: Boolean) : BookmarkRow()
}

/**
 * 4-tab Page Browser bottom sheet:
 * - Thumbnails: grid of all pages with a clean `⋮` options menu (Bookmark, Add to Outline, Duplicate, Delete)
 * - Bookmarks: Sticky Note Bookmarks (jumping directly to their exact `(x, y)` coordinates) + Bookmarked Pages
 * - Notes: pages containing strokes or objects
 * - Outlines: named section jumps
 */
object PageManagerSheet {

    fun show(
        context: Context,
        doc: NotebookDoc,
        currentPageIndex: Int,
        onJumpPage: (Int) -> Unit,
        onJumpToStickyBookmark: (pageIdx: Int, obj: PageObject) -> Unit,
        onToggleBookmark: (Int) -> Unit,
        onAddPage: () -> Unit,
        onAddPageWithTemplate: () -> Unit,
        onDuplicatePage: (Int) -> Unit,
        onDeletePage: (Int) -> Unit,
        onAddOutline: (Int) -> Unit,
        onOutlinesChanged: (List<OutlineEntry>) -> Unit = {},
        onBatchDeletePages: (List<Int>) -> Unit = {},
        onBatchDuplicatePages: (List<Int>) -> Unit = {},
        onBatchRotatePages: (List<Int>) -> Unit = {},
        onBatchToggleBookmarkPages: (List<Int>) -> Unit = {}
    ) {
        val dialog = BottomSheetDialog(context)
        var tab = BrowserTab.THUMBNAILS
        var currentOutlines = doc.outlines
        var selectionMode = false
        val selectedIndices = LinkedHashSet<Int>()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 14)
            setPadding(p, UiUtils.dp(context, 12), p, UiUtils.dp(context, 18))
        }

        val handle = UiUtils.sheetDragHandle(context)
        root.addView(handle)

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiUtils.dp(context, 8)
            }
        }
        header.addView(TextView(context).apply {
            text = context.getString(R.string.pages_header_count, doc.pages.size)
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        lateinit var selectToggleBtn: MaterialButton
        lateinit var batchBar: LinearLayout
        lateinit var refreshList: () -> Unit
        lateinit var refreshBatchBar: () -> Unit

        selectToggleBtn = MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
            text = context.getString(R.string.action_select)
            textSize = 12.5f
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = UiUtils.dp(context, 6)
            }
            setOnClickListener {
                selectionMode = !selectionMode
                if (!selectionMode) selectedIndices.clear()
                if (selectionMode && tab != BrowserTab.THUMBNAILS && tab != BrowserTab.NOTES) {
                    tab = BrowserTab.THUMBNAILS
                }
                refreshBatchBar()
                refreshList()
            }
        }
        header.addView(selectToggleBtn)
        header.addView(MaterialButton(context).apply {
            text = context.getString(R.string.add_page_chip)
            setOnClickListener {
                MaterialAlertDialogBuilder(context)
                    .setTitle(context.getString(R.string.add_page_title))
                    .setItems(arrayOf(context.getString(R.string.current_template_opt), context.getString(R.string.pick_template_opt))) { _, which ->
                        dialog.dismiss()
                        if (which == 0) onAddPage() else onAddPageWithTemplate()
                    }
                    .show()
            }
        })
        root.addView(header)

        // Batch selection action bar (shown when selectionMode is active)
        val batchCountTv = TextView(context).apply {
            textSize = 12.5f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
            setPadding(UiUtils.dp(context, 4), 0, UiUtils.dp(context, 8), 0)
        }
        val selectAllBtn = MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
            textSize = 11.5f
            minWidth = 0; minimumWidth = 0
            setPadding(UiUtils.dp(context, 10), 0, UiUtils.dp(context, 10), 0)
            setOnClickListener {
                val visibleIndices = doc.pages.mapIndexed { i, p -> i to p }
                    .filter { (_, p) -> tab == BrowserTab.THUMBNAILS || p.hasAnnotations() }
                    .map { it.first }
                if (visibleIndices.all { it in selectedIndices }) {
                    selectedIndices.removeAll(visibleIndices.toSet())
                } else {
                    selectedIndices.addAll(visibleIndices)
                }
                refreshBatchBar()
                refreshList()
            }
        }
        val batchDupBtn = MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
            text = context.getString(R.string.action_duplicate)
            textSize = 11.5f
            minWidth = 0; minimumWidth = 0
            setPadding(UiUtils.dp(context, 10), 0, UiUtils.dp(context, 10), 0)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiUtils.dp(context, 6)
            }
            setOnClickListener {
                val list = selectedIndices.sorted()
                if (list.isEmpty()) return@setOnClickListener
                dialog.dismiss()
                onBatchDuplicatePages(list)
            }
        }
        val batchRotateBtn = MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
            text = context.getString(R.string.pages_batch_rotate)
            textSize = 11.5f
            minWidth = 0; minimumWidth = 0
            setPadding(UiUtils.dp(context, 10), 0, UiUtils.dp(context, 10), 0)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiUtils.dp(context, 6)
            }
            setOnClickListener {
                val list = selectedIndices.sorted()
                if (list.isEmpty()) return@setOnClickListener
                dialog.dismiss()
                onBatchRotatePages(list)
            }
        }
        val batchBmBtn = MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
            text = context.getString(R.string.tab_bookmarks)
            textSize = 11.5f
            minWidth = 0; minimumWidth = 0
            setPadding(UiUtils.dp(context, 10), 0, UiUtils.dp(context, 10), 0)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiUtils.dp(context, 6)
            }
            setOnClickListener {
                val list = selectedIndices.sorted()
                if (list.isEmpty()) return@setOnClickListener
                dialog.dismiss()
                onBatchToggleBookmarkPages(list)
            }
        }
        val batchDelBtn = MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
            text = context.getString(R.string.action_delete)
            textSize = 11.5f
            setTextColor(Color.parseColor("#FFDC2626"))
            minWidth = 0; minimumWidth = 0
            setPadding(UiUtils.dp(context, 10), 0, UiUtils.dp(context, 10), 0)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiUtils.dp(context, 6)
            }
            setOnClickListener {
                val list = selectedIndices.sorted()
                if (list.isEmpty()) return@setOnClickListener
                if (list.size >= doc.pages.size) {
                    android.widget.Toast.makeText(context, context.getString(R.string.pages_cannot_delete_all), android.widget.Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                MaterialAlertDialogBuilder(context)
                    .setTitle(context.getString(R.string.pages_batch_delete_title, list.size))
                    .setMessage(context.getString(R.string.pages_batch_delete_msg, list.size))
                    .setPositiveButton(context.getString(R.string.action_delete)) { _, _ ->
                        dialog.dismiss()
                        onBatchDeletePages(list)
                    }
                    .setNegativeButton(context.getString(R.string.cancel), null)
                    .show()
            }
        }
        val batchScrollRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(batchCountTv)
            addView(selectAllBtn)
            addView(batchDupBtn)
            addView(batchRotateBtn)
            addView(batchBmBtn)
            addView(batchDelBtn)
        }
        batchBar = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = UiUtils.dp(context, 6)
            }
            addView(android.widget.HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(batchScrollRow)
            })
        }

        refreshBatchBar = {
            val canSelect = (tab == BrowserTab.THUMBNAILS || tab == BrowserTab.NOTES)
            if (!canSelect && selectionMode) {
                selectionMode = false
                selectedIndices.clear()
            }
            selectToggleBtn.visibility = if (canSelect) View.VISIBLE else View.GONE
            selectToggleBtn.text = context.getString(if (selectionMode) R.string.action_done else R.string.action_select)
            batchBar.visibility = if (selectionMode && canSelect) View.VISIBLE else View.GONE
            val count = selectedIndices.size
            batchCountTv.text = context.getString(R.string.selected_count_short, count)
            val visibleIndices = doc.pages.mapIndexed { i, p -> i to p }
                .filter { (_, p) -> tab == BrowserTab.THUMBNAILS || p.hasAnnotations() }
                .map { it.first }
            val allSel = visibleIndices.isNotEmpty() && visibleIndices.all { it in selectedIndices }
            selectAllBtn.text = context.getString(if (allSel) R.string.action_clear else R.string.select_all)
            val hasAny = count > 0
            batchDupBtn.isEnabled = hasAny
            batchRotateBtn.isEnabled = hasAny
            batchBmBtn.isEnabled = hasAny
            batchDelBtn.isEnabled = hasAny && count < doc.pages.size
        }

        val tabs = ChipGroup(context).apply {
            isSingleSelection = true
            isSelectionRequired = true
            chipSpacingHorizontal = UiUtils.dp(context, 6)
        }
        val outlineAddRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = UiUtils.dp(context, 6)
            }
        }
        val listH = UiUtils.responsiveHeightPx(context, 0.64f, 200, 480)
        val recycler = RecyclerView(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, listH).apply {
                topMargin = UiUtils.dp(context, 8)
            }
        }
        val emptyMsg = TextView(context).apply {
            textSize = 14f; gravity = Gravity.CENTER; visibility = View.GONE
            setPadding(UiUtils.dp(context, 20), 0, UiUtils.dp(context, 20), 0)
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, listH)
        }

        fun commitOutlines(next: List<OutlineEntry>) {
            currentOutlines = next
            onOutlinesChanged(next)
            refreshList()
        }

        fun showOutlineEntryDialog(existingIndex: Int?) {
            val existing = existingIndex?.let { currentOutlines.getOrNull(it) }
            val titleInput = android.widget.EditText(context).apply {
                hint = context.getString(R.string.outline_title_hint)
                setSingleLine(true)
                setText(existing?.title ?: context.getString(R.string.section_page_default, currentPageIndex + 1))
                selectAll()
            }
            val pageInput = android.widget.EditText(context).apply {
                hint = context.getString(R.string.outline_page_hint, doc.pages.size)
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setText(((existing?.pageIndex ?: currentPageIndex) + 1).toString())
            }
            var chosenLevel = existing?.level ?: 0
            val levelChips = ChipGroup(context).apply {
                isSingleSelection = true
                isSelectionRequired = true
                chipSpacingHorizontal = UiUtils.dp(context, 6)
            }
            for (lvl in 0..OutlineEditor.MAX_LEVEL) {
                levelChips.addView(Chip(context).apply {
                    id = View.generateViewId()
                    text = context.getString(R.string.outline_level_n, lvl + 1)
                    isCheckable = true
                    isChecked = lvl == chosenLevel
                    setOnClickListener { chosenLevel = lvl }
                })
            }
            val form = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                val p = UiUtils.dp(context, 20)
                setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 4))
                addView(TextView(context).apply { text = context.getString(R.string.outline_entry_title_label); textSize = 12f })
                addView(titleInput)
                addView(TextView(context).apply {
                    text = context.getString(R.string.outline_entry_page_label, doc.pages.size)
                    textSize = 12f
                    setPadding(0, UiUtils.dp(context, 8), 0, 0)
                })
                addView(pageInput)
                addView(TextView(context).apply {
                    text = context.getString(R.string.outline_entry_level_label)
                    textSize = 12f
                    setPadding(0, UiUtils.dp(context, 8), 0, UiUtils.dp(context, 4))
                })
                addView(levelChips)
            }
            MaterialAlertDialogBuilder(context)
                .setTitle(context.getString(if (existing == null) R.string.outline_add_entry else R.string.outline_edit_entry))
                .setView(form)
                .setPositiveButton(context.getString(R.string.save)) { _, _ ->
                    val title = titleInput.text.toString().trim()
                    if (title.isEmpty()) return@setPositiveButton
                    val pOne = pageInput.text.toString().trim().toIntOrNull() ?: (currentPageIndex + 1)
                    val pZero = (pOne - 1).coerceIn(0, (doc.pages.size - 1).coerceAtLeast(0))
                    val updated = if (existingIndex == null) {
                        OutlineEditor.add(currentOutlines, title, pZero, chosenLevel, doc.pages.size)
                    } else {
                        OutlineEditor.update(currentOutlines, existingIndex, title, pZero, chosenLevel, doc.pages.size)
                    }
                    commitOutlines(updated)
                }
                .setNegativeButton(context.getString(R.string.cancel), null)
                .show()
        }

        outlineAddRow.addView(MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
            text = context.getString(R.string.outline_add_entry)
            textSize = 12.5f
            setOnClickListener { showOutlineEntryDialog(existingIndex = null) }
        })

        refreshList = {
            outlineAddRow.visibility = if (tab == BrowserTab.OUTLINES) View.VISIBLE else View.GONE
            when (tab) {
                BrowserTab.OUTLINES -> {
                    if (currentOutlines.isEmpty()) {
                        recycler.visibility = View.GONE; emptyMsg.visibility = View.VISIBLE
                        emptyMsg.text = context.getString(R.string.empty_outlines_hint)
                    } else {
                        recycler.visibility = View.VISIBLE; emptyMsg.visibility = View.GONE
                        recycler.layoutManager = LinearLayoutManager(context)
                        recycler.adapter = OutlineAdapter(
                            entries = currentOutlines,
                            onTap = { idx -> dialog.dismiss(); onJumpPage(idx) },
                            onEdit = { pos -> showOutlineEntryDialog(pos) },
                            onMoveUp = { pos -> commitOutlines(OutlineEditor.moveUp(currentOutlines, pos)) },
                            onMoveDown = { pos -> commitOutlines(OutlineEditor.moveDown(currentOutlines, pos)) },
                            onIndent = { pos -> commitOutlines(OutlineEditor.indent(currentOutlines, pos)) },
                            onOutdent = { pos -> commitOutlines(OutlineEditor.outdent(currentOutlines, pos)) },
                            onDelete = { pos -> commitOutlines(OutlineEditor.delete(currentOutlines, pos)) }
                        )
                    }
                }

                BrowserTab.BOOKMARKS -> {
                    val rows = mutableListOf<BookmarkRow>()
                    doc.pages.forEachIndexed { idx, p ->
                        p.objects.filter { it.kind == PageItemKind.STICKY_NOTE && it.isBookmark }.forEach { bm ->
                            rows.add(BookmarkRow.StickyMark(idx, bm))
                        }
                    }
                    doc.pages.forEachIndexed { idx, p ->
                        if (p.bookmarked) rows.add(BookmarkRow.BookmarkedPage(idx, p.isCover))
                    }
                    if (rows.isEmpty()) {
                        recycler.visibility = View.GONE; emptyMsg.visibility = View.VISIBLE
                        emptyMsg.text = context.getString(R.string.empty_bookmarks_hint)
                    } else {
                        recycler.visibility = View.VISIBLE; emptyMsg.visibility = View.GONE
                        recycler.layoutManager = LinearLayoutManager(context)
                        recycler.adapter = BookmarkAdapter(
                            rows = rows,
                            onTapSticky = { pIdx, obj -> dialog.dismiss(); onJumpToStickyBookmark(pIdx, obj) },
                            onTapPage = { pIdx -> dialog.dismiss(); onJumpPage(pIdx) },
                            onUnbookmarkPage = { pIdx -> dialog.dismiss(); onToggleBookmark(pIdx) }
                        )
                    }
                }

                BrowserTab.THUMBNAILS, BrowserTab.NOTES -> {
                    val indexed = doc.pages.mapIndexed { i, p -> i to p }.filter { (_, p) ->
                        tab == BrowserTab.THUMBNAILS || p.hasAnnotations()
                    }
                    if (indexed.isEmpty()) {
                        recycler.visibility = View.GONE; emptyMsg.visibility = View.VISIBLE
                        emptyMsg.text = context.getString(if (tab == BrowserTab.NOTES) R.string.no_annotated_pages else R.string.no_pages_msg)
                    } else {
                        recycler.visibility = View.VISIBLE; emptyMsg.visibility = View.GONE
                        val widthDp = context.resources.displayMetrics.widthPixels / context.resources.displayMetrics.density
                        val cols = (widthDp / 135f).toInt().coerceIn(3, 6)
                        recycler.layoutManager = GridLayoutManager(context, cols)
                        recycler.adapter = PageThumbAdapter(
                            doc = doc,
                            pages = indexed,
                            totalCount = doc.pages.size,
                            currentIndex = currentPageIndex,
                            selectionMode = selectionMode,
                            selectedIndices = selectedIndices,
                            onTap = { idx ->
                                if (selectionMode) {
                                    if (!selectedIndices.add(idx)) selectedIndices.remove(idx)
                                    refreshBatchBar()
                                    recycler.adapter?.notifyDataSetChanged()
                                } else {
                                    dialog.dismiss()
                                    onJumpPage(idx)
                                }
                            },
                            onLongPress = { idx ->
                                if (!selectionMode) {
                                    selectionMode = true
                                    selectedIndices.clear()
                                    selectedIndices.add(idx)
                                    refreshBatchBar()
                                    refreshList()
                                }
                            },
                            onBookmark = { idx -> dialog.dismiss(); onToggleBookmark(idx) },
                            onDuplicate = { idx -> dialog.dismiss(); onDuplicatePage(idx) },
                            onDelete = { idx -> dialog.dismiss(); onDeletePage(idx) },
                            onOutline = { idx -> dialog.dismiss(); onAddOutline(idx) }
                        )
                    }
                }
            }
        }

        listOf(
            BrowserTab.THUMBNAILS to context.getString(R.string.tab_thumbnails),
            BrowserTab.BOOKMARKS to context.getString(R.string.tab_bookmarks),
            BrowserTab.NOTES to context.getString(R.string.tab_notes_annotated),
            BrowserTab.OUTLINES to context.getString(R.string.tab_outlines)
        ).forEach { (bt, label) ->
            tabs.addView(Chip(context).apply {
                id = View.generateViewId(); text = label; isCheckable = true; isChecked = bt == tab
                setOnClickListener { tab = bt; refreshBatchBar(); refreshList() }
            })
        }
        root.addView(tabs)
        root.addView(batchBar)
        root.addView(outlineAddRow)
        root.addView(recycler)
        root.addView(emptyMsg)
        UiUtils.attachSheetScrollGuard(dialog, recycler, handle, header, tabs, batchBar, outlineAddRow)
        refreshBatchBar()
        refreshList()
        dialog.setContentView(root)
        UiUtils.configureBottomSheet(dialog, context)
        dialog.show()
    }

    private class BookmarkAdapter(
        private val rows: List<BookmarkRow>,
        private val onTapSticky: (Int, PageObject) -> Unit,
        private val onTapPage: (Int) -> Unit,
        private val onUnbookmarkPage: (Int) -> Unit
    ) : RecyclerView.Adapter<BookmarkAdapter.Holder>() {

        class Holder(
            val card: MaterialCardView,
            val tagBadge: TextView,
            val title: TextView,
            val sub: TextView,
            val actionBtn: TextView
        ) : RecyclerView.ViewHolder(card)

        override fun getItemCount(): Int = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val ctx = parent.context
            val card = MaterialCardView(ctx).apply {
                radius = UiUtils.dpF(ctx, 12f)
                strokeWidth = UiUtils.dp(ctx, 1)
                setStrokeColor(UiUtils.themeColor(ctx, MaterialR.attr.colorOutlineVariant, Color.LTGRAY))
                layoutParams = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiUtils.dp(ctx, 6)
                }
            }
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                val p = UiUtils.dp(ctx, 12); setPadding(p, p, p, p)
            }
            val tagBadge = TextView(ctx).apply {
                textSize = 13f; gravity = Gravity.CENTER
                setPadding(UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 4), UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 4))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = UiUtils.dp(ctx, 10)
                }
            }
            val textCol = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val title = TextView(ctx).apply {
                textSize = 14f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            val sub = TextView(ctx).apply {
                textSize = 12f
                setTextColor(UiUtils.themeColor(ctx, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
            }
            textCol.addView(title); textCol.addView(sub)
            val actionBtn = TextView(ctx).apply {
                textSize = 12f
                setTextColor(UiUtils.colorPrimary(ctx))
                setPadding(UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 4), UiUtils.dp(ctx, 4), UiUtils.dp(ctx, 4))
            }
            row.addView(tagBadge); row.addView(textCol); row.addView(actionBtn)
            card.addView(row)
            return Holder(card, tagBadge, title, sub, actionBtn)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val ctx = holder.card.context
            when (val item = rows[position]) {
                is BookmarkRow.StickyMark -> {
                    val bg = if (item.obj.bgColor != 0) item.obj.bgColor else Color.parseColor("#FFFFF59D")
                    holder.tagBadge.text = "▶"
                    holder.tagBadge.setTextColor(Color.parseColor("#FF1F2937"))
                    holder.tagBadge.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE; cornerRadius = UiUtils.dpF(ctx, 8f)
                        setColor(bg); setStroke(UiUtils.dp(ctx, 1), Color.argb(90, 0, 0, 0))
                    }
                    holder.title.text = item.obj.text.ifBlank { ctx.getString(R.string.sticky_bookmark_label) }
                    holder.sub.text = ctx.getString(R.string.sticky_bookmark_page_sub, item.pageIdx + 1)
                    holder.actionBtn.text = ctx.getString(R.string.jump)
                    holder.actionBtn.setOnClickListener { onTapSticky(item.pageIdx, item.obj) }
                    holder.card.setOnClickListener { onTapSticky(item.pageIdx, item.obj) }
                }
                is BookmarkRow.BookmarkedPage -> {
                    holder.tagBadge.text = ctx.getString(R.string.page_badge)
                    holder.tagBadge.setTextColor(UiUtils.themeColor(ctx, MaterialR.attr.colorOnPrimaryContainer, Color.BLACK))
                    holder.tagBadge.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE; cornerRadius = UiUtils.dpF(ctx, 8f)
                        setColor(UiUtils.themeColor(ctx, MaterialR.attr.colorPrimaryContainer, Color.LTGRAY))
                    }
                    holder.title.text = if (item.isCover) ctx.getString(R.string.cover_label) else "${ctx.getString(R.string.page_badge)} ${item.pageIdx + 1}"
                    holder.sub.text = ctx.getString(R.string.bookmarked_page)
                    holder.actionBtn.text = ctx.getString(R.string.remove)
                    holder.actionBtn.setOnClickListener { onUnbookmarkPage(item.pageIdx) }
                    holder.card.setOnClickListener { onTapPage(item.pageIdx) }
                }
            }
        }
    }

    private class OutlineAdapter(
        private val entries: List<OutlineEntry>,
        private val onTap: (Int) -> Unit,
        private val onEdit: (Int) -> Unit,
        private val onMoveUp: (Int) -> Unit,
        private val onMoveDown: (Int) -> Unit,
        private val onIndent: (Int) -> Unit,
        private val onOutdent: (Int) -> Unit,
        private val onDelete: (Int) -> Unit
    ) : RecyclerView.Adapter<OutlineAdapter.Holder>() {
        class Holder(
            val card: MaterialCardView,
            val row: LinearLayout,
            val title: TextView,
            val page: TextView,
            val moreBtn: ImageButton
        ) : RecyclerView.ViewHolder(card)

        override fun getItemCount(): Int = entries.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val ctx = parent.context
            val card = MaterialCardView(ctx).apply {
                radius = UiUtils.dpF(ctx, 10f)
                strokeWidth = UiUtils.dp(ctx, 1)
                setStrokeColor(UiUtils.themeColor(ctx, MaterialR.attr.colorOutlineVariant, Color.LTGRAY))
                layoutParams = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiUtils.dp(ctx, 5)
                }
            }
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(UiUtils.dp(ctx, 12), UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 8))
            }
            val title = TextView(ctx).apply {
                textSize = 14f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val page = TextView(ctx).apply {
                textSize = 12f
                setTextColor(UiUtils.colorPrimary(ctx))
                setPadding(UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 2), UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 2))
            }
            val moreBtn = ImageButton(ctx).apply {
                setImageDrawable(ContextCompat.getDrawable(ctx, R.drawable.ic_more_vert))
                background = null
                contentDescription = ctx.getString(R.string.desc_page_options)
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(ctx, 32), UiUtils.dp(ctx, 32))
            }
            row.addView(title); row.addView(page); row.addView(moreBtn)
            card.addView(row)
            return Holder(card, row, title, page, moreBtn)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val ctx = holder.card.context
            val e = entries[position]
            val indentPx = UiUtils.dp(ctx, 12 + e.level * 18)
            holder.row.setPadding(indentPx, UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 8))
            holder.title.text = if (e.level == 0) e.title else "↳ ${e.title}"
            holder.title.setTypeface(null, if (e.level == 0) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            holder.page.text = "p.${e.pageIndex + 1}"
            holder.card.setOnClickListener { onTap(e.pageIndex) }
            holder.moreBtn.setOnClickListener { anchor ->
                val menu = PopupMenu(ctx, anchor)
                menu.menu.add(0, 1, 0, ctx.getString(R.string.action_edit))
                if (position > 0) menu.menu.add(0, 2, 1, ctx.getString(R.string.outline_move_up))
                if (position < entries.lastIndex) menu.menu.add(0, 3, 2, ctx.getString(R.string.outline_move_down))
                if (e.level < OutlineEditor.MAX_LEVEL) menu.menu.add(0, 4, 3, ctx.getString(R.string.outline_indent))
                if (e.level > 0) menu.menu.add(0, 5, 4, ctx.getString(R.string.outline_outdent))
                menu.menu.add(0, 6, 5, ctx.getString(R.string.action_delete))
                menu.setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> onEdit(position)
                        2 -> onMoveUp(position)
                        3 -> onMoveDown(position)
                        4 -> onIndent(position)
                        5 -> onOutdent(position)
                        6 -> onDelete(position)
                    }
                    true
                }
                menu.show()
            }
        }
    }

    private class PageThumbAdapter(
        private val doc: NotebookDoc,
        private val pages: List<Pair<Int, Page>>,
        private val totalCount: Int,
        private val currentIndex: Int,
        private val selectionMode: Boolean,
        private val selectedIndices: Set<Int>,
        private val onTap: (Int) -> Unit,
        private val onLongPress: (Int) -> Unit,
        private val onBookmark: (Int) -> Unit,
        private val onDuplicate: (Int) -> Unit,
        private val onDelete: (Int) -> Unit,
        private val onOutline: (Int) -> Unit
    ) : RecyclerView.Adapter<PageThumbAdapter.Holder>() {

        private val thumbCache = android.util.LruCache<Int, Bitmap>(96)
        private val renderPool = java.util.concurrent.Executors.newSingleThreadExecutor()

        class Holder(
            val card: MaterialCardView,
            val preview: PaperPreviewView,
            val thumbImg: ImageView,
            val checkBadge: TextView,
            val label: TextView,
            val moreBtn: ImageButton
        ) : RecyclerView.ViewHolder(card)

        override fun getItemCount(): Int = pages.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val ctx = parent.context
            val card = MaterialCardView(ctx).apply {
                radius = UiUtils.dpF(ctx, 12f)
                layoutParams = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    val m = UiUtils.dp(ctx, 4); setMargins(m, m, m, m)
                }
            }
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; val p = UiUtils.dp(ctx, 8); setPadding(p, p, p, UiUtils.dp(ctx, 4)) }
            val box = FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(ctx, 96))
            }
            val preview = PaperPreviewView(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            }
            val thumbImg = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                visibility = View.GONE
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            }
            val checkBadge = TextView(ctx).apply {
                textSize = 12f
                gravity = Gravity.CENTER
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                visibility = View.GONE
                val sz = UiUtils.dp(ctx, 24)
                layoutParams = FrameLayout.LayoutParams(sz, sz, Gravity.TOP or Gravity.END).apply {
                    val m = UiUtils.dp(ctx, 4); setMargins(m, m, m, m)
                }
            }
            box.addView(preview)
            box.addView(thumbImg)
            box.addView(checkBadge)
            val footer = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(UiUtils.dp(ctx, 2), UiUtils.dp(ctx, 4), 0, 0)
            }
            val label = TextView(ctx).apply {
                textSize = 12f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val moreBtn = ImageButton(ctx).apply {
                setImageDrawable(ContextCompat.getDrawable(ctx, R.drawable.ic_more_vert))
                background = null
                contentDescription = context.getString(R.string.desc_page_options)
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(ctx, 26), UiUtils.dp(ctx, 26))
            }
            footer.addView(label); footer.addView(moreBtn)
            col.addView(box); col.addView(footer); card.addView(col)
            return Holder(card, preview, thumbImg, checkBadge, label, moreBtn)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val ctx = holder.card.context
            val (pageIdx, page) = pages[position]
            val isCur = pageIdx == currentIndex
            holder.preview.spec = page.templateSpec()
            holder.thumbImg.tag = pageIdx
            val cached = thumbCache.get(pageIdx)
            if (cached != null && !cached.isRecycled) {
                holder.thumbImg.setImageBitmap(cached)
                holder.thumbImg.visibility = View.VISIBLE
            } else if (page.pdfAssetPath != null && page.pdfPageIndex != null && !page.hasAnnotations() && !doc.smartDarkInversion) {
                val fastThumb = PdfPageRenderCache.getCachedThumbnail(ctx, page.pdfAssetPath!!, doc.assets, page.pdfPageIndex!!)
                if (fastThumb != null) {
                    holder.thumbImg.setImageBitmap(fastThumb)
                    holder.thumbImg.visibility = View.VISIBLE
                } else {
                    holder.thumbImg.visibility = View.GONE
                    PdfPageRenderCache.requestThumbnail(ctx, page.pdfAssetPath!!, doc.assets, page.pdfPageIndex!!) { bmp ->
                        if (holder.thumbImg.tag == pageIdx && !bmp.isRecycled) {
                            holder.thumbImg.setImageBitmap(bmp)
                            holder.thumbImg.visibility = View.VISIBLE
                        }
                    }
                }
            } else {
                holder.thumbImg.visibility = View.GONE
                renderPool.execute {
                    val tw = 220
                    val scale = tw / page.width.coerceAtLeast(1f)
                    val th = (page.height * scale).toInt().coerceIn(120, 320)
                    val bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.RGB_565)
                    val c = Canvas(bmp)
                    c.scale(scale, scale)
                    val pdfBg = if (page.pdfAssetPath != null && page.pdfPageIndex != null) {
                        PdfPageRenderCache.renderSync(ctx, page.pdfAssetPath!!, doc.assets, page.pdfPageIndex!!, tw)
                    } else null
                    val bg = pdfBg ?: page.backgroundAsset?.let { doc.assets[it] }?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                    PageRenderer.drawPage(
                        c, page, bg,
                        { p -> doc.assets[p]?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } },
                        Paint(Paint.ANTI_ALIAS_FLAG), Paint(Paint.ANTI_ALIAS_FLAG), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
                        scale, smartDarkInversion = doc.smartDarkInversion, allTapeRevealed = doc.allTapeRevealed
                    )
                    if (pdfBg == null) bg?.recycle()
                    thumbCache.put(pageIdx, bmp)
                    holder.thumbImg.post {
                        if (holder.thumbImg.tag == pageIdx && !bmp.isRecycled) {
                            holder.thumbImg.setImageBitmap(bmp)
                            holder.thumbImg.visibility = View.VISIBLE
                        }
                    }
                }
            }
            val baseLabel = if (page.isCover) ctx.getString(R.string.cover_label) else ctx.getString(R.string.page_number_label, pageIdx + 1)
            val bmCount = page.objects.count { it.kind == PageItemKind.STICKY_NOTE && it.isBookmark }
            holder.label.text = if (bmCount > 0) "$baseLabel ($bmCount)" else baseLabel

            val isSelected = selectionMode && (pageIdx in selectedIndices)
            val primary = UiUtils.colorPrimary(ctx)
            holder.card.strokeWidth = UiUtils.dp(ctx, if (isSelected || isCur) 2 else 1)
            holder.card.setStrokeColor(
                when {
                    isSelected -> primary
                    isCur -> primary
                    else -> UiUtils.themeColor(ctx, MaterialR.attr.colorOutlineVariant, Color.GRAY)
                }
            )
            holder.checkBadge.visibility = if (selectionMode) View.VISIBLE else View.GONE
            if (selectionMode) {
                holder.checkBadge.text = if (isSelected) "✓" else ""
                holder.checkBadge.setTextColor(Color.WHITE)
                holder.checkBadge.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (isSelected) primary else Color.argb(140, 30, 41, 59))
                    setStroke(UiUtils.dp(ctx, 1), Color.WHITE)
                }
            }
            holder.moreBtn.visibility = if (selectionMode) View.GONE else View.VISIBLE
            holder.card.setOnClickListener { onTap(pageIdx) }
            holder.card.setOnLongClickListener { onLongPress(pageIdx); true }

            holder.moreBtn.setOnClickListener { anchor ->
                val menu = PopupMenu(ctx, anchor)
                menu.menu.add(0, 1, 0, ctx.getString(if (page.bookmarked) R.string.menu_remove_page_bookmark else R.string.menu_bookmark_page))
                menu.menu.add(0, 2, 1, ctx.getString(R.string.menu_add_to_outlines))
                menu.menu.add(0, 3, 2, ctx.getString(R.string.menu_duplicate_page))
                if (totalCount > 1) menu.menu.add(0, 4, 3, ctx.getString(R.string.menu_delete_page))
                menu.setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> onBookmark(pageIdx)
                        2 -> onOutline(pageIdx)
                        3 -> onDuplicate(pageIdx)
                        4 -> onDelete(pageIdx)
                    }
                    true
                }
                menu.show()
            }
        }
    }
}
