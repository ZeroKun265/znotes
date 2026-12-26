package com.zerokun265.znotes

import android.content.Context
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.ColorHex
import com.zerokun265.znotes.core.Folder
import com.zerokun265.znotes.core.Library
import com.zerokun265.znotes.core.Note
import com.zerokun265.znotes.core.NoteKind
import com.zerokun265.znotes.core.NoteMerger
import com.zerokun265.znotes.core.TemplateSpec
import com.zerokun265.znotes.core.TrashRetention

/**
 * Executes batch selection operations: Delete, Duplicate, Move, Export (deferred stub
 * with recursive collection + ZIP planning comment), and Merge.
 */
object BatchActionHelper {

    fun deleteSelected(
        context: Context,
        library: Library,
        store: LibraryStore,
        selectedFolders: List<Folder>,
        selectedNotes: List<Note>,
        retention: TrashRetention,
        inTrash: Boolean,
        onDone: () -> Unit
    ) {
        val total = selectedFolders.size + selectedNotes.size
        if (total == 0) return
        val permanent = inTrash || retention == TrashRetention.INSTANT
        val title = context.getString(if (permanent) R.string.batch_delete_forever_title else R.string.batch_move_trash_title, total)
        val msg = context.getString(if (permanent) R.string.batch_delete_forever_msg else R.string.batch_move_trash_msg)
        NotebookDialogs.showDeleteConfirm(context, title, msg) {
            val removedIds = mutableListOf<String>()
            if (permanent) {
                selectedNotes.forEach { library.deleteNote(it.id); removedIds.add(it.id) }
                selectedFolders.forEach {
                    if (inTrash) removedIds.addAll(library.deleteFolderPermanently(it.id))
                    else library.deleteFolder(it.id)
                }
            } else {
                selectedNotes.forEach { library.trashNote(it.id) }
                selectedFolders.forEach { library.trashFolder(it.id) }
            }
            onDone()
            Thread {
                removedIds.forEach {
                    store.deleteNoteFile(it)
                    ThumbnailCache.invalidate(context, it)
                }
                store.save(library)
            }.start()
        }
    }

    fun restoreSelected(
        context: Context,
        library: Library,
        store: LibraryStore,
        selectedFolders: List<Folder>,
        selectedNotes: List<Note>,
        onDone: () -> Unit
    ) {
        val total = selectedFolders.size + selectedNotes.size
        if (total == 0) return
        selectedFolders.forEach { library.restoreFolder(it.id) }
        selectedNotes.forEach { library.restoreNote(it.id) }
        onDone()
        Toast.makeText(context, context.getString(R.string.restored_items_toast, total), Toast.LENGTH_SHORT).show()
        Thread { store.save(library) }.start()
    }

    fun tagSelected(
        context: Context,
        library: Library,
        store: LibraryStore,
        selectedNotes: List<Note>,
        onDone: () -> Unit
    ) {
        if (selectedNotes.isEmpty()) return
        TagDialogs.showAssignTagsDialog(context, library, selectedNotes) {
            onDone()
            Thread { store.save(library) }.start()
        }
    }

    fun duplicateSelected(
        context: Context,
        library: Library,
        store: LibraryStore,
        selectedFolders: List<Folder>,
        selectedNotes: List<Note>,
        onDone: () -> Unit
    ) {
        if (selectedFolders.isEmpty() && selectedNotes.isEmpty()) return
        Thread {
            val copies = mutableListOf<Pair<Note, Note>>() // original to copy
            val copySuffix = context.getString(R.string.copy_suffix)
            fun copyNote(orig: Note, targetFolderId: String?) {
                val dup = library.createNote(
                    title = "${orig.title}$copySuffix",
                    folderId = targetFolderId,
                    tagIds = orig.tagIds,
                    kind = orig.kind,
                    template = orig.template,
                    patternSpacing = orig.patternSpacing,
                    patternColor = orig.patternColor,
                    paperColor = orig.paperColor,
                    pageCount = orig.pageCount
                )
                copies.add(orig to dup)
            }

            fun copyFolderTree(src: Folder, targetParentId: String?, suffix: String) {
                val dupFolder = library.createFolder(
                    name = "${src.name}$suffix",
                    parentId = targetParentId,
                    color = src.color,
                    icon = src.icon,
                    tagIds = src.tagIds
                )
                library.notesIn(src.id).forEach { copyNote(it, dupFolder.id) }
                library.subFolders(src.id).forEach { copyFolderTree(it, dupFolder.id, "") }
            }

            selectedNotes.forEach { copyNote(it, it.folderId) }
            selectedFolders.forEach { copyFolderTree(it, it.parentId, copySuffix) }

            copies.forEach { (orig, dup) ->
                val spec = TemplateSpec(
                    template = orig.template,
                    spacing = orig.patternSpacing,
                    patternColor = runCatching { ColorHex.parse(orig.patternColor) }.getOrDefault(TemplateSpec.DEFAULT_PATTERN_COLOR),
                    paperColor = runCatching { ColorHex.parse(orig.paperColor) }.getOrDefault(TemplateSpec.DEFAULT_PAPER_COLOR)
                )
                var doc = store.loadDoc(orig.id, orig.kind, spec)
                val sidecarPath = doc.pages.firstNotNullOfOrNull { it.pdfAssetPath }?.takeIf { it.startsWith(LibraryStore.PDF_SIDECAR_PREFIX) }
                if (sidecarPath != null) {
                    val srcPdf = store.pdfSidecarFile(sidecarPath.removePrefix(LibraryStore.PDF_SIDECAR_PREFIX))
                    if (srcPdf.exists()) {
                        val dstName = "${dup.id}.pdf"
                        val dstPdf = store.pdfSidecarFile(dstName)
                        runCatching { srcPdf.copyTo(dstPdf, overwrite = true) }
                        val newPath = "${LibraryStore.PDF_SIDECAR_PREFIX}$dstName"
                        doc = doc.copy(pages = doc.pages.map { if (it.pdfAssetPath == sidecarPath) it.copy(pdfAssetPath = newPath) else it })
                    }
                }
                store.saveDoc(dup.id, doc)
                ThumbnailCache.renderAndSave(context, dup.id, doc)
            }
            store.save(library)
            (context as? android.app.Activity)?.runOnUiThread { onDone() }
        }.start()
    }

    fun moveSelected(
        context: Context,
        library: Library,
        store: LibraryStore,
        settings: AppSettings,
        currentFolderId: String?,
        selectedFolders: List<Folder>,
        selectedNotes: List<Note>,
        onDone: () -> Unit
    ) {
        val excluded = selectedFolders.map { it.id }.toSet()
        val total = selectedFolders.size + selectedNotes.size
        NoteBrowserPickerDialog.showFolderPicker(
            context = context,
            library = library,
            settings = settings,
            title = context.getString(R.string.move_items_title, total),
            initialFolderId = currentFolderId,
            excludedFolderIds = excluded
        ) { targetId ->
            selectedNotes.forEach { library.moveNote(it.id, targetId) }
            selectedFolders.forEach { runCatching { library.moveFolder(it.id, targetId) } }
            onDone()
            Thread { store.save(library) }.start()
        }
    }

    fun exportSelected(
        context: Context,
        library: Library,
        selectedFolders: List<Folder>,
        selectedNotes: List<Note>,
        onPickSingle: (Note, BatchExportFormat) -> Unit,
        onPickZip: (List<Note>, BatchExportFormat) -> Unit
    ) {
        val allNotes = LinkedHashMap<String, Note>()
        selectedNotes.forEach { allNotes[it.id] = it }
        selectedFolders.forEach { folder ->
            library.notesInRecursive(folder.id).forEach { allNotes[it.id] = it }
        }
        val list = allNotes.values.toList()
        if (list.isEmpty()) {
            Toast.makeText(context, context.getString(R.string.no_notes_to_export), Toast.LENGTH_SHORT).show()
            return
        }
        val formats = listOf(BatchExportFormat.PDF, BatchExportFormat.SVG, BatchExportFormat.ONOTE)
        if (list.size == 1) {
            val single = list.first()
            MaterialAlertDialogBuilder(context)
                .setTitle(context.getString(R.string.export_single_title, single.title))
                .setItems(
                    arrayOf(
                        context.getString(R.string.es_export_pdf),
                        context.getString(R.string.es_export_notebook_svg),
                        context.getString(R.string.es_export_onote)
                    )
                ) { _, which ->
                    onPickSingle(single, formats[which])
                }
                .setNegativeButton(context.getString(R.string.cancel), null)
                .show()
        } else {
            MaterialAlertDialogBuilder(context)
                .setTitle(context.getString(R.string.export_multi_zip_title, list.size))
                .setItems(arrayOf("ZIP (PDF)", "ZIP (SVG)", "ZIP (.onote)")) { _, which ->
                    onPickZip(list, formats[which])
                }
                .setNegativeButton(context.getString(R.string.cancel), null)
                .show()
        }
    }

    fun mergeSelected(
        activity: HomeActivity,
        library: Library,
        store: LibraryStore,
        settings: AppSettings,
        selectedNotes: List<Note>,
        currentFolderId: String?,
        onDone: () -> Unit
    ) {
        if (selectedNotes.size < 2) {
            Toast.makeText(activity, activity.getString(R.string.select_two_to_merge), Toast.LENGTH_SHORT).show()
            return
        }
        if (selectedNotes.any { it.kind == NoteKind.WHITEBOARD }) {
            Toast.makeText(activity, activity.getString(R.string.whiteboards_cannot_merge), Toast.LENGTH_SHORT).show()
            return
        }
        MergeNotesDialog.show(activity, selectedNotes, library, settings, currentFolderId) { ordered, title, targetFolderId ->
            Thread {
                val docs = ordered.map { n ->
                    val spec = TemplateSpec(
                        template = n.template,
                        spacing = n.patternSpacing,
                        patternColor = runCatching { ColorHex.parse(n.patternColor) }.getOrDefault(TemplateSpec.DEFAULT_PATTERN_COLOR),
                        paperColor = runCatching { ColorHex.parse(n.paperColor) }.getOrDefault(TemplateSpec.DEFAULT_PAPER_COLOR)
                    )
                    store.loadDoc(n.id, n.kind, spec)
                }
                val mergedDoc = NoteMerger.merge(docs)
                val t = mergedDoc.defaultTemplate
                val newNote = library.createNote(
                    title = title,
                    folderId = targetFolderId,
                    kind = NoteKind.NOTEBOOK,
                    template = t.template,
                    patternSpacing = t.spacing,
                    patternColor = ColorHex.format(t.patternColor),
                    paperColor = ColorHex.format(t.paperColor),
                    pageCount = mergedDoc.pages.size
                )
                store.saveDoc(newNote.id, mergedDoc)
                ThumbnailCache.renderAndSave(activity, newNote.id, mergedDoc)
                store.save(library)
                activity.runOnUiThread {
                    Toast.makeText(activity, activity.getString(R.string.merged_into_toast, title), Toast.LENGTH_SHORT).show()
                    onDone()
                }
            }.start()
        }
    }
}
