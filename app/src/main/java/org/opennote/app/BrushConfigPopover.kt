package org.opennote.app

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.R as MaterialR
import org.opennote.core.AppSettings
import org.opennote.core.StrokeStyle
import kotlin.math.roundToInt

/**
 * Context-sensitive Material 3 configuration sheet shown when tapping an
 * already-active editor tool (Pen/Highlighter, Eraser, Study Tape, Laser, Lasso).
 */
object BrushConfigPopover {

    fun show(
        context: Context,
        tool: EditorTool,
        ink: InkView,
        settings: AppSettings,
        allTapeRevealed: Boolean,
        onSettingsChanged: (AppSettings) -> Unit,
        onToggleAllTape: (Boolean) -> Unit,
        onClearPage: () -> Unit,
        onInkVisualChanged: () -> Unit
    ) {
        val sheet = BottomSheetDialog(context)
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 18)
            setPadding(p, p, p, UiUtils.dp(context, 24))
        }

        val titleText = when (tool) {
            EditorTool.FOUNTAIN -> "Fountain Pen Settings"
            EditorTool.BALLPOINT -> "Ballpoint Pen Settings"
            EditorTool.PENCIL -> "Pencil Settings"
            EditorTool.HIGHLIGHTER -> "Highlighter Settings"
            EditorTool.ERASER -> "Eraser Settings"
            EditorTool.TAPE -> "Study Tape Settings"
            EditorTool.LASER -> "Laser Pointer Settings"
            EditorTool.LASSO -> "Lasso Selection Settings"
            else -> return
        }
        col.addView(TextView(context).apply {
            text = titleText
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, UiUtils.dp(context, 12))
        })

        when (tool) {
            EditorTool.FOUNTAIN, EditorTool.BALLPOINT, EditorTool.PENCIL, EditorTool.HIGHLIGHTER -> {
                val isHl = tool == EditorTool.HIGHLIGHTER
                val maxW = if (isHl) 60 else 32
                val minW = if (isHl) 8 else 1
                val curW = (if (isHl) ink.highlighterWidth else ink.penWidth).roundToInt().coerceIn(minW, maxW)
                col.addView(sliderRow(context, "Width", "${curW}pt", maxW - minW, curW - minW) { v ->
                    val w = (minW + v).toFloat()
                    if (isHl) ink.highlighterWidth = w else ink.penWidth = w
                    onInkVisualChanged()
                    "${minW + v}pt"
                })

                val curOp = (ink.strokeOpacity * 100f).roundToInt().coerceIn(10, 100)
                col.addView(sliderRow(context, "Opacity", "$curOp%", 90, curOp - 10) { v ->
                    ink.strokeOpacity = (10 + v) / 100f
                    onInkVisualChanged()
                    "${10 + v}%"
                })

                col.addView(sectionLabel(context, "Line Style"))
                val styleRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, UiUtils.dp(context, 4), 0, UiUtils.dp(context, 10))
                }
                val styleBtns = mutableListOf<Pair<StrokeStyle, TextView>>()
                fun refreshStyles() {
                    val activeBg = UiUtils.themeColor(context, MaterialR.attr.colorPrimaryContainer, Color.LTGRAY)
                    val activeFg = UiUtils.themeColor(context, MaterialR.attr.colorOnPrimaryContainer, Color.BLACK)
                    val normalBg = UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.DKGRAY)
                    val normalFg = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
                    styleBtns.forEach { (st, tv) ->
                        val sel = st == ink.strokeStyle
                        tv.setTextColor(if (sel) activeFg else normalFg)
                        tv.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = UiUtils.dpF(context, 14f)
                            setColor(if (sel) activeBg else normalBg)
                        }
                    }
                }
                StrokeStyle.entries.forEach { st ->
                    val chip = TextView(context).apply {
                        text = st.name.lowercase().replaceFirstChar { it.uppercase() }
                        textSize = 12f
                        setPadding(UiUtils.dp(context, 12), UiUtils.dp(context, 6), UiUtils.dp(context, 12), UiUtils.dp(context, 6))
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            marginEnd = UiUtils.dp(context, 6)
                        }
                        setOnClickListener {
                            ink.strokeStyle = st
                            refreshStyles()
                            onInkVisualChanged()
                        }
                    }
                    styleBtns.add(st to chip)
                    styleRow.addView(chip)
                }
                refreshStyles()
                col.addView(android.widget.HorizontalScrollView(context).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(styleRow)
                })

                col.addView(sliderRow(context, "Stability / Smoothing", "${settings.strokeSmoothing}", 5, settings.strokeSmoothing.coerceIn(0, 5)) { v ->
                    onSettingsChanged(settings.copy(strokeSmoothing = v))
                    "$v"
                })

                col.addView(switchRow(context, "Draw in Straight Line", ink.drawStraightLine) {
                    ink.drawStraightLine = it
                })

                if (isHl) {
                    col.addView(switchRow(context, "Multiply Blend (Keep Text Crisp)", settings.highlighterProminent) {
                        onSettingsChanged(settings.copy(highlighterProminent = it))
                    })
                }
            }

            EditorTool.ERASER -> {
                val curSize = ink.eraserSize.roundToInt().coerceIn(10, 64)
                col.addView(sliderRow(context, "Eraser Size", "${curSize}pt", 54, curSize - 10) { v ->
                    ink.eraserSize = (10 + v).toFloat()
                    "${10 + v}pt"
                })
                col.addView(switchRow(context, "Precision Eraser (Erase Partial Strokes)", settings.eraserPrecision) {
                    onSettingsChanged(settings.copy(eraserPrecision = it))
                })
                col.addView(switchRow(context, "Erase Highlighter Only", settings.eraserHighlightOnly) {
                    onSettingsChanged(settings.copy(eraserHighlightOnly = it, eraserTapeOnly = if (it) false else settings.eraserTapeOnly))
                })
                col.addView(switchRow(context, "Erase Study Tape Only", settings.eraserTapeOnly) {
                    onSettingsChanged(settings.copy(eraserTapeOnly = it, eraserHighlightOnly = if (it) false else settings.eraserHighlightOnly))
                })
                col.addView(switchRow(context, "Auto-Deselect After Erasing", settings.eraserAutoDeselect) {
                    onSettingsChanged(settings.copy(eraserAutoDeselect = it))
                })
                col.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                    text = "Clear Entire Page"
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = UiUtils.dp(context, 10)
                    }
                    setOnClickListener { sheet.dismiss(); onClearPage() }
                })
            }

            EditorTool.TAPE -> {
                val curW = ink.tapeWidth.roundToInt().coerceIn(22, 72)
                col.addView(sliderRow(context, "Tape Width", "${curW}pt", 50, curW - 22) { v ->
                    ink.tapeWidth = (22 + v).toFloat()
                    "${22 + v}pt"
                })
                col.addView(sectionLabel(context, "Tape Color (Tap tape on canvas to reveal/hide)"))
                val tapeColors = listOf(
                    Color.parseColor("#FFF59E0B"),
                    Color.parseColor("#FF10B981"),
                    Color.parseColor("#FF3B82F6"),
                    Color.parseColor("#FFEC4899"),
                    Color.parseColor("#FF8B5CF6"),
                    Color.parseColor("#FF64748B"),
                    Color.parseColor("#FFEF4444")
                )
                col.addView(swatchRow(context, tapeColors, ink.penColor) { c ->
                    ink.penColor = c
                    onInkVisualChanged()
                })
                col.addView(switchRow(context, "Reveal All Study Tape on Document", allTapeRevealed) {
                    onToggleAllTape(it)
                })
            }

            EditorTool.LASER -> {
                col.addView(sectionLabel(context, "Laser Beam Color"))
                val laserColors = listOf(
                    Color.parseColor("#FFEF4444"),
                    Color.parseColor("#FF06B6D4"),
                    Color.parseColor("#FF22C55E"),
                    Color.parseColor("#FFF59E0B"),
                    Color.parseColor("#FFEC4899"),
                    Color.parseColor("#FFA855F7")
                )
                col.addView(swatchRow(context, laserColors, ink.laserColor) { c ->
                    ink.laserColor = c
                    onInkVisualChanged()
                })
                val curTenths = ((settings.laserDurationMs / 100L).toInt()).coerceIn(10, 50)
                col.addView(sliderRow(context, "Fade Duration", "${curTenths / 10f}s", 40, curTenths - 10) { v ->
                    val ms = (10 + v) * 100L
                    onSettingsChanged(settings.copy(laserDurationMs = ms))
                    "${(10 + v) / 10f}s"
                })
            }

            EditorTool.LASSO -> {
                col.addView(switchRow(context, "Boxed Rectangular Selection (Off = Freeform)", ink.lassoBoxMode) {
                    ink.lassoBoxMode = it
                })
                if (ink.hasLassoClipboard()) {
                    col.addView(MaterialButton(context).apply {
                        text = "Paste Copied Selection"
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = UiUtils.dp(context, 10)
                        }
                        setOnClickListener {
                            ink.pasteLassoSelection()
                            sheet.dismiss()
                        }
                    })
                }
            }

            EditorTool.TEXT, EditorTool.HAND -> Unit
        }

        sheet.setContentView(ScrollView(context).apply { addView(col) })
        sheet.show()
    }

    private fun sectionLabel(context: Context, text: String) = TextView(context).apply {
        this.text = text
        textSize = 12f
        setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
        setPadding(0, UiUtils.dp(context, 6), 0, UiUtils.dp(context, 4))
    }

    private fun sliderRow(
        context: Context,
        label: String,
        initialValueLabel: String,
        max: Int,
        progress: Int,
        onChanged: (Int) -> String
    ): LinearLayout {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, UiUtils.dp(context, 4), 0, UiUtils.dp(context, 8))
        }
        val header = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val valView = TextView(context).apply {
            text = initialValueLabel; textSize = 13f
            setTextColor(UiUtils.colorPrimary(context))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        header.addView(TextView(context).apply {
            text = label; textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(valView)
        box.addView(header)
        box.addView(SeekBar(context).apply {
            this.max = max
            this.progress = progress.coerceIn(0, max)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) valView.text = onChanged(p)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        })
        return box
    }

    private fun switchRow(context: Context, label: String, checked: Boolean, onToggle: (Boolean) -> Unit): MaterialSwitch =
        MaterialSwitch(context).apply {
            text = label
            isChecked = checked
            setPadding(0, UiUtils.dp(context, 4), 0, UiUtils.dp(context, 4))
            setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        }

    private fun swatchRow(context: Context, colors: List<Int>, selected: Int, onPick: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiUtils.dp(context, 6), 0, UiUtils.dp(context, 10))
        }
        var cur = selected
        val views = mutableListOf<Pair<Int, View>>()
        val primary = UiUtils.colorPrimary(context)
        fun refresh() {
            views.forEach { (c, v) ->
                v.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(c)
                    setStroke(UiUtils.dp(context, if (c == cur) 3 else 1), if (c == cur) primary else Color.argb(90, 128, 128, 128))
                }
            }
        }
        val sz = UiUtils.dp(context, 32)
        colors.forEach { c ->
            val dot = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = UiUtils.dp(context, 10) }
                setOnClickListener { cur = c; refresh(); onPick(c) }
            }
            views.add(c to dot)
            row.addView(dot)
        }
        refresh()
        return row
    }
}
