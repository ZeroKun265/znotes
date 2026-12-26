package com.zerokun265.znotes

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.zerokun265.znotes.core.ColorPalette
import com.zerokun265.znotes.core.DefaultPalettes
import com.zerokun265.znotes.core.PageItemKind
import com.zerokun265.znotes.core.PageObject
import kotlin.math.roundToInt

/**
 * Direct on-canvas inline text & sticky-note editor overlay.
 * Renders a live transparent/styled [EditText] directly over the exact page
 * coordinates in [InkView] with a compact rich-text formatting bar above the
 * keyboard (no blocking popup dialogs).
 */
class InlineTextEditorOverlay(
    private val context: Context,
    private val inkProvider: () -> InkView,
    private val palettesProvider: () -> List<ColorPalette> = { DefaultPalettes.ALL_BUILT_IN },
    private val onCommit: (pageIdx: Int, obj: PageObject, isNew: Boolean) -> Unit,
    private val onDelete: (pageIdx: Int, objId: String, isNew: Boolean) -> Unit
) {
    private val ink: InkView get() = inkProvider()
    private var activePageIdx: Int = -1
    private var workingObj: PageObject? = null
    private var isNewObj: Boolean = false

    val container: FrameLayout = FrameLayout(context).apply {
        visibility = View.GONE
        layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
    }

    private val dismissBackdrop = View(context).apply {
        setBackgroundColor(Color.TRANSPARENT)
        layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        setOnClickListener { commitAndClose() }
    }

    private val editText = EditText(context).apply {
        gravity = Gravity.TOP or Gravity.START
        isSingleLine = false
        background = null
        includeFontPadding = false
        setHintTextColor(Color.argb(120, 100, 116, 139))
    }

    private val formatBarRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 5), UiUtils.dp(context, 8), UiUtils.dp(context, 5))
    }

    private val formatBarScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = UiUtils.dpF(context, 16f)
            setColor(Color.argb(232, 24, 24, 27))
        }
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply {
            bottomMargin = UiUtils.dp(context, 10)
            marginStart = UiUtils.dp(context, 10)
            marginEnd = UiUtils.dp(context, 10)
        }
        addView(formatBarRow)
    }

    private lateinit var sizeLabel: TextView
    private lateinit var boldBtn: TextView
    private lateinit var italicBtn: TextView
    private lateinit var underlineBtn: TextView
    private lateinit var strikeBtn: TextView
    private lateinit var colorDot: View
    private lateinit var bookmarkBtn: TextView
    private val stickyBgRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    init {
        container.addView(dismissBackdrop)
        container.addView(editText)
        container.addView(formatBarScroll)
        buildFormatBar()

        editText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val obj = workingObj ?: return
                workingObj = obj.copy(text = s?.toString().orEmpty())
                growHeightIfNeeded()
            }
        })
    }

    fun isEditing(): Boolean = workingObj != null

    fun startEditing(pageIdx: Int, obj: PageObject, isNew: Boolean) {
        if (workingObj != null) commitAndClose()
        activePageIdx = pageIdx
        workingObj = if (obj.kind == PageItemKind.STICKY_NOTE && obj.collapsed) obj.copy(collapsed = false) else obj
        isNewObj = isNew
        ink.editingObjectId = obj.id

        editText.setText(obj.text)
        editText.setSelection(editText.text.length)
        editText.hint = context.getString(if (obj.kind == PageItemKind.STICKY_NOTE) R.string.inline_sticky_hint else R.string.inline_text_hint)

        stickyBgRow.visibility = if (obj.kind == PageItemKind.STICKY_NOTE) View.VISIBLE else View.GONE
        bookmarkBtn.visibility = if (obj.kind == PageItemKind.STICKY_NOTE) View.VISIBLE else View.GONE
        applyVisualStyle()
        container.visibility = View.VISIBLE
        reposition()

        editText.requestFocus()
        container.post {
            reposition()
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    /** Keeps the inline [EditText] aligned with page coordinates if the user zooms or pans. */
    fun reposition() {
        val obj = workingObj ?: return
        if (activePageIdx < 0) return
        val targetInk = ink
        val screenRect = targetInk.pageObjectToScreenRect(activePageIdx, obj)
        val parentView = container.parent as? View
        val contW = if (container.width > 0) container.width else (parentView?.width ?: targetInk.width)
        val contH = if (container.height > 0) container.height else (parentView?.height ?: targetInk.height)
        val inkLoc = IntArray(2)
        val contLoc = IntArray(2)
        targetInk.getLocationInWindow(inkLoc)
        if (container.width > 0) {
            container.getLocationInWindow(contLoc)
        } else if (parentView != null) {
            parentView.getLocationInWindow(contLoc)
        }
        val offX = (inkLoc[0] - contLoc[0]).toFloat()
        val offY = (inkLoc[1] - contLoc[1]).toFloat()
        val minW = UiUtils.dp(context, 120)
        val minH = UiUtils.dp(context, 46)
        val w = screenRect.width().roundToInt().coerceAtLeast(minW)
        val h = screenRect.height().roundToInt().coerceAtLeast(minH)
        val maxX = (contW - w).coerceAtLeast(0)
        val maxY = (contH - h - UiUtils.dp(context, 56)).coerceAtLeast(0)
        val lp = FrameLayout.LayoutParams(w, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = (screenRect.left + offX).roundToInt().coerceIn(0, maxX)
            topMargin = (screenRect.top + offY).roundToInt().coerceIn(0, maxY)
        }
        editText.minimumHeight = h
        editText.layoutParams = lp
        editText.setTextSize(TypedValue.COMPLEX_UNIT_PX, (obj.fontSize * targetInk.currentZoom()).coerceIn(18f, 180f))
    }

    fun commitAndClose() {
        val obj = workingObj ?: return
        val pageIdx = activePageIdx
        val created = isNewObj
        val trimmed = editText.text.toString().trim()
        hideEditor()

        if (trimmed.isEmpty()) {
            onDelete(pageIdx, obj.id, created)
            return
        }

        // Convert final rendered EditText height back to page units so multiline text never clips
        val measuredPageH = if (editText.height > 0 && ink.currentZoom() > 0.05f) {
            (editText.height / ink.currentZoom()) + 16f
        } else obj.height
        val finalObj = obj.copy(
            text = trimmed,
            height = maxOf(obj.height, measuredPageH)
        )
        onCommit(pageIdx, finalObj, created)
    }

    private fun hideEditor() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(editText.windowToken, 0)
        editText.clearFocus()
        workingObj = null
        activePageIdx = -1
        ink.editingObjectId = null
        container.visibility = View.GONE
    }

    private fun growHeightIfNeeded() {
        val obj = workingObj ?: return
        val zoom = ink.currentZoom().coerceAtLeast(0.1f)
        val lineH = editText.lineHeight.coerceAtLeast(24)
        val lines = editText.lineCount.coerceAtLeast(1)
        val neededScreenH = lines * lineH + editText.paddingTop + editText.paddingBottom + UiUtils.dp(context, 12)
        val neededPageH = neededScreenH / zoom
        if (neededPageH > obj.height) {
            workingObj = obj.copy(height = neededPageH)
        }
    }

    private fun applyVisualStyle() {
        val obj = workingObj ?: return
        val primary = UiUtils.colorPrimary(context)
        val zoom = ink.currentZoom().coerceAtLeast(0.2f)
        if (obj.kind == PageItemKind.STICKY_NOTE) {
            val hPad = (14f * zoom).roundToInt().coerceIn(UiUtils.dp(context, 6), UiUtils.dp(context, 28))
            val topPad = (34f * zoom).roundToInt().coerceIn(UiUtils.dp(context, 14), UiUtils.dp(context, 48))
            editText.setPadding(hPad, topPad, hPad, hPad)
        } else {
            val pad = UiUtils.dp(context, 6)
            editText.setPadding(pad, pad, pad, pad)
        }

        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = UiUtils.dpF(context, if (obj.kind == PageItemKind.STICKY_NOTE) 12f else 8f)
            setColor(
                when {
                    obj.kind == PageItemKind.STICKY_NOTE -> if (obj.bgColor != 0) obj.bgColor else Color.parseColor("#FFFFF59D")
                    obj.bgColor != 0 -> obj.bgColor
                    else -> Color.argb(32, 37, 99, 235)
                }
            )
            setStroke(UiUtils.dp(context, 2), primary, UiUtils.dpF(context, 6f), UiUtils.dpF(context, 4f))
        }
        editText.background = bg
        editText.setTextColor(obj.color)
        editText.setTextSize(TypedValue.COMPLEX_UNIT_PX, (obj.fontSize * ink.currentZoom()).coerceIn(18f, 180f))

        val tfStyle = when {
            obj.bold && obj.italic -> Typeface.BOLD_ITALIC
            obj.bold -> Typeface.BOLD
            obj.italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        editText.setTypeface(Typeface.DEFAULT, tfStyle)
        var flags = editText.paintFlags and Paint.UNDERLINE_TEXT_FLAG.inv() and Paint.STRIKE_THRU_TEXT_FLAG.inv()
        if (obj.underline) flags = flags or Paint.UNDERLINE_TEXT_FLAG
        if (obj.strikethrough) flags = flags or Paint.STRIKE_THRU_TEXT_FLAG
        editText.paintFlags = flags

        refreshFormatButtons(obj)
    }

    private fun buildFormatBar() {
        fun barBtn(label: String, onClick: () -> Unit) = TextView(context).apply {
            text = label; textSize = 13f; gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(UiUtils.dp(context, 9), UiUtils.dp(context, 5), UiUtils.dp(context, 9), UiUtils.dp(context, 5))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = UiUtils.dp(context, 4)
            }
            setOnClickListener { onClick() }
        }

        formatBarRow.addView(barBtn("A-") {
            workingObj?.let { workingObj = it.copy(fontSize = (it.fontSize - 3f).coerceAtLeast(14f)); applyVisualStyle(); reposition() }
        })
        sizeLabel = TextView(context).apply {
            text = "30"; textSize = 11f; setTextColor(Color.LTGRAY)
            setPadding(UiUtils.dp(context, 2), 0, UiUtils.dp(context, 4), 0)
        }
        formatBarRow.addView(sizeLabel)
        formatBarRow.addView(barBtn("A+") {
            workingObj?.let { workingObj = it.copy(fontSize = (it.fontSize + 3f).coerceAtMost(72f)); applyVisualStyle(); reposition() }
        })

        boldBtn = barBtn("B") { workingObj?.let { workingObj = it.copy(bold = !it.bold); applyVisualStyle() } }
        italicBtn = barBtn("I") { workingObj?.let { workingObj = it.copy(italic = !it.italic); applyVisualStyle() } }
        underlineBtn = barBtn("U") { workingObj?.let { workingObj = it.copy(underline = !it.underline); applyVisualStyle() } }
        strikeBtn = barBtn("S") { workingObj?.let { workingObj = it.copy(strikethrough = !it.strikethrough); applyVisualStyle() } }
        formatBarRow.addView(boldBtn)
        formatBarRow.addView(italicBtn)
        formatBarRow.addView(underlineBtn)
        formatBarRow.addView(strikeBtn)

        colorDot = View(context).apply {
            val sz = UiUtils.dp(context, 22)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginStart = UiUtils.dp(context, 4); marginEnd = UiUtils.dp(context, 8) }
            setOnClickListener {
                val cur = workingObj ?: return@setOnClickListener
                ColorPickerDialog.showWithPalettes(
                    context = context,
                    title = context.getString(R.string.text_color_title),
                    initialColor = cur.color,
                    palettes = palettesProvider()
                ) { picked ->
                    workingObj = workingObj?.copy(color = picked)
                    applyVisualStyle()
                }
            }
        }
        formatBarRow.addView(colorDot)

        // Pastel Sticky Note background colors + custom color picker (visible only when editing a Sticky Note)
        listOf(
            Color.parseColor("#FFFFF59D"),
            Color.parseColor("#FFF8BBD0"),
            Color.parseColor("#FFBBDEFB"),
            Color.parseColor("#FFC8E6C9"),
            Color.parseColor("#FFE1BEE7"),
            Color.parseColor("#FFFFE0B2")
        ).forEach { bg ->
            stickyBgRow.addView(View(context).apply {
                val sz = UiUtils.dp(context, 20)
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = UiUtils.dp(context, 5) }
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(bg); setStroke(UiUtils.dp(context, 1), Color.WHITE) }
                setOnClickListener { workingObj = workingObj?.copy(bgColor = bg); applyVisualStyle() }
            })
        }
        stickyBgRow.addView(TextView(context).apply {
            text = "+"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            val sz = UiUtils.dp(context, 20)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = UiUtils.dp(context, 6) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(90, 255, 255, 255))
                setStroke(UiUtils.dp(context, 1), Color.WHITE)
            }
            setOnClickListener {
                val cur = workingObj ?: return@setOnClickListener
                val initBg = if (cur.bgColor != 0) cur.bgColor else Color.parseColor("#FFFFF59D")
                ColorPickerDialog.showWithPalettes(
                    context = context,
                    title = context.getString(R.string.sticky_bg_color_title),
                    initialColor = initBg,
                    palettes = palettesProvider()
                ) { picked ->
                    workingObj = workingObj?.copy(bgColor = picked)
                    applyVisualStyle()
                }
            }
        })
        formatBarRow.addView(stickyBgRow)
        bookmarkBtn = barBtn(context.getString(R.string.action_bookmark)) {
            workingObj?.let { cur ->
                val nextBm = !cur.isBookmark
                val nextH = if (nextBm && cur.height > 120f) 76f else cur.height
                workingObj = cur.copy(isBookmark = nextBm, height = nextH)
                applyVisualStyle()
            }
        }
        formatBarRow.addView(bookmarkBtn)

        formatBarRow.addView(barBtn("✕") {
            val obj = workingObj ?: return@barBtn
            val pIdx = activePageIdx
            val created = isNewObj
            hideEditor()
            onDelete(pIdx, obj.id, created)
        }.apply { setTextColor(Color.parseColor("#FFF87171")) })

        formatBarRow.addView(barBtn(context.getString(R.string.inline_done_btn)) { commitAndClose() }.apply {
            setTextColor(Color.parseColor("#FF60A5FA"))
        })
    }

    private fun refreshFormatButtons(obj: PageObject) {
        sizeLabel.text = "${obj.fontSize.roundToInt()}"
        val activeBg = UiUtils.colorPrimary(context)
        fun styleToggle(tv: TextView, on: Boolean) {
            tv.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 8f)
                setColor(if (on) activeBg else Color.TRANSPARENT)
            }
        }
        styleToggle(boldBtn, obj.bold)
        styleToggle(italicBtn, obj.italic)
        styleToggle(underlineBtn, obj.underline)
        styleToggle(strikeBtn, obj.strikethrough)
        styleToggle(bookmarkBtn, obj.isBookmark)
        colorDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(obj.color)
            setStroke(UiUtils.dp(context, 2), Color.WHITE)
        }
    }
}
