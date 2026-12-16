package com.zerokun265.znotes

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.R as MaterialR
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.ColorHex
import com.zerokun265.znotes.core.Library
import com.zerokun265.znotes.core.Note
import com.zerokun265.znotes.core.NoteKind

/**
 * Folder-tree file browser dialog for choosing a note to open in a tab or split-screen pane.
 * Reuses [FolderTreePanel] on the left so users can navigate nested folders, Favorites, and
 * Unfiled notes effortlessly instead of scrolling through a flat list.
 */
object NoteBrowserPickerDialog {

    fun show(
        context: Context,
        library: Library,
        settings: AppSettings,
        title: String,
        openNoteIds: Set<String> = emptySet(),
        onPick: (Note) -> Unit
    ) {
        val dm = context.resources.displayMetrics
        val screenDp = dm.widthPixels / dm.density
        val treeWidthDp = if (screenDp >= 600f) 185 else 132

        var selectedFolderId: String? = null
        var inFavorites = false
        var inUnfiled = false
        var showAllNotes = true
        var searchQuery = ""

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = UiUtils.dp(context, 12)
            setPadding(pad, UiUtils.dp(context, 8), pad, UiUtils.dp(context, 4))
        }

        val searchBox = EditText(context).apply {
            hint = context.getString(R.string.search_notes_hint)
            textSize = 14f
            setSingleLine(true)
            setPadding(UiUtils.dp(context, 12), UiUtils.dp(context, 8), UiUtils.dp(context, 12), UiUtils.dp(context, 8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 10f)
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceVariant, Color.LTGRAY))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiUtils.dp(context, 10) }
        }
        root.addView(searchBox)

        val splitRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            val heightPx = (dm.heightPixels * 0.56f).toInt().coerceIn(UiUtils.dp(context, 300), UiUtils.dp(context, 520))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, heightPx)
        }

        val notesRecycler = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 4), UiUtils.dp(context, 4), UiUtils.dp(context, 8))
            clipToPadding = false
        }
        val emptyLabel = TextView(context).apply {
            text = context.getString(R.string.no_notes_in_folder)
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
            visibility = View.GONE
        }
        val breadcrumb = TextView(context).apply {
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
            setPadding(UiUtils.dp(context, 10), UiUtils.dp(context, 4), UiUtils.dp(context, 8), UiUtils.dp(context, 4))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
        }

        var dialog: androidx.appcompat.app.AlertDialog? = null

        class NoteRowAdapter : RecyclerView.Adapter<NoteRowAdapter.Holder>() {
            private val items = mutableListOf<Note>()

            inner class Holder(val row: LinearLayout) : RecyclerView.ViewHolder(row) {
                val icon = ImageView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 22), UiUtils.dp(context, 22)).apply {
                        marginEnd = UiUtils.dp(context, 10)
                    }
                }
                val titleView = TextView(context).apply {
                    textSize = 14f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                val subView = TextView(context).apply {
                    textSize = 11f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
                }
                val openBadge = TextView(context).apply {
                    text = context.getString(R.string.badge_open)
                    textSize = 10f
                    setPadding(UiUtils.dp(context, 6), UiUtils.dp(context, 2), UiUtils.dp(context, 6), UiUtils.dp(context, 2))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = UiUtils.dpF(context, 6f)
                        setColor(UiUtils.themeColor(context, MaterialR.attr.colorPrimaryContainer, Color.LTGRAY))
                    }
                    setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnPrimaryContainer, Color.BLACK))
                    visibility = View.GONE
                }

                init {
                    row.orientation = LinearLayout.HORIZONTAL
                    row.gravity = Gravity.CENTER_VERTICAL
                    row.setPadding(UiUtils.dp(context, 10), UiUtils.dp(context, 9), UiUtils.dp(context, 10), UiUtils.dp(context, 9))
                    row.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = UiUtils.dpF(context, 10f)
                        setColor(Color.TRANSPARENT)
                    }
                    val col = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        addView(titleView)
                        addView(subView)
                    }
                    row.addView(icon)
                    row.addView(col)
                    row.addView(openBadge)
                }
            }

            fun submit(notes: List<Note>) {
                items.clear()
                items.addAll(notes)
                notifyDataSetChanged()
                emptyLabel.visibility = if (notes.isEmpty()) View.VISIBLE else View.GONE
                notesRecycler.visibility = if (notes.isEmpty()) View.GONE else View.VISIBLE
            }

            override fun getItemCount(): Int = items.size

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
                Holder(LinearLayout(parent.context).apply {
                    layoutParams = RecyclerView.LayoutParams(
                        RecyclerView.LayoutParams.MATCH_PARENT,
                        RecyclerView.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = UiUtils.dp(parent.context, 2) }
                })

            override fun onBindViewHolder(holder: Holder, position: Int) {
                val note = items[position]
                val iconRes = when (note.kind) {
                    NoteKind.WHITEBOARD -> R.drawable.ic_whiteboard
                    NoteKind.NOTEBOOK -> R.drawable.ic_notebook
                }
                holder.icon.setImageDrawable(ContextCompat.getDrawable(context, iconRes))
                holder.icon.imageTintList = ColorStateList.valueOf(UiUtils.colorPrimary(context))
                holder.titleView.text = note.title
                holder.titleView.setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
                val folderName = note.folderId?.let { fid -> library.folders.firstOrNull { it.id == fid }?.name }
                val kindText = when (note.kind) {
                    NoteKind.WHITEBOARD -> context.getString(R.string.kind_whiteboard)
                    NoteKind.NOTEBOOK -> context.getString(R.string.kind_pages, note.pageCount)
                }
                holder.subView.text = if (folderName != null && (showAllNotes || searchQuery.isNotBlank() || inFavorites)) {
                    "$kindText · $folderName"
                } else {
                    kindText
                }
                holder.openBadge.visibility = if (note.id in openNoteIds) View.VISIBLE else View.GONE
                holder.row.setOnClickListener {
                    dialog?.dismiss()
                    onPick(note)
                }
            }
        }

        val adapter = NoteRowAdapter()
        notesRecycler.adapter = adapter

        lateinit var treePanel: FolderTreePanel

        fun refresh() {
            val q = searchQuery.trim().lowercase()
            val allActive = library.notes.filter { it.deletedAt == null }
            val filtered = when {
                q.isNotEmpty() -> {
                    breadcrumb.text = context.getString(R.string.search_results_label, searchQuery.trim())
                    allActive.filter { it.title.lowercase().contains(q) }
                }
                inFavorites -> {
                    breadcrumb.text = context.getString(R.string.favorites)
                    library.favoriteNotes()
                }
                inUnfiled -> {
                    breadcrumb.text = context.getString(R.string.unfiled)
                    library.notesIn(null)
                }
                selectedFolderId != null -> {
                    val path = library.folderPath(selectedFolderId).joinToString(" / ") { it.name }
                    breadcrumb.text = path.ifEmpty { context.getString(R.string.all_notes) }
                    library.notesIn(selectedFolderId)
                }
                else -> {
                    breadcrumb.text = context.getString(R.string.all_notes)
                    allActive
                }
            }.sortedByDescending { it.modified }
            adapter.submit(filtered)
            treePanel.update(
                library = library,
                currentFolderId = selectedFolderId,
                inTrash = false,
                inUnfiled = inUnfiled,
                inFavorites = inFavorites
            )
        }

        treePanel = FolderTreePanel(
            context = context,
            settings = settings,
            onSelectFolder = { fid ->
                selectedFolderId = fid
                inFavorites = false
                inUnfiled = false
                showAllNotes = fid == null
                refresh()
            },
            onSelectFavorites = {
                selectedFolderId = null
                inFavorites = true
                inUnfiled = false
                showAllNotes = false
                refresh()
            },
            onSelectUnfiled = {
                selectedFolderId = null
                inFavorites = false
                inUnfiled = true
                showAllNotes = false
                refresh()
            },
            onSelectTrash = { /* Trash notes cannot be opened in split screen */ }
        )
        // Hide trash row in picker and match picker width
        treePanel.view.layoutParams = LinearLayout.LayoutParams(
            UiUtils.dp(context, treeWidthDp),
            LinearLayout.LayoutParams.MATCH_PARENT
        )
        // Hide the last child of inner column (trashRow) so users don't accidentally click trash in a picker
        val innerCol = treePanel.view.getChildAt(0) as? LinearLayout
        innerCol?.getChildAt(innerCol.childCount - 1)?.visibility = View.GONE

        val rightCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            addView(breadcrumb)
            addView(emptyLabel.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            })
            addView(notesRecycler.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            })
        }

        splitRow.addView(treePanel.view)
        splitRow.addView(rightCol)
        root.addView(splitRow)

        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString().orEmpty()
                refresh()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        refresh()

        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(root)
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
