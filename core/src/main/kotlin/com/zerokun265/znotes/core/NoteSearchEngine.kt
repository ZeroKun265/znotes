package com.zerokun265.znotes.core

import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.min

enum class SearchHitSource {
    TITLE,
    OUTLINE,
    TEXT_BOX,
    STICKY_NOTE,
    LINK,
    LATEX,
    DOCUMENT_TEXT,
    OCR_HANDWRITING,
    IMAGE_OCR
}

data class NoteSearchHit(
    val noteId: String,
    val noteTitle: String,
    val pageIndex: Int,
    val source: SearchHitSource,
    val snippet: String,
    val matchedToken: String = ""
)

/**
 * Pure-Kotlin full-text & optional fuzzy search across a single [NotebookDoc]
 * (outlines, text boxes, sticky notes, links, LaTeX source, extracted PDF/EPUB text,
 * and opt-in OCR handwriting index).
 */
object NoteSearchEngine {

    private val DIACRITICS = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val WORD_REGEX = Regex("[\\p{L}\\p{N}_]+")

    fun matchesText(text: String, query: String, fuzzy: Boolean): Boolean =
        findBestMatchSpan(text, query, fuzzy) != null

    fun searchDocument(
        doc: NotebookDoc,
        query: String,
        noteId: String = "",
        noteTitle: String = "",
        maxHits: Int = 50,
        fuzzy: Boolean = false,
        enabledSources: Set<SearchHitSource> = SearchHitSource.entries.toSet()
    ): List<NoteSearchHit> {
        val q = query.trim()
        if (q.isEmpty() || enabledSources.isEmpty()) return emptyList()
        val hits = ArrayList<NoteSearchHit>()

        if (SearchHitSource.OUTLINE in enabledSources) {
            for (outline in doc.outlines) {
                if (hits.size >= maxHits) return hits
                val span = findBestMatchSpan(outline.title, q, fuzzy)
                if (span != null) {
                    hits.add(
                        NoteSearchHit(
                            noteId = noteId,
                            noteTitle = noteTitle,
                            pageIndex = outline.pageIndex.coerceIn(0, (doc.pages.size - 1).coerceAtLeast(0)),
                            source = SearchHitSource.OUTLINE,
                            snippet = extractSnippetAround(outline.title, span.first, span.second),
                            matchedToken = outline.title.substring(span.first, span.second)
                        )
                    )
                }
            }
        }

        doc.pages.forEachIndexed { pageIdx, page ->
            if (hits.size >= maxHits) return hits

            for (obj in page.objects) {
                if (hits.size >= maxHits) return hits
                val src = when (obj.kind) {
                    PageItemKind.TEXT -> SearchHitSource.TEXT_BOX
                    PageItemKind.STICKY_NOTE -> SearchHitSource.STICKY_NOTE
                    PageItemKind.LINK -> SearchHitSource.LINK
                    PageItemKind.LATEX -> SearchHitSource.LATEX
                    else -> null
                } ?: continue
                if (src !in enabledSources) continue
                val span = findBestMatchSpan(obj.text, q, fuzzy)
                if (span != null) {
                    hits.add(
                        NoteSearchHit(
                            noteId = noteId,
                            noteTitle = noteTitle,
                            pageIndex = pageIdx,
                            source = src,
                            snippet = extractSnippetAround(obj.text, span.first, span.second),
                            matchedToken = obj.text.substring(span.first, span.second)
                        )
                    )
                }
            }

            if (SearchHitSource.DOCUMENT_TEXT in enabledSources && hits.size < maxHits && page.extractedText.isNotEmpty()) {
                val span = findBestMatchSpan(page.extractedText, q, fuzzy)
                if (span != null) {
                    hits.add(
                        NoteSearchHit(
                            noteId = noteId,
                            noteTitle = noteTitle,
                            pageIndex = pageIdx,
                            source = SearchHitSource.DOCUMENT_TEXT,
                            snippet = extractSnippetAround(page.extractedText, span.first, span.second),
                            matchedToken = page.extractedText.substring(span.first, span.second)
                        )
                    )
                }
            }

            if (SearchHitSource.OCR_HANDWRITING in enabledSources && hits.size < maxHits && page.ocrText.isNotEmpty()) {
                val span = findBestMatchSpan(page.ocrText, q, fuzzy)
                if (span != null) {
                    hits.add(
                        NoteSearchHit(
                            noteId = noteId,
                            noteTitle = noteTitle,
                            pageIndex = pageIdx,
                            source = SearchHitSource.OCR_HANDWRITING,
                            snippet = extractSnippetAround(page.ocrText, span.first, span.second),
                            matchedToken = page.ocrText.substring(span.first, span.second)
                        )
                    )
                }
            }

            if (SearchHitSource.IMAGE_OCR in enabledSources && hits.size < maxHits && page.imageOcrText.isNotEmpty()) {
                val span = findBestMatchSpan(page.imageOcrText, q, fuzzy)
                if (span != null) {
                    hits.add(
                        NoteSearchHit(
                            noteId = noteId,
                            noteTitle = noteTitle,
                            pageIndex = pageIdx,
                            source = SearchHitSource.IMAGE_OCR,
                            snippet = extractSnippetAround(page.imageOcrText, span.first, span.second),
                            matchedToken = page.imageOcrText.substring(span.first, span.second)
                        )
                    )
                }
            }
        }

        return hits
    }

    /**
     * Returns `(start, endExclusive)` inside [text] for the best match of [query], or `null` if unmatched.
     *
     * - When [fuzzy] is `false`: exact case-insensitive substring match.
     * - When [fuzzy] is `true`: accent-insensitive multi-word match tolerating typos and common
     *   handwriting/OCR character swaps (edit distance scaled by word length).
     */
    fun findBestMatchSpan(text: String, query: String, fuzzy: Boolean): Pair<Int, Int>? {
        val q = query.trim()
        if (q.isEmpty() || text.isEmpty()) return null

        val exactPos = text.indexOf(q, ignoreCase = true)
        if (exactPos >= 0) return exactPos to (exactPos + q.length)
        if (!fuzzy) return null

        val queryWords = WORD_REGEX.findAll(q).map { normalizeFuzzy(it.value) }.filter { it.isNotEmpty() }.toList()
        if (queryWords.isEmpty()) return null

        val textWords = WORD_REGEX.findAll(text).map { m ->
            Triple(m.range.first, m.range.last + 1, normalizeFuzzy(m.value))
        }.toList()
        if (textWords.isEmpty()) return null

        var bestSpan: Pair<Int, Int>? = null
        var bestDist = Int.MAX_VALUE

        for (qw in queryWords) {
            val maxEdits = maxFuzzyEdits(qw.length)
            var matchedForWord: Pair<Int, Int>? = null
            var wordBestDist = Int.MAX_VALUE

            for ((start, end, tw) in textWords) {
                if (tw.contains(qw)) {
                    matchedForWord = start to end
                    wordBestDist = 0
                    break
                }
                if (maxEdits == 0) continue
                // Compare against full word OR same-length prefix (so typing partial words still fuzzy-matches)
                val distFull = if (abs(tw.length - qw.length) <= maxEdits) levenshteinBounded(qw, tw, maxEdits) else maxEdits + 1
                val distPrefix = if (tw.length > qw.length + 1) {
                    levenshteinBounded(qw, tw.substring(0, qw.length), maxEdits)
                } else maxEdits + 1
                val d = min(distFull, distPrefix)
                if (d <= maxEdits && d < wordBestDist) {
                    wordBestDist = d
                    matchedForWord = start to end
                }
            }

            if (matchedForWord == null) return null
            if (wordBestDist < bestDist) {
                bestDist = wordBestDist
                bestSpan = matchedForWord
            }
        }
        return bestSpan
    }

    private fun maxFuzzyEdits(len: Int): Int = when {
        len <= 2 -> 0
        len <= 5 -> 1
        len <= 9 -> 2
        else -> 3
    }

    private fun normalizeFuzzy(s: String): String {
        val decomposed = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        return DIACRITICS.replace(decomposed, "")
            .replace('0', 'o')
            .replace('1', 'l')
            .replace('5', 's')
    }

    private fun levenshteinBounded(a: String, b: String, maxDist: Int): Int {
        val n = a.length
        val m = b.length
        if (abs(n - m) > maxDist) return maxDist + 1
        var prev = IntArray(m + 1) { it }
        var cur = IntArray(m + 1)
        for (i in 1..n) {
            cur[0] = i
            var rowMin = cur[0]
            val ca = a[i - 1]
            for (j in 1..m) {
                val cost = if (ca == b[j - 1]) 0 else 1
                val v = min(min(prev[j] + 1, cur[j - 1] + 1), prev[j - 1] + cost)
                cur[j] = v
                if (v < rowMin) rowMin = v
            }
            if (rowMin > maxDist) return maxDist + 1
            val tmp = prev; prev = cur; cur = tmp
        }
        return prev[m]
    }

    internal fun extractSnippetAround(text: String, startPos: Int, endPos: Int, radius: Int = 38): String {
        val s = maxOf(0, startPos - radius)
        val e = minOf(text.length, endPos + radius)
        val body = text.substring(s, e).replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        val prefix = if (s > 0) "…" else ""
        val suffix = if (e < text.length) "…" else ""
        return "$prefix$body$suffix"
    }
}
