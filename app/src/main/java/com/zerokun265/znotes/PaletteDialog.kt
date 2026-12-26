package com.zerokun265.znotes

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.ColorPalette
import com.zerokun265.znotes.core.DefaultPalettes
import com.zerokun265.znotes.core.ToolPreset
import java.util.UUID

/**
 * Global color palette manager where palettes are shared globally across all
 * tools, while each [ToolPreset] independently chooses which global palette ID
 * it references. Adding/editing colors in a palette updates every tool that
 * references it.
 */
object PaletteDialog {

    fun show(
        context: Context,
        settings: AppSettings,
        activePreset: ToolPreset,
        onSelectPaletteForTool: (paletteId: String) -> Unit,
        onUpdateGlobalPalettes: (List<ColorPalette>) -> Unit
    ) {
        var palettes = settings.allGlobalPalettes()
        var currentPaletteId = activePreset.paletteId
        val listCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        lateinit var dialog: androidx.appcompat.app.AlertDialog

        fun commitPalettes(next: List<ColorPalette>) {
            palettes = next
            onUpdateGlobalPalettes(next)
        }

        fun rebuild() {
            listCol.removeAllViews()
            palettes.forEach { pal ->
                val active = pal.id == currentPaletteId
                val card = MaterialCardView(context).apply {
                    radius = UiUtils.dpF(context, 12f)
                    strokeWidth = UiUtils.dp(context, if (active) 2 else 1)
                    setStrokeColor(if (active) UiUtils.colorPrimary(context) else UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.LTGRAY))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiUtils.dp(context, 8)
                    }
                    setOnClickListener {
                        currentPaletteId = pal.id
                        onSelectPaletteForTool(pal.id)
                        dialog.dismiss()
                    }
                }
                val inner = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    val p = UiUtils.dp(context, 12)
                    setPadding(p, p, p, p)
                }
                val top = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val toolName = LocalizedLabels.toolSlot(context, activePreset.slot)
                top.addView(TextView(context).apply {
                    text = if (active) context.getString(R.string.palette_active_for, pal.name, toolName) else pal.name
                    textSize = 13.5f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                if (!pal.builtIn && palettes.size > 1) {
                    top.addView(TextView(context).apply {
                        text = context.getString(R.string.action_delete)
                        textSize = 12f
                        setTextColor(Color.parseColor("#FFDC2626"))
                        setOnClickListener {
                            val next = palettes.filterNot { it.id == pal.id }
                            commitPalettes(next)
                            if (currentPaletteId == pal.id) {
                                currentPaletteId = next.first().id
                                onSelectPaletteForTool(currentPaletteId)
                            }
                            rebuild()
                        }
                    })
                }
                inner.addView(top)

                val dots = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, UiUtils.dp(context, 8), 0, 0)
                }
                pal.colors.forEachIndexed { cIdx, c ->
                    dots.addView(View(context).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(c)
                            setStroke(UiUtils.dp(context, 1), Color.argb(70, 128, 128, 128))
                        }
                        layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 24), UiUtils.dp(context, 24)).apply {
                            marginEnd = UiUtils.dp(context, 6)
                        }
                        setOnClickListener {
                            ColorPickerDialog.show(context, context.getString(R.string.edit_swatch_in, pal.name), c) { picked ->
                                val nextCols = pal.colors.toMutableList().also { it[cIdx] = picked }
                                commitPalettes(palettes.map { if (it.id == pal.id) it.copy(colors = nextCols) else it })
                                rebuild()
                            }
                        }
                        setOnLongClickListener {
                            if (pal.colors.size > 1) {
                                val nextCols = pal.colors.toMutableList().also { it.removeAt(cIdx) }
                                commitPalettes(palettes.map { if (it.id == pal.id) it.copy(colors = nextCols) else it })
                                rebuild()
                            }
                            true
                        }
                    })
                }
                dots.addView(TextView(context).apply {
                    text = "+"
                    textSize = 14f
                    gravity = Gravity.CENTER
                    setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.LTGRAY))
                        setStroke(UiUtils.dp(context, 1), Color.argb(80, 128, 128, 128))
                    }
                    layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 24), UiUtils.dp(context, 24))
                    setOnClickListener {
                        ColorPickerDialog.show(context, context.getString(R.string.add_color_to_palette, pal.name), activePreset.color) { picked ->
                            if (picked !in pal.colors) {
                                commitPalettes(palettes.map { if (it.id == pal.id) it.copy(colors = it.colors + picked) else it })
                                rebuild()
                            }
                        }
                    }
                })
                inner.addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(dots) })
                card.addView(inner)
                listCol.addView(card)
            }
        }
        rebuild()

        val activeToolLabel = LocalizedLabels.toolSlot(context, activePreset.slot)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 16)
            setPadding(p, UiUtils.dp(context, 8), p, UiUtils.dp(context, 4))
            addView(TextView(context).apply {
                text = context.getString(R.string.palette_picker_hint, activeToolLabel)
                textSize = 12f
                setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
                setPadding(0, 0, 0, UiUtils.dp(context, 8))
            })
            addView(ScrollView(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    UiUtils.responsiveHeightPx(context, 0.48f, 180, 340)
                )
                addView(listCol)
            })
            addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                text = context.getString(R.string.create_new_global_palette_btn)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = UiUtils.dp(context, 8)
                }
                setOnClickListener {
                    showCreatePaletteDialog(context) { created ->
                        commitPalettes(palettes + created)
                        currentPaletteId = created.id
                        onSelectPaletteForTool(created.id)
                        rebuild()
                    }
                }
            })
        }

        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.global_palettes_title, activeToolLabel))
            .setView(root)
            .setNeutralButton(context.getString(R.string.reset_defaults)) { _, _ ->
                val customOnly = palettes.filterNot { it.builtIn }
                commitPalettes(DefaultPalettes.ALL_BUILT_IN + customOnly)
            }
            .setNegativeButton(context.getString(R.string.close), null)
            .show()
    }

    private fun showCreatePaletteDialog(context: Context, onCreate: (ColorPalette) -> Unit) {
        val nameInput = EditText(context).apply { hint = context.getString(R.string.palette_name_hint); setSingleLine(true) }
        val colors = mutableListOf(0xFF111827.toInt(), 0xFF2563EB.toInt(), 0xFF059669.toInt())
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, UiUtils.dp(context, 10), 0, 0) }

        fun rebuildDots() {
            row.removeAllViews()
            colors.forEachIndexed { idx, c ->
                row.addView(View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL; setColor(c)
                        setStroke(UiUtils.dp(context, 1), Color.argb(70, 128, 128, 128))
                    }
                    layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 30), UiUtils.dp(context, 30)).apply {
                        marginEnd = UiUtils.dp(context, 8)
                    }
                    setOnClickListener {
                        ColorPickerDialog.show(context, context.getString(R.string.edit_swatch_title), c) { picked ->
                            colors[idx] = picked; rebuildDots()
                        }
                    }
                })
            }
            if (colors.size < 14) {
                row.addView(TextView(context).apply {
                    text = "+"; textSize = 16f; gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.LTGRAY))
                    }
                    layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 30), UiUtils.dp(context, 30))
                    setOnClickListener {
                        ColorPickerDialog.show(context, context.getString(R.string.add_swatch_title), Color.BLACK) { picked ->
                            colors.add(picked); rebuildDots()
                        }
                    }
                })
            }
        }
        rebuildDots()

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20)
            setPadding(p, UiUtils.dp(context, 12), p, UiUtils.dp(context, 8))
            addView(nameInput)
            addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(row) })
        }

        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.new_global_palette_title))
            .setView(body)
            .setPositiveButton(context.getString(R.string.create)) { _, _ ->
                val name = nameInput.text.toString().trim().ifEmpty { context.getString(R.string.default_palette_name) }
                onCreate(ColorPalette(UUID.randomUUID().toString(), name, colors.toList(), builtIn = false))
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }
}
