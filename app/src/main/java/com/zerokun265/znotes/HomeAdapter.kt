package com.zerokun265.znotes

import android.os.Handler
import android.os.Looper
import android.view.DragEvent
import android.view.HapticFeedbackConstants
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
 * batch selection, custom drag-and-drop reordering, and drag-to-move into folders
 * with hover-to-open support.
 */
class HomeAdapter(
    private val store: LibraryStore,
    private val settings: AppSettings,
    private val onFolderClick: (Folder) -> Unit,
    private val onNoteClick: (Note) -> Unit,
    private val onFolderMore: (Folder, View) -> Unit,
    private val onNoteMore: (Note, View) -> Unit,
    private val onToggleSelect: (HomeItem) -> Unit,
    private val onCardLongPress: (HomeItem, View) -> Unit,
    private val onStartDrag: (RecyclerView.ViewHolder) -> Unit,
    private val onStartBatchMoveDrag: (HomeItem, View) -> Unit
) : RecyclerView.Adapter<HomeAdapter.Holder>() {

    private val items = mutableListOf<HomeItem>()
    private val hoverHandler = Handler(Looper.getMainLooper())
    private var hoverRunnable: Runnable? = null
    private var hoveredFolderId: String? = null

    var viewStyle: LibraryViewStyle = LibraryViewStyle.GRID
    var selectionMode: Boolean = false
    var selectedKeys: Set<String> = emptySet()
    var showDragHandles: Boolean = false
    var allowDragMove: Boolean = true
    var tagsById: Map<String, Tag> = emptyMap()
    var folderDragHandler: FolderTreeDragHandler? = null

    class Holder(val card: HomeItemView) : RecyclerView.ViewHolder(card)

    fun clearDragHover() {
        hoverRunnable?.let { hoverHandler.removeCallbacks(it) }
        hoverRunnable = null
        hoveredFolderId = null
    }

    fun submit(newItems: List<HomeItem>) {
        clearDragHover()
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
        holder.card.setDropTargetHighlight(false)
        holder.card.applyLayoutStyle(viewStyle)
        holder.card.applyState(selectionMode, item.key in selectedKeys, showDragHandles, showBatchDrag = allowDragMove)
        when (item) {
            is HomeItem.FolderItem -> {
                holder.card.bindFolder(item.folder, item.itemCount)
                holder.card.onCardClick = {
                    if (selectionMode) onToggleSelect(item) else onFolderClick(item.folder)
                }
                holder.card.onCardLongClick = { v -> onCardLongPress(item, v) }
                holder.card.onMoreClick = { anchor -> onFolderMore(item.folder, anchor) }
                attachFolderDropListener(holder.card, item.folder)
            }
            is HomeItem.NoteItem -> {
                holder.card.bindNote(item.note, store, tagsById)
                holder.card.onCardClick = {
                    if (selectionMode) onToggleSelect(item) else onNoteClick(item.note)
                }
                holder.card.onCardLongClick = { v -> onCardLongPress(item, v) }
                holder.card.onMoreClick = { anchor -> onNoteMore(item.note, anchor) }
                holder.card.setOnDragListener(null)
            }
        }
        holder.card.onStartDrag = { onStartDrag(holder) }
        holder.card.onStartBatchMoveDrag = { v -> onStartBatchMoveDrag(item, v) }
    }

    private fun attachFolderDropListener(card: HomeItemView, folder: Folder) {
        val dh = folderDragHandler
        if (dh == null || !allowDragMove) {
            card.setOnDragListener(null)
            return
        }
        card.setOnDragListener { v, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> dh.canAcceptDrop(event.localState, folder.id)
                DragEvent.ACTION_DRAG_ENTERED -> {
                    val draggedState = event.localState
                    if (!dh.canAcceptDrop(draggedState, folder.id)) return@setOnDragListener false
                    hoveredFolderId = folder.id
                    card.setDropTargetHighlight(true)
                    hoverRunnable?.let { hoverHandler.removeCallbacks(it) }
                    val r = Runnable {
                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        card.setDropTargetHighlight(false)
                        dh.onHoverOpenFolder(draggedState, folder.id)
                    }
                    hoverRunnable = r
                    hoverHandler.postDelayed(r, 700L)
                    true
                }
                DragEvent.ACTION_DRAG_LOCATION -> {
                    dh.onTrackDragLocation(v, event.localState, event.x, event.y)
                    true
                }
                DragEvent.ACTION_DRAG_EXITED -> {
                    if (hoveredFolderId == folder.id) {
                        hoveredFolderId = null
                        hoverRunnable?.let { hoverHandler.removeCallbacks(it) }
                        hoverRunnable = null
                    }
                    card.setDropTargetHighlight(false)
                    true
                }
                DragEvent.ACTION_DROP -> {
                    hoverRunnable?.let { hoverHandler.removeCallbacks(it) }
                    hoverRunnable = null
                    hoveredFolderId = null
                    card.setDropTargetHighlight(false)
                    dh.onDropIntoFolder(event.localState, folder.id)
                }
                DragEvent.ACTION_DRAG_ENDED -> {
                    clearDragHover()
                    card.setDropTargetHighlight(false)
                    true
                }
                else -> false
            }
        }
    }
}
