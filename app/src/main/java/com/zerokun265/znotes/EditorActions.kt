package com.zerokun265.znotes

import android.content.Context
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zerokun265.znotes.core.ColorHex
import com.zerokun265.znotes.core.CoverStyle
import com.zerokun265.znotes.core.NoteKind
import com.zerokun265.znotes.core.NotebookDoc
import com.zerokun265.znotes.core.OutlineEntry
import com.zerokun265.znotes.core.Page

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
            onJumpToStickyBookmark = { pIdx, obj ->
                ink.scrollToPoint(pIdx, obj.x + obj.effectiveWidth() * 0.5f, obj.y + obj.effectiveHeight() * 0.5f, selectObjectId = obj.id)
            },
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
                if ((applyAll && !p.isCover) || i == curIdx) {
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

    /** Allows adding a writable cover page, changing its style (preserving cover art/strokes), or removing it. */
    fun manageCover(
        context: Context,
        currentDoc: NotebookDoc,
        onUpdateDoc: (updated: NotebookDoc, scrollTo: Int?, preserveViewport: Boolean) -> Unit
    ) {
        if (currentDoc.kind != NoteKind.NOTEBOOK) return
        val hasCover = currentDoc.pages.firstOrNull()?.isCover == true
        val styles = CoverStyle.entries.filter { it != CoverStyle.NONE }

        fun pickStyle(title: String, onPicked: (CoverStyle) -> Unit) {
            MaterialAlertDialogBuilder(context)
                .setTitle(title)
                .setItems(styles.map { it.label }.toTypedArray()) { _, idx -> onPicked(styles[idx]) }
                .setNegativeButton("Cancel", null)
                .show()
        }

        if (!hasCover) {
            pickStyle("Add Cover Page") { chosen ->
                val coverPage = Page.coverPage(currentDoc.defaultTemplate, chosen)
                val updated = currentDoc.copy(cover = chosen, pages = listOf(coverPage) + currentDoc.pages)
                onUpdateDoc(updated, 0, false)
            }
            return
        }

        val options = arrayOf("Change Cover Style (Keep Drawings)", "Remove Cover Page")
        MaterialAlertDialogBuilder(context)
            .setTitle("Cover Page")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> pickStyle("Choose Cover Style") { chosen ->
                        val p0 = currentDoc.pages.first().copy(
                            isCover = true,
                            coverStyle = chosen,
                            paperColor = runCatching { ColorHex.parse(chosen.colorHex) }.getOrDefault(currentDoc.pages.first().paperColor)
                        )
                        val updated = currentDoc.copy(cover = chosen, pages = listOf(p0) + currentDoc.pages.drop(1))
                        onUpdateDoc(updated, 0, true)
                    }
                    1 -> MaterialAlertDialogBuilder(context)
                        .setTitle("Remove Cover Page?")
                        .setMessage("Remove the cover page from this notebook?")
                        .setPositiveButton("Remove") { _, _ ->
                            val remaining = if (currentDoc.pages.size > 1) {
                                currentDoc.pages.drop(1)
                            } else {
                                listOf(Page.fromTemplate(currentDoc.defaultTemplate))
                            }
                            onUpdateDoc(currentDoc.copy(cover = CoverStyle.NONE, pages = remaining), 0, false)
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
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
