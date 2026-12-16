package org.opennote.app

import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import org.opennote.core.NotebookDoc
import org.opennote.core.PageItemKind
import org.opennote.core.PageObject
import java.util.UUID

/**
 * Study & page utility dialogs for [EditorActivity]: Study Timer (Pomodoro/Stopwatch),
 * In-Document Search, Go-To-Page, Text Box Editor, and Expand Page.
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
            .setTitle("Go to Page (1–$totalPages)")
            .setView(box)
            .setPositiveButton("Go") { _, _ ->
                val num = input.text.toString().trim().toIntOrNull()
                if (num != null && num in 1..totalPages) onGo(num - 1)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun showPageSearchDialog(context: Context, doc: NotebookDoc, onJumpPage: (Int) -> Unit) {
        val input = EditText(context).apply { hint = "Search text, text boxes, outlines..."; setSingleLine(true) }
        val resultsCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        lateinit var dialog: androidx.appcompat.app.AlertDialog

        fun search(q: String) {
            resultsCol.removeAllViews()
            val query = q.trim()
            if (query.isEmpty()) return
            val matches = mutableListOf<Pair<Int, String>>()
            doc.outlines.filter { it.title.contains(query, ignoreCase = true) }.forEach {
                matches.add(it.pageIndex to "Outline: ${it.title}")
            }
            doc.pages.forEachIndexed { idx, p ->
                p.objects.filter { it.kind == PageItemKind.TEXT && it.text.contains(query, ignoreCase = true) }
                    .forEach { matches.add(idx to "Text: ${it.text.take(60)}") }
                if (p.extractedText.contains(query, ignoreCase = true)) {
                    val pos = p.extractedText.indexOf(query, ignoreCase = true)
                    val snip = p.extractedText.substring(maxOf(0, pos - 20), minOf(p.extractedText.length, pos + 50)).replace('\n', ' ')
                    matches.add(idx to "...$snip...")
                }
            }
            if (matches.isEmpty()) {
                resultsCol.addView(TextView(context).apply {
                    text = "No matches found"
                    setPadding(0, UiUtils.dp(context, 8), 0, 0)
                    setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
                })
            } else {
                matches.take(25).forEach { (pageIdx, snippet) ->
                    resultsCol.addView(TextView(context).apply {
                        text = "Page ${pageIdx + 1}: $snippet"
                        textSize = 13f
                        setPadding(0, UiUtils.dp(context, 8), 0, UiUtils.dp(context, 8))
                        setTextColor(UiUtils.colorPrimary(context))
                        setOnClickListener { dialog.dismiss(); onJumpPage(pageIdx) }
                    })
                }
            }
        }

        val searchBtn = MaterialButton(context).apply {
            text = "Search"
            setOnClickListener { search(input.text.toString()) }
        }
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20); setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 6))
            addView(input)
            addView(searchBtn)
            addView(android.widget.ScrollView(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(context, 200))
                addView(resultsCol)
            })
        }
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle("Search in Notebook")
            .setView(body)
            .setNegativeButton("Close", null)
            .show()
    }

    fun showTextBoxDialog(
        context: Context,
        wx: Float,
        wy: Float,
        defaultColor: Int,
        existing: PageObject?,
        onSave: (PageObject) -> Unit
    ) {
        val input = EditText(context).apply {
            hint = "Enter text..."
            setText(existing?.text.orEmpty())
            minLines = 3
        }
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20); setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 6))
            addView(input)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(if (existing == null) "Add Text Box" else "Edit Text Box")
            .setView(body)
            .setPositiveButton("Save") { _, _ ->
                val txt = input.text.toString().trim()
                if (txt.isNotEmpty()) {
                    val obj = existing?.copy(text = txt) ?: PageObject(
                        id = UUID.randomUUID().toString(),
                        kind = PageItemKind.TEXT,
                        x = wx,
                        y = wy,
                        width = 420f,
                        height = 140f,
                        text = txt,
                        color = defaultColor,
                        fontSize = 30f
                    )
                    onSave(obj)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun showExpandPageDialog(context: Context, onExpand: (extraW: Float, extraH: Float) -> Unit) {
        val options = arrayOf(
            "Add height (+500 pt)",
            "Add width (+500 pt)",
            "Expand both (+400 × +400 pt)"
        )
        MaterialAlertDialogBuilder(context)
            .setTitle("Expand Page")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> onExpand(0f, 500f)
                    1 -> onExpand(500f, 0f)
                    2 -> onExpand(400f, 400f)
                }
            }
            .setNegativeButton("Cancel", null)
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
            text = "Start / Pause"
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
