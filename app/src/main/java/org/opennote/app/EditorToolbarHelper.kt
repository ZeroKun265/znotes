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
import androidx.core.content.ContextCompat
import com.google.android.material.R as MaterialR
import org.opennote.core.AppSettings

/**
 * Compact Freenotes-style drawing tool bar (Pen, Highlighter, Eraser, Hand,
 * color swatches, and stroke thickness presets).
 */
class EditorToolbarHelper(
    private val context: Context,
    private val settings: AppSettings = AppSettings(),
    private val onToolChanged: (EditorTool) -> Unit,
    private val onColorChanged: (Int) -> Unit,
    private val onWidthChanged: (Float) -> Unit
) {
    private var selectedTool = EditorTool.PEN
    private var selectedColor = UiUtils.PEN_COLORS.first()
    private var selectedWidth = 4.5f

    private val toolButtons = mutableMapOf<EditorTool, ImageButton>()
    private val colorViews = mutableListOf<Pair<Int, View>>()
    private val widthViews = mutableListOf<Pair<Float, View>>()

    fun buildBar(): HorizontalScrollView {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiUtils.dp(context, 10), UiUtils.dp(context, 6), UiUtils.dp(context, 10), UiUtils.dp(context, 6))
        }

        addToolButton(row, EditorTool.PEN, R.drawable.ic_pen, "Pen")
        addToolButton(row, EditorTool.HIGHLIGHTER, R.drawable.ic_highlighter, "Highlighter")
        addToolButton(row, EditorTool.ERASER, R.drawable.ic_eraser, "Eraser")
        addToolButton(row, EditorTool.HAND, R.drawable.ic_pan, "Pan / Zoom")

        row.addView(divider())

        val swatchSize = UiUtils.dp(context, 26)
        UiUtils.PEN_COLORS.forEach { color ->
            val swatch = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(swatchSize, swatchSize).apply {
                    marginEnd = UiUtils.dp(context, 8)
                }
                setOnClickListener {
                    selectedColor = color
                    if (selectedTool == EditorTool.ERASER || selectedTool == EditorTool.HAND) {
                        selectedTool = EditorTool.PEN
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
            text = "+"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.LTGRAY))
                setStroke(UiUtils.dp(context, 1), Color.argb(80, 128, 128, 128))
            }
            layoutParams = LinearLayout.LayoutParams(swatchSize, swatchSize).apply {
                marginEnd = UiUtils.dp(context, 6)
            }
            setOnClickListener {
                ColorPickerDialog.show(context, "Ink color", selectedColor) { picked ->
                    selectedColor = picked
                    if (selectedTool == EditorTool.ERASER || selectedTool == EditorTool.HAND) {
                        selectedTool = EditorTool.PEN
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
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 32), UiUtils.dp(context, 32)).apply {
                    marginEnd = UiUtils.dp(context, 4)
                }
                setOnClickListener {
                    selectedWidth = w
                    onWidthChanged(w)
                    refresh()
                }
            }
            val dot = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, dotDp), UiUtils.dp(context, dotDp))
            }
            container.addView(dot)
            widthViews.add(w to container)
            row.addView(container)
        }

        refresh()
        return HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(ThemeHelper.barColor(context, settings))
            addView(row)
        }
    }

    private fun addToolButton(parent: LinearLayout, tool: EditorTool, iconRes: Int, desc: String) {
        val btn = ImageButton(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, iconRes))
            contentDescription = desc
            val s = UiUtils.dp(context, 38)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = UiUtils.dp(context, 6) }
            setOnClickListener {
                selectedTool = tool
                onToolChanged(tool)
                refresh()
            }
        }
        toolButtons[tool] = btn
        parent.addView(btn)
    }

    private fun divider() = View(context).apply {
        setBackgroundColor(UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.LTGRAY))
        layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 1), UiUtils.dp(context, 22)).apply {
            marginStart = UiUtils.dp(context, 4)
            marginEnd = UiUtils.dp(context, 10)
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

        colorViews.forEach { (color, v) ->
            val selected = color == selectedColor
            v.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                setStroke(
                    UiUtils.dp(context, if (selected) 3 else 1),
                    if (selected) primary else Color.argb(70, 128, 128, 128)
                )
            }
        }

        widthViews.forEach { (w, container) ->
            val selected = w == selectedWidth
            container.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (selected) activeBg else Color.TRANSPARENT)
            }
            val dot = (container as LinearLayout).getChildAt(0)
            dot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (selected) activeFg else normalFg)
            }
        }
    }
}
