package com.zerokun265.znotes

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.Library
import com.zerokun265.znotes.core.NoteSearchEngine
import com.zerokun265.znotes.core.NoteSearchHit
import com.zerokun265.znotes.core.NotebookDoc
import com.zerokun265.znotes.core.PageItemKind
import com.zerokun265.znotes.core.PageObject
import com.zerokun265.znotes.core.SearchHitSource
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Study & object dialogs for [EditorActivity]: Study Timer, In-Document Search,
 * Go-To-Page, Rich Text Box Editor, Sticky Note Editor, Hyperlink Editor, and
 * Expand Page.
 */
object StudyToolsHelper {

    fun showGoToPageDialog(context: Context, currentOneBased: Int, totalPages: Int, onGo: (Int) -> Unit) {
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(currentOneBased.toString())
            selectAll()
        }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20); setPadding(p, UiUtils.dp(context, 10), p, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.go_to_page_title, totalPages))
            .setView(box)
            .setPositiveButton(context.getString(R.string.go)) { _, _ ->
                val num = input.text.toString().trim().toIntOrNull()
                if (num != null && num in 1..totalPages) onGo(num - 1)
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    private var fuzzySearchEnabled: Boolean = false
    private val enabledSearchSources: MutableSet<SearchHitSource> = SearchHitSource.entries.toMutableSet()

    private fun searchSourceLabel(context: Context, source: SearchHitSource): String = when (source) {
        SearchHitSource.TITLE -> context.getString(R.string.search_src_title)
        SearchHitSource.OUTLINE -> context.getString(R.string.search_src_outline)
        SearchHitSource.TEXT_BOX -> context.getString(R.string.tag_text)
        SearchHitSource.STICKY_NOTE -> context.getString(R.string.tag_sticky)
        SearchHitSource.LINK -> context.getString(R.string.tag_link)
        SearchHitSource.LATEX -> "LaTeX"
        SearchHitSource.DOCUMENT_TEXT -> context.getString(R.string.search_src_doc)
        SearchHitSource.OCR_HANDWRITING -> context.getString(R.string.search_src_ocr)
        SearchHitSource.IMAGE_OCR -> context.getString(R.string.search_src_image_ocr)
    }

    private fun searchFilterLabel(context: Context, source: SearchHitSource): String = when (source) {
        SearchHitSource.TITLE -> context.getString(R.string.search_filter_titles)
        SearchHitSource.OCR_HANDWRITING -> context.getString(R.string.search_filter_ocr)
        SearchHitSource.IMAGE_OCR -> context.getString(R.string.search_filter_image_ocr)
        SearchHitSource.TEXT_BOX -> context.getString(R.string.search_filter_text)
        SearchHitSource.STICKY_NOTE -> context.getString(R.string.search_filter_sticky)
        SearchHitSource.LATEX -> context.getString(R.string.search_filter_latex)
        SearchHitSource.OUTLINE -> context.getString(R.string.search_filter_outlines)
        SearchHitSource.LINK -> context.getString(R.string.search_filter_links)
        SearchHitSource.DOCUMENT_TEXT -> context.getString(R.string.search_filter_document)
    }

    private fun availableSearchSources(includeTitles: Boolean): List<SearchHitSource> = buildList {
        if (includeTitles) add(SearchHitSource.TITLE)
        add(SearchHitSource.OCR_HANDWRITING)
        add(SearchHitSource.IMAGE_OCR)
        add(SearchHitSource.TEXT_BOX)
        add(SearchHitSource.STICKY_NOTE)
        add(SearchHitSource.LATEX)
        add(SearchHitSource.OUTLINE)
        add(SearchHitSource.LINK)
        add(SearchHitSource.DOCUMENT_TEXT)
    }

    private fun filterChipText(context: Context, includeTitles: Boolean): String {
        val available = availableSearchSources(includeTitles)
        val activeCount = available.count { it in enabledSearchSources }
        return if (activeCount == available.size) {
            context.getString(R.string.search_filters_all)
        } else {
            context.getString(R.string.search_filters_count, activeCount, available.size)
        }
    }

    private fun showSearchSourceFilterDialog(
        context: Context,
        includeTitles: Boolean,
        onChanged: () -> Unit
    ) {
        val options = availableSearchSources(includeTitles)
        val labels = options.map { searchFilterLabel(context, it) }.toTypedArray()
        val checked = BooleanArray(options.size) { i -> options[i] in enabledSearchSources }

        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.search_filters_title))
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setNeutralButton(context.getString(R.string.search_filters_select_all)) { _, _ ->
                options.forEach { enabledSearchSources.add(it) }
                onChanged()
            }
            .setPositiveButton(context.getString(R.string.ok)) { _, _ ->
                options.forEachIndexed { i, src ->
                    if (checked[i]) enabledSearchSources.add(src) else enabledSearchSources.remove(src)
                }
                onChanged()
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    /** Shared Material 3 search input pill with live inline clear button. */
    private fun buildSearchBar(
        context: Context,
        hintText: String,
        initialQuery: String = "",
        onQueryChanged: (String) -> Unit
    ): Pair<LinearLayout, EditText> {
        val bg = UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHighest, Color.LTGRAY)
        val outline = UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.GRAY)
        val onSurface = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
        val onVar = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)

        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 24f)
                setColor(bg)
                setStroke(UiUtils.dp(context, 1), outline)
            }
            setPadding(UiUtils.dp(context, 14), UiUtils.dp(context, 4), UiUtils.dp(context, 6), UiUtils.dp(context, 4))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val input = EditText(context).apply {
            hint = hintText
            setSingleLine(true)
            background = null
            textSize = 14.5f
            setTextColor(onSurface)
            setHintTextColor(onVar)
            setText(initialQuery)
            setSelection(text.length)
            setPadding(0, UiUtils.dp(context, 8), UiUtils.dp(context, 6), UiUtils.dp(context, 8))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val clearBtn = TextView(context).apply {
            text = "✕"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(onVar)
            visibility = if (initialQuery.isNotEmpty()) View.VISIBLE else View.GONE
            setPadding(UiUtils.dp(context, 10), UiUtils.dp(context, 6), UiUtils.dp(context, 10), UiUtils.dp(context, 6))
            setOnClickListener { input.setText("") }
        }
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                val txt = s?.toString().orEmpty()
                clearBtn.visibility = if (txt.isNotEmpty()) View.VISIBLE else View.GONE
                onQueryChanged(txt)
            }
        })
        bar.addView(input)
        bar.addView(clearBtn)
        return bar to input
    }

    /** Highlights the matched substring inside [snippet] with bold primary color. */
    private fun highlightSnippet(context: Context, snippet: String, token: String, fallbackQuery: String): CharSequence {
        val target = token.ifBlank { fallbackQuery.trim() }
        if (target.isEmpty()) return snippet
        val pos = snippet.indexOf(target, ignoreCase = true)
        if (pos < 0) return snippet
        val ssb = android.text.SpannableStringBuilder(snippet)
        val end = (pos + target.length).coerceAtMost(snippet.length)
        ssb.setSpan(
            android.text.style.ForegroundColorSpan(UiUtils.colorPrimary(context)),
            pos, end, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        ssb.setSpan(
            android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
            pos, end, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        return ssb
    }

    /** Consistent Material 3 result card shared by both In-Note Search and Global Search. */
    private fun buildSearchHitCard(
        context: Context,
        hit: NoteSearchHit,
        query: String,
        showNoteTitle: Boolean,
        onClick: () -> Unit
    ): View {
        val outline = UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.LTGRAY)
        val cardBg = UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerLow, Color.WHITE)
        val onSurface = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
        val onVar = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
        val primary = UiUtils.colorPrimary(context)
        val badgeBg = when (hit.source) {
            SearchHitSource.OCR_HANDWRITING, SearchHitSource.IMAGE_OCR -> UiUtils.themeColor(context, MaterialR.attr.colorTertiaryContainer, Color.LTGRAY)
            SearchHitSource.LATEX, SearchHitSource.OUTLINE -> UiUtils.themeColor(context, MaterialR.attr.colorPrimaryContainer, Color.LTGRAY)
            else -> UiUtils.themeColor(context, MaterialR.attr.colorSecondaryContainer, Color.LTGRAY)
        }
        val badgeFg = when (hit.source) {
            SearchHitSource.OCR_HANDWRITING, SearchHitSource.IMAGE_OCR -> UiUtils.themeColor(context, MaterialR.attr.colorOnTertiaryContainer, onSurface)
            SearchHitSource.LATEX, SearchHitSource.OUTLINE -> UiUtils.themeColor(context, MaterialR.attr.colorOnPrimaryContainer, onSurface)
            else -> UiUtils.themeColor(context, MaterialR.attr.colorOnSecondaryContainer, onSurface)
        }

        val card = com.google.android.material.card.MaterialCardView(context).apply {
            radius = UiUtils.dpF(context, 12f)
            strokeWidth = UiUtils.dp(context, 1)
            setStrokeColor(outline)
            setCardBackgroundColor(cardBg)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiUtils.dp(context, 8)
            }
            setOnClickListener { onClick() }
        }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 12)
            setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 10))
        }
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val sourceBadge = TextView(context).apply {
            text = searchSourceLabel(context, hit.source)
            textSize = 10.5f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(badgeFg)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 8f)
                setColor(badgeBg)
            }
            setPadding(UiUtils.dp(context, 7), UiUtils.dp(context, 2), UiUtils.dp(context, 7), UiUtils.dp(context, 2))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = UiUtils.dp(context, 8)
            }
        }
        headerRow.addView(sourceBadge)
        if (showNoteTitle) {
            headerRow.addView(TextView(context).apply {
                text = hit.noteTitle
                textSize = 13.5f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(primary)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
        } else {
            headerRow.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            })
        }
        if (hit.source != SearchHitSource.TITLE) {
            headerRow.addView(TextView(context).apply {
                text = context.getString(R.string.page_number_label, hit.pageIndex + 1)
                textSize = 11.5f
                setTextColor(onVar)
                setPadding(UiUtils.dp(context, 6), 0, 0, 0)
            })
        }
        col.addView(headerRow)

        if (hit.source != SearchHitSource.TITLE) {
            col.addView(TextView(context).apply {
                text = highlightSnippet(context, hit.snippet, hit.matchedToken, query)
                textSize = 13f
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, UiUtils.dp(context, 6), 0, 0)
                setTextColor(onSurface)
            })
        }
        card.addView(col)
        return card
    }

    private fun buildEmptySearchState(context: Context, message: String, hint: String?): View {
        val onVar = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(UiUtils.dp(context, 16), UiUtils.dp(context, 28), UiUtils.dp(context, 16), UiUtils.dp(context, 20))
            addView(TextView(context).apply {
                text = message
                textSize = 14f
                gravity = Gravity.CENTER
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(onVar)
            })
            if (!hint.isNullOrBlank()) {
                addView(TextView(context).apply {
                    text = hint
                    textSize = 12.5f
                    gravity = Gravity.CENTER
                    setPadding(0, UiUtils.dp(context, 6), 0, 0)
                    setTextColor(onVar)
                })
            }
        }
    }

    fun showPageSearchDialog(
        context: Context,
        doc: NotebookDoc,
        onRequestOcrIndex: ((onComplete: (NotebookDoc) -> Unit) -> Unit)? = null,
        onJumpPage: (Int) -> Unit
    ) {
        var workingDoc = doc
        val resultsCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val statusView = TextView(context).apply {
            textSize = 12f
            setPadding(UiUtils.dp(context, 2), UiUtils.dp(context, 4), UiUtils.dp(context, 2), UiUtils.dp(context, 6))
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
        }
        lateinit var dialog: androidx.appcompat.app.AlertDialog
        lateinit var inputRef: EditText

        fun runSearch(rawQuery: String) {
            resultsCol.removeAllViews()
            val query = rawQuery.trim()
            if (query.isEmpty()) {
                statusView.visibility = View.GONE
                resultsCol.addView(
                    buildEmptySearchState(
                        context,
                        context.getString(R.string.search_notebook_prompt),
                        context.getString(R.string.search_fuzzy_tip)
                    )
                )
                return
            }
            val activeSources = availableSearchSources(includeTitles = false).filter { it in enabledSearchSources }.toSet()
            val matches = NoteSearchEngine.searchDocument(
                workingDoc,
                query,
                maxHits = 50,
                fuzzy = fuzzySearchEnabled,
                enabledSources = activeSources
            )
            if (matches.isEmpty()) {
                statusView.visibility = View.GONE
                val tip = if (!fuzzySearchEnabled) context.getString(R.string.search_try_fuzzy_tip)
                else context.getString(R.string.search_try_ocr_tip)
                resultsCol.addView(buildEmptySearchState(context, context.getString(R.string.no_matches_found), tip))
            } else {
                statusView.visibility = View.VISIBLE
                statusView.text = context.getString(R.string.global_search_count, matches.size)
                matches.forEach { hit ->
                    resultsCol.addView(
                        buildSearchHitCard(context, hit, query, showNoteTitle = false) {
                            dialog.dismiss()
                            onJumpPage(hit.pageIndex)
                        }
                    )
                }
            }
        }

        val (searchBar, input) = buildSearchBar(context, context.getString(R.string.search_doc_hint)) { q ->
            runSearch(q)
        }
        inputRef = input

        val chipRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiUtils.dp(context, 8), 0, UiUtils.dp(context, 4))
        }
        val fuzzyChip = com.google.android.material.chip.Chip(context).apply {
            text = context.getString(R.string.search_fuzzy_toggle)
            isCheckable = true
            isChecked = fuzzySearchEnabled
            setEnsureMinTouchTargetSize(false)
            setOnCheckedChangeListener { _, checked ->
                fuzzySearchEnabled = checked
                runSearch(inputRef.text.toString())
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = UiUtils.dp(context, 8)
            }
        }
        val filterChip = com.google.android.material.chip.Chip(context).apply {
            text = filterChipText(context, includeTitles = false)
            isCheckable = false
            setEnsureMinTouchTargetSize(false)
            setOnClickListener {
                showSearchSourceFilterDialog(context, includeTitles = false) {
                    text = filterChipText(context, includeTitles = false)
                    runSearch(inputRef.text.toString())
                }
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = UiUtils.dp(context, 8)
            }
        }
        chipRow.addView(fuzzyChip)
        chipRow.addView(filterChip)

        val inspectChip = com.google.android.material.chip.Chip(context).apply {
            isCheckable = false
            setEnsureMinTouchTargetSize(false)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = UiUtils.dp(context, 8)
            }
        }
        fun refreshIndexChip() {
            val indexedPages = workingDoc.pages.count { it.ocrText.isNotBlank() || it.imageOcrText.isNotBlank() }
            if (indexedPages > 0) {
                inspectChip.visibility = View.VISIBLE
                inspectChip.text = context.getString(R.string.ocr_index_chip_count, indexedPages)
                inspectChip.setOnClickListener {
                    val preview = buildString {
                        workingDoc.pages.forEachIndexed { idx, p ->
                            if (p.ocrText.isNotBlank() || p.imageOcrText.isNotBlank()) {
                                if (isNotEmpty()) append("\n\n")
                                append("— ${context.getString(R.string.page_number_label, idx + 1)} —\n")
                                if (p.ocrText.isNotBlank()) append(p.ocrText)
                                if (p.imageOcrText.isNotBlank()) {
                                    if (p.ocrText.isNotBlank()) append("\n")
                                    append("[${context.getString(R.string.search_src_image_ocr)}] ")
                                    append(p.imageOcrText)
                                }
                            }
                        }
                    }
                    MaterialAlertDialogBuilder(context)
                        .setTitle(context.getString(R.string.ocr_indexed_preview_title))
                        .setMessage(preview)
                        .setPositiveButton(context.getString(R.string.close), null)
                        .show()
                }
            } else {
                inspectChip.visibility = View.GONE
            }
        }
        refreshIndexChip()

        if (onRequestOcrIndex != null) {
            chipRow.addView(com.google.android.material.chip.Chip(context).apply {
                text = context.getString(R.string.ocr_index_notebook_btn)
                isCheckable = false
                setEnsureMinTouchTargetSize(false)
                setOnClickListener {
                    onRequestOcrIndex { updated ->
                        workingDoc = updated
                        refreshIndexChip()
                        runSearch(inputRef.text.toString())
                    }
                }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = UiUtils.dp(context, 8)
                }
            })
        }
        chipRow.addView(inspectChip)

        val chipScroll = android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        }

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 18)
            setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 4))
            addView(searchBar)
            addView(chipScroll)
            addView(statusView)
            addView(android.widget.ScrollView(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    UiUtils.responsiveHeightPx(context, 0.44f, 180, 360)
                )
                addView(resultsCol)
            })
        }

        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.search_in_notebook_title))
            .setView(body)
            .setNegativeButton(context.getString(R.string.close), null)
            .show()
        runSearch("")
    }

    /**
     * Global full-text & optional fuzzy search across every active note in the library
     * (titles, outlines, text boxes, sticky notes, links, LaTeX, PDF/EPUB text, & OCR handwriting).
     */
    fun showGlobalSearchDialog(
        context: Context,
        store: LibraryStore,
        library: Library,
        initialQuery: String = "",
        onOpenHit: (noteId: String, pageIndex: Int) -> Unit
    ) {
        val statusView = TextView(context).apply {
            textSize = 12f
            setPadding(UiUtils.dp(context, 2), UiUtils.dp(context, 4), UiUtils.dp(context, 2), UiUtils.dp(context, 6))
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
        }
        val resultsCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        lateinit var dialog: androidx.appcompat.app.AlertDialog
        lateinit var inputRef: EditText
        val handler = Handler(Looper.getMainLooper())
        var pendingSearch: Runnable? = null

        fun renderHits(query: String, hits: List<NoteSearchHit>) {
            resultsCol.removeAllViews()
            if (query.isBlank()) {
                statusView.visibility = View.GONE
                resultsCol.addView(
                    buildEmptySearchState(
                        context,
                        context.getString(R.string.global_search_prompt),
                        context.getString(R.string.search_fuzzy_tip)
                    )
                )
                return
            }
            if (hits.isEmpty()) {
                statusView.visibility = View.GONE
                val tip = if (!fuzzySearchEnabled) context.getString(R.string.search_try_fuzzy_tip) else null
                resultsCol.addView(buildEmptySearchState(context, context.getString(R.string.no_matches_found), tip))
                return
            }
            statusView.visibility = View.VISIBLE
            statusView.text = context.getString(R.string.global_search_count, hits.size)
            hits.forEach { hit ->
                resultsCol.addView(
                    buildSearchHitCard(context, hit, query, showNoteTitle = true) {
                        dialog.dismiss()
                        onOpenHit(hit.noteId, hit.pageIndex)
                    }
                )
            }
        }

        fun scheduleSearch(raw: String) {
            pendingSearch?.let { handler.removeCallbacks(it) }
            val q = raw.trim()
            if (q.isEmpty()) {
                renderHits("", emptyList())
                return
            }
            statusView.visibility = View.VISIBLE
            statusView.text = context.getString(R.string.global_search_searching)
            val fuzzy = fuzzySearchEnabled
            val sourcesSnap = enabledSearchSources.toSet()
            val r = Runnable {
                OcrIndexManager.searchLibraryAsync(store, library, q, fuzzy = fuzzy, enabledSources = sourcesSnap) { hits ->
                    if (dialog.isShowing) renderHits(q, hits)
                }
            }
            pendingSearch = r
            handler.postDelayed(r, 200L)
        }

        val (searchBar, input) = buildSearchBar(context, context.getString(R.string.global_search_hint), initialQuery) { q ->
            scheduleSearch(q)
        }
        inputRef = input

        val chipRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiUtils.dp(context, 8), 0, UiUtils.dp(context, 4))
        }
        chipRow.addView(com.google.android.material.chip.Chip(context).apply {
            text = context.getString(R.string.search_fuzzy_toggle)
            isCheckable = true
            isChecked = fuzzySearchEnabled
            setEnsureMinTouchTargetSize(false)
            setOnCheckedChangeListener { _, checked ->
                fuzzySearchEnabled = checked
                scheduleSearch(inputRef.text.toString())
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = UiUtils.dp(context, 8)
            }
        })
        chipRow.addView(com.google.android.material.chip.Chip(context).apply {
            text = filterChipText(context, includeTitles = true)
            isCheckable = false
            setEnsureMinTouchTargetSize(false)
            setOnClickListener {
                showSearchSourceFilterDialog(context, includeTitles = true) {
                    text = filterChipText(context, includeTitles = true)
                    scheduleSearch(inputRef.text.toString())
                }
            }
        })

        val chipScroll = android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        }

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 18)
            setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 4))
            addView(searchBar)
            addView(chipScroll)
            addView(statusView)
            addView(android.widget.ScrollView(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    UiUtils.responsiveHeightPx(context, 0.48f, 180, 380)
                )
                addView(resultsCol)
            })
        }

        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.global_search_title))
            .setView(body)
            .setNegativeButton(context.getString(R.string.close), null)
            .show()
        dialog.setOnDismissListener { pendingSearch?.let { handler.removeCallbacks(it) } }
        if (initialQuery.isNotBlank()) scheduleSearch(initialQuery)
        else renderHits("", emptyList())
    }

    /** Rich text box editor supporting font size, bold, italic, underline, strikethrough & color. */
    fun showTextBoxDialog(
        context: Context,
        wx: Float,
        wy: Float,
        defaultColor: Int,
        existing: PageObject?,
        onSave: (PageObject) -> Unit
    ) {
        var fontSize = (existing?.fontSize ?: 30f).roundToInt().coerceIn(14, 64)
        var isBold = existing?.bold ?: false
        var isItalic = existing?.italic ?: false
        var isUnderline = existing?.underline ?: false
        var isStrike = existing?.strikethrough ?: false
        var textColor = existing?.color ?: defaultColor

        val input = EditText(context).apply {
            hint = context.getString(R.string.enter_text_hint)
            setText(existing?.text.orEmpty())
            minLines = 3
        }

        val fmtRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiUtils.dp(context, 8), 0, UiUtils.dp(context, 8))
        }
        val primary = UiUtils.colorPrimary(context)
        val activeBg = UiUtils.themeColor(context, MaterialR.attr.colorPrimaryContainer, Color.LTGRAY)
        val normalBg = UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.DKGRAY)

        fun togglePill(label: String, initial: Boolean, onFlip: (Boolean) -> Unit): TextView {
            var state = initial
            fun style(tv: TextView) {
                tv.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE; cornerRadius = UiUtils.dpF(context, 8f)
                    setColor(if (state) activeBg else normalBg)
                }
                tv.setTextColor(if (state) primary else UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
            }
            return TextView(context).apply {
                text = label; textSize = 14f; gravity = Gravity.CENTER
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(UiUtils.dp(context, 12), UiUtils.dp(context, 6), UiUtils.dp(context, 12), UiUtils.dp(context, 6))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = UiUtils.dp(context, 6)
                }
                style(this)
                setOnClickListener { state = !state; onFlip(state); style(this) }
            }
        }

        fmtRow.addView(togglePill("B", isBold) { isBold = it })
        fmtRow.addView(togglePill("I", isItalic) { isItalic = it })
        fmtRow.addView(togglePill("U", isUnderline) { isUnderline = it })
        fmtRow.addView(togglePill("S", isStrike) { isStrike = it })

        val colorDot = View(context).apply {
            val sz = UiUtils.dp(context, 28)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginStart = UiUtils.dp(context, 8) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(textColor); setStroke(UiUtils.dp(context, 2), primary)
            }
            setOnClickListener {
                ColorPickerDialog.show(context, "Text Color", textColor) { picked ->
                    textColor = picked
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL; setColor(textColor); setStroke(UiUtils.dp(context, 2), primary)
                    }
                }
            }
        }
        fmtRow.addView(colorDot)

        val sizeLabel = TextView(context).apply { text = context.getString(R.string.font_size_pt, fontSize); textSize = 12f }
        val sizeBar = SeekBar(context).apply {
            max = 50
            progress = fontSize - 14
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    fontSize = 14 + p; sizeLabel.text = context.getString(R.string.font_size_pt, fontSize)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        }

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20); setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 6))
            addView(input)
            addView(fmtRow)
            addView(sizeLabel)
            addView(sizeBar)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(if (existing == null) R.string.add_text_box else R.string.edit_text_box))
            .setView(body)
            .setPositiveButton(context.getString(R.string.save)) { _, _ ->
                val txt = input.text.toString().trim()
                if (txt.isNotEmpty()) {
                    val obj = (existing ?: PageObject(
                        id = UUID.randomUUID().toString(),
                        kind = PageItemKind.TEXT,
                        x = wx,
                        y = wy,
                        width = 420f,
                        height = 140f
                    )).copy(
                        text = txt,
                        color = textColor,
                        fontSize = fontSize.toFloat(),
                        bold = isBold,
                        italic = isItalic,
                        underline = isUnderline,
                        strikethrough = isStrike
                    )
                    onSave(obj)
                }
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    /** Sticky note dialog with pastel note color picker and body text. */
    fun showStickyNoteDialog(
        context: Context,
        wx: Float,
        wy: Float,
        existing: PageObject?,
        onSave: (PageObject) -> Unit
    ) {
        val stickyColors = listOf(
            Color.parseColor("#FFFFF59D"), // Pastel Yellow
            Color.parseColor("#FFF8BBD0"), // Pastel Pink
            Color.parseColor("#FFBBDEFB"), // Pastel Blue
            Color.parseColor("#FFC8E6C9"), // Pastel Green
            Color.parseColor("#FFE1BEE7"), // Pastel Lavender
            Color.parseColor("#FFFFE0B2")  // Pastel Peach
        )
        var chosenBg = existing?.bgColor?.takeIf { it != 0 } ?: stickyColors.first()
        val input = EditText(context).apply {
            hint = context.getString(R.string.write_sticky_hint)
            setText(existing?.text.orEmpty())
            minLines = 4
        }

        val swatches = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiUtils.dp(context, 10), 0, UiUtils.dp(context, 6))
        }
        val dots = mutableListOf<Pair<Int, View>>()
        val primary = UiUtils.colorPrimary(context)
        fun refreshDots() {
            dots.forEach { (c, v) ->
                v.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL; setColor(c)
                    setStroke(UiUtils.dp(context, if (c == chosenBg) 3 else 1), if (c == chosenBg) primary else Color.argb(90, 100, 100, 100))
                }
            }
        }
        val sz = UiUtils.dp(context, 32)
        stickyColors.forEach { c ->
            val v = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = UiUtils.dp(context, 10) }
                setOnClickListener { chosenBg = c; refreshDots() }
            }
            dots.add(c to v)
            swatches.addView(v)
        }
        refreshDots()

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20); setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 6))
            addView(input)
            addView(swatches)
        }

        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(if (existing == null) R.string.add_sticky_note else R.string.edit_sticky_note))
            .setView(body)
            .setPositiveButton(context.getString(R.string.save)) { _, _ ->
                val txt = input.text.toString().trim()
                if (txt.isNotEmpty()) {
                    val obj = (existing ?: PageObject(
                        id = UUID.randomUUID().toString(),
                        kind = PageItemKind.STICKY_NOTE,
                        x = wx,
                        y = wy,
                        width = 300f,
                        height = 240f,
                        color = Color.parseColor("#FF1F2937"),
                        fontSize = 24f
                    )).copy(text = txt, bgColor = chosenBg)
                    onSave(obj)
                }
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    /** Hyperlink dialog supporting both internal page links (Page 1..N) and external web URLs. */
    fun showLinkDialog(
        context: Context,
        wx: Float,
        wy: Float,
        totalPages: Int,
        existing: PageObject?,
        onSave: (PageObject) -> Unit
    ) {
        val labelInput = EditText(context).apply {
            hint = context.getString(R.string.link_label_hint)
            setText(existing?.text.orEmpty())
            setSingleLine(true)
        }
        val urlInput = EditText(context).apply {
            hint = context.getString(R.string.link_url_hint)
            setText(existing?.linkUrl.orEmpty())
            setSingleLine(true)
        }
        val pageInput = EditText(context).apply {
            hint = context.getString(R.string.link_or_page_hint, totalPages)
            inputType = InputType.TYPE_CLASS_NUMBER
            existing?.linkPageIndex?.let { setText((it + 1).toString()) }
        }

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20); setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 6))
            addView(labelInput)
            addView(urlInput)
            addView(pageInput)
        }

        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(if (existing == null) R.string.add_hyperlink_title else R.string.edit_hyperlink_title))
            .setView(body)
            .setPositiveButton(context.getString(R.string.save)) { _, _ ->
                val url = urlInput.text.toString().trim().takeIf { it.isNotEmpty() }
                val pageNum = pageInput.text.toString().trim().toIntOrNull()?.takeIf { it in 1..totalPages }
                val pageIdx = if (url == null && pageNum != null) pageNum - 1 else null
                if (url == null && pageIdx == null) return@setPositiveButton
                val lbl = labelInput.text.toString().trim().ifEmpty {
                    if (pageIdx != null) context.getString(R.string.go_to_page_label, pageIdx + 1) else url!!
                }
                val obj = (existing ?: PageObject(
                    id = UUID.randomUUID().toString(),
                    kind = PageItemKind.LINK,
                    x = wx,
                    y = wy,
                    width = 320f,
                    height = 68f,
                    color = Color.parseColor("#FF2563EB"),
                    fontSize = 22f
                )).copy(text = lbl, linkUrl = url, linkPageIndex = pageIdx)
                onSave(obj)
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    fun showExpandPageDialog(context: Context, onExpand: (extraW: Float, extraH: Float) -> Unit) {
        val options = arrayOf(
            context.getString(R.string.expand_add_height),
            context.getString(R.string.expand_add_width),
            context.getString(R.string.expand_both)
        )
        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.expand_page_title))
            .setItems(options) { _, which ->
                when (which) {
                    0 -> onExpand(0f, 500f)
                    1 -> onExpand(500f, 0f)
                    2 -> onExpand(400f, 400f)
                }
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    fun showStudyTimerDialog(context: Context) {
        var remainingSec = 25 * 60
        var running = false
        val handler = Handler(Looper.getMainLooper())
        val timeLabel = TextView(context).apply {
            textSize = 38f; gravity = Gravity.CENTER; typeface = android.graphics.Typeface.MONOSPACE
            setPadding(0, UiUtils.dp(context, 12), 0, UiUtils.dp(context, 12))
        }
        fun renderTime() {
            val m = remainingSec / 60; val s = remainingSec % 60
            timeLabel.text = String.format("%02d:%02d", m, s)
        }
        val tick = object : Runnable {
            override fun run() {
                if (running && remainingSec > 0) {
                    remainingSec--
                    renderTime()
                    handler.postDelayed(this, 1000L)
                } else {
                    running = false
                }
            }
        }
        renderTime()

        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        row.addView(MaterialButton(context).apply {
            text = context.getString(R.string.start_pause)
            setOnClickListener {
                running = !running
                handler.removeCallbacks(tick)
                if (running) handler.postDelayed(tick, 1000L)
            }
        })
        row.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
            text = "25m"
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiUtils.dp(context, 8)
            }
            setOnClickListener { running = false; handler.removeCallbacks(tick); remainingSec = 25 * 60; renderTime() }
        })
        row.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
            text = "5m"
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiUtils.dp(context, 8)
            }
            setOnClickListener { running = false; handler.removeCallbacks(tick); remainingSec = 5 * 60; renderTime() }
        })

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 16); setPadding(p, p, p, p)
            addView(timeLabel); addView(row)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.es_study_timer))
            .setView(body)
            .setOnDismissListener { running = false; handler.removeCallbacks(tick) }
            .setPositiveButton(context.getString(R.string.close), null)
            .show()
    }
}
