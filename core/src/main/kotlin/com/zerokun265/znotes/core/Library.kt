package com.zerokun265.znotes.core

import kotlinx.serialization.Serializable

/**
 * The whole library: folders, notes and tags. All collections are sorted
 * by name for stable display. Mutating methods return the affected entity.
 */
@Serializable
class Library(
    var folders: List<Folder> = emptyList(),
    var notes: List<Note> = emptyList(),
    var tags: List<Tag> = emptyList()
) {
    private val folderIndex: Map<String, Folder> get() = folders.associateBy { it.id }
    private val tagIndex: Map<String, Tag> get() = tags.associateBy { it.id }

    // ---- Folders ----

    fun createFolder(
        name: String,
        parentId: String? = null,
        color: String = "#FF3366CC",
        icon: String = "📁",
        tagIds: List<String> = emptyList(),
        now: Long = System.currentTimeMillis()
    ): Folder {
        val cleaned = validTagIds(tagIds)
        require(name.isNotBlank()) { "folder name required" }
        require(parentId == null || folderIndex.containsKey(parentId)) { "unknown parent folder" }
        val folder = Folder(
            id = newId(), name = name.trim(), parentId = parentId,
            color = color, icon = icon, tagIds = cleaned,
            created = now, modified = now, sortOrder = nextSortOrder()
        )
        folders = folders + folder
        return folder
    }

    fun renameFolder(id: String, name: String): Folder {
        require(name.isNotBlank()) { "folder name required" }
        return replaceFolder(id) { it.copy(name = name.trim()) }
    }

    fun updateFolder(id: String, name: String, color: String, icon: String = "📁", now: Long = System.currentTimeMillis()): Folder {
        require(name.isNotBlank()) { "folder name required" }
        return replaceFolder(id) { it.copy(name = name.trim(), color = color, icon = icon, modified = now) }
    }

    /**
     * Move [id] so its parent becomes [newParentId]. Throws if the target is the
     * folder itself or a descendant (would create a cycle) or is unknown.
     */
    fun moveFolder(id: String, newParentId: String?): Folder {
        require(folderIndex.containsKey(id)) { "unknown folder $id" }
        require(newParentId != id) { "cannot move a folder into itself" }
        require(newParentId == null || folderIndex.containsKey(newParentId)) { "unknown parent folder" }
        require(!isDescendant(id, newParentId)) { "cannot move a folder into its own descendant" }
        return replaceFolder(id) { it.copy(parentId = newParentId) }
    }

    /**
     * Delete [id] and all folders below it (recursive). Notes that lived directly
     * in the removed folders are orphaned to the root (folderId = null) so no
     * user content is lost. Returns the number of folders removed.
     */
    fun deleteFolder(id: String): Int {
        val targets = linkedSetOf(id)
        fun walk(fid: String) {
            for (f in folders) {
                if (f.parentId == fid && f.id !in targets) {
                    targets.add(f.id)
                    walk(f.id)
                }
            }
        }
        walk(id)
        // Orphan every note whose parent folder is now gone, so no content is lost.
        notes = notes.map { if (it.folderId != null && it.folderId in targets) it.copy(folderId = null) else it }
        folders = folders.filterNot { it.id in targets }
        return targets.size
    }

    // ---- Notes ----

    fun createNote(
        title: String,
        folderId: String? = null,
        tagIds: List<String> = emptyList(),
        now: Long = System.currentTimeMillis(),
        kind: NoteKind = NoteKind.NOTEBOOK,
        template: PageTemplate = PageTemplate.PLAIN,
        patternSpacing: Float = TemplateSpec.DEFAULT_SPACING,
        patternColor: String = "#FF808080",
        paperColor: String = "#FFFFFFFF",
        pageCount: Int = 1,
        cover: CoverStyle = CoverStyle.NONE
    ): Note {
        require(title.isNotBlank()) { "note title required" }
        require(folderId == null || folderIndex.containsKey(folderId)) { "unknown folder" }
        val note = Note(
            id = newId(),
            title = title.trim(),
            folderId = folderId,
            tagIds = validTagIds(tagIds),
            modified = now,
            created = now,
            sortOrder = nextSortOrder(),
            kind = kind,
            template = template,
            patternSpacing = patternSpacing,
            patternColor = patternColor,
            paperColor = paperColor,
            pageCount = pageCount.coerceAtLeast(1),
            cover = cover
        )
        notes = notes + note
        return note
    }

    fun setNoteLocked(id: String, locked: Boolean): Note =
        replaceNote(id) { it.copy(locked = locked) }

    fun setNoteFavorite(id: String, favorite: Boolean): Note =
        replaceNote(id) { it.copy(favorite = favorite) }

    fun favoriteNotes(): List<Note> =
        notes.filter { it.deletedAt == null && it.favorite }.sortedByDescending { it.modified }

    fun setNoteCover(id: String, cover: CoverStyle): Note =
        replaceNote(id) { it.copy(cover = cover) }

    fun moveNote(id: String, newFolderId: String?): Note {
        require(newFolderId == null || folderIndex.containsKey(newFolderId)) { "unknown folder" }
        return replaceNote(id) { it.copy(folderId = newFolderId) }
    }

    fun updateNoteMeta(id: String, pageCount: Int, now: Long = System.currentTimeMillis()): Note =
        replaceNote(id) { it.copy(pageCount = pageCount.coerceAtLeast(1), modified = now) }

    fun renameNote(id: String, title: String): Note {
        require(title.isNotBlank()) { "note title required" }
        return replaceNote(id) { it.copy(title = title.trim()) }
    }

    fun touchNote(id: String, now: Long = System.currentTimeMillis()): Note =
        replaceNote(id) { it.copy(modified = now) }

    fun deleteNote(id: String) {
        notes = notes.filterNot { it.id == id }
    }

    // ---- Trash Bin ----

    fun trashNote(id: String, now: Long = System.currentTimeMillis()) {
        notes = notes.map { if (it.id == id && it.deletedAt == null) it.copy(deletedAt = now) else it }
    }

    fun trashFolder(id: String, now: Long = System.currentTimeMillis()) {
        val targets = collectFolderSubtree(id)
        folders = folders.map { if (it.id in targets && it.deletedAt == null) it.copy(deletedAt = now) else it }
        notes = notes.map { if (it.folderId != null && it.folderId in targets && it.deletedAt == null) it.copy(deletedAt = now) else it }
    }

    fun restoreNote(id: String) {
        val note = notes.firstOrNull { it.id == id } ?: return
        val parentOk = note.folderId != null && folderIndex[note.folderId]?.deletedAt == null
        notes = notes.map {
            if (it.id == id) it.copy(deletedAt = null, folderId = if (parentOk) it.folderId else null) else it
        }
    }

    fun restoreFolder(id: String) {
        val targets = collectFolderSubtree(id)
        val root = folderIndex[id] ?: return
        val parentOk = root.parentId != null && folderIndex[root.parentId]?.deletedAt == null
        folders = folders.map {
            when {
                it.id == id -> it.copy(deletedAt = null, parentId = if (parentOk) it.parentId else null)
                it.id in targets -> it.copy(deletedAt = null)
                else -> it
            }
        }
        notes = notes.map {
            if (it.folderId != null && it.folderId in targets) it.copy(deletedAt = null) else it
        }
    }

    fun deleteFolderPermanently(id: String): List<String> {
        val targets = collectFolderSubtree(id)
        val removedNoteIds = notes.filter { it.folderId != null && it.folderId in targets }.map { it.id }
        notes = notes.filterNot { it.folderId != null && it.folderId in targets }
        folders = folders.filterNot { it.id in targets }
        return removedNoteIds
    }

    /** Permanently deletes trashed items older than [maxAgeMs]; returns ALL removed note IDs. */
    fun purgeExpiredTrash(maxAgeMs: Long, now: Long = System.currentTimeMillis()): List<String> {
        val expiredFolderIds = LinkedHashSet<String>()
        for (f in folders) {
            if (f.deletedAt != null && (now - f.deletedAt) >= maxAgeMs) {
                expiredFolderIds.addAll(collectFolderSubtree(f.id))
            }
        }
        val removedNoteIds = notes.filter { n ->
            (n.deletedAt != null && (now - n.deletedAt) >= maxAgeMs) ||
                (n.folderId != null && n.folderId in expiredFolderIds)
        }.map { it.id }
        val removedNoteSet = removedNoteIds.toHashSet()
        notes = notes.filterNot { it.id in removedNoteSet }
        folders = folders.filterNot { it.id in expiredFolderIds }
        return removedNoteIds
    }

    fun emptyTrash(): List<String> = purgeExpiredTrash(0L, Long.MAX_VALUE)

    fun trashedFolders(): List<Folder> =
        folders.filter { f -> f.deletedAt != null && (f.parentId == null || folderIndex[f.parentId]?.deletedAt == null) }
            .sortedByDescending { it.deletedAt ?: 0L }

    fun trashedNotes(): List<Note> =
        notes.filter { n -> n.deletedAt != null && (n.folderId == null || folderIndex[n.folderId]?.deletedAt == null) }
            .sortedByDescending { it.deletedAt ?: 0L }

    fun trashCount(): Int = trashedFolders().size + trashedNotes().size

    fun setNoteTags(id: String, tagIds: List<String>): Note =
        replaceNote(id) { it.copy(tagIds = validTagIds(tagIds)) }

    // ---- Tags ----

    fun createTag(name: String, color: String = "#FF3366CC"): Tag {
        require(name.isNotBlank()) { "tag name required" }
        val tag = Tag(id = newId(), name = name.trim(), color = color)
        tags = tags + tag
        return tag
    }

    fun renameTag(id: String, name: String): Tag {
        require(name.isNotBlank()) { "tag name required" }
        return replaceTag(id) { it.copy(name = name.trim()) }
    }

    fun setTagColor(id: String, color: String): Tag =
        replaceTag(id) { it.copy(color = color) }

    fun deleteTag(id: String) {
        val removed = tags.firstOrNull { it.id == id } ?: return
        tags = tags.filterNot { it.id == id }
        folders = folders.map { it.copy(tagIds = it.tagIds.filterNot { t -> t == id }) }
        notes = notes.map { it.copy(tagIds = it.tagIds.filterNot { t -> t == id }) }
    }

    // ---- Queries ----

    fun subFolders(parentId: String?): List<Folder> =
        folders.filter { it.deletedAt == null && it.parentId == parentId }.sortedBy { it.name.lowercase() }

    fun notesIn(folderId: String?): List<Note> =
        notes.filter { it.deletedAt == null && it.folderId == folderId }.sortedBy { it.title.lowercase() }

    fun folder(id: String): Folder? = folderIndex[id]

    fun folderPath(folderId: String?): List<Folder> {
        val path = mutableListOf<Folder>()
        val seen = HashSet<String>()
        var cur = folderId?.let { folderIndex[it] }
        while (cur != null && cur.deletedAt == null && seen.add(cur.id)) {
            path.add(cur)
            cur = cur.parentId?.let { folderIndex[it] }
        }
        return path.reversed()
    }

    fun folderItemCount(folderId: String): Int =
        folders.count { it.deletedAt == null && it.parentId == folderId } +
            notes.count { it.deletedAt == null && it.folderId == folderId }

    /** Returns all active notes directly inside [folderId] and any nested subfolders recursively. */
    fun notesInRecursive(folderId: String): List<Note> {
        val folderIds = linkedSetOf(folderId)
        fun walk(fid: String) {
            for (f in folders) {
                if (f.deletedAt == null && f.parentId == fid && folderIds.add(f.id)) walk(f.id)
            }
        }
        walk(folderId)
        return notes.filter { it.deletedAt == null && it.folderId != null && it.folderId in folderIds }
    }

    /** Valid move destinations excluding [excludedFolderIds] and their descendants. */
    fun validMoveTargets(excludedFolderIds: Set<String>): List<Folder> =
        folders.filter { f ->
            f.deletedAt == null && f.id !in excludedFolderIds && excludedFolderIds.none { ex -> isDescendant(ex, f.id) }
        }.sortedBy { it.name.lowercase() }

    /** Returns [excludedFolderIds] union all of their active or nested descendant folder IDs. */
    fun excludedMoveFolderIds(excludedFolderIds: Set<String>): Set<String> {
        if (excludedFolderIds.isEmpty()) return emptySet()
        val result = linkedSetOf<String>()
        for (id in excludedFolderIds) {
            result.add(id)
        }
        for (f in folders) {
            if (f.id in excludedFolderIds || excludedFolderIds.any { ex -> isDescendant(ex, f.id) }) {
                result.add(f.id)
            }
        }
        return result
    }

    /** Persists custom drag-and-drop sort positions. */
    fun updateCustomOrder(orderedItems: List<Pair<Boolean, String>>) {
        val folderOrder = HashMap<String, Int>()
        val noteOrder = HashMap<String, Int>()
        orderedItems.forEachIndexed { idx, (isFolder, id) ->
            if (isFolder) folderOrder[id] = idx else noteOrder[id] = idx
        }
        folders = folders.map { f -> folderOrder[f.id]?.let { f.copy(sortOrder = it) } ?: f }
        notes = notes.map { n -> noteOrder[n.id]?.let { n.copy(sortOrder = it) } ?: n }
    }

    fun note(id: String): Note? = notes.firstOrNull { it.id == id }

    fun tag(id: String): Tag? = tagIndex[id]

    // ---- helpers ----

    private fun collectFolderSubtree(rootId: String): Set<String> {
        val targets = linkedSetOf(rootId)
        fun walk(fid: String) {
            for (f in folders) {
                if (f.parentId == fid && targets.add(f.id)) walk(f.id)
            }
        }
        walk(rootId)
        return targets
    }

    private fun nextSortOrder(): Int =
        maxOf(folders.maxOfOrNull { it.sortOrder } ?: -1, notes.maxOfOrNull { it.sortOrder } ?: -1) + 1

    private fun newId() = java.util.UUID.randomUUID().toString()

    private fun validTagIds(ids: List<String>): List<String> =
        ids.filter { tagIndex.containsKey(it) }

    private fun isDescendant(ancestorId: String, folderId: String?): Boolean {
        var cur = folderIndex[folderId] ?: return false
        val seen = HashSet<String>()
        while (cur.parentId != null && seen.add(cur.id)) {
            if (cur.parentId == ancestorId) return true
            cur = folderIndex[cur.parentId] ?: break
        }
        return false
    }

    private inline fun replaceFolder(id: String, op: (Folder) -> Folder): Folder {
        val updated = op(folderIndex[id] ?: throw IllegalArgumentException("unknown folder $id"))
        folders = folders.map { if (it.id == id) updated else it }
        return updated
    }

    private inline fun replaceNote(id: String, op: (Note) -> Note): Note {
        val updated = op(notes.firstOrNull { it.id == id } ?: throw IllegalArgumentException("unknown note $id"))
        notes = notes.map { if (it.id == id) updated else it }
        return updated
    }

    private inline fun replaceTag(id: String, op: (Tag) -> Tag): Tag {
        val updated = op(tagIndex[id] ?: throw IllegalArgumentException("unknown tag $id"))
        tags = tags.map { if (it.id == id) updated else it }
        return updated
    }
}
