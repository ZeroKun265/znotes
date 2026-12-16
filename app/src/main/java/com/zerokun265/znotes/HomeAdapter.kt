package com.zerokun265.znotes

import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.Folder
import com.zerokun265.znotes.core.LibraryViewStyle
import com.zerokun265.znotes.core.Note
import com.zerokun265.znotes.core.Tag
import java.util.Collections

sealed interface HomeItem {
    data class FolderItem(val folder: Folder, val itemCount: Int) : HomeItem
    data class NoteItem(val note: Note) : HomeItem

    val key: String
        get() = when (this) {
            is FolderItem -> "F:${folder.id}"
            is NoteItem -> "N:${note.id}"
        }
}

/**
 * RecyclerView adapter for folders and notes supporting Grid/List display styles,
 * batch selection, and custom drag-and-drop reordering.
 */
class HomeAdapter(
    private val store: LibraryStore,
    private val settings: AppSettings,
    private val onFolderClick: (Folder) -> Unit,
    private val onNoteClick: (Note) -> Unit,
    private val onFolderMore: (Folder, View) -> Unit,
    private val onNoteMore: (Note, View) -> Unit,
    private val onToggleSelect: (HomeItem) -> Unit,
    private val onStartSelectionWith: (HomeItem) -> Unit,
    private val onStartDrag: (RecyclerView.ViewHolder) -> Unit
) : RecyclerView.Adapter<HomeAdapter.Holder>() {

    private val items = mutableListOf<HomeItem>()
    var viewStyle: LibraryViewStyle = LibraryViewStyle.GRID
    var selectionMode: Boolean = false
    var selectedKeys: Set<String> = emptySet()
    var showDragHandles: Boolean = false
    var tagsById: Map<String, Tag> = emptyMap()

    class Holder(val card: HomeItemView) : RecyclerView.ViewHolder(card)

    fun submit(newItems: List<HomeItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun currentItems(): List<HomeItem> = items.toList()

    fun swapItems(from: Int, to: Int): Boolean {
        if (from !in items.indices || to !in items.indices) return false
        Collections.swap(items, from, to)
        notifyItemMoved(from, to)
        return true
    }

    fun currentOrderPairs(): List<Pair<Boolean, String>> = items.map {
        when (it) {
            is HomeItem.FolderItem -> true to it.folder.id
            is HomeItem.NoteItem -> false to it.note.id
        }
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(HomeItemView(parent.context, settings))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.card.applyLayoutStyle(viewStyle)
        holder.card.applyState(selectionMode, item.key in selectedKeys, showDragHandles)
        when (item) {
            is HomeItem.FolderItem -> {
                holder.card.bindFolder(item.folder, item.itemCount)
                holder.card.onCardClick = {
                    if (selectionMode) onToggleSelect(item) else onFolderClick(item.folder)
                }
                holder.card.onCardLongClick = { onStartSelectionWith(item) }
                holder.card.onMoreClick = { anchor -> onFolderMore(item.folder, anchor) }
            }
            is HomeItem.NoteItem -> {
                holder.card.bindNote(item.note, store, tagsById)
                holder.card.onCardClick = {
                    if (selectionMode) onToggleSelect(item) else onNoteClick(item.note)
                }
                holder.card.onCardLongClick = { onStartSelectionWith(item) }
                holder.card.onMoreClick = { anchor -> onNoteMore(item.note, anchor) }
            }
        }
        holder.card.onStartDrag = { onStartDrag(holder) }
    }
}
