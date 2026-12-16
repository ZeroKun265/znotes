package org.opennote.app

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.R as MaterialR
import org.opennote.core.NotebookDoc
import org.opennote.core.Page

/**
 * Bottom sheet for managing pages in a multi-page notebook: jump to a page,
 * add a new blank/templated page, duplicate, or delete a page.
 */
object PageManagerSheet {

    fun show(
        context: Context,
        doc: NotebookDoc,
        currentPageIndex: Int,
        onJumpPage: (Int) -> Unit,
        onAddPage: () -> Unit,
        onDuplicatePage: (Int) -> Unit,
        onDeletePage: (Int) -> Unit
    ) {
        val dialog = BottomSheetDialog(context)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 16)
            setPadding(p, p, p, UiUtils.dp(context, 24))
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiUtils.dp(context, 12) }
        }
        header.addView(TextView(context).apply {
            text = "Pages (${doc.pages.size})"
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(MaterialButton(context).apply {
            text = "+ Add Page"
            setOnClickListener {
                dialog.dismiss()
                onAddPage()
            }
        })
        root.addView(header)

        val recycler = RecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, 3)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(context, 340)
            )
            adapter = PageThumbAdapter(
                pages = doc.pages,
                currentIndex = currentPageIndex,
                onTap = { idx -> dialog.dismiss(); onJumpPage(idx) },
                onDuplicate = { idx -> dialog.dismiss(); onDuplicatePage(idx) },
                onDelete = { idx -> dialog.dismiss(); onDeletePage(idx) }
            )
        }
        root.addView(recycler)
        dialog.setContentView(root)
        dialog.show()
    }

    private class PageThumbAdapter(
        private val pages: List<Page>,
        private val currentIndex: Int,
        private val onTap: (Int) -> Unit,
        private val onDuplicate: (Int) -> Unit,
        private val onDelete: (Int) -> Unit
    ) : RecyclerView.Adapter<PageThumbAdapter.Holder>() {

        class Holder(val card: MaterialCardView, val preview: PaperPreviewView, val label: TextView, val actions: LinearLayout) :
            RecyclerView.ViewHolder(card)

        override fun getItemCount(): Int = pages.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val ctx = parent.context
            val card = MaterialCardView(ctx).apply {
                radius = UiUtils.dpF(ctx, 12f)
                layoutParams = ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(UiUtils.dp(ctx, 4), UiUtils.dp(ctx, 4), UiUtils.dp(ctx, 4), UiUtils.dp(ctx, 4)) }
            }
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                val p = UiUtils.dp(ctx, 8)
                setPadding(p, p, p, p)
            }
            val preview = PaperPreviewView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(ctx, 88))
            }
            val label = TextView(ctx).apply {
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(0, UiUtils.dp(ctx, 6), 0, UiUtils.dp(ctx, 2))
            }
            val actions = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            col.addView(preview)
            col.addView(label)
            col.addView(actions)
            card.addView(col)
            return Holder(card, preview, label, actions)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val ctx = holder.card.context
            val page = pages[position]
            val isCur = position == currentIndex
            holder.preview.spec = page.templateSpec()
            holder.label.text = "Page ${position + 1}"
            holder.card.strokeWidth = UiUtils.dp(ctx, if (isCur) 2 else 1)
            holder.card.setStrokeColor(
                if (isCur) UiUtils.colorPrimary(ctx)
                else UiUtils.themeColor(ctx, MaterialR.attr.colorOutlineVariant, Color.GRAY)
            )
            holder.card.setOnClickListener { onTap(position) }

            holder.actions.removeAllViews()
            holder.actions.addView(miniTextBtn(ctx, "Copy") { onDuplicate(position) })
            if (pages.size > 1) {
                holder.actions.addView(miniTextBtn(ctx, "Del") { onDelete(position) })
            }
        }

        private fun miniTextBtn(ctx: Context, title: String, onClick: () -> Unit) = TextView(ctx).apply {
            text = title
            textSize = 11f
            setTextColor(UiUtils.colorPrimary(ctx))
            setPadding(UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 2), UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 2))
            setOnClickListener { onClick() }
        }
    }
}
