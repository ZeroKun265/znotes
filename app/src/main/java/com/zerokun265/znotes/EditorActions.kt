package com.zerokun265.znotes

import android.content.Context
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zerokun265.znotes.core.ColorHex
import com.zerokun265.znotes.core.CoverStyle
import com.zerokun265.znotes.core.NoteKind
import com.zerokun265.znotes.core.NotebookDoc
import com.zerokun265.znotes.core.OutlineEditor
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
                val assets = currentDoc.assets.toMutableMap()
                val bgAsset = CustomMediaStore.embedTemplateAsset(context, currentDoc.defaultTemplate, assets)
                val newPage = Page.fromTemplate(currentDoc.defaultTemplate, backgroundAsset = bgAsset)
                val updated = currentDoc.copy(pages = currentDoc.pages + newPage, assets = assets)
                onUpdateDoc(updated, updated.pages.lastIndex, false)
            },
            onAddPageWithTemplate = {
                val tpl = currentDoc.defaultTemplate
                NotebookDialogs.showEditTemplate(context, tpl) { spec, _ ->
                    val assets = currentDoc.assets.toMutableMap()
                    val bgAsset = CustomMediaStore.embedTemplateAsset(context, spec, assets)
                    val newPage = Page.fromTemplate(spec, backgroundAsset = bgAsset)
                    val updated = currentDoc.copy(pages = currentDoc.pages + newPage, assets = assets)
                    onUpdateDoc(updated, updated.pages.lastIndex, false)
                }
            },
            onDuplicatePage = { idx ->
                val copyPage = currentDoc.pages[idx].copy(isCover = false)
                val mutable = currentDoc.pages.toMutableList()
                mutable.add(idx + 1, copyPage)
                val shiftedOutlines = OutlineEditor.onPageInserted(currentDoc.outlines, idx + 1)
                onUpdateDoc(currentDoc.copy(pages = mutable, outlines = shiftedOutlines), idx + 1, false)
            },
            onDeletePage = { idx ->
                if (currentDoc.pages.size > 1) {
                    val mutable = currentDoc.pages.toMutableList()
                    mutable.removeAt(idx)
                    val shiftedOutlines = OutlineEditor.onPageDeleted(currentDoc.outlines, idx, mutable.size)
                    onUpdateDoc(currentDoc.copy(pages = mutable, outlines = shiftedOutlines), (idx - 1).coerceAtLeast(0), false)
                }
            },
            onAddOutline = { idx -> promptAddOutline(context, currentDoc, idx, onUpdateDoc) },
            onOutlinesChanged = { nextOutlines ->
                onUpdateDoc(ink.getDocument().copy(outlines = nextOutlines), null, true)
            },
            onBatchDeletePages = { indices ->
                val valid = indices.filter { it in currentDoc.pages.indices }.distinct().sortedDescending()
                if (valid.isNotEmpty() && currentDoc.pages.size - valid.size >= 1) {
                    val mutable = currentDoc.pages.toMutableList()
                    var outlines = currentDoc.outlines
                    for (idx in valid) {
                        mutable.removeAt(idx)
                        outlines = OutlineEditor.onPageDeleted(outlines, idx, mutable.size)
                    }
                    val targetPage = (valid.last() - 1).coerceIn(0, mutable.lastIndex)
                    onUpdateDoc(currentDoc.copy(pages = mutable, outlines = outlines), targetPage, false)
                    Toast.makeText(context, context.getString(R.string.pages_deleted_toast, valid.size), Toast.LENGTH_SHORT).show()
                }
            },
            onBatchDuplicatePages = { indices ->
                val valid = indices.filter { it in currentDoc.pages.indices }.distinct().sorted()
                if (valid.isNotEmpty()) {
                    val mutable = currentDoc.pages.toMutableList()
                    var outlines = currentDoc.outlines
                    var insertedCount = 0
                    for (origIdx in valid) {
                        val pos = origIdx + insertedCount
                        val copyPage = mutable[pos].copy(isCover = false)
                        mutable.add(pos + 1, copyPage)
                        outlines = OutlineEditor.onPageInserted(outlines, pos + 1)
                        insertedCount++
                    }
                    onUpdateDoc(currentDoc.copy(pages = mutable, outlines = outlines), null, true)
                    Toast.makeText(context, context.getString(R.string.pages_duplicated_toast, valid.size), Toast.LENGTH_SHORT).show()
                }
            },
            onBatchRotatePages = { indices ->
                val set = indices.toSet()
                val updatedPages = currentDoc.pages.mapIndexed { i, p -> if (i in set) p.rotate90() else p }
                onUpdateDoc(currentDoc.copy(pages = updatedPages), null, true)
                Toast.makeText(context, context.getString(R.string.pages_rotated_toast, set.size), Toast.LENGTH_SHORT).show()
            },
            onBatchToggleBookmarkPages = { indices ->
                val set = indices.toSet()
                val allBookmarked = set.all { currentDoc.pages.getOrNull(it)?.bookmarked == true }
                val targetState = !allBookmarked
                val updatedPages = currentDoc.pages.mapIndexed { i, p -> if (i in set) p.copy(bookmarked = targetState) else p }
                onUpdateDoc(currentDoc.copy(pages = updatedPages), null, true)
            }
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
        val curPage = currentDoc.pages.getOrElse(curIdx) { currentDoc.pages.first() }
        val initialCustomId = curPage.backgroundAsset?.takeIf { it.startsWith(CustomMediaKind.TEMPLATE.assetPrefix) }
            ?.removePrefix(CustomMediaKind.TEMPLATE.assetPrefix)?.removeSuffix(".png")
            ?: currentDoc.defaultTemplate.customTemplateId
        val initial = curPage.templateSpec().copy(customTemplateId = initialCustomId)
        NotebookDialogs.showEditTemplate(context, initial) { spec, allPages ->
            val applyAll = allPages || currentDoc.kind == NoteKind.WHITEBOARD
            val (nw, nh) = spec.dimensions()
            val assets = currentDoc.assets.toMutableMap()
            val customBgAsset = CustomMediaStore.embedTemplateAsset(context, spec, assets)
            val pages = currentDoc.pages.mapIndexed { i, p ->
                if ((applyAll && !p.isCover) || i == curIdx) {
                    val base = p.withTemplate(spec)
                    val updatedBg = when {
                        customBgAsset != null -> customBgAsset
                        p.backgroundAsset?.startsWith(CustomMediaKind.TEMPLATE.assetPrefix) == true -> null
                        else -> p.backgroundAsset
                    }
                    val withBg = base.copy(backgroundAsset = updatedBg)
                    if (withBg.backgroundAsset == null && p.pdfAssetPath == null) withBg.copy(width = nw, height = nh) else withBg
                } else p
            }
            val updated = currentDoc.copy(
                defaultTemplate = if (applyAll) spec else currentDoc.defaultTemplate,
                pages = pages,
                assets = assets
            )
            onUpdateDoc(updated, null, true)
        }
    }

    /** Allows adding a writable cover page (built-in or custom), changing it while preserving cover art/strokes, or removing it. */
    fun manageCover(
        context: Context,
        currentDoc: NotebookDoc,
        onUpdateDoc: (updated: NotebookDoc, scrollTo: Int?, preserveViewport: Boolean) -> Unit
    ) {
        if (currentDoc.kind != NoteKind.NOTEBOOK) return
        val hasCover = currentDoc.pages.firstOrNull()?.isCover == true
        val currentStyle = if (hasCover) currentDoc.pages.first().coverStyle else CoverStyle.NONE
        val currentCustom = if (hasCover) currentDoc.customCoverId else null

        CoverPickerDialog.show(
            context = context,
            title = context.getString(if (hasCover) R.string.change_remove_cover else R.string.add_cover),
            current = currentStyle,
            includeNone = hasCover,
            currentCustomCoverId = currentCustom
        ) { chosen, customCoverId ->
            val updated = CustomMediaStore.applyCoverToDoc(context, currentDoc, chosen, customCoverId)
            val preserveVp = hasCover && (chosen != CoverStyle.NONE || customCoverId != null)
            onUpdateDoc(updated, 0, preserveVp)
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
