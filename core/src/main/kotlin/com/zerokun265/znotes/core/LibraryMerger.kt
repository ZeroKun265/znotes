package com.zerokun265.znotes.core

/**
 * Pure-Kotlin 3-way merger for [Library] metadata (`folders`, `notes`, `tags`).
 *
 * Enables concurrent edits across multiple devices (e.g., creating Note A on phone
 * while creating Note B or renaming a folder on tablet) without overwriting each other,
 * while propagating intentional permanent deletions and healing any orphaned folder pointers.
 */
object LibraryMerger {

    fun merge(local: Library, remote: Library, base: Library? = null): Library {
        val mergedTags = mergeTags(local.tags, remote.tags, base?.tags.orEmpty())
        val validTagIds = mergedTags.map { it.id }.toHashSet()

        val rawFolders = mergeFolders(local.folders, remote.folders, base?.folders.orEmpty())
        val healedFolders = healFolderHierarchy(rawFolders, validTagIds)
        val validFolderIds = healedFolders.map { it.id }.toHashSet()

        val rawNotes = mergeNotes(local.notes, remote.notes, base?.notes.orEmpty())
        val healedNotes = rawNotes.map { n ->
            val safeFolder = n.folderId?.takeIf { it in validFolderIds }
            val safeTags = n.tagIds.filter { it in validTagIds }
            if (safeFolder != n.folderId || safeTags.size != n.tagIds.size) {
                n.copy(folderId = safeFolder, tagIds = safeTags)
            } else n
        }

        return Library(healedFolders, healedNotes, mergedTags)
    }

    private fun mergeTags(local: List<Tag>, remote: List<Tag>, base: List<Tag>): List<Tag> {
        val lMap = local.associateBy { it.id }
        val rMap = remote.associateBy { it.id }
        val bMap = base.associateBy { it.id }
        val ids = LinkedHashSet<String>().apply { addAll(lMap.keys); addAll(rMap.keys) }
        val out = ArrayList<Tag>(ids.size)
        for (id in ids) {
            val l = lMap[id]; val r = rMap[id]; val b = bMap[id]
            when {
                l != null && r != null -> out.add(if (b != null && l == b) r else l)
                l != null && r == null -> if (b == null || l != b) out.add(l)
                l == null && r != null -> if (b == null || r != b) out.add(r)
            }
        }
        return out
    }

    private fun mergeFolders(local: List<Folder>, remote: List<Folder>, base: List<Folder>): List<Folder> {
        val lMap = local.associateBy { it.id }
        val rMap = remote.associateBy { it.id }
        val bMap = base.associateBy { it.id }
        val ids = LinkedHashSet<String>().apply { addAll(lMap.keys); addAll(rMap.keys) }
        val out = ArrayList<Folder>(ids.size)

        for (id in ids) {
            val l = lMap[id]; val r = rMap[id]; val b = bMap[id]
            when {
                l != null && r != null -> {
                    val chosen = when {
                        l == r -> l
                        b != null && l == b -> r
                        b != null && r == b -> l
                        else -> if (l.modified >= r.modified) l else r
                    }
                    out.add(chosen)
                }
                l != null && r == null -> {
                    if (b == null || l != b) out.add(l)
                }
                l == null && r != null -> {
                    if (b == null || r != b) out.add(r)
                }
            }
        }
        return out
    }

    private fun mergeNotes(local: List<Note>, remote: List<Note>, base: List<Note>): List<Note> {
        val lMap = local.associateBy { it.id }
        val rMap = remote.associateBy { it.id }
        val bMap = base.associateBy { it.id }
        val ids = LinkedHashSet<String>().apply { addAll(lMap.keys); addAll(rMap.keys) }
        val out = ArrayList<Note>(ids.size)

        for (id in ids) {
            val l = lMap[id]; val r = rMap[id]; val b = bMap[id]
            when {
                l != null && r != null -> {
                    val chosen = when {
                        l == r -> l
                        b != null && l == b -> r
                        b != null && r == b -> l
                        else -> {
                            // Prefer the more recently modified note (including trash timestamp)
                            val lTs = maxOf(l.modified, l.deletedAt ?: 0L)
                            val rTs = maxOf(r.modified, r.deletedAt ?: 0L)
                            if (lTs >= rTs) l else r
                        }
                    }
                    out.add(chosen)
                }
                l != null && r == null -> {
                    // Only drop if unchanged from base (meaning remote permanently deleted it)
                    if (b == null || l != b) out.add(l)
                }
                l == null && r != null -> {
                    if (b == null || r != b) out.add(r)
                }
            }
        }
        return out
    }

    /** Ensures no folder references a missing parent or forms a parent cycle. */
    private fun healFolderHierarchy(folders: List<Folder>, validTagIds: Set<String>): List<Folder> {
        val byId = folders.associateBy { it.id }.toMutableMap()
        val out = ArrayList<Folder>(folders.size)
        for (f in folders) {
            var parentId = f.parentId
            if (parentId != null) {
                val seen = hashSetOf(f.id)
                var cur: String? = parentId
                var broken = false
                while (cur != null) {
                    if (!seen.add(cur)) { broken = true; break }
                    val parentObj = byId[cur]
                    if (parentObj == null) { broken = true; break }
                    cur = parentObj.parentId
                }
                if (broken) parentId = null
            }
            val safeTags = f.tagIds.filter { it in validTagIds }
            out.add(f.copy(parentId = parentId, tagIds = safeTags))
        }
        return out
    }
}
