package com.zerokun265.znotes.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncEngineCoreTest {

    private fun meta(path: String, hash: String, mod: Long = 1000L, size: Long = 100L) =
        SyncFileMeta(path, hash, mod, size)

    @Test
    fun syncPlannerThreeWayDiffHandlesAllCases() {
        val base = mapOf(
            "notes/same.onote" to meta("notes/same.onote", "h1"),
            "notes/edit_local.onote" to meta("notes/edit_local.onote", "h2"),
            "notes/edit_remote.onote" to meta("notes/edit_remote.onote", "h3"),
            "notes/del_local.onote" to meta("notes/del_local.onote", "h4"),
            "notes/del_remote.onote" to meta("notes/del_remote.onote", "h5"),
            "notes/conflict.onote" to meta("notes/conflict.onote", "h6")
        )
        val local = mapOf(
            "notes/same.onote" to meta("notes/same.onote", "h1"),
            "notes/edit_local.onote" to meta("notes/edit_local.onote", "h2_new", 2000L),
            "notes/edit_remote.onote" to meta("notes/edit_remote.onote", "h3"),
            "notes/del_remote.onote" to meta("notes/del_remote.onote", "h5"),
            "notes/conflict.onote" to meta("notes/conflict.onote", "h6_local", 3000L),
            "notes/new_local.onote" to meta("notes/new_local.onote", "h7", 2500L)
        )
        val remote = mapOf(
            "notes/same.onote" to meta("notes/same.onote", "h1"),
            "notes/edit_local.onote" to meta("notes/edit_local.onote", "h2"),
            "notes/edit_remote.onote" to meta("notes/edit_remote.onote", "h3_new", 2200L),
            "notes/del_local.onote" to meta("notes/del_local.onote", "h4"),
            "notes/conflict.onote" to meta("notes/conflict.onote", "h6_remote", 4000L),
            "notes/new_remote.onote" to meta("notes/new_remote.onote", "h8", 2600L)
        )

        val actions = SyncPlanner.plan(local, remote, base, SyncConflictPolicy.KEEP_BOTH)
            .associate { it.path to it.kind }

        assertEquals(SyncActionKind.NOOP, actions["notes/same.onote"])
        assertEquals(SyncActionKind.UPLOAD, actions["notes/edit_local.onote"])
        assertEquals(SyncActionKind.DOWNLOAD, actions["notes/edit_remote.onote"])
        assertEquals(SyncActionKind.DELETE_REMOTE, actions["notes/del_local.onote"])
        assertEquals(SyncActionKind.DELETE_LOCAL, actions["notes/del_remote.onote"])
        assertEquals(SyncActionKind.CONFLICT_DUPLICATE, actions["notes/conflict.onote"])
        assertEquals(SyncActionKind.UPLOAD, actions["notes/new_local.onote"])
        assertEquals(SyncActionKind.DOWNLOAD, actions["notes/new_remote.onote"])

        val newest = SyncPlanner.plan(local, remote, base, SyncConflictPolicy.NEWEST_WINS)
            .associate { it.path to it.kind }
        assertEquals(SyncActionKind.DOWNLOAD, newest["notes/conflict.onote"])

        val localWins = SyncPlanner.plan(local, remote, base, SyncConflictPolicy.LOCAL_WINS)
            .associate { it.path to it.kind }
        assertEquals(SyncActionKind.UPLOAD, localWins["notes/conflict.onote"])
    }

    @Test
    fun libraryMergerCombinesConcurrentAdditionsAndPropagatesDeletes() {
        val base = Library(
            folders = listOf(Folder("f1", "Uni", modified = 100L)),
            notes = listOf(
                Note("n1", "Shared", folderId = "f1", modified = 100L),
                Note("n_del", "ToDelete", modified = 100L)
            ),
            tags = listOf(Tag("t1", "Exam"))
        )
        val local = Library(
            folders = listOf(Folder("f1", "University", modified = 300L)),
            notes = listOf(
                Note("n1", "Shared", folderId = "f1", modified = 100L),
                Note("n_local", "Phone Note", folderId = "f1", modified = 200L)
                // n_del removed locally
            ),
            tags = listOf(Tag("t1", "Exam"), Tag("t_local", "Physics"))
        )
        val remote = Library(
            folders = listOf(Folder("f1", "Uni", modified = 100L), Folder("f2", "D&D", modified = 250L)),
            notes = listOf(
                Note("n1", "Shared Updated", folderId = "f1", modified = 280L),
                Note("n_del", "ToDelete", modified = 100L),
                Note("n_remote", "Tablet Note", folderId = "f2", modified = 260L)
            ),
            tags = listOf(Tag("t1", "Exam"), Tag("t_remote", "RPG"))
        )

        val merged = LibraryMerger.merge(local, remote, base)
        assertEquals(2, merged.folders.size)
        assertEquals("University", merged.folder("f1")?.name)
        assertEquals("D&D", merged.folder("f2")?.name)

        assertEquals(3, merged.notes.size)
        assertNull(merged.note("n_del"))
        assertEquals("Shared Updated", merged.note("n1")?.title)
        assertEquals("Phone Note", merged.note("n_local")?.title)
        assertEquals("Tablet Note", merged.note("n_remote")?.title)
        assertEquals(3, merged.tags.size)
    }

    @Test
    fun libraryMergerHealsCyclesAndMissingParents() {
        val local = Library(
            folders = listOf(
                Folder("a", "A", parentId = "b", modified = 200L),
                Folder("b", "B", parentId = "a", modified = 100L)
            ),
            notes = listOf(Note("n1", "Orphan", folderId = "missing_folder"))
        )
        val merged = LibraryMerger.merge(local, Library(), null)
        assertTrue(merged.folders.all { it.parentId == null })
        assertNull(merged.note("n1")?.folderId)
    }

    @Test
    fun settingsSyncHelperIsolatesDeviceSpecificFields() {
        val local = AppSettings(
            customStylusKeyCode = 308,
            openTabNoteIds = listOf("n1"),
            syncProvider = SyncProviderType.WEBDAV,
            syncWebDavUrl = "https://cloud.example.com",
            syncWebDavUsername = "alice",
            palettes = DefaultPalettes.ALL_BUILT_IN
        )
        val portable = SettingsSyncHelper.toPortableSettings(local)
        assertEquals(0, portable.customStylusKeyCode)
        assertTrue(portable.openTabNoteIds.isEmpty())
        assertEquals(SyncProviderType.NONE, portable.syncProvider)
        assertEquals("", portable.syncWebDavUrl)

        val remote = portable.copy(colorTheme = ColorTheme.EMERALD, rulerMetric = false)
        val applied = SettingsSyncHelper.applyPortableOntoLocal(local, remote)
        assertEquals(ColorTheme.EMERALD, applied.colorTheme)
        assertEquals(false, applied.rulerMetric)
        assertEquals(308, applied.customStylusKeyCode)
        assertEquals(listOf("n1"), applied.openTabNoteIds)
        assertEquals(SyncProviderType.WEBDAV, applied.syncProvider)
        assertEquals("https://cloud.example.com", applied.syncWebDavUrl)
    }

    @Test
    fun syncUrlHelperNormalizesNextcloudAndGenericWebDav() {
        assertEquals(
            "https://cloud.example.com/remote.php/dav/files/alice/ZNotes/",
            SyncUrlHelper.buildWebDavBaseUrl("cloud.example.com", "alice", "ZNotes")
        )
        assertEquals(
            "https://cloud.example.com/remote.php/dav/files/alice/My%20Notes/",
            SyncUrlHelper.buildWebDavBaseUrl("https://cloud.example.com/remote.php/dav/files/alice/", "alice", "My Notes")
        )
        assertEquals(
            "https://dav.myhost.org/webdav/ZNotes/",
            SyncUrlHelper.buildWebDavBaseUrl("https://dav.myhost.org/webdav", "bob", "ZNotes")
        )
        assertEquals(
            "https://dav.myhost.org/webdav/ZNotes/notes/abc.onote",
            SyncUrlHelper.resolveChildUrl("https://dav.myhost.org/webdav/ZNotes/", "notes/abc.onote")
        )
    }
}
