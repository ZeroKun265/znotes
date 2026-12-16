package org.opennote.app

import android.content.Context
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.opennote.core.NoteKind
import org.opennote.core.NotebookDoc
import org.opennote.core.OutlineEntry
import org.opennote.core.Page

/**
 * Handles multi-page management, bookmarks, outlines, template editing,
 * and basic info dialogs for [EditorActivity].
 */
object EditorActions {

    fun openPageManager(
        context: Context,
        ink: InkView,
        onUpdateDoc: (updated: NotebookDoc, scrollTo: Int?, preserveViewport: Boolean) -> Unit
    ) {
        val currentDoc = ink.getDocument()
        PageManagerSheet.show(
            context = context,
            doc = currentDoc,
            currentPageIndex = ink.currentPageIndex(),
            onJumpPage = { ink.scrollToPage(it) },
            onToggleBookmark = { idx ->
                val pages = currentDoc.pages.mapIndexed { i, p -> if (i == idx) p.copy(bookmarked = !p.bookmarked) else p }
                onUpdateDoc(currentDoc.copy(pages = pages), null, true)
            },
            onAddPage = {
                val newPage = Page.fromTemplate(currentDoc.defaultTemplate)
                val updated = currentDoc.copy(pages = currentDoc.pages + newPage)
                onUpdateDoc(updated, updated.pages.lastIndex, false)
            },
            onAddPageWithTemplate = {
                val tpl = currentDoc.defaultTemplate
                NotebookDialogs.showEditTemplate(context, tpl) { spec, _ ->
                    val newPage = Page.fromTemplate(spec)
                    val updated = currentDoc.copy(pages = currentDoc.pages + newPage)
                    onUpdateDoc(updated, updated.pages.lastIndex, false)
                }
            },
            onDuplicatePage = { idx ->
                val copyPage = currentDoc.pages[idx].copy()
                val mutable = currentDoc.pages.toMutableList()
                mutable.add(idx + 1, copyPage)
                onUpdateDoc(currentDoc.copy(pages = mutable), idx + 1, false)
            },
            onDeletePage = { idx ->
                if (currentDoc.pages.size > 1) {
                    val mutable = currentDoc.pages.toMutableList()
                    mutable.removeAt(idx)
                    onUpdateDoc(currentDoc.copy(pages = mutable), (idx - 1).coerceAtLeast(0), false)
                }
            },
            onAddOutline = { idx -> promptAddOutline(context, currentDoc, idx, onUpdateDoc) }
        )
    }

    fun promptAddOutline(
        context: Context,
        currentDoc: NotebookDoc,
        pageIdx: Int,
        onUpdateDoc: (updated: NotebookDoc, scrollTo: Int?, preserveViewport: Boolean) -> Unit
    ) {
        NotebookDialogs.showRenameDialog(context, "Add Page ${pageIdx + 1} to Outline", "Section p.${pageIdx + 1}") { title ->
            val updated = currentDoc.copy(outlines = currentDoc.outlines + OutlineEntry(title, pageIdx, 0))
            onUpdateDoc(updated, null, true)
            Toast.makeText(context, "Added to outline", Toast.LENGTH_SHORT).show()
        }
    }

    fun editTemplate(
        context: Context,
        ink: InkView,
        onUpdateDoc: (updated: NotebookDoc, scrollTo: Int?, preserveViewport: Boolean) -> Unit
    ) {
        val currentDoc = ink.getDocument()
        val curIdx = ink.currentPageIndex()
        val initial = currentDoc.pages.getOrElse(curIdx) { currentDoc.pages.first() }.templateSpec()
        NotebookDialogs.showEditTemplate(context, initial) { spec, allPages ->
            val applyAll = allPages || currentDoc.kind == NoteKind.WHITEBOARD
            val (nw, nh) = spec.dimensions()
            val pages = currentDoc.pages.mapIndexed { i, p ->
                if (applyAll || i == curIdx) {
                    val base = p.withTemplate(spec)
                    if (p.backgroundAsset == null) base.copy(width = nw, height = nh) else base
                } else p
            }
            val updated = currentDoc.copy(
                defaultTemplate = if (applyAll) spec else currentDoc.defaultTemplate,
                pages = pages
            )
            onUpdateDoc(updated, null, true)
        }
    }

    fun showBasicInfo(context: Context, title: String, doc: NotebookDoc) {
        val totalStrokes = doc.pages.sumOf { it.strokes.size }
        val totalObjects = doc.pages.sumOf { it.objects.size }
        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setMessage(
                "Type: ${doc.kind.name.lowercase().replaceFirstChar { it.uppercase() }}\n" +
                    "Pages: ${doc.pages.size}\n" +
                    "Strokes: $totalStrokes\n" +
                    "Embedded items: $totalObjects\n" +
                    "Audio clips: ${doc.audioClips.size}\n" +
                    "Outlines: ${doc.outlines.size}\n" +
                    "Locked: ${if (doc.lockPinHash != null) "Yes" else "No"}"
            )
            .setPositiveButton("OK", null)
            .show()
    }
}
