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
import com.zerokun265.znotes.core.NotebookDoc
import com.zerokun265.znotes.core.PageItemKind
import com.zerokun265.znotes.core.PageObject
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

    fun showPageSearchDialog(context: Context, doc: NotebookDoc, onJumpPage: (Int) -> Unit) {
        val input = EditText(context).apply { hint = context.getString(R.string.search_doc_hint); setSingleLine(true) }
        val resultsCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        lateinit var dialog: androidx.appcompat.app.AlertDialog

        fun search(q: String) {
            resultsCol.removeAllViews()
            val query = q.trim()
            if (query.isEmpty()) return
            val matches = mutableListOf<Pair<Int, String>>()
            doc.outlines.filter { it.title.contains(query, ignoreCase = true) }.forEach {
                matches.add(it.pageIndex to context.getString(R.string.search_match_outline, it.title))
            }
            doc.pages.forEachIndexed { idx, p ->
                p.objects.filter {
                    (it.kind == PageItemKind.TEXT || it.kind == PageItemKind.STICKY_NOTE || it.kind == PageItemKind.LINK || it.kind == PageItemKind.LATEX) &&
                        it.text.contains(query, ignoreCase = true)
                }.forEach {
                    val tag = when (it.kind) {
                        PageItemKind.STICKY_NOTE -> context.getString(R.string.tag_sticky)
                        PageItemKind.LINK -> context.getString(R.string.tag_link)
                        PageItemKind.LATEX -> "LaTeX"
                        else -> context.getString(R.string.tag_text)
                    }
                    matches.add(idx to "$tag: ${it.text.take(60)}")
                }
                if (p.extractedText.contains(query, ignoreCase = true)) {
                    val pos = p.extractedText.indexOf(query, ignoreCase = true)
                    val snip = p.extractedText.substring(maxOf(0, pos - 20), minOf(p.extractedText.length, pos + 50)).replace('\n', ' ')
                    matches.add(idx to "...$snip...")
                }
            }
            if (matches.isEmpty()) {
                resultsCol.addView(TextView(context).apply {
                    text = context.getString(R.string.no_matches_found)
                    setPadding(0, UiUtils.dp(context, 8), 0, 0)
                    setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
                })
            } else {
                matches.take(25).forEach { (pageIdx, snippet) ->
                    resultsCol.addView(TextView(context).apply {
                        text = context.getString(R.string.search_match_page, pageIdx + 1, snippet)
                        textSize = 13f
                        setPadding(0, UiUtils.dp(context, 8), 0, UiUtils.dp(context, 8))
                        setTextColor(UiUtils.colorPrimary(context))
                        setOnClickListener { dialog.dismiss(); onJumpPage(pageIdx) }
                    })
                }
            }
        }

        val searchBtn = MaterialButton(context).apply {
            text = context.getString(R.string.search)
            setOnClickListener { search(input.text.toString()) }
        }
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20); setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 6))
            addView(input)
            addView(searchBtn)
            addView(android.widget.ScrollView(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    UiUtils.responsiveHeightPx(context, 0.36f, 140, 260)
                )
                addView(resultsCol)
            })
        }
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.search_in_notebook_title))
            .setView(body)
            .setNegativeButton(context.getString(R.string.close), null)
            .show()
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

        val sizeLabel = TextView(context).apply { text = "Font size: ${fontSize}pt"; textSize = 12f }
        val sizeBar = SeekBar(context).apply {
            max = 50
            progress = fontSize - 14
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    fontSize = 14 + p; sizeLabel.text = "Font size: ${fontSize}pt"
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
            .setTitle(if (existing == null) "Add Text Box" else "Edit Text Box")
            .setView(body)
            .setPositiveButton("Save") { _, _ ->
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
            .setNegativeButton("Cancel", null)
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
            .setTitle(if (existing == null) "Add Sticky Note" else "Edit Sticky Note")
            .setView(body)
            .setPositiveButton("Save") { _, _ ->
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
            .setNegativeButton("Cancel", null)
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
            .setTitle("Study Timer")
            .setView(body)
            .setOnDismissListener { running = false; handler.removeCallbacks(tick) }
            .setPositiveButton("Close", null)
            .show()
    }
}
