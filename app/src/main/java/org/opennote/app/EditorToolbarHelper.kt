package org.opennote.app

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
import androidx.appcompat.widget.TooltipCompat
import androidx.core.content.ContextCompat
import com.google.android.material.R as MaterialR
import org.opennote.core.AppSettings
import org.opennote.core.DefaultPalettes
import org.opennote.core.EditorToolSlot

/**
 * Compact, reorderable FreeNotes-style editor tool strip supporting all brush
 * types, Study Tape, Eraser, Lasso, Laser, Text, Sticky Note, Hyperlink, Image,
 * Stickers, Ruler, active color palette, custom HSV picker, and stroke widths.
 * Tapping an already-selected configurable tool opens its configuration sheet.
 */
class EditorToolbarHelper(
    private val context: Context,
    private var settings: AppSettings,
    private val onToolChanged: (EditorTool) -> Unit,
    private val onConfigureTool: (EditorTool) -> Unit,
    private val onColorChanged: (Int) -> Unit,
    private val onWidthChanged: (Float) -> Unit,
    private val onToggleRuler: () -> Boolean,
    private val onInsertImage: () -> Unit,
    private val onInsertSticker: () -> Unit,
    private val onInsertStickyNote: () -> Unit,
    private val onInsertLink: () -> Unit,
    private val onOpenPalettes: () -> Unit,
    private val onCustomizeToolbar: () -> Unit
) {
    private var selectedTool = EditorTool.FOUNTAIN
    private var selectedColor = DefaultPalettes.CLASSIC.colors.first()
    private var selectedWidth = 4.5f
    private var rulerActive = false

    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 4), UiUtils.dp(context, 8), UiUtils.dp(context, 4))
    }
    private val toolButtons = mutableMapOf<EditorTool, ImageButton>()
    private var rulerButton: ImageButton? = null
    private val colorViews = mutableListOf<Pair<Int, View>>()
    private val widthViews = mutableListOf<Pair<Float, View>>()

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
        rebuildContents()
    }

    fun syncSelectedTool(tool: EditorTool) {
        selectedTool = tool
        refresh()
    }

    private fun rebuildContents() {
        row.removeAllViews()
        toolButtons.clear()
        colorViews.clear()
        widthViews.clear()
        rulerButton = null

        val order = settings.toolbarOrder.ifEmpty { EditorToolSlot.entries }
        order.forEach { slot ->
            when (slot) {
                EditorToolSlot.FOUNTAIN -> addToolButton(EditorTool.FOUNTAIN, R.drawable.ic_fountain, slot.label)
                EditorToolSlot.BALLPOINT -> addToolButton(EditorTool.BALLPOINT, R.drawable.ic_pen, slot.label)
                EditorToolSlot.PENCIL -> addToolButton(EditorTool.PENCIL, R.drawable.ic_pencil, slot.label)
                EditorToolSlot.HIGHLIGHTER -> addToolButton(EditorTool.HIGHLIGHTER, R.drawable.ic_highlighter, slot.label)
                EditorToolSlot.TAPE -> addToolButton(EditorTool.TAPE, R.drawable.ic_tape, slot.label)
                EditorToolSlot.ERASER -> addToolButton(EditorTool.ERASER, R.drawable.ic_eraser, slot.label)
                EditorToolSlot.LASSO -> addToolButton(EditorTool.LASSO, R.drawable.ic_lasso, slot.label)
                EditorToolSlot.LASER -> addToolButton(EditorTool.LASER, R.drawable.ic_laser, slot.label)
                EditorToolSlot.TEXT -> addToolButton(EditorTool.TEXT, R.drawable.ic_text, slot.label)
                EditorToolSlot.STICKY_NOTE -> addActionButton(R.drawable.ic_sticky_note, slot.label, onInsertStickyNote)
                EditorToolSlot.LINK -> addActionButton(R.drawable.ic_link, slot.label, onInsertLink)
                EditorToolSlot.HAND -> addToolButton(EditorTool.HAND, R.drawable.ic_pan, slot.label)
                EditorToolSlot.IMAGE -> addActionButton(R.drawable.ic_image, slot.label, onInsertImage)
                EditorToolSlot.STICKER -> addActionButton(R.drawable.ic_sticker, slot.label, onInsertSticker)
                EditorToolSlot.RULER -> {
                    rulerButton = addActionButton(R.drawable.ic_ruler, slot.label) {
                        rulerActive = onToggleRuler()
                        refresh()
                    }
                }
            }
        }

        row.addView(divider())
        addActionButton(R.drawable.ic_palette, "Palettes", onOpenPalettes)

        val activePalette = (DefaultPalettes.ALL_BUILT_IN + settings.customPalettes)
            .firstOrNull { it.id == settings.activePaletteId } ?: DefaultPalettes.CLASSIC

        val swatchSize = UiUtils.dp(context, 24)
        activePalette.colors.forEach { color ->
            val swatch = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(swatchSize, swatchSize).apply { marginEnd = UiUtils.dp(context, 6) }
                setOnClickListener {
                    selectedColor = color
                    if (selectedTool == EditorTool.ERASER || selectedTool == EditorTool.HAND) {
                        selectedTool = EditorTool.FOUNTAIN
                        onToolChanged(selectedTool)
                    }
                    onColorChanged(color)
                    refresh()
                }
            }
            colorViews.add(color to swatch)
            row.addView(swatch)
        }

        row.addView(TextView(context).apply {
            text = "+"; textSize = 14f; gravity = Gravity.CENTER
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.LTGRAY))
                setStroke(UiUtils.dp(context, 1), Color.argb(80, 128, 128, 128))
            }
            layoutParams = LinearLayout.LayoutParams(swatchSize, swatchSize).apply { marginEnd = UiUtils.dp(context, 6) }
            setOnClickListener {
                ColorPickerDialog.show(context, "Ink color", selectedColor) { picked ->
                    selectedColor = picked
                    if (selectedTool == EditorTool.ERASER || selectedTool == EditorTool.HAND) {
                        selectedTool = EditorTool.FOUNTAIN
                        onToolChanged(selectedTool)
                    }
                    onColorChanged(picked)
                    refresh()
                }
            }
        })

        row.addView(divider())

        listOf(2.5f to 7, 4.5f to 12, 8f to 17).forEach { (w, dotDp) ->
            val container = LinearLayout(context).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 28), UiUtils.dp(context, 28)).apply { marginEnd = UiUtils.dp(context, 4) }
                setOnClickListener { selectedWidth = w; onWidthChanged(w); refresh() }
            }
            container.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, dotDp), UiUtils.dp(context, dotDp))
            })
            widthViews.add(w to container)
            row.addView(container)
        }

        row.addView(divider())
        addActionButton(R.drawable.ic_sort, "Customize toolbar", onCustomizeToolbar)
        refresh()
    }

    private fun isConfigurable(tool: EditorTool): Boolean = tool in setOf(
        EditorTool.FOUNTAIN, EditorTool.BALLPOINT, EditorTool.PENCIL, EditorTool.HIGHLIGHTER,
        EditorTool.TAPE, EditorTool.ERASER, EditorTool.LASER, EditorTool.LASSO
    )

    private fun addToolButton(tool: EditorTool, iconRes: Int, desc: String) {
        val btn = ImageButton(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, iconRes))
            contentDescription = desc
            TooltipCompat.setTooltipText(this, "$desc (tap again for options)")
            val s = UiUtils.dp(context, 34)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = UiUtils.dp(context, 3) }
            setOnClickListener {
                if (selectedTool == tool && isConfigurable(tool)) {
                    onConfigureTool(tool)
                } else {
                    selectedTool = tool
                    onToolChanged(tool)
                    refresh()
                }
            }
            setOnLongClickListener {
                if (isConfigurable(tool)) {
                    selectedTool = tool
                    onToolChanged(tool)
                    refresh()
                    onConfigureTool(tool)
                    true
                } else false
            }
        }
        toolButtons[tool] = btn
        row.addView(btn)
    }

    private fun addActionButton(iconRes: Int, desc: String, onClick: () -> Unit): ImageButton {
        val btn = ImageButton(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, iconRes))
            contentDescription = desc
            TooltipCompat.setTooltipText(this, desc)
            background = null
            imageTintList = ColorStateList.valueOf(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.DKGRAY))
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

        toolButtons.forEach { (tool, btn) ->
            val active = tool == selectedTool
            btn.imageTintList = ColorStateList.valueOf(if (active) activeFg else normalFg)
            btn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 10f)
                setColor(if (active) activeBg else Color.TRANSPARENT)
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
            val selected = color == selectedColor
            v.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(color)
                setStroke(UiUtils.dp(context, if (selected) 3 else 1), if (selected) primary else Color.argb(70, 128, 128, 128))
            }
        }

        widthViews.forEach { (w, container) ->
            val selected = w == selectedWidth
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
