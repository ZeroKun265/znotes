package com.zerokun265.znotes

import com.zerokun265.znotes.core.Library
import com.zerokun265.znotes.core.SortMode

/**
 * Queries, filters (by search text and tags), and sorts folders & notes
 * according to [SortMode], [pinFolders], and Trash state.
 */
object HomeQueryHelper {

    fun buildItems(
        library: Library,
        currentFolderId: String?,
        searchQuery: String,
        selectedTagIds: Set<String>,
        sortMode: SortMode,
        pinFolders: Boolean,
        inTrash: Boolean = false,
        inUnfiled: Boolean = false,
        inFavorites: Boolean = false
    ): List<HomeItem> {
        if (inTrash) {
            val trashedFolders = library.trashedFolders().map { HomeItem.FolderItem(it, 0) }
            val trashedNotes = library.trashedNotes().map { HomeItem.NoteItem(it) }
            return trashedFolders + trashedNotes
        }
        if (inFavorites) {
            val q = searchQuery.trim()
            val favs = library.favoriteNotes().filter { n ->
                (q.isEmpty() || n.title.contains(q, ignoreCase = true)) &&
                    (selectedTagIds.isEmpty() || selectedTagIds.all { tid -> tid in n.tagIds })
            }.map { HomeItem.NoteItem(it) }
            return sortSlice(favs, sortMode)
        }
        if (inUnfiled) {
            val q = searchQuery.trim()
            val unfiled = library.notesIn(null).filter { n ->
                (q.isEmpty() || n.title.contains(q, ignoreCase = true)) &&
                    (selectedTagIds.isEmpty() || selectedTagIds.all { tid -> tid in n.tagIds })
            }.map { HomeItem.NoteItem(it) }
            return sortSlice(unfiled, sortMode)
        }

        val q = searchQuery.trim()
        val hasTagFilter = selectedTagIds.isNotEmpty()

        val folders = when {
            hasTagFilter -> emptyList() // Only notes/whiteboards can have tags.
            q.isEmpty() -> library.subFolders(currentFolderId)
            else -> library.folders.filter { it.deletedAt == null && it.name.contains(q, ignoreCase = true) }
        }

        val notesBase = if (q.isEmpty() && !hasTagFilter) {
            library.notesIn(currentFolderId)
        } else {
            library.notes.filter { n ->
                n.deletedAt == null &&
                    (q.isEmpty() || n.title.contains(q, ignoreCase = true)) &&
                    (!hasTagFilter || selectedTagIds.all { tid -> tid in n.tagIds })
            }
        }

        val folderItems = folders.map { HomeItem.FolderItem(it, library.folderItemCount(it.id)) }
        val noteItems = notesBase.map { HomeItem.NoteItem(it) }

        return if (pinFolders) {
            sortSlice(folderItems, sortMode) + sortSlice(noteItems, sortMode)
        } else {
            sortSlice(folderItems + noteItems, sortMode)
        }
    }

    private fun sortSlice(items: List<HomeItem>, sortMode: SortMode): List<HomeItem> = when (sortMode) {
        SortMode.NAME -> items.sortedBy { nameKey(it) }
        SortMode.MODIFIED -> items.sortedWith(compareByDescending<HomeItem> { modifiedKey(it) }.thenBy { nameKey(it) })
        SortMode.CREATED -> items.sortedWith(compareByDescending<HomeItem> { createdKey(it) }.thenBy { nameKey(it) })
        SortMode.CUSTOM -> items.sortedWith(compareBy<HomeItem> { sortOrderKey(it) }.thenBy { nameKey(it) })
    }

    private fun nameKey(item: HomeItem): String = when (item) {
        is HomeItem.FolderItem -> item.folder.name.lowercase()
        is HomeItem.NoteItem -> item.note.title.lowercase()
    }

    private fun modifiedKey(item: HomeItem): Long = when (item) {
        is HomeItem.FolderItem -> item.folder.modified
        is HomeItem.NoteItem -> item.note.modified
    }

    private fun createdKey(item: HomeItem): Long = when (item) {
        is HomeItem.FolderItem -> item.folder.created
        is HomeItem.NoteItem -> item.note.created
    }

    private fun sortOrderKey(item: HomeItem): Int = when (item) {
        is HomeItem.FolderItem -> item.folder.sortOrder
        is HomeItem.NoteItem -> item.note.sortOrder
    }
}
