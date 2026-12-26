package com.zerokun265.znotes

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.ColorHex
import com.zerokun265.znotes.core.Library
import com.zerokun265.znotes.core.NoteSearchEngine
import com.zerokun265.znotes.core.NoteSearchHit
import com.zerokun265.znotes.core.NotebookDoc
import com.zerokun265.znotes.core.OcrFuzzyCleaner
import com.zerokun265.znotes.core.OcrModelCatalog
import com.zerokun265.znotes.core.Page
import com.zerokun265.znotes.core.PageItemKind
import com.zerokun265.znotes.core.SearchHitSource
import com.zerokun265.znotes.core.StrokeClusterer
import com.zerokun265.znotes.core.TemplateSpec
import com.zerokun265.znotes.core.Tool
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Handles opt-in offline OCR indexing of handwritten pages into [Page.ocrText]
 * and fast asynchronous global full-text search across every note in the [Library].
 */
object OcrIndexManager {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val bgIndexExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "znotes-ocr-index").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }
    private val searchExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "znotes-global-search").apply { isDaemon = true }
    }
    private val searchGen = AtomicInteger(0)

    fun isTextModelReady(context: Context, settings: AppSettings): Boolean {
        val spec = OcrModelCatalog.byId(settings.ocrTextModelId)
            ?: OcrModelCatalog.textModels().firstOrNull()
            ?: return false
        return OcrModelManager.isInstalled(context, spec.id)
    }

    /**
     * Recognizes handwritten ink strokes on a single [page] using the configured local ONNX text model.
     * Uses spatial stroke clustering so each handwritten word/block is cropped tightly at high DPI
     * (matching manual Lasso OCR accuracy even on sparse or mixed pages with diagrams).
     */
    fun recognizePageHandwriting(context: Context, page: Page, settings: AppSettings): String {
        val clusters = StrokeClusterer.clusterPageInkStrokes(page)
        if (clusters.isEmpty()) return ""
        val spec = OcrModelCatalog.byId(settings.ocrTextModelId)
            ?: OcrModelCatalog.textModels().firstOrNull()
            ?: return ""
        if (!OcrModelManager.isInstalled(context, spec.id)) return ""

        val collectedLines = ArrayList<String>()
        for (clusterStrokes in clusters) {
            val bmp = OcrStrokeRasterizer.renderStrokesBlackOnWhite(clusterStrokes, forMath = false) ?: continue
            try {
                val res = OcrTextEngine.recognize(
                    context = context,
                    sourceBitmap = bmp,
                    modelId = spec.id,
                    fuzzyLevel = settings.ocrFuzzyCleanupLevel,
                    language = settings.ocrLanguage,
                    customShorthands = settings.ocrCustomShorthands
                )
                val cleaned = res.cleanedText.trim()
                val raw = res.rawText.trim()
                val primary = cleaned.ifBlank { raw }
                if (primary.isNotBlank()) {
                    collectedLines.add(primary)
                    // If fuzzy cleanup modified a token (e.g. a proper noun/custom word), keep
                    // any extra raw words searchable too without duplicating identical lines.
                    if (raw.isNotBlank() && !raw.equals(primary, ignoreCase = true)) {
                        val cleanedTokens = primary.lowercase().split(Regex("\\s+")).toSet()
                        val extraRaw = raw.split(Regex("\\s+")).filter { it.isNotBlank() && it.lowercase() !in cleanedTokens }
                        if (extraRaw.isNotEmpty()) {
                            collectedLines.add(extraRaw.joinToString(" "))
                        }
                    }
                }
            } catch (t: Throwable) {
                android.util.Log.w("ZNotesOCR", "Cluster OCR indexing failed", t)
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
        return collectedLines.joinToString("\n").trim()
    }

    /** Recognizes text inside embedded [PageItemKind.IMAGE] objects on a single [page]. */
    fun recognizePageImages(
        context: Context,
        page: Page,
        assets: Map<String, ByteArray>,
        settings: AppSettings
    ): String {
        val visibleLayers = page.layers.filter { it.visible }.map { it.id }.toHashSet()
        val images = page.objects.filter {
            it.kind == PageItemKind.IMAGE && it.layerId in visibleLayers && !it.assetPath.isNullOrBlank()
        }
        if (images.isEmpty()) return ""
        val spec = OcrModelCatalog.byId(settings.ocrTextModelId)
            ?: OcrModelCatalog.textModels().firstOrNull()
            ?: return ""
        if (!OcrModelManager.isInstalled(context, spec.id)) return ""

        val lines = ArrayList<String>()
        for (img in images) {
            val bytes = img.assetPath?.let { assets[it] } ?: continue
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
            val flat = OcrStrokeRasterizer.flattenOnWhite(decoded)
            decoded.recycle()
            try {
                val res = OcrTextEngine.recognize(
                    context = context,
                    sourceBitmap = flat,
                    modelId = spec.id,
                    fuzzyLevel = settings.ocrFuzzyCleanupLevel,
                    language = settings.ocrLanguage,
                    customShorthands = settings.ocrCustomShorthands
                )
                val primary = res.cleanedText.trim().ifBlank { res.rawText.trim() }
                if (primary.isNotBlank()) lines.add(primary)
            } catch (t: Throwable) {
                android.util.Log.w("ZNotesOCR", "Image OCR indexing failed", t)
            } finally {
                if (!flat.isRecycled) flat.recycle()
            }
        }
        return lines.joinToString("\n").trim()
    }

    /**
     * Manually indexes every handwritten page (and any embedded images) in [doc] on a low-priority
     * background thread, invoking [onProgress] and [onDone] on the main thread.
     */
    fun indexDocumentAsync(
        context: Context,
        doc: NotebookDoc,
        settings: AppSettings,
        cancelled: AtomicBoolean,
        onProgress: (done: Int, total: Int) -> Unit,
        onDone: (updatedDoc: NotebookDoc, indexedPages: Int) -> Unit
    ) {
        val appCtx = context.applicationContext
        bgIndexExecutor.execute {
            val pages = doc.pages.toMutableList()
            val candidateIndices = ArrayList<Int>()
            for (i in pages.indices) {
                val p = pages[i]
                val hasInk = StrokeClusterer.clusterPageInkStrokes(p).isNotEmpty()
                val visibleLayers = p.layers.filter { it.visible }.map { it.id }.toHashSet()
                val hasImages = p.objects.any { it.kind == PageItemKind.IMAGE && it.layerId in visibleLayers && !it.assetPath.isNullOrBlank() }
                if (hasInk || hasImages) {
                    candidateIndices.add(i)
                } else if (p.ocrText.isNotEmpty() || p.imageOcrText.isNotEmpty()) {
                    pages[i] = p.copy(ocrText = "", imageOcrText = "")
                }
            }
            val total = candidateIndices.size
            var indexedCount = 0
            candidateIndices.forEachIndexed { step, pageIdx ->
                if (cancelled.get()) return@execute
                mainHandler.post { onProgress(step + 1, total) }
                val cur = pages[pageIdx]
                val handText = recognizePageHandwriting(appCtx, cur, settings)
                val imgText = recognizePageImages(appCtx, cur, doc.assets, settings)
                if (handText != cur.ocrText || imgText != cur.imageOcrText) {
                    pages[pageIdx] = cur.copy(ocrText = handText, imageOcrText = imgText)
                }
                if (handText.isNotBlank() || imgText.isNotBlank()) indexedCount++
            }
            if (!cancelled.get()) {
                val updated = doc.copy(pages = pages)
                mainHandler.post { onDone(updated, indexedCount) }
            }
        }
    }

    /**
     * Gentle opt-in background OCR indexing for a single page after save.
     * Only runs if `settings.ocrBackgroundIndexing` is enabled and the local text model is installed.
     * Also flushes stale `ocrText` immediately when all ink strokes on the page have been erased.
     */
    fun scheduleBackgroundPageIndex(
        context: Context,
        store: LibraryStore,
        noteId: String,
        pageIndex: Int,
        pageSnapshot: Page,
        settings: AppSettings,
        onIndexedOnMain: (pageIdx: Int, ocrText: String) -> Unit
    ) {
        val hasInk = StrokeClusterer.clusterPageInkStrokes(pageSnapshot).isNotEmpty()
        if (!hasInk) {
            if (pageSnapshot.ocrText.isNotEmpty()) {
                bgIndexExecutor.execute {
                    runCatching {
                        val live = store.loadDoc(noteId)
                        if (pageIndex in live.pages.indices && live.pages[pageIndex].ocrText.isNotEmpty() &&
                            StrokeClusterer.clusterPageInkStrokes(live.pages[pageIndex]).isEmpty()
                        ) {
                            val updatedPages = live.pages.toMutableList()
                            updatedPages[pageIndex] = live.pages[pageIndex].copy(ocrText = "")
                            store.saveDoc(noteId, live.copy(pages = updatedPages))
                        }
                    }
                    mainHandler.post { onIndexedOnMain(pageIndex, "") }
                }
            }
            return
        }
        if (!settings.ocrBackgroundIndexing) return
        if (!isTextModelReady(context, settings)) return

        val appCtx = context.applicationContext
        bgIndexExecutor.execute {
            val recognized = recognizePageHandwriting(appCtx, pageSnapshot, settings)
            if (recognized == pageSnapshot.ocrText) return@execute
            // Persist gently if the note is still on disk (live editor will also merge via callback)
            runCatching {
                val live = store.loadDoc(noteId)
                if (pageIndex in live.pages.indices) {
                    val curPage = live.pages[pageIndex]
                    if (curPage.strokes.size == pageSnapshot.strokes.size && curPage.ocrText != recognized) {
                        val updatedPages = live.pages.toMutableList()
                        updatedPages[pageIndex] = curPage.copy(ocrText = recognized)
                        store.saveDoc(noteId, live.copy(pages = updatedPages))
                    }
                }
            }
            mainHandler.post { onIndexedOnMain(pageIndex, recognized) }
        }
    }

    /**
     * Runs a global full-text search across every active (non-trashed) note in [library]:
     * titles, outlines, text boxes, sticky notes, links, LaTeX source, extracted PDF/EPUB text,
     * and opt-in OCR handwriting index.
     */
    fun searchLibraryAsync(
        store: LibraryStore,
        library: Library,
        query: String,
        fuzzy: Boolean = false,
        enabledSources: Set<SearchHitSource> = SearchHitSource.entries.toSet(),
        maxHits: Int = 80,
        onResults: (List<NoteSearchHit>) -> Unit
    ) {
        val q = query.trim()
        val token = searchGen.incrementAndGet()
        if (q.isEmpty() || enabledSources.isEmpty()) {
            mainHandler.post { onResults(emptyList()) }
            return
        }
        val activeNotes = library.notes.filter { it.deletedAt == null }.toList()
        searchExecutor.execute {
            val allHits = ArrayList<NoteSearchHit>()
            for (note in activeNotes) {
                if (searchGen.get() != token || allHits.size >= maxHits) break
                if (SearchHitSource.TITLE in enabledSources) {
                    val titleSpan = NoteSearchEngine.findBestMatchSpan(note.title, q, fuzzy)
                    if (titleSpan != null) {
                        allHits.add(
                            NoteSearchHit(
                                noteId = note.id,
                                noteTitle = note.title,
                                pageIndex = 0,
                                source = SearchHitSource.TITLE,
                                snippet = note.title,
                                matchedToken = note.title.substring(titleSpan.first, titleSpan.second)
                            )
                        )
                    }
                }
                if (allHits.size >= maxHits) break
                val docSources = enabledSources - SearchHitSource.TITLE
                if (docSources.isEmpty()) continue
                val spec = TemplateSpec(
                    template = note.template,
                    spacing = note.patternSpacing,
                    patternColor = runCatching { ColorHex.parse(note.patternColor) }.getOrDefault(TemplateSpec.DEFAULT_PATTERN_COLOR),
                    paperColor = runCatching { ColorHex.parse(note.paperColor) }.getOrDefault(TemplateSpec.DEFAULT_PAPER_COLOR)
                )
                val doc = runCatching { store.loadDoc(note.id, note.kind, spec) }.getOrNull() ?: continue
                val remaining = (maxHits - allHits.size).coerceAtLeast(1)
                val docHits = NoteSearchEngine.searchDocument(
                    doc = doc,
                    query = q,
                    noteId = note.id,
                    noteTitle = note.title,
                    maxHits = remaining.coerceAtMost(8),
                    fuzzy = fuzzy,
                    enabledSources = docSources
                )
                allHits.addAll(docHits)
            }
            if (searchGen.get() == token) {
                mainHandler.post { onResults(allHits) }
            }
        }
    }
}
