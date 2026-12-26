package com.zerokun265.znotes

import android.net.Uri
import android.view.View
import android.widget.PopupMenu
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zerokun265.znotes.core.AppSettings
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
                NewAction.IMPORT_IMAGE -> onImport(ImportType.IMAGE, arrayOf("image/*"))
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
        settings: AppSettings,
        folder: Folder,
        anchor: View,
        retention: TrashRetention,
        onChanged: () -> Unit
    ) {
        val menu = PopupMenu(activity, anchor)
        if (folder.deletedAt != null) {
            menu.menu.add(0, 10, 0, activity.getString(R.string.action_restore))
            menu.menu.add(0, 11, 1, activity.getString(R.string.action_delete_forever))
            menu.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    10 -> { library.restoreFolder(folder.id); onChanged(); Thread { store.save(library) }.start() }
                    11 -> NotebookDialogs.showDeleteConfirm(activity, activity.getString(R.string.delete_forever_title), activity.getString(R.string.delete_folder_forever_msg)) {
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

        menu.menu.add(0, 1, 0, activity.getString(R.string.action_edit_folder))
        menu.menu.add(0, 2, 1, activity.getString(R.string.action_move))
        menu.menu.add(0, 3, 2, activity.getString(R.string.action_delete))
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> NotebookDialogs.showFolderDialog(activity, folder) { name, color ->
                    library.updateFolder(folder.id, name, color)
                    onChanged()
                    Thread { store.save(library) }.start()
                }
                2 -> NoteBrowserPickerDialog.showFolderPicker(
                    context = activity,
                    library = library,
                    settings = settings,
                    title = activity.getString(R.string.move_folder),
                    initialFolderId = folder.parentId,
                    excludedFolderIds = setOf(folder.id)
                ) { target ->
                    runCatching { library.moveFolder(folder.id, target) }
                    onChanged()
                    Thread { store.save(library) }.start()
                }
                3 -> {
                    val instant = retention == TrashRetention.INSTANT
                    val msg = activity.getString(if (instant) R.string.delete_folder_instant_msg else R.string.move_folder_trash_msg)
                    NotebookDialogs.showDeleteConfirm(activity, activity.getString(if (instant) R.string.delete_folder_title else R.string.move_folder_trash_title), msg) {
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
        settings: AppSettings,
        note: Note,
        anchor: View,
        retention: TrashRetention,
        onChanged: () -> Unit
    ) {
        val menu = PopupMenu(activity, anchor)
        if (note.deletedAt != null) {
            menu.menu.add(0, 10, 0, activity.getString(R.string.action_restore))
            menu.menu.add(0, 11, 1, activity.getString(R.string.action_delete_forever))
            menu.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    10 -> { library.restoreNote(note.id); onChanged(); Thread { store.save(library) }.start() }
                    11 -> NotebookDialogs.showDeleteConfirm(activity, activity.getString(R.string.delete_note_forever_title, note.title), activity.getString(R.string.cannot_be_undone)) {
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

        menu.menu.add(0, 5, 0, activity.getString(if (note.favorite) R.string.remove_from_favorites else R.string.add_to_favorites))
        menu.menu.add(0, 1, 1, activity.getString(R.string.rename))
        if (note.kind == NoteKind.NOTEBOOK) {
            menu.menu.add(0, 6, 2, activity.getString(if (note.cover == CoverStyle.NONE) R.string.add_cover else R.string.change_remove_cover))
        }
        menu.menu.add(0, 4, 3, activity.getString(R.string.tags))
        menu.menu.add(0, 2, 4, activity.getString(R.string.move_to_folder))
        menu.menu.add(0, 3, 5, activity.getString(R.string.action_delete))
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                5 -> {
                    library.setNoteFavorite(note.id, !note.favorite)
                    onChanged()
                    Thread { store.save(library) }.start()
                }
                1 -> NotebookDialogs.showRenameDialog(activity, activity.getString(R.string.rename), note.title) { name ->
                    library.renameNote(note.id, name)
                    onChanged()
                    Thread { store.save(library) }.start()
                }
                6 -> showCoverPickerForNote(activity, library, store, note, onChanged)
                4 -> TagDialogs.showAssignTagsDialog(activity, library, listOf(note)) {
                    onChanged()
                    Thread { store.save(library) }.start()
                }
                2 -> NoteBrowserPickerDialog.showFolderPicker(
                    context = activity,
                    library = library,
                    settings = settings,
                    title = activity.getString(R.string.move_to_folder),
                    initialFolderId = note.folderId
                ) { target ->
                    library.moveNote(note.id, target)
                    onChanged()
                    Thread { store.save(library) }.start()
                }
                3 -> {
                    val instant = retention == TrashRetention.INSTANT
                    val msg = activity.getString(if (instant) R.string.delete_note_instant_msg else R.string.move_note_trash_msg)
                    val title = if (instant) activity.getString(R.string.delete_note_title, note.title) else activity.getString(R.string.move_to_trash_title)
                    NotebookDialogs.showDeleteConfirm(activity, title, msg) {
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
        CoverPickerDialog.show(
            context = activity,
            title = activity.getString(R.string.notebook_cover_title),
            current = note.cover,
            includeNone = true
        ) { chosen, customCoverId ->
            Thread {
                val doc = store.loadDoc(note.id, note.kind)
                val updatedDoc = CustomMediaStore.applyCoverToDoc(activity, doc, chosen, customCoverId)
                store.saveDoc(note.id, updatedDoc)
                ThumbnailCache.invalidate(activity, note.id)
                ThumbnailCache.renderAndSave(activity, note.id, updatedDoc)
                activity.runOnUiThread {
                    library.setNoteCover(note.id, updatedDoc.cover)
                    library.updateNoteMeta(note.id, updatedDoc.pages.size)
                    onChanged()
                    Thread { store.save(library) }.start()
                }
            }.start()
        }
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
        val progress = ui.showProgressDialog(activity.getString(R.string.importing_type, LocalizedLabels.importType(activity, type)))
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
                    LibraryStore.putPendingOpenDoc(note.id, imported.doc)
                    Thread {
                        // Tiny JSON write (~10 KB, < 5ms) so library & note exist immediately
                        store.saveDoc(note.id, imported.doc)
                        store.save(library)
                        activity.runOnUiThread { onImported(note) }

                        // Thumbnail + PDF outline + searchable PDF text extraction run quietly in the background
                        ThumbnailCache.renderAndSave(activity, note.id, imported.doc)
                        val pdfFile = imported.sidecarPdfFile
                        if (pdfFile != null && pdfFile.exists() && pdfFile.length() <= 120L * 1024L * 1024L) {
                            val pdfBytes = runCatching { pdfFile.readBytes() }.getOrNull()
                            if (pdfBytes != null) {
                                val outlines = runCatching {
                                    com.zerokun265.znotes.core.PdfOutlineExtractor.extractOutlines(pdfBytes)
                                        .filter { it.pageIndex in imported.doc.pages.indices }
                                }.getOrDefault(emptyList())
                                val pageTexts = runCatching {
                                    com.zerokun265.znotes.core.PdfTextExtractor.extractPageTexts(pdfBytes)
                                }.getOrDefault(emptyList())
                                val hasText = pageTexts.any { it.isNotBlank() }
                                if (outlines.isNotEmpty() || hasText) {
                                    val latest = store.loadDoc(note.id, imported.doc.kind)
                                    val updatedPages = if (hasText) {
                                        latest.pages.mapIndexed { idx, p ->
                                            val pdfIdx = p.pdfPageIndex ?: idx
                                            val txt = pageTexts.getOrNull(pdfIdx).orEmpty()
                                            if (txt.isNotBlank() && p.extractedText.isBlank()) p.copy(extractedText = txt) else p
                                        }
                                    } else latest.pages
                                    val nextOutlines = if (outlines.isNotEmpty() && latest.outlines.isEmpty()) outlines else latest.outlines
                                    store.saveDoc(note.id, latest.copy(outlines = nextOutlines, pages = updatedPages))
                                }
                            }
                        }
                    }.start()
                }.onFailure { err ->
                    MaterialAlertDialogBuilder(activity)
                        .setTitle(activity.getString(R.string.import_failed))
                        .setMessage(err.message ?: activity.getString(R.string.could_not_read_file))
                        .setPositiveButton(activity.getString(R.string.ok), null)
                        .show()
                }
            }
        }.start()
    }
}
