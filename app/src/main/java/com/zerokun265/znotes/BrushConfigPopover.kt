package com.zerokun265.znotes

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.ColorPalette
import com.zerokun265.znotes.core.DefaultPalettes
import com.zerokun265.znotes.core.EditorToolSlot
import com.zerokun265.znotes.core.PageObject
import com.zerokun265.znotes.core.StrokeStyle
import com.zerokun265.znotes.core.TapeDrawMode
import com.zerokun265.znotes.core.TapePattern
import com.zerokun265.znotes.core.ToolPreset
import kotlin.math.roundToInt

/**
 * Per-tool Material 3 configuration sheet for an individual [ToolPreset].
 * Uses global shared palettes (via `Switch Palette...`) for ALL color-bearing
 * tools (including Laser & Study Tape), configurable pencil noise feathering,
 * Study Tape patterns & Show/Hide All, round/flat caps, and lasso filters.
 */
object BrushConfigPopover {

    private val ICON_TINT_SWATCHES = listOf(
        0, // Theme default
        Color.parseColor("#FF111827"),
        Color.parseColor("#FF2563EB"),
        Color.parseColor("#FFDC2626"),
        Color.parseColor("#FF059669"),
        Color.parseColor("#FF7C3AED"),
        Color.parseColor("#FFD97706"),
        Color.parseColor("#FFEC4899"),
        Color.parseColor("#FF06B6D4"),
        Color.parseColor("#FFF59E0B")
    )

    fun show(
        context: Context,
        initialPreset: ToolPreset,
        activePaletteName: String,
        globalPalettes: List<ColorPalette> = DefaultPalettes.ALL_BUILT_IN,
        canDeletePreset: Boolean,
        hasClipboard: Boolean,
        onPresetChanged: (ToolPreset) -> Unit,
        onOpenPalettePicker: (ToolPreset) -> Unit,
        onDuplicatePreset: (ToolPreset) -> Unit,
        onDeletePreset: (ToolPreset) -> Unit,
        onShowAllTape: () -> Unit,
        onHideAllTape: () -> Unit,
        onClearPage: () -> Unit,
        onPasteLasso: () -> Unit
    ) {
        var preset = initialPreset
        fun emit(next: ToolPreset) {
            preset = next
            onPresetChanged(next)
        }

        val sheet = BottomSheetDialog(context)
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 18)
            setPadding(p, p, p, UiUtils.dp(context, 24))
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, UiUtils.dp(context, 8))
        }
        headerRow.addView(TextView(context).apply {
            text = context.getString(R.string.tool_settings_header, LocalizedLabels.toolSlot(context, preset.slot))
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        headerRow.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.action_duplicate)
            textSize = 11f
            setPadding(UiUtils.dp(context, 10), 0, UiUtils.dp(context, 10), 0)
            setOnClickListener {
                onDuplicatePreset(preset)
                sheet.dismiss()
            }
        })
        if (canDeletePreset) {
            headerRow.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                text = context.getString(R.string.remove)
                textSize = 11f
                setTextColor(Color.parseColor("#FFDC2626"))
                setPadding(UiUtils.dp(context, 10), 0, UiUtils.dp(context, 10), 0)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = UiUtils.dp(context, 6)
                }
                setOnClickListener {
                    onDeletePreset(preset)
                    sheet.dismiss()
                }
            })
        }
        col.addView(headerRow)

        col.addView(sectionLabel(context, context.getString(R.string.brush_icon_color_label)))
        col.addView(iconColorSwatchRow(context, preset.iconColor, globalPalettes) { chosen ->
            emit(preset.copy(iconColor = chosen))
        })

        // Global palette button for every color-bearing tool (Pens, Highlighter, Tape, Laser, Shape, Text)
        val usesColorPalette = preset.slot in setOf(
            EditorToolSlot.FOUNTAIN, EditorToolSlot.BALLPOINT, EditorToolSlot.PENCIL,
            EditorToolSlot.HIGHLIGHTER, EditorToolSlot.TAPE, EditorToolSlot.LASER,
            EditorToolSlot.SHAPE, EditorToolSlot.TEXT
        )
        if (usesColorPalette) {
            col.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                text = context.getString(R.string.brush_active_palette, activePaletteName)
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiUtils.dp(context, 8)
                }
                setOnClickListener {
                    sheet.dismiss()
                    onOpenPalettePicker(preset)
                }
            })
        }

        when (preset.slot) {
            EditorToolSlot.FOUNTAIN, EditorToolSlot.BALLPOINT, EditorToolSlot.PENCIL, EditorToolSlot.HIGHLIGHTER -> {
                val isHl = preset.slot == EditorToolSlot.HIGHLIGHTER
                val isPencil = preset.slot == EditorToolSlot.PENCIL
                val maxW = if (isHl) 64 else 32
                val minW = if (isHl) 8 else 1
                val curW = preset.width.roundToInt().coerceIn(minW, maxW)
                col.addView(sliderRow(context, context.getString(R.string.brush_width), "${curW}pt", maxW - minW, curW - minW) { v ->
                    emit(preset.copy(width = (minW + v).toFloat()))
                    "${minW + v}pt"
                })

                val curOp = (preset.opacity * 100f).roundToInt().coerceIn(10, 100)
                col.addView(sliderRow(context, context.getString(R.string.brush_opacity), "$curOp%", 90, curOp - 10) { v ->
                    emit(preset.copy(opacity = (10 + v) / 100f))
                    "${10 + v}%"
                })

                if (isPencil) {
                    val curFeather = (preset.feather * 100f).roundToInt().coerceIn(0, 100)
                    col.addView(sliderRow(context, context.getString(R.string.brush_feather), "$curFeather%", 100, curFeather) { v ->
                        emit(preset.copy(feather = v / 100f))
                        "$v%"
                    })
                }

                if (isHl) {
                    col.addView(switchRow(context, context.getString(R.string.brush_round_ends), preset.roundCap) {
                        emit(preset.copy(roundCap = it))
                    })
                }

                col.addView(sectionLabel(context, context.getString(R.string.brush_line_style)))
                col.addView(chipChoiceRow(
                    context = context,
                    items = StrokeStyle.entries.map { it to LocalizedLabels.strokeStyle(context, it) },
                    selected = preset.style
                ) { st -> emit(preset.copy(style = st)) })

                col.addView(sliderRow(context, context.getString(R.string.brush_stability), "${preset.smoothing}", 5, preset.smoothing.coerceIn(0, 5)) { v ->
                    emit(preset.copy(smoothing = v))
                    "$v"
                })

                col.addView(switchRow(context, context.getString(R.string.brush_straight_line), preset.straightLine) {
                    emit(preset.copy(straightLine = it))
                })
            }

            EditorToolSlot.TAPE -> {
                val curW = preset.width.roundToInt().coerceIn(20, 76)
                col.addView(sliderRow(context, context.getString(R.string.brush_tape_width), "${curW}pt", 56, curW - 20) { v ->
                    emit(preset.copy(width = (20 + v).toFloat()))
                    "${20 + v}pt"
                })
                col.addView(switchRow(context, context.getString(R.string.brush_round_ends), preset.roundCap) {
                    emit(preset.copy(roundCap = it))
                })
                col.addView(sectionLabel(context, context.getString(R.string.brush_tape_pattern)))
                col.addView(chipChoiceRow(
                    context = context,
                    items = TapePattern.entries.map { it to LocalizedLabels.tapePattern(context, it) },
                    selected = preset.tapePattern
                ) { pat -> emit(preset.copy(tapePattern = pat)) })

                col.addView(sectionLabel(context, context.getString(R.string.brush_tape_mode)))
                col.addView(chipChoiceRow(
                    context = context,
                    items = listOf(
                        TapeDrawMode.DRAW to context.getString(R.string.tape_mode_draw),
                        TapeDrawMode.STRAIGHT_LINE to context.getString(R.string.tape_mode_line),
                        TapeDrawMode.RECTANGLE to context.getString(R.string.tape_mode_rect)
                    ),
                    selected = preset.tapeDrawMode
                ) { m -> emit(preset.copy(tapeDrawMode = m)) })

                val visRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, UiUtils.dp(context, 8), 0, UiUtils.dp(context, 4))
                }
                visRow.addView(MaterialButton(context).apply {
                    text = context.getString(R.string.brush_show_all_tape)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = UiUtils.dp(context, 8)
                    }
                    setOnClickListener { onShowAllTape(); sheet.dismiss() }
                })
                visRow.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                    text = context.getString(R.string.brush_hide_all_tape)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener { onHideAllTape(); sheet.dismiss() }
                })
                col.addView(visRow)
            }

            EditorToolSlot.ERASER -> {
                col.addView(switchRow(context, context.getString(R.string.brush_precision_eraser), preset.eraserPrecision) {
                    emit(preset.copy(eraserPrecision = it))
                })
                lateinit var hlSwitch: MaterialSwitch
                lateinit var tapeSwitch: MaterialSwitch
                lateinit var shapeSwitch: MaterialSwitch
                var suppressToggle = false

                fun makeExclusiveEraserRow(
                    title: String,
                    initialChecked: Boolean,
                    onAssign: (MaterialSwitch) -> Unit,
                    onToggle: (Boolean) -> Unit
                ) {
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, UiUtils.dp(context, 4), 0, UiUtils.dp(context, 4))
                    }
                    row.addView(TextView(context).apply {
                        text = title; textSize = 14f
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    val sw = MaterialSwitch(context).apply {
                        isChecked = initialChecked
                        setOnCheckedChangeListener { _, checked ->
                            if (suppressToggle) return@setOnCheckedChangeListener
                            onToggle(checked)
                        }
                    }
                    onAssign(sw)
                    row.addView(sw)
                    col.addView(row)
                }

                makeExclusiveEraserRow(context.getString(R.string.brush_erase_hl_only), preset.eraserHighlightOnly, { hlSwitch = it }) { checked ->
                    if (checked) {
                        suppressToggle = true
                        tapeSwitch.isChecked = false
                        shapeSwitch.isChecked = false
                        suppressToggle = false
                    }
                    emit(
                        preset.copy(
                            eraserHighlightOnly = checked,
                            eraserTapeOnly = if (checked) false else preset.eraserTapeOnly,
                            eraserShapesOnly = if (checked) false else preset.eraserShapesOnly
                        )
                    )
                }

                makeExclusiveEraserRow(context.getString(R.string.brush_erase_tape_only), preset.eraserTapeOnly, { tapeSwitch = it }) { checked ->
                    if (checked) {
                        suppressToggle = true
                        hlSwitch.isChecked = false
                        shapeSwitch.isChecked = false
                        suppressToggle = false
                    }
                    emit(
                        preset.copy(
                            eraserTapeOnly = checked,
                            eraserHighlightOnly = if (checked) false else preset.eraserHighlightOnly,
                            eraserShapesOnly = if (checked) false else preset.eraserShapesOnly
                        )
                    )
                }

                makeExclusiveEraserRow(context.getString(R.string.brush_erase_shapes_only), preset.eraserShapesOnly, { shapeSwitch = it }) { checked ->
                    if (checked) {
                        suppressToggle = true
                        hlSwitch.isChecked = false
                        tapeSwitch.isChecked = false
                        suppressToggle = false
                    }
                    emit(
                        preset.copy(
                            eraserShapesOnly = checked,
                            eraserHighlightOnly = if (checked) false else preset.eraserHighlightOnly,
                            eraserTapeOnly = if (checked) false else preset.eraserTapeOnly
                        )
                    )
                }

                col.addView(switchRow(context, context.getString(R.string.brush_auto_deselect), preset.eraserAutoDeselect) {
                    emit(preset.copy(eraserAutoDeselect = it))
                })
                col.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                    text = context.getString(R.string.brush_clear_page)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = UiUtils.dp(context, 10)
                    }
                    setOnClickListener { sheet.dismiss(); onClearPage() }
                })
            }

            EditorToolSlot.SHAPE -> {
                addShapeStyleControls(
                    context = context,
                    col = col,
                    palettes = globalPalettes,
                    initialType = preset.shapeType,
                    initialBorderWidth = preset.width,
                    initialBorderColor = preset.color,
                    initialBorderGradEnd = preset.shapeBorderGradientEndColor,
                    initialBorderGradAngle = preset.shapeBorderGradientAngle,
                    initialFillColor = preset.shapeFillColor,
                    initialFillGradEnd = preset.shapeGradientEndColor,
                    initialFillGradAngle = preset.shapeFillGradientAngle,
                    initialShadow = preset.shapeHasShadow,
                    onChange = { st, bw, bc, bge, bga, fc, fge, fga, sh ->
                        emit(
                            preset.copy(
                                shapeType = st,
                                width = bw,
                                color = bc,
                                shapeBorderGradientEndColor = bge,
                                shapeBorderGradientAngle = bga,
                                shapeFillColor = fc,
                                shapeGradientEndColor = fge,
                                shapeFillGradientAngle = fga,
                                shapeHasShadow = sh
                            )
                        )
                    }
                )
            }

            EditorToolSlot.TEXT -> {
                val fs = preset.textFontSize.roundToInt().coerceIn(14, 64)
                col.addView(sliderRow(context, context.getString(R.string.default_font_size_label), "${fs}pt", 50, fs - 14) { v ->
                    emit(preset.copy(textFontSize = (14 + v).toFloat()))
                    "${14 + v}pt"
                })
                col.addView(switchRow(context, context.getString(R.string.brush_text_fit_page), preset.textFitToPage) {
                    emit(preset.copy(textFitToPage = it))
                })
                col.addView(switchRow(context, context.getString(R.string.brush_text_bold), preset.textBold) {
                    emit(preset.copy(textBold = it))
                })
                col.addView(switchRow(context, context.getString(R.string.brush_text_italic), preset.textItalic) {
                    emit(preset.copy(textItalic = it))
                })
                col.addView(switchRow(context, context.getString(R.string.brush_text_underline), preset.textUnderline) {
                    emit(preset.copy(textUnderline = it))
                })
            }

            EditorToolSlot.LASER -> {
                col.addView(sectionLabel(context, context.getString(R.string.laser_mode_label)))
                col.addView(chipChoiceRow(
                    context = context,
                    items = listOf(
                        true to context.getString(R.string.laser_mode_tail),
                        false to context.getString(R.string.laser_mode_dot)
                    ),
                    selected = preset.laserTail
                ) { tail -> emit(preset.copy(laserTail = tail)) })

                val curW = preset.width.roundToInt().coerceIn(3, 16)
                col.addView(sliderRow(context, context.getString(R.string.laser_beam_size), "${curW}pt", 13, curW - 3) { v ->
                    emit(preset.copy(width = (3 + v).toFloat()))
                    "${3 + v}pt"
                })

                val curTenths = ((preset.laserDurationMs / 100L).toInt()).coerceIn(10, 50)
                col.addView(sliderRow(context, context.getString(R.string.laser_fade_duration), "${curTenths / 10f}s", 40, curTenths - 10) { v ->
                    val ms = (10 + v) * 100L
                    emit(preset.copy(laserDurationMs = ms))
                    "${(10 + v) / 10f}s"
                })
            }

            EditorToolSlot.LASSO -> {
                col.addView(switchRow(context, context.getString(R.string.brush_lasso_box_mode), preset.lassoBoxMode) {
                    emit(preset.copy(lassoBoxMode = it))
                })
                col.addView(sectionLabel(context, context.getString(R.string.brush_lasso_types)))
                col.addView(switchRow(context, context.getString(R.string.brush_lasso_ink), preset.lassoSelectInk) {
                    emit(preset.copy(lassoSelectInk = it))
                })
                col.addView(switchRow(context, context.getString(R.string.brush_lasso_hl), preset.lassoSelectHighlighter) {
                    emit(preset.copy(lassoSelectHighlighter = it))
                })
                col.addView(switchRow(context, context.getString(R.string.brush_lasso_tape), preset.lassoSelectTape) {
                    emit(preset.copy(lassoSelectTape = it))
                })
                col.addView(switchRow(context, context.getString(R.string.brush_lasso_objects), preset.lassoSelectObjects) {
                    emit(preset.copy(lassoSelectObjects = it))
                })
                if (hasClipboard) {
                    col.addView(MaterialButton(context).apply {
                        text = context.getString(R.string.brush_paste_selection)
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = UiUtils.dp(context, 10)
                        }
                        setOnClickListener { onPasteLasso(); sheet.dismiss() }
                    })
                }
            }

            else -> Unit
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, UiUtils.dp(context, 12), 0, 0)
        }
        val handle = UiUtils.sheetDragHandle(context)
        val scroller = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            addView(col)
        }
        UiUtils.attachSheetScrollGuard(sheet, scroller, handle)
        root.addView(handle)
        root.addView(scroller)
        sheet.setContentView(root)
        UiUtils.configureBottomSheet(sheet, context)
        sheet.show()
    }

    private fun <T> chipChoiceRow(
        context: Context,
        items: List<Pair<T, String>>,
        selected: T,
        onPick: (T) -> Unit
    ): HorizontalScrollView {
        var cur = selected
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, UiUtils.dp(context, 4), 0, UiUtils.dp(context, 10))
        }
        val views = mutableListOf<Pair<T, TextView>>()
        fun refresh() {
            val activeBg = UiUtils.themeColor(context, MaterialR.attr.colorPrimaryContainer, Color.LTGRAY)
            val activeFg = UiUtils.themeColor(context, MaterialR.attr.colorOnPrimaryContainer, Color.BLACK)
            val normalBg = UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.DKGRAY)
            val normalFg = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
            views.forEach { (v, tv) ->
                val sel = v == cur
                tv.setTextColor(if (sel) activeFg else normalFg)
                tv.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = UiUtils.dpF(context, 14f)
                    setColor(if (sel) activeBg else normalBg)
                }
            }
        }
        items.forEach { (value, label) ->
            val tv = TextView(context).apply {
                text = label; textSize = 12f
                setPadding(UiUtils.dp(context, 12), UiUtils.dp(context, 6), UiUtils.dp(context, 12), UiUtils.dp(context, 6))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = UiUtils.dp(context, 6)
                }
                setOnClickListener { cur = value; refresh(); onPick(value) }
            }
            views.add(value to tv)
            row.addView(tv)
        }
        refresh()
        return HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(row) }
    }

    private fun iconColorSwatchRow(
        context: Context,
        selected: Int,
        globalPalettes: List<ColorPalette>,
        onPick: (Int) -> Unit
    ): HorizontalScrollView {
        var cur = selected
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiUtils.dp(context, 4), 0, UiUtils.dp(context, 10))
        }
        val primary = UiUtils.colorPrimary(context)
        val views = mutableListOf<Pair<Int, TextView>>()
        fun refresh() {
            views.forEach { (c, tv) ->
                val sel = c == cur
                tv.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (c == 0) UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.LTGRAY) else c)
                    setStroke(UiUtils.dp(context, if (sel) 3 else 1), if (sel) primary else Color.argb(90, 128, 128, 128))
                }
            }
        }
        val sz = UiUtils.dp(context, 28)
        ICON_TINT_SWATCHES.forEach { c ->
            val tv = TextView(context).apply {
                text = if (c == 0) "A" else ""
                textSize = 11f; gravity = Gravity.CENTER
                setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = UiUtils.dp(context, 8) }
                setOnClickListener { cur = c; refresh(); onPick(c) }
            }
            views.add(c to tv)
            row.addView(tv)
        }
        row.addView(TextView(context).apply {
            text = "+"; textSize = 14f; gravity = Gravity.CENTER
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.LTGRAY))
                setStroke(UiUtils.dp(context, 1), Color.argb(90, 128, 128, 128))
            }
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            setOnClickListener {
                ColorPickerDialog.showWithPalettes(
                    context = context,
                    title = context.getString(R.string.brush_tool_icon_color_title),
                    initialColor = if (cur == 0) primary else cur,
                    palettes = globalPalettes
                ) { picked ->
                    cur = picked; refresh(); onPick(picked)
                }
            }
        })
        refresh()
        return HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(row) }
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

    /** Bottom sheet to edit an existing selected Shape object's type, border, fill, gradients, angles & shadow live! */
    fun showShapeObjectEditor(
        context: Context,
        initialObj: PageObject,
        globalPalettes: List<ColorPalette>,
        onObjChanged: (PageObject) -> Unit
    ) {
        var cur = initialObj
        val sheet = BottomSheetDialog(context)
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 18)
            setPadding(p, p, p, UiUtils.dp(context, 24))
        }
        col.addView(TextView(context).apply {
            text = context.getString(R.string.shape_edit_style_title)
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, UiUtils.dp(context, 8))
        })
        addShapeStyleControls(
            context = context,
            col = col,
            palettes = globalPalettes,
            initialType = cur.shapeType ?: "rectangle",
            initialBorderWidth = cur.strokeWidth,
            initialBorderColor = cur.color,
            initialBorderGradEnd = cur.borderGradientEndColor,
            initialBorderGradAngle = cur.borderGradientAngle,
            initialFillColor = cur.fillColor,
            initialFillGradEnd = cur.gradientEndColor,
            initialFillGradAngle = cur.fillGradientAngle,
            initialShadow = cur.hasShadow,
            onChange = { st, bw, bc, bge, bga, fc, fge, fga, sh ->
                cur = cur.copy(
                    shapeType = st,
                    strokeWidth = bw,
                    color = bc,
                    borderGradientEndColor = bge,
                    borderGradientAngle = bga,
                    fillColor = fc,
                    gradientEndColor = fge,
                    fillGradientAngle = fga,
                    hasShadow = sh
                )
                onObjChanged(cur)
            }
        )
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, UiUtils.dp(context, 12), 0, 0)
        }
        val handle = UiUtils.sheetDragHandle(context)
        val scroller = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            addView(col)
        }
        UiUtils.attachSheetScrollGuard(sheet, scroller, handle)
        root.addView(handle)
        root.addView(scroller)
        sheet.setContentView(root)
        UiUtils.configureBottomSheet(sheet, context)
        sheet.show()
    }

    private fun addShapeStyleControls(
        context: Context,
        col: LinearLayout,
        palettes: List<ColorPalette>,
        initialType: String,
        initialBorderWidth: Float,
        initialBorderColor: Int,
        initialBorderGradEnd: Int,
        initialBorderGradAngle: Float,
        initialFillColor: Int,
        initialFillGradEnd: Int,
        initialFillGradAngle: Float,
        initialShadow: Boolean,
        onChange: (
            shapeType: String,
            borderWidth: Float,
            borderColor: Int,
            borderGradEnd: Int,
            borderGradAngle: Float,
            fillColor: Int,
            fillGradEnd: Int,
            fillGradAngle: Float,
            hasShadow: Boolean
        ) -> Unit
    ) {
        var shapeType = initialType
        var borderWidth = initialBorderWidth
        var borderColor = initialBorderColor
        var borderGradEnd = initialBorderGradEnd
        var borderGradAngle = initialBorderGradAngle
        var fillColor = initialFillColor
        var fillGradEnd = initialFillGradEnd
        var fillGradAngle = initialFillGradAngle
        var hasShadow = initialShadow

        fun emitAll() = onChange(
            shapeType, borderWidth, borderColor, borderGradEnd, borderGradAngle,
            fillColor, fillGradEnd, fillGradAngle, hasShadow
        )

        fun colorPickerRow(label: String, getColor: () -> Int, allowNone: Boolean, onPicked: (Int) -> Unit): LinearLayout {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, UiUtils.dp(context, 5), 0, UiUtils.dp(context, 5))
            }
            val dot = android.view.View(context).apply {
                val s = UiUtils.dp(context, 24)
                layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = UiUtils.dp(context, 10) }
            }
            fun updateDot() {
                val c = getColor()
                dot.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (c != 0) c else Color.TRANSPARENT)
                    setStroke(UiUtils.dp(context, 1), Color.argb(110, 128, 128, 128))
                }
            }
            updateDot()
            row.addView(dot)
            row.addView(TextView(context).apply {
                text = label
                textSize = 14f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                text = context.getString(R.string.pick)
                textSize = 12f
                setPadding(UiUtils.dp(context, 12), 0, UiUtils.dp(context, 12), 0)
                setOnClickListener {
                    ColorPickerDialog.showWithPalettes(context, label, getColor(), palettes, allowNone, allowAlpha = true) { c ->
                        onPicked(c)
                        updateDot()
                    }
                }
            })
            return row
        }

        col.addView(sectionLabel(context, context.getString(R.string.shape_type_label)))
        col.addView(chipChoiceRow(
            context = context,
            items = listOf(
                "rectangle" to context.getString(R.string.shape_rect),
                "rounded_rect" to context.getString(R.string.shape_rounded),
                "circle" to context.getString(R.string.shape_circle),
                "ellipse" to context.getString(R.string.shape_ellipse),
                "triangle" to context.getString(R.string.shape_triangle),
                "diamond" to context.getString(R.string.shape_diamond),
                "pentagon" to context.getString(R.string.shape_pentagon),
                "hexagon" to context.getString(R.string.shape_hexagon),
                "star" to context.getString(R.string.shape_star),
                "arrow" to context.getString(R.string.shape_arrow)
            ),
            selected = shapeType
        ) { st -> shapeType = st; emitAll() })

        // ---- Border Section ----
        col.addView(sectionLabel(context, context.getString(R.string.shape_border_label)))
        val bw = borderWidth.roundToInt().coerceIn(0, 24)
        col.addView(sliderRow(context, context.getString(R.string.shape_border_thickness), "${bw}pt", 24, bw) { v ->
            borderWidth = v.toFloat()
            emitAll()
            "${v}pt"
        })
        col.addView(colorPickerRow(context.getString(R.string.shape_border_color), { borderColor }, allowNone = false) { c ->
            borderColor = c
            emitAll()
        })
        col.addView(switchRow(context, context.getString(R.string.shape_border_gradient), borderGradEnd != 0) { on ->
            borderGradEnd = if (on) (if (borderGradEnd != 0) borderGradEnd else Color.parseColor("#FF7C3AED")) else 0
            emitAll()
        })
        col.addView(colorPickerRow(context.getString(R.string.shape_border_grad_end), { borderGradEnd }, allowNone = true) { c ->
            borderGradEnd = c
            emitAll()
        })
        val bga = borderGradAngle.roundToInt().coerceIn(0, 360)
        col.addView(sliderRow(context, context.getString(R.string.shape_border_grad_angle), "${bga}°", 360, bga) { v ->
            borderGradAngle = v.toFloat()
            emitAll()
            "${v}°"
        })

        // ---- Fill Section ----
        col.addView(sectionLabel(context, context.getString(R.string.shape_fill_label)))
        col.addView(switchRow(context, context.getString(R.string.shape_fill_enable), fillColor != 0) { on ->
            fillColor = if (on) (if (fillColor != 0) fillColor else Color.argb(96, Color.red(borderColor), Color.green(borderColor), Color.blue(borderColor))) else 0
            if (!on) fillGradEnd = 0
            emitAll()
        })
        col.addView(colorPickerRow(context.getString(R.string.shape_fill_color), { fillColor }, allowNone = true) { c ->
            fillColor = c
            emitAll()
        })
        col.addView(switchRow(context, context.getString(R.string.shape_fill_gradient), fillGradEnd != 0) { on ->
            fillGradEnd = if (on) (if (fillGradEnd != 0) fillGradEnd else Color.parseColor("#FF7C3AED")) else 0
            if (on && fillColor == 0) fillColor = borderColor
            emitAll()
        })
        col.addView(colorPickerRow(context.getString(R.string.shape_fill_grad_end), { fillGradEnd }, allowNone = true) { c ->
            fillGradEnd = c
            if (c != 0 && fillColor == 0) fillColor = borderColor
            emitAll()
        })
        val fga = fillGradAngle.roundToInt().coerceIn(0, 360)
        col.addView(sliderRow(context, context.getString(R.string.shape_fill_grad_angle), "${fga}°", 360, fga) { v ->
            fillGradAngle = v.toFloat()
            emitAll()
            "${v}°"
        })

        // ---- Shadow ----
        col.addView(sectionLabel(context, context.getString(R.string.shape_effects_label)))
        col.addView(switchRow(context, context.getString(R.string.shape_drop_shadow), hasShadow) { on ->
            hasShadow = on
            emitAll()
        })
    }
}
