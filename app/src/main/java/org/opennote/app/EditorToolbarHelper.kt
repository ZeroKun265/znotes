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
 * Reorderable FreeNotes-style editor tool strip supporting all brush types,
 * lasso, laser, text box, image insert, stickers, ruler, active color palette,
 * custom HSV picker, and stroke thickness presets.
 */
class EditorToolbarHelper(
    private val context: Context,
    private var settings: AppSettings,
    private val onToolChanged: (EditorTool) -> Unit,
    private val onColorChanged: (Int) -> Unit,
    private val onWidthChanged: (Float) -> Unit,
    private val onToggleRuler: () -> Boolean,
    private val onInsertImage: () -> Unit,
    private val onInsertSticker: () -> Unit,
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
        setPadding(UiUtils.dp(context, 10), UiUtils.dp(context, 6), UiUtils.dp(context, 10), UiUtils.dp(context, 6))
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

    private fun rebuildContents() {
        row.removeAllViews()
        toolButtons.clear()
        colorViews.clear()
        widthViews.clear()
        rulerButton = null

        settings.toolbarOrder.forEach { slot ->
            when (slot) {
                EditorToolSlot.FOUNTAIN -> addToolButton(EditorTool.FOUNTAIN, R.drawable.ic_fountain, slot.label)
                EditorToolSlot.BALLPOINT -> addToolButton(EditorTool.BALLPOINT, R.drawable.ic_pen, slot.label)
                EditorToolSlot.PENCIL -> addToolButton(EditorTool.PENCIL, R.drawable.ic_pencil, slot.label)
                EditorToolSlot.HIGHLIGHTER -> addToolButton(EditorTool.HIGHLIGHTER, R.drawable.ic_highlighter, slot.label)
                EditorToolSlot.ERASER -> addToolButton(EditorTool.ERASER, R.drawable.ic_eraser, slot.label)
                EditorToolSlot.LASSO -> addToolButton(EditorTool.LASSO, R.drawable.ic_lasso, slot.label)
                EditorToolSlot.LASER -> addToolButton(EditorTool.LASER, R.drawable.ic_laser, slot.label)
                EditorToolSlot.TEXT -> addToolButton(EditorTool.TEXT, R.drawable.ic_text, slot.label)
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

        // Palette switcher button
        addActionButton(R.drawable.ic_palette, "Palettes", onOpenPalettes)

        val activePalette = (DefaultPalettes.ALL_BUILT_IN + settings.customPalettes)
            .firstOrNull { it.id == settings.activePaletteId } ?: DefaultPalettes.CLASSIC

        val swatchSize = UiUtils.dp(context, 25)
        activePalette.colors.forEach { color ->
            val swatch = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(swatchSize, swatchSize).apply { marginEnd = UiUtils.dp(context, 7) }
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
            text = "+"; textSize = 15f; gravity = Gravity.CENTER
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

        listOf(2.5f to 8, 4.5f to 13, 8f to 18).forEach { (w, dotDp) ->
            val container = LinearLayout(context).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 30), UiUtils.dp(context, 30)).apply { marginEnd = UiUtils.dp(context, 4) }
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

    private fun addToolButton(tool: EditorTool, iconRes: Int, desc: String) {
        val btn = ImageButton(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, iconRes))
            contentDescription = desc
            TooltipCompat.setTooltipText(this, desc)
            val s = UiUtils.dp(context, 36)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = UiUtils.dp(context, 4) }
            setOnClickListener { selectedTool = tool; onToolChanged(tool); refresh() }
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
            val s = UiUtils.dp(context, 36)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = UiUtils.dp(context, 4) }
            setOnClickListener { onClick() }
        }
        row.addView(btn)
        return btn
    }

    private fun divider() = View(context).apply {
        setBackgroundColor(UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.LTGRAY))
        layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 1), UiUtils.dp(context, 22)).apply {
            marginStart = UiUtils.dp(context, 4); marginEnd = UiUtils.dp(context, 8)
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
