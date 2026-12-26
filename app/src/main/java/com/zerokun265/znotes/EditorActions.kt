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
        NotebookDialogs.showRenameDialog(
            context,
            context.getString(R.string.add_page_outline_title, pageIdx + 1),
            context.getString(R.string.section_page_default, pageIdx + 1)
        ) { title ->
            val updated = currentDoc.copy(outlines = currentDoc.outlines + OutlineEntry(title, pageIdx, 0))
            onUpdateDoc(updated, null, true)
            Toast.makeText(context, context.getString(R.string.added_to_outline), Toast.LENGTH_SHORT).show()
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
        val currentStyle = if (hasCover) currentDoc.pages.first().coverStyle else CoverStyle.NONE

        CoverPickerDialog.show(
            context = context,
            title = context.getString(if (hasCover) R.string.change_remove_cover else R.string.add_cover),
            current = currentStyle,
            includeNone = hasCover
        ) { chosen ->
            when {
                chosen == CoverStyle.NONE && hasCover -> {
                    val remaining = if (currentDoc.pages.size > 1) {
                        currentDoc.pages.drop(1)
                    } else {
                        listOf(Page.fromTemplate(currentDoc.defaultTemplate))
                    }
                    onUpdateDoc(currentDoc.copy(cover = CoverStyle.NONE, pages = remaining), 0, false)
                }
                chosen != CoverStyle.NONE && hasCover -> {
                    val p0 = currentDoc.pages.first().copy(
                        isCover = true,
                        coverStyle = chosen,
                        paperColor = runCatching { ColorHex.parse(chosen.colorHex) }.getOrDefault(currentDoc.pages.first().paperColor)
                    )
                    val updated = currentDoc.copy(cover = chosen, pages = listOf(p0) + currentDoc.pages.drop(1))
                    onUpdateDoc(updated, 0, true)
                }
                chosen != CoverStyle.NONE && !hasCover -> {
                    val coverPage = Page.coverPage(currentDoc.defaultTemplate, chosen)
                    val updated = currentDoc.copy(cover = chosen, pages = listOf(coverPage) + currentDoc.pages)
                    onUpdateDoc(updated, 0, false)
                }
            }
        }
    }

    fun showBasicInfo(context: Context, title: String, doc: NotebookDoc) {
        val totalStrokes = doc.pages.sumOf { it.strokes.size }
        val totalObjects = doc.pages.sumOf { it.objects.size }
        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setMessage(
                context.getString(
                    R.string.basic_info_body,
                    LocalizedLabels.noteKind(context, doc.kind),
                    doc.pages.size,
                    totalStrokes,
                    totalObjects,
                    doc.audioClips.size,
                    doc.outlines.size,
                    context.getString(if (doc.lockPinHash != null) R.string.yes_label else R.string.no_label)
                )
            )
            .setPositiveButton(context.getString(R.string.ok), null)
            .show()
    }
}
