package com.zerokun265.znotes

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.DragEvent
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.ColorHex
import com.zerokun265.znotes.core.Folder
import com.zerokun265.znotes.core.Library

data class TreeNodeRow(
    val folder: Folder?, // null = Root ("All Notes")
    val depth: Int,
    val hasChildren: Boolean,
    val expanded: Boolean,
    val itemCount: Int
)

/** Optional drag-and-drop hooks for dropping or hovering items onto folders in [FolderTreePanel]. */
interface FolderTreeDragHandler {
    fun canAcceptDrop(localState: Any?, targetFolderId: String?): Boolean
    fun onTrackDragLocation(view: View, localState: Any?, x: Float, y: Float)
    fun onHoverOpenFolder(localState: Any?, targetFolderId: String?)
    fun onDropIntoFolder(localState: Any?, targetFolderId: String?): Boolean
}

/**
 * Collapsible left-side folder tree panel for browsing and jumping across
 * nested folders in one tap. Supports optional hiding of special sections
 * (for picker dialogs), excluded folder subtrees, and drag-and-drop hover/drop.
 */
class FolderTreePanel(
    private val context: Context,
    private val settings: AppSettings,
    private val onSelectFolder: (String?) -> Unit,
    private val onSelectFavorites: () -> Unit = {},
    private val onSelectUnfiled: () -> Unit = {},
    private val onSelectTrash: () -> Unit = {},
    private val showSpecialSections: Boolean = true,
    private val showTrash: Boolean = true
) {
    private val expandedIds = HashSet<String>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var hoverRunnable: Runnable? = null
    private var hoveredFolderKey: String? = null
    var excludedFolderIds: Set<String> = emptySet()
    var dragHandler: FolderTreeDragHandler? = null

    private val recycler = RecyclerView(context).apply {
        layoutManager = LinearLayoutManager(context)
        setPadding(UiUtils.dp(context, 6), UiUtils.dp(context, 4), UiUtils.dp(context, 6), UiUtils.dp(context, 16))
        clipToPadding = false
    }
    private val treeAdapter = TreeAdapter()
    private val favRow = LinearLayout(context)
    private val favLabel = TextView(context)
    private val unfiledRow = LinearLayout(context)
    private val unfiledLabel = TextView(context)
    private val trashRow = LinearLayout(context)
    private val trashLabel = TextView(context)
    private var currentLibrary = Library()
    private var activeFolderId: String? = null
    private var inTrashMode: Boolean = false
    private var inUnfiledMode: Boolean = false
    private var inFavoritesMode: Boolean = false

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        setBackgroundColor(ThemeHelper.barColor(context, settings))
        layoutParams = LinearLayout.LayoutParams(
            UiUtils.dp(context, 210),
            LinearLayout.LayoutParams.MATCH_PARENT
        )
        val inner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            if (showSpecialSections) {
                addView(buildFavoritesHeader())
                addView(buildUnfiledHeader())
            }
            addView(TextView(context).apply {
                text = context.getString(R.string.folders)
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
                setPadding(UiUtils.dp(context, 12), UiUtils.dp(context, 6), UiUtils.dp(context, 10), UiUtils.dp(context, 4))
            })
            addView(recycler.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
                )
            })
            if (showTrash) {
                addView(buildTrashFooter())
            }
        }
        addView(inner)
        addView(View(context).apply {
            setBackgroundColor(UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.LTGRAY))
            alpha = 0.5f
            layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 1), LinearLayout.LayoutParams.MATCH_PARENT)
        })
    }

    init {
        recycler.adapter = treeAdapter
    }

    fun clearDragHover() {
        hoverRunnable?.let { mainHandler.removeCallbacks(it) }
        hoverRunnable = null
        if (hoveredFolderKey != null) {
            hoveredFolderKey = null
            treeAdapter.notifyDataSetChanged()
        }
    }

    fun expandFolder(folderId: String) {
        if (expandedIds.add(folderId)) {
            rebuildRows()
        }
    }

    fun update(library: Library, currentFolderId: String?, inTrash: Boolean = false, inUnfiled: Boolean = false, inFavorites: Boolean = false) {
        currentLibrary = library
        activeFolderId = currentFolderId
        inTrashMode = inTrash
        inUnfiledMode = inUnfiled
        inFavoritesMode = inFavorites
        library.folderPath(currentFolderId).dropLast(1).forEach { expandedIds.add(it.id) }
        val activeBg = UiUtils.themeColor(context, MaterialR.attr.colorPrimaryContainer, Color.LTGRAY)
        val favTitle = context.getString(R.string.favorites)
        val favCount = library.favoriteNotes().size
        favLabel.text = if (favCount > 0) "$favTitle ($favCount)" else favTitle
        favRow.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = UiUtils.dpF(context, 10f)
            setColor(if (inFavorites) activeBg else Color.TRANSPARENT)
        }
        val unfiledTitle = context.getString(R.string.unfiled)
        val unfiledCount = library.notesIn(null).size
        unfiledLabel.text = if (unfiledCount > 0) "$unfiledTitle ($unfiledCount)" else unfiledTitle
        unfiledRow.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = UiUtils.dpF(context, 10f)
            setColor(if (inUnfiled) activeBg else Color.TRANSPARENT)
        }
        val trashTitle = context.getString(R.string.trash)
        val count = library.trashCount()
        trashLabel.text = if (count > 0) "$trashTitle ($count)" else trashTitle
        trashRow.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = UiUtils.dpF(context, 10f)
            setColor(if (inTrash) activeBg else Color.TRANSPARENT)
        }
        rebuildRows()
    }

    private fun buildFavoritesHeader(): LinearLayout {
        favRow.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiUtils.dp(context, 12), UiUtils.dp(context, 9), UiUtils.dp(context, 10), UiUtils.dp(context, 9))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(UiUtils.dp(context, 6), UiUtils.dp(context, 8), UiUtils.dp(context, 6), UiUtils.dp(context, 2))
            }
            addView(ImageView(context).apply {
                setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_star))
                imageTintList = ColorStateList.valueOf(Color.parseColor("#FFF59E0B"))
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 18), UiUtils.dp(context, 18)).apply { marginEnd = UiUtils.dp(context, 8) }
            })
            favLabel.apply {
                text = context.getString(R.string.favorites)
                textSize = 13f
                setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
            }
            addView(favLabel)
            setOnClickListener { onSelectFavorites() }
        }
        return favRow
    }

    private fun buildUnfiledHeader(): LinearLayout {
        unfiledRow.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiUtils.dp(context, 12), UiUtils.dp(context, 9), UiUtils.dp(context, 10), UiUtils.dp(context, 9))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(UiUtils.dp(context, 6), UiUtils.dp(context, 2), UiUtils.dp(context, 6), UiUtils.dp(context, 2))
            }
            addView(ImageView(context).apply {
                setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_document))
                imageTintList = ColorStateList.valueOf(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 18), UiUtils.dp(context, 18)).apply { marginEnd = UiUtils.dp(context, 8) }
            })
            unfiledLabel.apply {
                text = context.getString(R.string.unfiled)
                textSize = 13f
                setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
            }
            addView(unfiledLabel)
            setOnClickListener { onSelectUnfiled() }
        }
        return unfiledRow
    }

    private fun buildTrashFooter(): LinearLayout {
        trashRow.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiUtils.dp(context, 12), UiUtils.dp(context, 10), UiUtils.dp(context, 10), UiUtils.dp(context, 10))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(UiUtils.dp(context, 6), UiUtils.dp(context, 4), UiUtils.dp(context, 6), UiUtils.dp(context, 12))
            }
            addView(ImageView(context).apply {
                setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_delete))
                imageTintList = ColorStateList.valueOf(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 18), UiUtils.dp(context, 18)).apply { marginEnd = UiUtils.dp(context, 8) }
            })
            trashLabel.apply {
                text = context.getString(R.string.trash)
                textSize = 13f
                setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
            }
            addView(trashLabel)
            setOnClickListener { onSelectTrash() }
        }
        return trashRow
    }

    private fun rebuildRows() {
        val rows = mutableListOf<TreeNodeRow>()
        val rootCount = currentLibrary.subFolders(null).size + currentLibrary.notesIn(null).size
        rows.add(TreeNodeRow(null, 0, hasChildren = false, expanded = true, itemCount = rootCount))

        fun walk(parentId: String?, depth: Int) {
            for (folder in currentLibrary.subFolders(parentId)) {
                if (folder.id in excludedFolderIds) continue
                val children = currentLibrary.subFolders(folder.id).filterNot { it.id in excludedFolderIds }
                val isExpanded = folder.id in expandedIds
                rows.add(
                    TreeNodeRow(
                        folder = folder,
                        depth = depth,
                        hasChildren = children.isNotEmpty(),
                        expanded = isExpanded,
                        itemCount = currentLibrary.folderItemCount(folder.id)
                    )
                )
                if (isExpanded && children.isNotEmpty()) {
                    walk(folder.id, depth + 1)
                }
            }
        }
        walk(null, 1)
        treeAdapter.submit(rows)
    }

    private inner class TreeAdapter : RecyclerView.Adapter<TreeAdapter.Holder>() {
        private val rows = mutableListOf<TreeNodeRow>()

        inner class Holder(val row: LinearLayout) : RecyclerView.ViewHolder(row) {
            val expander = TextView(context).apply {
                textSize = 12f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 20), UiUtils.dp(context, 28))
            }
            val icon = ImageView(context).apply {
                setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_folder))
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 18), UiUtils.dp(context, 18)).apply {
                    marginEnd = UiUtils.dp(context, 8)
                }
            }
            val label = TextView(context).apply {
                textSize = 13f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            init {
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(UiUtils.dp(context, 6), UiUtils.dp(context, 6), UiUtils.dp(context, 8), UiUtils.dp(context, 6))
                row.addView(expander)
                row.addView(icon)
                row.addView(label)
            }
        }

        fun submit(newRows: List<TreeNodeRow>) {
            rows.clear()
            rows.addAll(newRows)
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(LinearLayout(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = UiUtils.dp(parent.context, 2) }
            })

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = rows[position]
            val isSelected = !inTrashMode && !inUnfiledMode && !inFavoritesMode && item.folder?.id == activeFolderId
            val rowKey = item.folder?.id ?: "__ROOT__"
            val isHovered = hoveredFolderKey == rowKey
            val indent = UiUtils.dp(context, 6 + item.depth * 14)
            holder.row.setPadding(indent, UiUtils.dp(context, 7), UiUtils.dp(context, 8), UiUtils.dp(context, 7))

            val activeBg = UiUtils.themeColor(context, MaterialR.attr.colorPrimaryContainer, Color.LTGRAY)
            holder.row.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 10f)
                setColor(if (isHovered || isSelected) activeBg else Color.TRANSPARENT)
                if (isHovered) setStroke(UiUtils.dp(context, 2), UiUtils.colorPrimary(context))
            }

            if (item.hasChildren) {
                holder.expander.visibility = View.VISIBLE
                holder.expander.text = if (item.expanded) "▾" else "▸"
                holder.expander.setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
                holder.expander.setOnClickListener {
                    val fid = item.folder?.id ?: return@setOnClickListener
                    if (!expandedIds.add(fid)) expandedIds.remove(fid)
                    rebuildRows()
                }
            } else {
                holder.expander.visibility = View.INVISIBLE
                holder.expander.setOnClickListener(null)
            }

            val folder = item.folder
            if (folder == null) {
                holder.icon.setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_notebook))
                holder.icon.imageTintList = ColorStateList.valueOf(UiUtils.colorPrimary(context))
                holder.label.text = context.getString(R.string.all_notes)
            } else {
                holder.icon.setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_folder))
                val tint = runCatching { ColorHex.parse(folder.color) }.getOrDefault(Color.parseColor("#FF3B82F6"))
                holder.icon.imageTintList = ColorStateList.valueOf(tint)
                holder.label.text = folder.name
            }

            holder.label.setTextColor(
                if (isHovered || isSelected) UiUtils.themeColor(context, MaterialR.attr.colorOnPrimaryContainer, Color.BLACK)
                else UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
            )
            holder.label.setTypeface(null, if (isHovered || isSelected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            holder.row.setOnClickListener { onSelectFolder(folder?.id) }

            val dh = dragHandler
            if (dh != null) {
                holder.row.setOnDragListener { v, event ->
                    val targetId = folder?.id
                    when (event.action) {
                        DragEvent.ACTION_DRAG_STARTED -> dh.canAcceptDrop(event.localState, targetId)
                        DragEvent.ACTION_DRAG_ENTERED -> {
                            val draggedState = event.localState
                            if (!dh.canAcceptDrop(draggedState, targetId)) return@setOnDragListener false
                            hoveredFolderKey = rowKey
                            v.background = GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                cornerRadius = UiUtils.dpF(context, 10f)
                                setColor(activeBg)
                                setStroke(UiUtils.dp(context, 2), UiUtils.colorPrimary(context))
                            }
                            hoverRunnable?.let { mainHandler.removeCallbacks(it) }
                            val r = Runnable {
                                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                if (targetId != null && item.hasChildren) expandedIds.add(targetId)
                                dh.onHoverOpenFolder(draggedState, targetId)
                            }
                            hoverRunnable = r
                            mainHandler.postDelayed(r, 700L)
                            true
                        }
                        DragEvent.ACTION_DRAG_LOCATION -> {
                            dh.onTrackDragLocation(v, event.localState, event.x, event.y)
                            true
                        }
                        DragEvent.ACTION_DRAG_EXITED -> {
                            if (hoveredFolderKey == rowKey) {
                                hoveredFolderKey = null
                                hoverRunnable?.let { mainHandler.removeCallbacks(it) }
                                hoverRunnable = null
                            }
                            v.background = GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                cornerRadius = UiUtils.dpF(context, 10f)
                                setColor(if (isSelected) activeBg else Color.TRANSPARENT)
                            }
                            true
                        }
                        DragEvent.ACTION_DROP -> {
                            hoverRunnable?.let { mainHandler.removeCallbacks(it) }
                            hoverRunnable = null
                            hoveredFolderKey = null
                            dh.onDropIntoFolder(event.localState, targetId)
                        }
                        DragEvent.ACTION_DRAG_ENDED -> {
                            clearDragHover()
                            true
                        }
                        else -> false
                    }
                }
            } else {
                holder.row.setOnDragListener(null)
            }
        }
    }
}
