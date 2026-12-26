package com.zerokun265.znotes

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.TooltipCompat
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.DefaultPalettes
import com.zerokun265.znotes.core.EditorToolSlot
import com.zerokun265.znotes.core.ToolPreset
import java.util.UUID
import kotlin.math.abs
import kotlin.math.round

/**
 * Compact 3-zone sliding FreeNotes-style editor tool strip:
 * - **Left zone**: scrollable tool preset icons (opaque elevated surface).
 * - **Middle zone**: scrollable color palette + **Global Quick Sizes** that
 *   slide cleanly *underneath* both the tools on the left and the pinned
 *   Customize button on the right.
 * - **Right zone**: permanently pinned Customize Toolbar button.
 */
class EditorToolbarHelper(
    private val context: Context,
    private var settings: AppSettings,
    private val onPresetSelected: (ToolPreset) -> Unit,
    private val onConfigurePreset: (ToolPreset) -> Unit,
    private val onPresetMutated: (ToolPreset) -> Unit,
    private val onGlobalQuickSizesChanged: (List<Float>) -> Unit,
    private val onAddColorToPalette: (paletteId: String, color: Int) -> Unit,
    private val onRemoveColorFromPalette: (paletteId: String, color: Int) -> Unit,
    private val onAddPreset: (ToolPreset) -> Unit,
    private val onToggleRuler: () -> Boolean,
    private val onInsertImage: () -> Unit,
    private val onInsertSticker: () -> Unit,
    private val onInsertStickyNote: () -> Unit,
    private val onInsertLatex: () -> Unit = {},
    private val onInsertLink: () -> Unit,
    private val onPickScreenColor: () -> Unit = {},
    private val onOpenPalettes: (ToolPreset) -> Unit,
    private val onCustomizeToolbar: () -> Unit
) {
    private var activePresetId: String = settings.activeToolPresetId
    private var rulerActive = false

    private val toolsRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(UiUtils.dp(context, 6), UiUtils.dp(context, 3), UiUtils.dp(context, 4), UiUtils.dp(context, 3))
    }

    private val propsRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(UiUtils.dp(context, 6), UiUtils.dp(context, 3), UiUtils.dp(context, 6), UiUtils.dp(context, 3))
    }

    private val presetButtons = mutableMapOf<String, Pair<ToolPreset, ImageButton>>()
    private var rulerButton: ImageButton? = null
    private val colorViews = mutableListOf<Pair<Int, View>>()
    private val widthViews = mutableListOf<Pair<Float, View>>()

    private class CappedHorizontalScrollView(ctx: Context, private val maxFraction: Float) : HorizontalScrollView(ctx) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val screenW = resources.displayMetrics.widthPixels
            val maxW = (screenW * maxFraction).toInt().coerceAtLeast(UiUtils.dp(context, 160))
            val specMode = MeasureSpec.getMode(widthMeasureSpec)
            val specSize = MeasureSpec.getSize(widthMeasureSpec)
            val cappedSpec = when (specMode) {
                MeasureSpec.AT_MOST, MeasureSpec.EXACTLY -> MeasureSpec.makeMeasureSpec(minOf(specSize, maxW), MeasureSpec.AT_MOST)
                else -> MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST)
            }
            super.onMeasure(cappedSpec, heightMeasureSpec)
        }
    }

    fun presets(): List<ToolPreset> = settings.toolPresets.ifEmpty { DefaultPalettes.defaultToolPresets() }

    fun activePreset(): ToolPreset {
        val list = presets()
        return list.firstOrNull { it.id == activePresetId && !isActionSlot(it.slot) }
            ?: list.firstOrNull { !isActionSlot(it.slot) }
            ?: DefaultPalettes.defaultPresetFor(EditorToolSlot.FOUNTAIN, "preset_fountain")
    }

    fun buildBar(): View {
        val barBg = ThemeHelper.barColor(context, settings)
        val dividerColor = UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.LTGRAY)
        val normalFg = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.DKGRAY)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(barBg)
            clipChildren = true
        }

        // Left zone: elevated opaque Tools scroller (middle zone slides cleanly underneath its right edge!)
        val leftContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(barBg)
            elevation = UiUtils.dpF(context, 3f)
        }
        val toolsScroller = CappedHorizontalScrollView(context, 0.62f).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(toolsRow)
        }
        leftContainer.addView(toolsScroller)
        leftContainer.addView(View(context).apply {
            setBackgroundColor(dividerColor)
            layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 1), UiUtils.dp(context, 22))
        })

        // Middle zone: Color palette + Global Quick Sizes sliding underneath both left & right zones
        val propsScroller = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            elevation = 0f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(propsRow)
        }

        // Right zone: permanently pinned Customize Toolbar button (middle zone slides underneath its left edge!)
        val rightContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(barBg)
            elevation = UiUtils.dpF(context, 3f)
            setPadding(0, UiUtils.dp(context, 3), UiUtils.dp(context, 5), UiUtils.dp(context, 3))
        }
        rightContainer.addView(View(context).apply {
            setBackgroundColor(dividerColor)
            layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 1), UiUtils.dp(context, 22)).apply {
                marginEnd = UiUtils.dp(context, 4)
            }
        })
        rightContainer.addView(ImageButton(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_sort))
            contentDescription = context.getString(R.string.desc_customize_toolbar)
            TooltipCompat.setTooltipText(this, context.getString(R.string.desc_customize_toolbar))
            background = null
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = UiUtils.dp(context, 4)
            setPadding(pad, pad, pad, pad)
            imageTintList = ColorStateList.valueOf(normalFg)
            val s = UiUtils.dp(context, 30)
            layoutParams = LinearLayout.LayoutParams(s, s)
            setOnClickListener { onCustomizeToolbar() }
        })

        root.addView(leftContainer)
        root.addView(propsScroller)
        root.addView(rightContainer)

        rebuildContents()
        return root
    }

    fun updateSettings(newSettings: AppSettings) {
        settings = newSettings
        activePresetId = newSettings.activeToolPresetId
        rebuildContents()
    }

    fun syncSelectedPresetId(id: String) {
        activePresetId = id
        rebuildContents()
    }

    private fun rebuildContents() {
        toolsRow.removeAllViews()
        propsRow.removeAllViews()
        presetButtons.clear()
        colorViews.clear()
        widthViews.clear()
        rulerButton = null

        val list = presets()
        if (list.none { it.id == activePresetId }) {
            activePresetId = list.firstOrNull { !isActionSlot(it.slot) }?.id ?: list.first().id
        }

        list.forEach { preset ->
            val iconRes = iconFor(preset.slot)
            val slotName = LocalizedLabels.toolSlot(context, preset.slot)
            when (preset.slot) {
                EditorToolSlot.IMAGE -> addActionButton(toolsRow, iconRes, slotName, preset.iconColor, onInsertImage)
                EditorToolSlot.STICKER -> addActionButton(toolsRow, iconRes, slotName, preset.iconColor, onInsertSticker)
                EditorToolSlot.STICKY_NOTE -> addActionButton(toolsRow, iconRes, slotName, preset.iconColor, onInsertStickyNote)
                EditorToolSlot.LATEX -> addActionButton(toolsRow, iconRes, slotName, preset.iconColor, onInsertLatex)
                EditorToolSlot.LINK -> addActionButton(toolsRow, iconRes, slotName, preset.iconColor, onInsertLink)
                EditorToolSlot.RULER -> {
                    rulerButton = addActionButton(toolsRow, iconRes, slotName, preset.iconColor) {
                        rulerActive = onToggleRuler()
                        refresh()
                    }
                }
                EditorToolSlot.EYEDROPPER -> addActionButton(toolsRow, iconRes, slotName, preset.iconColor, onPickScreenColor)
                else -> addPresetButton(preset, iconRes)
            }
        }

        // "+" Add another tool preset instance
        toolsRow.addView(TextView(context).apply {
            text = "+"
            textSize = 15f
            gravity = Gravity.CENTER
            TooltipCompat.setTooltipText(this, context.getString(R.string.tooltip_add_tool_instance))
            setTextColor(UiUtils.colorPrimary(context))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.LTGRAY))
                setStroke(UiUtils.dp(context, 1), Color.argb(80, 128, 128, 128))
            }
            val s = UiUtils.dp(context, 24)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginStart = UiUtils.dp(context, 2); marginEnd = UiUtils.dp(context, 2) }
            setOnClickListener { promptAddToolPreset() }
        })

        // ---- Middle Sliding Zone: Global Palette + Swatches + Global Quick Sizes ----
        val curPreset = activePreset()
        val activePalette = settings.paletteById(curPreset.paletteId)
        addActionButton(propsRow, R.drawable.ic_eyedropper, context.getString(R.string.eyedropper_tool), 0) {
            onPickScreenColor()
        }
        addActionButton(propsRow, R.drawable.ic_palette, context.getString(R.string.tooltip_palette_named, activePalette.name), 0) {
            onOpenPalettes(activePreset())
        }

        val swatchSize = UiUtils.dp(context, 20)
        activePalette.colors.forEach { color ->
            val swatch = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(swatchSize, swatchSize).apply { marginEnd = UiUtils.dp(context, 5) }
                setOnClickListener { applyColorToActivePreset(color) }
                setOnLongClickListener {
                    if (activePalette.colors.size > 1) {
                        MaterialAlertDialogBuilder(context)
                            .setTitle(context.getString(R.string.remove_color_from_palette_q, activePalette.name))
                            .setPositiveButton(context.getString(R.string.remove)) { _, _ -> onRemoveColorFromPalette(activePalette.id, color) }
                            .setNegativeButton(context.getString(R.string.cancel), null)
                            .show()
                    }
                    true
                }
            }
            colorViews.add(color to swatch)
            propsRow.addView(swatch)
        }

        // "+" Picks a custom color AND appends it directly to this tool's global palette!
        propsRow.addView(TextView(context).apply {
            text = "+"; textSize = 13f; gravity = Gravity.CENTER
            TooltipCompat.setTooltipText(this, context.getString(R.string.add_color_to_palette, activePalette.name))
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.LTGRAY))
                setStroke(UiUtils.dp(context, 1), Color.argb(80, 128, 128, 128))
            }
            layoutParams = LinearLayout.LayoutParams(swatchSize, swatchSize).apply { marginEnd = UiUtils.dp(context, 5) }
            setOnClickListener {
                ColorPickerDialog.show(context, context.getString(R.string.add_color_to_palette, activePalette.name), activePreset().color) { picked ->
                    val targetPreset = resolveColorTargetPreset()
                    val palId = targetPreset.paletteId
                    onAddColorToPalette(palId, picked)
                    onPresetMutated(targetPreset.copy(color = picked))
                    Toast.makeText(context, context.getString(R.string.added_to_palette_toast, settings.paletteById(palId).name), Toast.LENGTH_SHORT).show()
                }
            }
        })

        propsRow.addView(divider())

        // Global quick sizes shared across ALL tools (including Eraser!)
        val widthChoices = settings.effectiveGlobalQuickSizes()
        val maxVisualW = (widthChoices.maxOrNull() ?: 24f).coerceAtLeast(24f)
        widthChoices.forEachIndexed { idx, w ->
            val dotDp = (((w / maxVisualW).coerceIn(0.08f, 1f)) * 12f + 4.5f).toInt().coerceIn(5, 17)
            val container = LinearLayout(context).apply {
                gravity = Gravity.CENTER
                TooltipCompat.setTooltipText(this, context.getString(R.string.tooltip_size_edit, w))
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 24), UiUtils.dp(context, 24)).apply { marginEnd = UiUtils.dp(context, 3) }
                setOnClickListener {
                    val cur = activePreset()
                    if (abs(cur.width - w) < 0.8f) {
                        promptEditGlobalSize(idx, w)
                    } else {
                        onPresetMutated(cur.copy(width = w))
                    }
                }
                setOnLongClickListener {
                    promptEditGlobalSize(idx, w)
                    true
                }
            }
            container.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, dotDp), UiUtils.dp(context, dotDp))
            })
            widthViews.add(w to container)
            propsRow.addView(container)
        }

        // "+" Add another global size
        propsRow.addView(TextView(context).apply {
            text = "+"; textSize = 13f; gravity = Gravity.CENTER
            TooltipCompat.setTooltipText(this, context.getString(R.string.tooltip_add_global_size))
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.LTGRAY))
                setStroke(UiUtils.dp(context, 1), Color.argb(80, 128, 128, 128))
            }
            layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 20), UiUtils.dp(context, 20)).apply { marginEnd = UiUtils.dp(context, 4) }
            setOnClickListener { promptAddGlobalSize() }
        })

        refresh()
    }

    private fun promptEditGlobalSize(index: Int, currentVal: Float) {
        val maxW = 60f
        var picked = currentVal.coerceIn(1f, maxW)
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20)
            setPadding(p, UiUtils.dp(context, 12), p, UiUtils.dp(context, 8))
        }
        val label = TextView(context).apply {
            text = "${String.format("%.1f", picked)} pt"
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
        }
        val slider = com.google.android.material.slider.Slider(context).apply {
            valueFrom = 1f
            valueTo = maxW
            stepSize = 0.5f
            value = (round(picked * 2f) / 2f).coerceIn(1f, maxW)
            addOnChangeListener { _, v, _ ->
                picked = v
                label.text = "${String.format("%.1f", v)} pt"
            }
        }
        col.addView(label)
        col.addView(slider)

        val sizes = settings.effectiveGlobalQuickSizes().toMutableList()
        val builder = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.customize_global_size_title))
            .setView(col)
            .setPositiveButton(context.getString(R.string.save)) { _, _ ->
                if (index in sizes.indices) sizes[index] = picked
                onGlobalQuickSizesChanged(sizes)
                onPresetMutated(activePreset().copy(width = picked))
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
        if (sizes.size > 1) {
            builder.setNeutralButton(context.getString(R.string.remove)) { _, _ ->
                if (index in sizes.indices) sizes.removeAt(index)
                onGlobalQuickSizesChanged(sizes)
            }
        }
        builder.show()
    }

    private fun promptAddGlobalSize() {
        val maxW = 60f
        var picked = activePreset().width.coerceIn(1f, maxW)
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20)
            setPadding(p, UiUtils.dp(context, 12), p, UiUtils.dp(context, 8))
        }
        val label = TextView(context).apply {
            text = "${String.format("%.1f", picked)} pt"
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
        }
        val slider = com.google.android.material.slider.Slider(context).apply {
            valueFrom = 1f
            valueTo = maxW
            stepSize = 0.5f
            value = (round(picked * 2f) / 2f).coerceIn(1f, maxW)
            addOnChangeListener { _, v, _ ->
                picked = v
                label.text = "${String.format("%.1f", v)} pt"
            }
        }
        col.addView(label)
        col.addView(slider)

        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.add_global_size_title))
            .setView(col)
            .setPositiveButton(context.getString(R.string.add_label)) { _, _ ->
                val nextSizes = (settings.effectiveGlobalQuickSizes() + picked).sorted()
                onGlobalQuickSizesChanged(nextSizes)
                onPresetMutated(activePreset().copy(width = picked))
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    private fun resolveColorTargetPreset(): ToolPreset {
        var cur = activePreset()
        if (cur.slot == EditorToolSlot.ERASER || cur.slot == EditorToolSlot.HAND || cur.slot == EditorToolSlot.LASSO) {
            cur = presets().firstOrNull { it.slot == EditorToolSlot.FOUNTAIN || it.slot == EditorToolSlot.BALLPOINT } ?: cur
            activePresetId = cur.id
            onPresetSelected(cur)
        }
        return cur
    }

    private fun applyColorToActivePreset(color: Int) {
        val target = resolveColorTargetPreset()
        onPresetMutated(target.copy(color = color))
    }

    private fun promptAddToolPreset() {
        val addable = listOf(
            EditorToolSlot.FOUNTAIN,
            EditorToolSlot.BALLPOINT,
            EditorToolSlot.PENCIL,
            EditorToolSlot.HIGHLIGHTER,
            EditorToolSlot.TAPE,
            EditorToolSlot.ERASER,
            EditorToolSlot.LASSO,
            EditorToolSlot.LASER,
            EditorToolSlot.SHAPE,
            EditorToolSlot.TEXT
        )
        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.add_tool_to_toolbar_title))
            .setItems(addable.map { LocalizedLabels.toolSlot(context, it) }.toTypedArray()) { _, idx ->
                val slot = addable[idx]
                val newPreset = DefaultPalettes.defaultPresetFor(slot, "preset_${UUID.randomUUID().toString().take(8)}")
                onAddPreset(newPreset)
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    private fun isActionSlot(slot: EditorToolSlot): Boolean = slot in setOf(
        EditorToolSlot.LATEX, EditorToolSlot.IMAGE, EditorToolSlot.STICKER, EditorToolSlot.STICKY_NOTE, EditorToolSlot.LINK, EditorToolSlot.RULER, EditorToolSlot.EYEDROPPER
    )

    private fun isConfigurable(slot: EditorToolSlot): Boolean = slot in setOf(
        EditorToolSlot.FOUNTAIN, EditorToolSlot.BALLPOINT, EditorToolSlot.PENCIL, EditorToolSlot.HIGHLIGHTER,
        EditorToolSlot.TAPE, EditorToolSlot.ERASER, EditorToolSlot.LASER, EditorToolSlot.LASSO,
        EditorToolSlot.SHAPE, EditorToolSlot.TEXT
    )

    private fun iconFor(slot: EditorToolSlot): Int = when (slot) {
        EditorToolSlot.FOUNTAIN -> R.drawable.ic_fountain
        EditorToolSlot.BALLPOINT -> R.drawable.ic_pen
        EditorToolSlot.PENCIL -> R.drawable.ic_pencil
        EditorToolSlot.HIGHLIGHTER -> R.drawable.ic_highlighter
        EditorToolSlot.TAPE -> R.drawable.ic_tape
        EditorToolSlot.ERASER -> R.drawable.ic_eraser
        EditorToolSlot.LASSO -> R.drawable.ic_lasso
        EditorToolSlot.LASER -> R.drawable.ic_laser
        EditorToolSlot.SHAPE -> R.drawable.ic_shapes
        EditorToolSlot.TEXT -> R.drawable.ic_text
        EditorToolSlot.LATEX -> R.drawable.ic_latex
        EditorToolSlot.STICKY_NOTE -> R.drawable.ic_sticky_note
        EditorToolSlot.IMAGE -> R.drawable.ic_image
        EditorToolSlot.STICKER -> R.drawable.ic_sticker
        EditorToolSlot.LINK -> R.drawable.ic_link
        EditorToolSlot.RULER -> R.drawable.ic_ruler
        EditorToolSlot.EYEDROPPER -> R.drawable.ic_eyedropper
        EditorToolSlot.HAND -> R.drawable.ic_pan
    }

    private fun addPresetButton(preset: ToolPreset, iconRes: Int) {
        val slotLabel = LocalizedLabels.toolSlot(context, preset.slot)
        val btn = ImageButton(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, iconRes))
            contentDescription = slotLabel
            TooltipCompat.setTooltipText(this, context.getString(R.string.tooltip_tool_tap_settings, slotLabel))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = UiUtils.dp(context, 4)
            setPadding(pad, pad, pad, pad)
            val s = UiUtils.dp(context, 30)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = UiUtils.dp(context, 2) }
            setOnClickListener {
                if (activePresetId == preset.id && isConfigurable(preset.slot)) {
                    onConfigurePreset(activePreset())
                } else {
                    activePresetId = preset.id
                    onPresetSelected(preset)
                    rebuildContents()
                }
            }
            setOnLongClickListener {
                if (isConfigurable(preset.slot)) {
                    activePresetId = preset.id
                    onPresetSelected(preset)
                    rebuildContents()
                    onConfigurePreset(preset)
                    true
                } else false
            }
        }
        presetButtons[preset.id] = preset to btn
        toolsRow.addView(btn)
    }

    private fun addActionButton(targetRow: LinearLayout, iconRes: Int, desc: String, iconColor: Int, onClick: () -> Unit): ImageButton {
        val normalFg = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.DKGRAY)
        val btn = ImageButton(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, iconRes))
            contentDescription = desc
            TooltipCompat.setTooltipText(this, desc)
            background = null
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = UiUtils.dp(context, 4)
            setPadding(pad, pad, pad, pad)
            imageTintList = ColorStateList.valueOf(if (iconColor != 0) iconColor else normalFg)
            val s = UiUtils.dp(context, 30)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = UiUtils.dp(context, 2) }
            setOnClickListener { onClick() }
        }
        targetRow.addView(btn)
        return btn
    }

    private fun divider() = View(context).apply {
        setBackgroundColor(UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.LTGRAY))
        layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 1), UiUtils.dp(context, 18)).apply {
            marginStart = UiUtils.dp(context, 3); marginEnd = UiUtils.dp(context, 5)
        }
    }

    private fun refresh() {
        val activeBg = UiUtils.themeColor(context, MaterialR.attr.colorPrimaryContainer, Color.LTGRAY)
        val activeFg = UiUtils.themeColor(context, MaterialR.attr.colorOnPrimaryContainer, Color.BLACK)
        val normalFg = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.DKGRAY)
        val primary = UiUtils.colorPrimary(context)
        val cur = activePreset()

        presetButtons.forEach { (id, pair) ->
            val (preset, btn) = pair
            val active = id == activePresetId
            val tint = when {
                preset.iconColor != 0 -> preset.iconColor
                active -> activeFg
                else -> normalFg
            }
            btn.imageTintList = ColorStateList.valueOf(tint)
            btn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 9f)
                setColor(if (active) activeBg else Color.TRANSPARENT)
                if (active && preset.iconColor != 0) {
                    setStroke(UiUtils.dp(context, 2), preset.iconColor)
                }
            }
        }
        rulerButton?.let { btn ->
            btn.imageTintList = ColorStateList.valueOf(if (rulerActive) activeFg else normalFg)
            btn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE; cornerRadius = UiUtils.dpF(context, 9f)
                setColor(if (rulerActive) activeBg else Color.TRANSPARENT)
            }
        }

        colorViews.forEach { (color, v) ->
            val selected = color == cur.color
            v.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(color)
                setStroke(UiUtils.dp(context, if (selected) 3 else 1), if (selected) primary else Color.argb(70, 128, 128, 128))
            }
        }

        widthViews.forEach { (w, container) ->
            val selected = abs(w - cur.width) < 1.2f
            container.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(if (selected) activeBg else Color.TRANSPARENT)
            }
            val dot = (container as LinearLayout).getChildAt(0)
            dot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(if (selected) activeFg else normalFg)
            }
        }
    }
}
