package com.zerokun265.znotes

import android.net.Uri
import android.view.View
import android.widget.PopupMenu
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zerokun265.znotes.core.CoverStyle
import com.zerokun265.znotes.core.Folder
import com.zerokun265.znotes.core.Library
import com.zerokun265.znotes.core.Note
import com.zerokun265.znotes.core.NoteKind
import com.zerokun265.znotes.core.Page
import com.zerokun265.znotes.core.TrashRetention

/**
 * Create-menu dispatch and context-menu actions (edit, rename, move, delete)
 * for folders and notes on [HomeActivity].
 */
object HomeItemActions {

    fun showCreateMenu(
        activity: HomeActivity,
        onQuickNote: () -> Unit,
        onNewNotebook: (NoteKind) -> Unit,
        onNewFolder: () -> Unit,
        onImport: (ImportType, Array<String>) -> Unit
    ) {
        NewMenuBottomSheet.show(activity) { action ->
            when (action) {
                NewAction.QUICK_NOTE -> onQuickNote()
                NewAction.NEW_NOTEBOOK -> onNewNotebook(NoteKind.NOTEBOOK)
                NewAction.NEW_WHITEBOARD -> onNewNotebook(NoteKind.WHITEBOARD)
                NewAction.NEW_FOLDER -> onNewFolder()
                NewAction.IMPORT_PDF -> onImport(ImportType.PDF, arrayOf("application/pdf"))
                NewAction.IMPORT_EDITABLE_PDF -> onImport(ImportType.EDITABLE_PDF, arrayOf("application/pdf"))
                NewAction.IMPORT_IMAGE -> onImport(ImportType.IMAGE, arrayOf("image/*"))
                NewAction.IMPORT_PPT -> onImport(
                    ImportType.PPT,
                    arrayOf(
                        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                        "application/vnd.ms-powerpoint",
                        "*/*"
                    )
                )
                NewAction.IMPORT_WORD -> onImport(
                    ImportType.WORD,
                    arrayOf(
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        "application/msword",
                        "*/*"
                    )
                )
                NewAction.IMPORT_EPUB -> onImport(
                    ImportType.EPUB,
                    arrayOf("application/epub+zip", "application/octet-stream", "*/*")
                )
                NewAction.IMPORT_SVG -> onImport(
                    ImportType.SVG,
                    arrayOf("image/svg+xml", "text/xml", "*/*")
                )
                NewAction.IMPORT_FREENOTES -> onImport(
                    ImportType.FREENOTES,
                    arrayOf("application/zip", "application/octet-stream", "image/svg+xml", "application/pdf", "*/*")
                )
            }
        }
    }

    fun showFolderMenu(
        activity: HomeActivity,
        library: Library,
        store: LibraryStore,
        folder: Folder,
        anchor: View,
        retention: TrashRetention,
        onChanged: () -> Unit
    ) {
        val menu = PopupMenu(activity, anchor)
        if (folder.deletedAt != null) {
            menu.menu.add(0, 10, 0, "Restore")
            menu.menu.add(0, 11, 1, "Delete forever")
            menu.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    10 -> { library.restoreFolder(folder.id); onChanged(); Thread { store.save(library) }.start() }
                    11 -> NotebookDialogs.showDeleteConfirm(activity, "Delete forever?", "Folder and all its contents will be permanently lost.") {
                        val ids = library.deleteFolderPermanently(folder.id)
                        onChanged()
                        Thread {
                            ids.forEach { store.deleteNoteFile(it); ThumbnailCache.invalidate(activity, it) }
                            store.save(library)
                        }.start()
                    }
                }
                true
            }
            menu.show()
            return
        }

        menu.menu.add(0, 1, 0, "Edit folder")
        menu.menu.add(0, 2, 1, "Move")
        menu.menu.add(0, 3, 2, "Delete")
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> NotebookDialogs.showFolderDialog(activity, folder) { name, color ->
                    library.updateFolder(folder.id, name, color)
                    onChanged()
                    Thread { store.save(library) }.start()
                }
                2 -> NotebookDialogs.showMoveDialog(
                    activity,
                    "Move folder",
                    library.validMoveTargets(setOf(folder.id))
                ) { target ->
                    runCatching { library.moveFolder(folder.id, target) }
                    onChanged()
                    Thread { store.save(library) }.start()
                }
                3 -> {
                    val instant = retention == TrashRetention.INSTANT
                    val msg = if (instant) "Subfolders are removed; notes inside move to All Notes."
                    else "Folder and its notes will be moved to Trash."
                    NotebookDialogs.showDeleteConfirm(activity, if (instant) "Delete folder?" else "Move folder to Trash?", msg) {
                        if (instant) library.deleteFolder(folder.id) else library.trashFolder(folder.id)
                        pruneTrashedFromTabs(activity, library)
                        onChanged()
                        Thread { store.save(library) }.start()
                    }
                }
            }
            true
        }
        menu.show()
    }

    fun showNoteMenu(
        activity: HomeActivity,
        library: Library,
        store: LibraryStore,
        note: Note,
        anchor: View,
        retention: TrashRetention,
        onChanged: () -> Unit
    ) {
        val menu = PopupMenu(activity, anchor)
        if (note.deletedAt != null) {
            menu.menu.add(0, 10, 0, "Restore")
            menu.menu.add(0, 11, 1, "Delete forever")
            menu.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    10 -> { library.restoreNote(note.id); onChanged(); Thread { store.save(library) }.start() }
                    11 -> NotebookDialogs.showDeleteConfirm(activity, "Delete \"${note.title}\" forever?", "This cannot be undone.") {
                        library.deleteNote(note.id)
                        onChanged()
                        Thread { store.deleteNoteFile(note.id); ThumbnailCache.invalidate(activity, note.id); store.save(library) }.start()
                    }
                }
                true
            }
            menu.show()
            return
        }

        menu.menu.add(0, 5, 0, if (note.favorite) "Remove from Favorites" else "Add to Favorites")
        menu.menu.add(0, 1, 1, "Rename")
        if (note.kind == NoteKind.NOTEBOOK) {
            menu.menu.add(0, 6, 2, if (note.cover == CoverStyle.NONE) "Add Cover" else "Change / Remove Cover")
        }
        menu.menu.add(0, 4, 3, "Tags")
        menu.menu.add(0, 2, 4, "Move to folder")
        menu.menu.add(0, 3, 5, "Delete")
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                5 -> {
                    library.setNoteFavorite(note.id, !note.favorite)
                    onChanged()
                    Thread { store.save(library) }.start()
                }
                1 -> NotebookDialogs.showRenameDialog(activity, "Rename", note.title) { name ->
                    library.renameNote(note.id, name)
                    onChanged()
                    Thread { store.save(library) }.start()
                }
                6 -> showCoverPickerForNote(activity, library, store, note, onChanged)
                4 -> TagDialogs.showAssignTagsDialog(activity, library, listOf(note)) {
                    onChanged()
                    Thread { store.save(library) }.start()
                }
                2 -> NotebookDialogs.showMoveDialog(activity, "Move to folder", library.validMoveTargets(emptySet())) { target ->
                    library.moveNote(note.id, target)
                    onChanged()
                    Thread { store.save(library) }.start()
                }
                3 -> {
                    val instant = retention == TrashRetention.INSTANT
                    val msg = if (instant) "This note will be permanently deleted." else "This note will be moved to Trash."
                    NotebookDialogs.showDeleteConfirm(activity, if (instant) "Delete \"${note.title}\"?" else "Move to Trash?", msg) {
                        if (instant) {
                            library.deleteNote(note.id)
                            pruneTrashedFromTabs(activity, library)
                            onChanged()
                            Thread { store.deleteNoteFile(note.id); ThumbnailCache.invalidate(activity, note.id); store.save(library) }.start()
                        } else {
                            library.trashNote(note.id)
                            pruneTrashedFromTabs(activity, library)
                            onChanged()
                            Thread { store.save(library) }.start()
                        }
                    }
                }
            }
            true
        }
        menu.show()
    }

    private fun showCoverPickerForNote(
        activity: HomeActivity,
        library: Library,
        store: LibraryStore,
        note: Note,
        onChanged: () -> Unit
    ) {
        val styles = CoverStyle.entries
        val labels = styles.map { if (it == CoverStyle.NONE) "No Cover (Remove)" else it.label }.toTypedArray()
        val checked = styles.indexOf(note.cover).coerceAtLeast(0)
        MaterialAlertDialogBuilder(activity)
            .setTitle("Notebook Cover")
            .setSingleChoiceItems(labels, checked) { d, idx ->
                d.dismiss()
                val chosen = styles[idx]
                Thread {
                    val doc = store.loadDoc(note.id, note.kind)
                    val curPages = doc.pages.toMutableList()
                    val hasCover = curPages.firstOrNull()?.isCover == true
                    val nextPages = when {
                        chosen == CoverStyle.NONE && hasCover -> {
                            curPages.removeAt(0)
                            if (curPages.isEmpty()) curPages.add(Page.fromTemplate(doc.defaultTemplate))
                            curPages
                        }
                        chosen != CoverStyle.NONE && hasCover -> {
                            val existing = curPages[0]
                            val bgColor = runCatching { com.zerokun265.znotes.core.ColorHex.parse(chosen.colorHex) }.getOrDefault(existing.paperColor)
                            curPages[0] = existing.copy(coverStyle = chosen, paperColor = bgColor)
                            curPages
                        }
                        chosen != CoverStyle.NONE && !hasCover -> {
                            curPages.add(0, Page.coverPage(doc.defaultTemplate, chosen))
                            curPages
                        }
                        else -> curPages
                    }
                    val updatedDoc = doc.copy(cover = chosen, pages = nextPages)
                    store.saveDoc(note.id, updatedDoc)
                    ThumbnailCache.invalidate(activity, note.id)
                    ThumbnailCache.renderAndSave(activity, note.id, updatedDoc)
                    activity.runOnUiThread {
                        library.setNoteCover(note.id, chosen)
                        library.updateNoteMeta(note.id, updatedDoc.pages.size)
                        onChanged()
                        Thread { store.save(library) }.start()
                    }
                }.start()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Removes any trashed or permanently deleted note IDs from open editor tabs. */
    fun pruneTrashedFromTabs(activity: android.content.Context, library: Library) {
        val settingsStore = SettingsStore(activity)
        val cur = settingsStore.load()
        val filtered = cur.openTabNoteIds.filter { id ->
            val n = library.note(id)
            n != null && n.deletedAt == null
        }
        if (filtered != cur.openTabNoteIds) {
            Thread { settingsStore.save(cur.copy(openTabNoteIds = filtered)) }.start()
        }
    }

    fun runImport(
        activity: HomeActivity,
        ui: HomeLayoutHelper,
        library: Library,
        store: LibraryStore,
        uri: Uri,
        type: ImportType,
        folderId: String?,
        onProgressDialog: (AlertDialog?) -> Unit,
        onImported: (Note) -> Unit
    ) {
        val progress = ui.showProgressDialog("Importing ${type.name.lowercase()}...")
        onProgressDialog(progress)
        Thread {
            val result = runCatching { DocumentImporter.importUri(activity, uri, type) }
            activity.runOnUiThread {
                progress.dismiss()
                onProgressDialog(null)
                result.onSuccess { imported ->
                    val note = library.createNote(
                        title = imported.title,
                        folderId = folderId,
                        kind = imported.doc.kind,
                        pageCount = imported.doc.pages.size
                    )
                    Thread {
                        store.saveDoc(note.id, imported.doc)
                        ThumbnailCache.renderAndSave(activity, note.id, imported.doc)
                        store.save(library)
                        activity.runOnUiThread { onImported(note) }
                    }.start()
                }.onFailure { err ->
                    MaterialAlertDialogBuilder(activity)
                        .setTitle("Import failed")
                        .setMessage(err.message ?: "Could not read selected file.")
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }.start()
    }
}
