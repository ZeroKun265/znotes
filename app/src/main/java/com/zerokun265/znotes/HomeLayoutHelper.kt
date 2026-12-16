package com.zerokun265.znotes

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.TooltipCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.Folder
import com.zerokun265.znotes.core.LibraryViewStyle

/**
 * Builds and updates the Material 3 view hierarchy for [HomeActivity]:
 * toolbar, top icon-only batch bar, control strip (tree toggle, breadcrumbs,
 * tag filter dropdown, view style, sort), collapsible folder tree, and FAB.
 */
class HomeLayoutHelper(
    private val context: Context,
    private val settings: AppSettings = AppSettings(),
    private val onToggleTree: () -> Unit = {},
    private val onOpenTagFilter: (View) -> Unit = {},
    private val onToggleViewStyle: () -> Unit = {},
    private val onOpenSortMenu: (View) -> Unit = {},
    private val onSelectTreeFolder: (String?) -> Unit = {},
    private val onSelectFavorites: () -> Unit = {},
    private val onSelectUnfiled: () -> Unit = {},
    private val onSelectTrash: () -> Unit = {}
) {
    lateinit var toolbar: MaterialToolbar
    lateinit var controlStrip: LinearLayout
    lateinit var treeToggleBtn: ImageButton
    lateinit var tagFilterChip: Chip
    lateinit var viewStyleBtn: ImageButton
    lateinit var sortBtn: ImageButton
    lateinit var breadcrumbRow: LinearLayout
    lateinit var breadcrumbScroll: HorizontalScrollView
    lateinit var folderTree: FolderTreePanel
    lateinit var recycler: RecyclerView
    lateinit var emptyView: TextView
    lateinit var fab: FloatingActionButton
    lateinit var batchBar: LinearLayout
    lateinit var restoreBtn: ImageButton
    lateinit var duplicateBtn: ImageButton
    lateinit var moveBtn: ImageButton
    lateinit var tagBtn: ImageButton
    lateinit var exportBtn: ImageButton
    lateinit var mergeBtn: ImageButton

    fun buildRoot(
        onBatchDelete: () -> Unit,
        onBatchRestore: () -> Unit,
        onBatchDuplicate: () -> Unit,
        onBatchMove: () -> Unit,
        onBatchTag: () -> Unit,
        onBatchExport: () -> Unit,
        onBatchMerge: () -> Unit
    ): View {
        val surface = ThemeHelper.surfaceColor(context, settings)
        val root = FrameLayout(context).apply { setBackgroundColor(surface) }
        val inner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }

        toolbar = MaterialToolbar(context).apply {
            title = context.getString(R.string.app_name)
            setBackgroundColor(surface)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        ViewCompat.setOnApplyWindowInsetsListener(toolbar) { v, insets ->
            val top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            v.setPadding(v.paddingLeft, top, v.paddingRight, 0)
            insets
        }
        inner.addView(toolbar)

        // Icon-only batch action bar placed at the top directly beneath the toolbar.
        batchBar = buildBatchBar(onBatchDelete, onBatchRestore, onBatchDuplicate, onBatchMove, onBatchTag, onBatchExport, onBatchMerge)
        inner.addView(batchBar)

        controlStrip = buildControlStrip()
        inner.addView(controlStrip)

        val split = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        folderTree = FolderTreePanel(context, settings, onSelectTreeFolder, onSelectFavorites, onSelectUnfiled, onSelectTrash)
        folderTree.view.visibility = if (settings.showFolderTree) View.VISIBLE else View.GONE
        split.addView(folderTree.view)

        val contentBox = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }
        recycler = RecyclerView(context).apply {
            clipToPadding = false
            val pad = UiUtils.dp(context, 10)
            setPadding(pad, UiUtils.dp(context, 4), pad, UiUtils.dp(context, 96))
            addItemDecoration(GridSpacingDecoration(UiUtils.dp(context, 8)))
            UiUtils.applyBottomInsets(this, UiUtils.dp(context, 96))
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }
        contentBox.addView(recycler)

        emptyView = TextView(context).apply {
            text = context.getString(R.string.empty_folder_hint)
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(UiUtils.dp(context, 28), 0, UiUtils.dp(context, 28), 0)
            setTextColor(UiUtils.themeColor(this, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }
        contentBox.addView(emptyView)
        split.addView(contentBox)
        inner.addView(split)
        root.addView(inner)

        fab = FloatingActionButton(context).apply {
            setImageResource(R.drawable.ic_add)
            contentDescription = context.getString(R.string.desc_create_or_import)
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                setMargins(UiUtils.dp(context, 20), 0, UiUtils.dp(context, 20), UiUtils.dp(context, 24))
            }
        }
        ViewCompat.setOnApplyWindowInsetsListener(fab) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val lp = v.layoutParams as FrameLayout.LayoutParams
            lp.bottomMargin = UiUtils.dp(context, 24) + bars.bottom
            lp.rightMargin = UiUtils.dp(context, 20) + bars.right
            v.layoutParams = lp
            insets
        }
        root.addView(fab)
        return root
    }

    private fun buildControlStrip(): LinearLayout {
        val strip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 2), UiUtils.dp(context, 8), UiUtils.dp(context, 6))
        }
        treeToggleBtn = iconButton(R.drawable.ic_sidebar, context.getString(R.string.desc_toggle_folder_tree)) { onToggleTree() }
        strip.addView(treeToggleBtn)

        breadcrumbRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        breadcrumbScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = UiUtils.dp(context, 4)
                marginEnd = UiUtils.dp(context, 4)
            }
            addView(breadcrumbRow)
        }
        strip.addView(breadcrumbScroll)

        tagFilterChip = Chip(context).apply {
            text = "${context.getString(R.string.tags)} ▾"
            isClickable = true
            setEnsureMinTouchTargetSize(false)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = UiUtils.dp(context, 4)
            }
            setOnClickListener { onOpenTagFilter(it) }
        }
        strip.addView(tagFilterChip)

        viewStyleBtn = iconButton(R.drawable.ic_list_view, context.getString(R.string.desc_switch_grid_list)) { onToggleViewStyle() }
        sortBtn = iconButton(R.drawable.ic_sort, context.getString(R.string.desc_sort_options)) { onOpenSortMenu(it) }
        strip.addView(viewStyleBtn)
        strip.addView(sortBtn)
        return strip
    }

    private fun buildBatchBar(
        onDelete: () -> Unit,
        onRestore: () -> Unit,
        onDuplicate: () -> Unit,
        onMove: () -> Unit,
        onTag: () -> Unit,
        onExport: () -> Unit,
        onMerge: () -> Unit
    ): LinearLayout {
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(ThemeHelper.barColor(context, settings))
            visibility = View.GONE
            setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 4), UiUtils.dp(context, 8), UiUtils.dp(context, 4))
        }
        val iconTint = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
        fun batchIcon(res: Int, tooltip: String, onClick: () -> Unit) = ImageButton(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, res))
            imageTintList = ColorStateList.valueOf(iconTint)
            contentDescription = tooltip
            TooltipCompat.setTooltipText(this, tooltip)
            val selectable = android.util.TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, selectable, true)
            setBackgroundResource(selectable.resourceId)
            layoutParams = LinearLayout.LayoutParams(0, UiUtils.dp(context, 42), 1f)
            setOnClickListener { onClick() }
        }
        restoreBtn = batchIcon(R.drawable.ic_restore, context.getString(R.string.desc_restore_selected), onRestore)
        bar.addView(restoreBtn)
        bar.addView(batchIcon(R.drawable.ic_delete, context.getString(R.string.action_delete), onDelete))
        duplicateBtn = batchIcon(R.drawable.ic_copy, context.getString(R.string.action_duplicate), onDuplicate)
        moveBtn = batchIcon(R.drawable.ic_move, context.getString(R.string.action_move), onMove)
        tagBtn = batchIcon(R.drawable.ic_tag, context.getString(R.string.tags), onTag)
        exportBtn = batchIcon(R.drawable.ic_export, context.getString(R.string.action_export), onExport)
        mergeBtn = batchIcon(R.drawable.ic_merge, context.getString(R.string.action_merge), onMerge)
        bar.addView(duplicateBtn)
        bar.addView(moveBtn)
        bar.addView(tagBtn)
        bar.addView(exportBtn)
        bar.addView(mergeBtn)
        return bar
    }

    private fun iconButton(res: Int, desc: String, onClick: (View) -> Unit) = ImageButton(context).apply {
        setImageDrawable(ContextCompat.getDrawable(context, res))
        background = null
        contentDescription = desc
        TooltipCompat.setTooltipText(this, desc)
        layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 36), UiUtils.dp(context, 36))
        setOnClickListener(onClick)
    }

    fun updateToolbarIcons(treeVisible: Boolean, style: LibraryViewStyle, selectedTagCount: Int) {
        val tint = if (treeVisible) UiUtils.colorPrimary(context)
        else UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
        treeToggleBtn.imageTintList = ColorStateList.valueOf(tint)
        viewStyleBtn.setImageDrawable(
            ContextCompat.getDrawable(context, if (style == LibraryViewStyle.GRID) R.drawable.ic_list_view else R.drawable.ic_grid_view)
        )
        val tagsWord = context.getString(R.string.tags)
        tagFilterChip.text = if (selectedTagCount > 0) "$tagsWord ($selectedTagCount) ▾" else "$tagsWord ▾"
    }

    fun renderBreadcrumbs(
        inTrash: Boolean,
        inUnfiled: Boolean,
        inFavorites: Boolean,
        path: List<Folder>,
        onJumpRoot: () -> Unit,
        onJumpFolder: (Int) -> Unit
    ) {
        breadcrumbRow.removeAllViews()
        if (inTrash) {
            breadcrumbRow.addView(crumbChip(context.getString(R.string.trash_bin)) {})
            return
        }
        if (inFavorites) {
            breadcrumbRow.addView(crumbChip("★ ${context.getString(R.string.favorites)}") {})
            return
        }
        if (inUnfiled) {
            breadcrumbRow.addView(crumbChip(context.getString(R.string.unfiled)) {})
            return
        }
        breadcrumbRow.addView(crumbChip(context.getString(R.string.all_notes), onJumpRoot))
        path.forEachIndexed { index, folder ->
            breadcrumbRow.addView(TextView(context).apply {
                text = "›"
                textSize = 15f
                setPadding(UiUtils.dp(context, 4), 0, UiUtils.dp(context, 4), 0)
                setTextColor(UiUtils.themeColor(this, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
            })
            breadcrumbRow.addView(crumbChip(folder.name) { onJumpFolder(index) })
        }
        breadcrumbScroll.post { breadcrumbScroll.fullScroll(View.FOCUS_RIGHT) }
    }

    private fun crumbChip(label: String, onClick: () -> Unit): Chip = Chip(context).apply {
        text = label
        isClickable = true
        setEnsureMinTouchTargetSize(false)
        setOnClickListener { onClick() }
    }

    fun showProgressDialog(message: String): AlertDialog {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val p = UiUtils.dp(context, 24)
            setPadding(p, p, p, p)
            addView(ProgressBar(context).apply {
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 32), UiUtils.dp(context, 32)).apply { marginEnd = UiUtils.dp(context, 16) }
            })
            addView(TextView(context).apply { text = message; textSize = 15f })
        }
        return MaterialAlertDialogBuilder(context).setView(row).setCancelable(false).show()
    }

    private class GridSpacingDecoration(private val space: Int) : RecyclerView.ItemDecoration() {
        override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
            val half = space / 2
            outRect.set(half, half, half, half)
        }
    }
}
