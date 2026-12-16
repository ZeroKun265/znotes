package com.zerokun265.znotes.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LibraryTest {
    @Test
    fun createFolderDefaultsToRoot() {
        val lib = Library()
        val f = lib.createFolder("Uni")
        assertNull(f.parentId)
        assertEquals(listOf(f), lib.folders)
        assertEquals(listOf(f), lib.subFolders(null))
    }

    @Test
    fun nestingAndSubFolders() {
        val lib = Library()
        val parent = lib.createFolder("School")
        val child = lib.createFolder("Physics", parentId = parent.id)
        assertEquals(parent.id, child.parentId)
        assertEquals(listOf(child), lib.subFolders(parent.id))
        assertEquals(listOf(parent), lib.subFolders(null))
    }

    @Test
    fun moveFolderRejectsSelf() {
        val lib = Library()
        val a = lib.createFolder("A")
        assertFailsWith<IllegalArgumentException> { lib.moveFolder(a.id, a.id) }
    }

    @Test
    fun moveFolderRejectsDescendant() {
        val lib = Library()
        val a = lib.createFolder("A")
        val b = lib.createFolder("B", parentId = a.id)
        val c = lib.createFolder("C", parentId = b.id)
        assertFailsWith<IllegalArgumentException> { lib.moveFolder(a.id, c.id) }
    }

    @Test
    fun moveFolderUpdatesParent() {
        val lib = Library()
        val a = lib.createFolder("A")
        val b = lib.createFolder("B")
        lib.moveFolder(b.id, a.id)
        assertEquals(a.id, lib.folder(b.id)!!.parentId)
        assertEquals(listOf(a.id), lib.subFolders(null).map { it.id })
        assertEquals(listOf(b.id), lib.subFolders(a.id).map { it.id })
    }

    @Test
    fun deleteFolderIsRecursiveAndOrphansNotes() {
        val lib = Library()
        val a = lib.createFolder("A")
        val b = lib.createFolder("B", parentId = a.id)
        val n1 = lib.createNote("one", folderId = a.id)
        val n2 = lib.createNote("two", folderId = b.id)
        val n3 = lib.createNote("three")
        val removed = lib.deleteFolder(a.id)
        assertEquals(2, removed)
        assertNull(lib.folder(a.id))
        assertNull(lib.folder(b.id))
        // All notes are kept, orphaned to the root (folderId = null), not deleted.
        assertEquals(null, lib.note(n1.id)?.folderId)
        assertEquals(null, lib.note(n2.id)?.folderId)
        assertEquals(null, lib.note(n3.id)?.folderId)
        assertTrue(lib.notes.map { it.id }.containsAll(listOf(n1.id, n2.id, n3.id)))
    }

    @Test
    fun noteBelongsToFolderAndTags() {
        val lib = Library()
        val tag = lib.createTag("Exam", "#FFFF0000")
        val other = lib.createTag("Work", "#FF00FF00")
        val folder = lib.createFolder("Uni")
        val note = lib.createNote("Physics", folderId = folder.id, tagIds = listOf(tag.id, other.id))
        assertEquals(folder.id, note.folderId)
        assertEquals(listOf(tag.id, other.id), note.tagIds)
    }

    @Test
    fun noteTagIdsFilteredToKnown() {
        val lib = Library()
        val note = lib.createNote("Physics", tagIds = listOf("does-not-exist"))
        assertEquals(emptyList(), note.tagIds)
    }

    @Test
    fun setNoteTagsReplaces() {
        val lib = Library()
        val t1 = lib.createTag("A")
        val t2 = lib.createTag("B")
        val note = lib.createNote("P", tagIds = listOf(t1.id))
        val updated = lib.setNoteTags(note.id, listOf(t2.id))
        assertEquals(listOf(t2.id), updated.tagIds)
    }

    @Test
    fun deleteTagRemovesReferences() {
        val lib = Library()
        val t = lib.createTag("A")
        val folder = lib.createFolder("Uni", tagIds = listOf(t.id))
        val note = lib.createNote("P", tagIds = listOf(t.id))
        lib.deleteTag(t.id)
        assertNull(lib.tag(t.id))
        assertTrue(lib.folder(folder.id)!!.tagIds.isEmpty())
        assertTrue(lib.note(note.id)!!.tagIds.isEmpty())
    }

    @Test
    fun renameNoteUpdatesTitle() {
        val lib = Library()
        val note = lib.createNote("Old")
        val updated = lib.renameNote(note.id, "New")
        assertEquals("New", updated.title)
        assertEquals("New", lib.note(note.id)!!.title)
    }

    @Test
    fun folderPathAndItemCountAndMoveNote() {
        val lib = Library()
        val root = lib.createFolder("Uni")
        val child = lib.createFolder("Physics", parentId = root.id)
        val note = lib.createNote("Whiteboard", folderId = root.id, kind = NoteKind.WHITEBOARD, template = PageTemplate.GRID)
        assertEquals(2, lib.folderItemCount(root.id))
        assertEquals(listOf(root, child), lib.folderPath(child.id))

        lib.moveNote(note.id, child.id)
        assertEquals(child.id, lib.note(note.id)!!.folderId)
        assertEquals(1, lib.folderItemCount(root.id))
        assertEquals(1, lib.folderItemCount(child.id))
        assertEquals(NoteKind.WHITEBOARD, lib.note(note.id)!!.kind)
        assertEquals(PageTemplate.GRID, lib.note(note.id)!!.template)
    }

    @Test
    fun recursiveNotesValidMoveTargetsAndCustomOrder() {
        val lib = Library()
        val f1 = lib.createFolder("A", now = 100L)
        val f2 = lib.createFolder("B", parentId = f1.id, now = 200L)
        val f3 = lib.createFolder("C", now = 300L)
        val n1 = lib.createNote("N1", folderId = f1.id, now = 150L)
        val n2 = lib.createNote("N2", folderId = f2.id, now = 250L)
        val n3 = lib.createNote("N3", folderId = f3.id, now = 350L)

        assertEquals(setOf(n1.id, n2.id), lib.notesInRecursive(f1.id).map { it.id }.toSet())
        assertEquals(listOf(f3.id), lib.validMoveTargets(setOf(f1.id)).map { it.id })

        lib.updateCustomOrder(listOf(false to n3.id, true to f3.id, true to f1.id))
        assertEquals(0, lib.note(n3.id)!!.sortOrder)
        assertEquals(1, lib.folder(f3.id)!!.sortOrder)
        assertEquals(2, lib.folder(f1.id)!!.sortOrder)
    }

    @Test
    fun trashRestoreAndPurgeExpired() {
        val lib = Library()
        val f = lib.createFolder("Folder", now = 100L)
        val n1 = lib.createNote("Inside", folderId = f.id, now = 100L)
        val n2 = lib.createNote("Loose", now = 100L)

        lib.trashFolder(f.id, now = 1000L)
        lib.trashNote(n2.id, now = 5000L)
        assertTrue(lib.subFolders(null).isEmpty())
        assertTrue(lib.notesIn(null).isEmpty())
        assertEquals(1, lib.trashedFolders().size)
        assertEquals(1, lib.trashedNotes().size)

        lib.restoreFolder(f.id)
        assertEquals(1, lib.subFolders(null).size)
        assertEquals(1, lib.notesIn(f.id).size)

        val purged = lib.purgeExpiredTrash(maxAgeMs = 3000L, now = 8000L)
        assertEquals(listOf(n2.id), purged)
        assertNull(lib.note(n2.id))
    }

    @Test
    fun favoriteNotesToggleAndFilter() {
        val lib = Library()
        val n1 = lib.createNote("Lecture 1")
        val n2 = lib.createNote("Lecture 2")
        assertTrue(lib.favoriteNotes().isEmpty())
        lib.setNoteFavorite(n1.id, true)
        assertEquals(listOf(n1.id), lib.favoriteNotes().map { it.id })
        lib.trashNote(n1.id)
        assertTrue(lib.favoriteNotes().isEmpty())
        lib.setNoteFavorite(n2.id, true)
        assertEquals(listOf(n2.id), lib.favoriteNotes().map { it.id })
    }
}
