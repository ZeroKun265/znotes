package com.zerokun265.znotes

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageButton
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

/**
 * Multi-instance FreeNotes-style editor tool strip.
 * Each button is an individual [ToolPreset] referencing a global shared palette
 * via [ToolPreset.paletteId]. Adding a custom color via `+` appends that color
 * directly into the active global palette so every tool using that palette sees it.
 */
class EditorToolbarHelper(
    private val context: Context,
    private var settings: AppSettings,
    private val onPresetSelected: (ToolPreset) -> Unit,
    private val onConfigurePreset: (ToolPreset) -> Unit,
    private val onPresetMutated: (ToolPreset) -> Unit,
    private val onAddColorToPalette: (paletteId: String, color: Int) -> Unit,
    private val onRemoveColorFromPalette: (paletteId: String, color: Int) -> Unit,
    private val onAddPreset: (ToolPreset) -> Unit,
    private val onToggleRuler: () -> Boolean,
    private val onInsertImage: () -> Unit,
    private val onInsertSticker: () -> Unit,
    private val onInsertStickyNote: () -> Unit,
    private val onInsertLink: () -> Unit,
    private val onOpenPalettes: (ToolPreset) -> Unit,
    private val onCustomizeToolbar: () -> Unit
) {
    private var activePresetId: String = settings.activeToolPresetId
    private var rulerActive = false

    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 4), UiUtils.dp(context, 8), UiUtils.dp(context, 4))
    }
    private val presetButtons = mutableMapOf<String, Pair<ToolPreset, ImageButton>>()
    private var rulerButton: ImageButton? = null
    private val colorViews = mutableListOf<Pair<Int, View>>()
    private val widthViews = mutableListOf<Pair<Float, View>>()

    fun presets(): List<ToolPreset> = settings.toolPresets.ifEmpty { DefaultPalettes.defaultToolPresets() }

    fun activePreset(): ToolPreset {
        val list = presets()
        return list.firstOrNull { it.id == activePresetId && !isActionSlot(it.slot) }
            ?: list.firstOrNull { !isActionSlot(it.slot) }
            ?: DefaultPalettes.defaultPresetFor(EditorToolSlot.FOUNTAIN, "preset_fountain")
    }

    fun buildBar(): HorizontalScrollView {
        rebuildContents()
        return HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(ThemeHelper.barColor(context, settings))
            addView(row)
        }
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
        row.removeAllViews()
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
            when (preset.slot) {
                EditorToolSlot.IMAGE -> addActionButton(iconRes, preset.slot.label, preset.iconColor, onInsertImage)
                EditorToolSlot.STICKER -> addActionButton(iconRes, preset.slot.label, preset.iconColor, onInsertSticker)
                EditorToolSlot.STICKY_NOTE -> addActionButton(iconRes, preset.slot.label, preset.iconColor, onInsertStickyNote)
                EditorToolSlot.LINK -> addActionButton(iconRes, preset.slot.label, preset.iconColor, onInsertLink)
                EditorToolSlot.RULER -> {
                    rulerButton = addActionButton(iconRes, preset.slot.label, preset.iconColor) {
                        rulerActive = onToggleRuler()
                        refresh()
                    }
                }
                else -> addPresetButton(preset, iconRes)
            }
        }

        // "+" Add another tool preset instance
        row.addView(TextView(context).apply {
            text = "+"
            textSize = 17f
            gravity = Gravity.CENTER
            TooltipCompat.setTooltipText(this, "Add another tool instance")
            setTextColor(UiUtils.colorPrimary(context))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.LTGRAY))
                setStroke(UiUtils.dp(context, 1), Color.argb(80, 128, 128, 128))
            }
            val s = UiUtils.dp(context, 28)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginStart = UiUtils.dp(context, 3); marginEnd = UiUtils.dp(context, 4) }
            setOnClickListener { promptAddToolPreset() }
        })

        row.addView(divider())

        // Per-tool Global Palette switcher + swatches (shared globally across tools!)
        val curPreset = activePreset()
        val activePalette = settings.paletteById(curPreset.paletteId)
        addActionButton(R.drawable.ic_palette, "Palette: ${activePalette.name}", 0) {
            onOpenPalettes(activePreset())
        }

        val swatchSize = UiUtils.dp(context, 24)
        activePalette.colors.forEach { color ->
            val swatch = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(swatchSize, swatchSize).apply { marginEnd = UiUtils.dp(context, 6) }
                setOnClickListener { applyColorToActivePreset(color) }
                setOnLongClickListener {
                    if (activePalette.colors.size > 1) {
                        MaterialAlertDialogBuilder(context)
                            .setTitle("Remove color from ${activePalette.name}?")
                            .setPositiveButton("Remove") { _, _ -> onRemoveColorFromPalette(activePalette.id, color) }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                    true
                }
            }
            colorViews.add(color to swatch)
            row.addView(swatch)
        }

        // "+" Picks a custom color AND appends it directly to this tool's global palette!
        row.addView(TextView(context).apply {
            text = "+"; textSize = 14f; gravity = Gravity.CENTER
            TooltipCompat.setTooltipText(this, "Add color to ${activePalette.name}")
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.LTGRAY))
                setStroke(UiUtils.dp(context, 1), Color.argb(80, 128, 128, 128))
            }
            layoutParams = LinearLayout.LayoutParams(swatchSize, swatchSize).apply { marginEnd = UiUtils.dp(context, 6) }
            setOnClickListener {
                ColorPickerDialog.show(context, "Add color to ${activePalette.name}", activePreset().color) { picked ->
                    val targetPreset = resolveColorTargetPreset()
                    val palId = targetPreset.paletteId
                    onAddColorToPalette(palId, picked)
                    onPresetMutated(targetPreset.copy(color = picked))
                    Toast.makeText(context, "Added to ${settings.paletteById(palId).name}", Toast.LENGTH_SHORT).show()
                }
            }
        })

        row.addView(divider())

        val widthChoices = curPreset.effectiveQuickSizes()
        val maxW = maxWidthFor(curPreset.slot)
        widthChoices.forEachIndexed { idx, w ->
            val dotDp = (((w / maxW).coerceIn(0.05f, 1f)) * 13f + 5.5f).toInt().coerceIn(5, 19)
            val container = LinearLayout(context).apply {
                gravity = Gravity.CENTER
                TooltipCompat.setTooltipText(this, "${String.format("%.1f", w)} pt (tap again or hold to edit)")
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 28), UiUtils.dp(context, 28)).apply { marginEnd = UiUtils.dp(context, 4) }
                setOnClickListener {
                    val cur = activePreset()
                    if (kotlin.math.abs(cur.width - w) < 0.8f) {
                        promptEditQuickSize(cur, idx, w)
                    } else {
                        onPresetMutated(cur.copy(width = w))
                    }
                }
                setOnLongClickListener {
                    promptEditQuickSize(activePreset(), idx, w)
                    true
                }
            }
            container.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, dotDp), UiUtils.dp(context, dotDp))
            })
            widthViews.add(w to container)
            row.addView(container)
        }

        // "+" button to add more custom stroke sizes for this tool
        row.addView(TextView(context).apply {
            text = "+"; textSize = 14f; gravity = Gravity.CENTER
            TooltipCompat.setTooltipText(this, "Add custom size")
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.LTGRAY))
                setStroke(UiUtils.dp(context, 1), Color.argb(80, 128, 128, 128))
            }
            layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 24), UiUtils.dp(context, 24)).apply { marginEnd = UiUtils.dp(context, 4) }
            setOnClickListener { promptAddQuickSize(activePreset()) }
        })

        row.addView(divider())
        addActionButton(R.drawable.ic_sort, "Customize toolbar", 0, onCustomizeToolbar)
        refresh()
    }

    private fun maxWidthFor(slot: EditorToolSlot): Float = when (slot) {
        EditorToolSlot.HIGHLIGHTER, EditorToolSlot.TAPE, EditorToolSlot.ERASER -> 60f
        EditorToolSlot.LASER -> 20f
        else -> 32f
    }

    private fun promptEditQuickSize(preset: ToolPreset, index: Int, currentVal: Float) {
        val maxW = maxWidthFor(preset.slot)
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
            value = (kotlin.math.round(picked * 2f) / 2f).coerceIn(1f, maxW)
            addOnChangeListener { _, v, _ ->
                picked = v
                label.text = "${String.format("%.1f", v)} pt"
            }
        }
        col.addView(label)
        col.addView(slider)

        val sizes = preset.effectiveQuickSizes().toMutableList()
        val builder = MaterialAlertDialogBuilder(context)
            .setTitle("Customize Size")
            .setView(col)
            .setPositiveButton("Save") { _, _ ->
                if (index in sizes.indices) sizes[index] = picked
                onPresetMutated(preset.copy(width = picked, quickSizes = sizes))
                rebuildContents()
            }
            .setNegativeButton("Cancel", null)
        if (sizes.size > 1) {
            builder.setNeutralButton("Remove") { _, _ ->
                if (index in sizes.indices) sizes.removeAt(index)
                onPresetMutated(preset.copy(quickSizes = sizes))
                rebuildContents()
            }
        }
        builder.show()
    }

    private fun promptAddQuickSize(preset: ToolPreset) {
        val maxW = maxWidthFor(preset.slot)
        var picked = preset.width.coerceIn(1f, maxW)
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
            value = (kotlin.math.round(picked * 2f) / 2f).coerceIn(1f, maxW)
            addOnChangeListener { _, v, _ ->
                picked = v
                label.text = "${String.format("%.1f", v)} pt"
            }
        }
        col.addView(label)
        col.addView(slider)

        MaterialAlertDialogBuilder(context)
            .setTitle("Add Custom Size")
            .setView(col)
            .setPositiveButton("Add") { _, _ ->
                val nextSizes = (preset.effectiveQuickSizes() + picked).sorted()
                onPresetMutated(preset.copy(width = picked, quickSizes = nextSizes))
                rebuildContents()
            }
            .setNegativeButton("Cancel", null)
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
            EditorToolSlot.LASER
        )
        MaterialAlertDialogBuilder(context)
            .setTitle("Add Tool to Toolbar")
            .setItems(addable.map { it.label }.toTypedArray()) { _, idx ->
                val slot = addable[idx]
                val newPreset = DefaultPalettes.defaultPresetFor(slot, "preset_${UUID.randomUUID().toString().take(8)}")
                onAddPreset(newPreset)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun isActionSlot(slot: EditorToolSlot): Boolean = slot in setOf(
        EditorToolSlot.IMAGE, EditorToolSlot.STICKER, EditorToolSlot.STICKY_NOTE, EditorToolSlot.LINK, EditorToolSlot.RULER
    )

    private fun isConfigurable(slot: EditorToolSlot): Boolean = slot in setOf(
        EditorToolSlot.FOUNTAIN, EditorToolSlot.BALLPOINT, EditorToolSlot.PENCIL, EditorToolSlot.HIGHLIGHTER,
        EditorToolSlot.TAPE, EditorToolSlot.ERASER, EditorToolSlot.LASER, EditorToolSlot.LASSO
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
        EditorToolSlot.TEXT -> R.drawable.ic_text
        EditorToolSlot.STICKY_NOTE -> R.drawable.ic_sticky_note
        EditorToolSlot.IMAGE -> R.drawable.ic_image
        EditorToolSlot.STICKER -> R.drawable.ic_sticker
        EditorToolSlot.LINK -> R.drawable.ic_link
        EditorToolSlot.RULER -> R.drawable.ic_ruler
        EditorToolSlot.HAND -> R.drawable.ic_pan
    }

    private fun addPresetButton(preset: ToolPreset, iconRes: Int) {
        val btn = ImageButton(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, iconRes))
            contentDescription = preset.slot.label
            TooltipCompat.setTooltipText(this, "${preset.slot.label} (tap again for settings)")
            val s = UiUtils.dp(context, 34)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = UiUtils.dp(context, 3) }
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
        row.addView(btn)
    }

    private fun addActionButton(iconRes: Int, desc: String, iconColor: Int, onClick: () -> Unit): ImageButton {
        val normalFg = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.DKGRAY)
        val btn = ImageButton(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, iconRes))
            contentDescription = desc
            TooltipCompat.setTooltipText(this, desc)
            background = null
            imageTintList = ColorStateList.valueOf(if (iconColor != 0) iconColor else normalFg)
            val s = UiUtils.dp(context, 34)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = UiUtils.dp(context, 3) }
            setOnClickListener { onClick() }
        }
        row.addView(btn)
        return btn
    }

    private fun divider() = View(context).apply {
        setBackgroundColor(UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.LTGRAY))
        layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 1), UiUtils.dp(context, 20)).apply {
            marginStart = UiUtils.dp(context, 4); marginEnd = UiUtils.dp(context, 6)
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
                cornerRadius = UiUtils.dpF(context, 10f)
                setColor(if (active) activeBg else Color.TRANSPARENT)
                if (active && preset.iconColor != 0) {
                    setStroke(UiUtils.dp(context, 2), preset.iconColor)
                }
            }
        }
        rulerButton?.let { btn ->
            btn.imageTintList = ColorStateList.valueOf(if (rulerActive) activeFg else normalFg)
            btn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE; cornerRadius = UiUtils.dpF(context, 10f)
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
            val selected = kotlin.math.abs(w - cur.width) < 1.2f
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
