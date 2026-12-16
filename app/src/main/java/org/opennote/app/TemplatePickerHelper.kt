package org.opennote.app

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.slider.Slider
import com.google.android.material.R as MaterialR
import org.opennote.core.PageTemplate
import org.opennote.core.TemplateSpec

/**
 * Reusable UI panel for picking template (Plain, Dots, Grid, Rule),
 * pattern spacing, pattern color (mid grey default), and paper color,
 * complete with a live miniature preview.
 */
class TemplatePickerHelper(
    private val context: Context,
    initial: TemplateSpec = TemplateSpec()
) {
    var spec: TemplateSpec = initial
        private set

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }

    private val preview = PaperPreviewView(context).apply {
        layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 104), UiUtils.dp(context, 140)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = UiUtils.dp(context, 12)
        }
    }

    private val spacingValueLabel = TextView(context).apply {
        textSize = 13f
        setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
    }

    private val spacingSlider = Slider(context).apply {
        valueFrom = TemplateSpec.MIN_SPACING
        valueTo = TemplateSpec.MAX_SPACING
        stepSize = 4f
        value = initial.spacing.coerceIn(TemplateSpec.MIN_SPACING, TemplateSpec.MAX_SPACING)
    }

    private val patternSwatchViews = mutableListOf<Pair<Int, View>>()
    private val paperSwatchViews = mutableListOf<Pair<Int, View>>()

    init {
        preview.spec = spec
        view.addView(preview)

        view.addView(label("Template"))
        val chips = ChipGroup(context).apply {
            isSingleSelection = true
            isSelectionRequired = true
            chipSpacingHorizontal = UiUtils.dp(context, 6)
        }
        val tplMap = listOf(
            PageTemplate.PLAIN to "Plain",
            PageTemplate.DOTS to "Dots",
            PageTemplate.GRID to "Grid",
            PageTemplate.RULE to "Rule"
        )
        tplMap.forEach { (tpl, title) ->
            val chip = Chip(context).apply {
                id = View.generateViewId()
                text = title
                isCheckable = true
                isChecked = (tpl == spec.template)
                setOnClickListener {
                    spec = spec.copy(template = tpl)
                    refreshState()
                }
            }
            chips.addView(chip)
        }
        view.addView(chips)

        val spacingHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = UiUtils.dp(context, 10) }
        }
        spacingHeader.addView(label("Pattern spacing").apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        spacingHeader.addView(spacingValueLabel)
        view.addView(spacingHeader)

        spacingSlider.addOnChangeListener { _, value, _ ->
            spec = spec.copy(spacing = value)
            refreshState()
        }
        view.addView(spacingSlider)

        view.addView(label("Pattern color").apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = UiUtils.dp(context, 6) }
        })
        view.addView(buildSwatchRow(UiUtils.PATTERN_COLORS, patternSwatchViews, { color ->
            spec = spec.copy(patternColor = color)
            refreshState()
        }) {
            if (spec.template != PageTemplate.PLAIN) {
                ColorPickerDialog.show(context, "Pattern color", spec.patternColor) { picked ->
                    spec = spec.copy(patternColor = picked)
                    refreshState()
                }
            }
        })

        view.addView(label("Paper color").apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = UiUtils.dp(context, 8) }
        })
        view.addView(buildSwatchRow(UiUtils.PAPER_COLORS, paperSwatchViews, { color ->
            spec = spec.copy(paperColor = color)
            refreshState()
        }) {
            ColorPickerDialog.show(context, "Paper color", spec.paperColor) { picked ->
                spec = spec.copy(paperColor = picked)
                refreshState()
            }
        })

        refreshState()
    }

    private fun buildSwatchRow(
        colors: List<Int>,
        registry: MutableList<Pair<Int, View>>,
        onPick: (Int) -> Unit,
        onCustom: () -> Unit
    ): HorizontalScrollView {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, UiUtils.dp(context, 6), 0, UiUtils.dp(context, 4))
        }
        val size = UiUtils.dp(context, 34)
        val gap = UiUtils.dp(context, 10)
        colors.forEach { c ->
            val swatch = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = gap }
                setOnClickListener { onPick(c) }
            }
            registry.add(c to swatch)
            row.addView(swatch)
        }
        val customBtn = TextView(context).apply {
            text = "+"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.LTGRAY))
                setStroke(UiUtils.dp(context, 1), Color.argb(80, 128, 128, 128))
            }
            layoutParams = LinearLayout.LayoutParams(size, size)
            setOnClickListener { onCustom() }
        }
        row.addView(customBtn)
        return HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    private fun refreshState() {
        preview.spec = spec
        val hasPattern = spec.template != PageTemplate.PLAIN
        spacingSlider.isEnabled = hasPattern
        spacingValueLabel.text = if (hasPattern) "${spec.spacing.toInt()} pt" else "Off"

        val selectedStroke = UiUtils.colorPrimary(context)
        patternSwatchViews.forEach { (c, v) ->
            v.isEnabled = hasPattern
            v.alpha = if (hasPattern) 1f else 0.35f
            styleSwatch(v, c, c == spec.patternColor, selectedStroke)
        }
        paperSwatchViews.forEach { (c, v) ->
            styleSwatch(v, c, c == spec.paperColor, selectedStroke)
        }
    }

    private fun styleSwatch(view: View, fill: Int, selected: Boolean, ringColor: Int) {
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
            setStroke(
                UiUtils.dp(context, if (selected) 3 else 1),
                if (selected) ringColor else Color.argb(60, 128, 128, 128)
            )
        }
    }

    private fun label(text: String) = TextView(context).apply {
        this.text = text
        textSize = 13f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
    }
}
