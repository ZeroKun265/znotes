package org.opennote.app

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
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
import org.opennote.core.NotebookDoc
import org.opennote.core.OutlineEntry
import org.opennote.core.Page

private enum class BrowserTab { THUMBNAILS, BOOKMARKS, NOTES, OUTLINES }

/**
 * 4-tab Page Browser bottom sheet: Thumbnails, Bookmarks, Annotated Pages ("Notes"),
 * and Document Outlines, plus page add/duplicate/delete/bookmark actions.
 */
object PageManagerSheet {

    fun show(
        context: Context,
        doc: NotebookDoc,
        currentPageIndex: Int,
        onJumpPage: (Int) -> Unit,
        onToggleBookmark: (Int) -> Unit,
        onAddPage: () -> Unit,
        onAddPageWithTemplate: () -> Unit,
        onDuplicatePage: (Int) -> Unit,
        onDeletePage: (Int) -> Unit,
        onAddOutline: (Int) -> Unit
    ) {
        val dialog = BottomSheetDialog(context)
        var tab = BrowserTab.THUMBNAILS
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 16)
            setPadding(p, p, p, UiUtils.dp(context, 24))
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiUtils.dp(context, 10)
            }
        }
        header.addView(TextView(context).apply {
            text = "Pages (${doc.pages.size})"
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(MaterialButton(context).apply {
            text = "+ Page"
            setOnClickListener {
                MaterialAlertDialogBuilder(context)
                    .setTitle("Add Page")
                    .setItems(arrayOf("Current Template", "Pick Template...")) { _, which ->
                        dialog.dismiss()
                        if (which == 0) onAddPage() else onAddPageWithTemplate()
                    }
                    .show()
            }
        })
        root.addView(header)

        val tabs = ChipGroup(context).apply {
            isSingleSelection = true
            isSelectionRequired = true
            chipSpacingHorizontal = UiUtils.dp(context, 6)
        }
        val recycler = RecyclerView(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(context, 340)).apply {
                topMargin = UiUtils.dp(context, 8)
            }
        }
        val emptyMsg = TextView(context).apply {
            textSize = 14f; gravity = Gravity.CENTER; visibility = View.GONE
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(context, 220))
        }

        fun refreshList() {
            if (tab == BrowserTab.OUTLINES) {
                if (doc.outlines.isEmpty()) {
                    recycler.visibility = View.GONE; emptyMsg.visibility = View.VISIBLE
                    emptyMsg.text = "No outlines yet. Add one from Editor Settings → Add Page to Outline."
                } else {
                    recycler.visibility = View.VISIBLE; emptyMsg.visibility = View.GONE
                    recycler.layoutManager = LinearLayoutManager(context)
                    recycler.adapter = OutlineAdapter(doc.outlines) { idx -> dialog.dismiss(); onJumpPage(idx) }
                }
                return
            }

            val indexed = doc.pages.mapIndexed { i, p -> i to p }.filter { (_, p) ->
                when (tab) {
                    BrowserTab.THUMBNAILS -> true
                    BrowserTab.BOOKMARKS -> p.bookmarked
                    BrowserTab.NOTES -> p.hasAnnotations()
                    BrowserTab.OUTLINES -> true
                }
            }
            if (indexed.isEmpty()) {
                recycler.visibility = View.GONE; emptyMsg.visibility = View.VISIBLE
                emptyMsg.text = when (tab) {
                    BrowserTab.BOOKMARKS -> "No bookmarked pages yet."
                    BrowserTab.NOTES -> "No pages with annotations yet."
                    else -> "No pages."
                }
            } else {
                recycler.visibility = View.VISIBLE; emptyMsg.visibility = View.GONE
                recycler.layoutManager = GridLayoutManager(context, 3)
                recycler.adapter = PageThumbAdapter(
                    pages = indexed,
                    totalCount = doc.pages.size,
                    currentIndex = currentPageIndex,
                    onTap = { idx -> dialog.dismiss(); onJumpPage(idx) },
                    onBookmark = { idx -> dialog.dismiss(); onToggleBookmark(idx) },
                    onDuplicate = { idx -> dialog.dismiss(); onDuplicatePage(idx) },
                    onDelete = { idx -> dialog.dismiss(); onDeletePage(idx) },
                    onOutline = { idx -> dialog.dismiss(); onAddOutline(idx) }
                )
            }
        }

        listOf(
            BrowserTab.THUMBNAILS to "Thumbnails",
            BrowserTab.BOOKMARKS to "Bookmarks",
            BrowserTab.NOTES to "Notes",
            BrowserTab.OUTLINES to "Outlines"
        ).forEach { (bt, label) ->
            tabs.addView(Chip(context).apply {
                id = View.generateViewId(); text = label; isCheckable = true; isChecked = bt == tab
                setOnClickListener { tab = bt; refreshList() }
            })
        }
        root.addView(tabs)
        root.addView(recycler)
        root.addView(emptyMsg)
        refreshList()
        dialog.setContentView(root)
        dialog.show()
    }

    private class OutlineAdapter(
        private val entries: List<OutlineEntry>,
        private val onTap: (Int) -> Unit
    ) : RecyclerView.Adapter<OutlineAdapter.Holder>() {
        class Holder(val row: LinearLayout, val title: TextView, val page: TextView) : RecyclerView.ViewHolder(row)
        override fun getItemCount(): Int = entries.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val ctx = parent.context
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 12), UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 12))
            }
            val title = TextView(ctx).apply { textSize = 14f; layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
            val page = TextView(ctx).apply { textSize = 12f; setTextColor(UiUtils.themeColor(ctx, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)) }
            row.addView(title); row.addView(page)
            return Holder(row, title, page)
        }
        override fun onBindViewHolder(holder: Holder, position: Int) {
            val e = entries[position]
            holder.title.text = "  ".repeat(e.level) + e.title
            holder.page.text = "p.${e.pageIndex + 1}"
            holder.row.setOnClickListener { onTap(e.pageIndex) }
        }
    }

    private class PageThumbAdapter(
        private val pages: List<Pair<Int, Page>>,
        private val totalCount: Int,
        private val currentIndex: Int,
        private val onTap: (Int) -> Unit,
        private val onBookmark: (Int) -> Unit,
        private val onDuplicate: (Int) -> Unit,
        private val onDelete: (Int) -> Unit,
        private val onOutline: (Int) -> Unit
    ) : RecyclerView.Adapter<PageThumbAdapter.Holder>() {

        class Holder(val card: MaterialCardView, val preview: PaperPreviewView, val label: TextView, val actions: LinearLayout) :
            RecyclerView.ViewHolder(card)

        override fun getItemCount(): Int = pages.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val ctx = parent.context
            val card = MaterialCardView(ctx).apply {
                radius = UiUtils.dpF(ctx, 12f)
                layoutParams = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    val m = UiUtils.dp(ctx, 4); setMargins(m, m, m, m)
                }
            }
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; val p = UiUtils.dp(ctx, 8); setPadding(p, p, p, p) }
            val preview = PaperPreviewView(ctx).apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(ctx, 82)) }
            val label = TextView(ctx).apply { textSize = 12f; gravity = Gravity.CENTER; setPadding(0, UiUtils.dp(ctx, 5), 0, UiUtils.dp(ctx, 2)) }
            val actions = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            col.addView(preview); col.addView(label); col.addView(actions); card.addView(col)
            return Holder(card, preview, label, actions)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val ctx = holder.card.context
            val (pageIdx, page) = pages[position]
            val isCur = pageIdx == currentIndex
            holder.preview.spec = page.templateSpec()
            val baseLabel = if (page.isCover) "Cover" else "Page ${pageIdx + 1}"
            holder.label.text = if (page.bookmarked) "★ $baseLabel" else baseLabel
            holder.card.strokeWidth = UiUtils.dp(ctx, if (isCur) 2 else 1)
            holder.card.setStrokeColor(if (isCur) UiUtils.colorPrimary(ctx) else UiUtils.themeColor(ctx, MaterialR.attr.colorOutlineVariant, Color.GRAY))
            holder.card.setOnClickListener { onTap(pageIdx) }

            holder.actions.removeAllViews()
            holder.actions.addView(miniBtn(ctx, if (page.bookmarked) "★" else "☆") { onBookmark(pageIdx) })
            holder.actions.addView(miniBtn(ctx, "Copy") { onDuplicate(pageIdx) })
            if (totalCount > 1) holder.actions.addView(miniBtn(ctx, "Del") { onDelete(pageIdx) })
            holder.actions.addView(miniBtn(ctx, "§") { onOutline(pageIdx) })
        }

        private fun miniBtn(ctx: Context, title: String, onClick: () -> Unit) = TextView(ctx).apply {
            text = title; textSize = 11f
            setTextColor(UiUtils.colorPrimary(ctx))
            setPadding(UiUtils.dp(ctx, 5), UiUtils.dp(ctx, 2), UiUtils.dp(ctx, 5), UiUtils.dp(ctx, 2))
            setOnClickListener { onClick() }
        }
    }
}
