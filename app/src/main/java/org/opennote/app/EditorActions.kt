package org.opennote.app

import android.content.Context
import org.opennote.core.NoteKind
import org.opennote.core.NotebookDoc
import org.opennote.core.Page

/**
 * Handles multi-page management and template editing actions for [EditorActivity].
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
            onAddPage = {
                val newPage = Page.fromTemplate(currentDoc.defaultTemplate)
                val updated = currentDoc.copy(pages = currentDoc.pages + newPage)
                onUpdateDoc(updated, updated.pages.lastIndex, false)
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
            }
        )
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
            val pages = currentDoc.pages.mapIndexed { i, p ->
                if (applyAll || i == curIdx) p.withTemplate(spec) else p
            }
            val updated = currentDoc.copy(
                defaultTemplate = if (applyAll) spec else currentDoc.defaultTemplate,
                pages = pages
            )
            onUpdateDoc(updated, null, true)
        }
    }
}
