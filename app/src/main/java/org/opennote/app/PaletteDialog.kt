package org.opennote.app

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
import org.opennote.core.AppSettings
import org.opennote.core.ColorPalette
import org.opennote.core.DefaultPalettes
import java.util.UUID

/**
 * Dialog for browsing built-in ink color palettes (Classic, Morandi, Pastel, Matcha),
 * creating custom palettes, and switching the active editor palette.
 */
object PaletteDialog {

    fun show(
        context: Context,
        settings: AppSettings,
        onUpdateSettings: (AppSettings) -> Unit
    ) {
        var current = settings
        val listCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        lateinit var dialog: androidx.appcompat.app.AlertDialog

        fun rebuild() {
            listCol.removeAllViews()
            val all = DefaultPalettes.ALL_BUILT_IN + current.customPalettes
            all.forEach { pal ->
                val active = pal.id == current.activePaletteId
                val card = MaterialCardView(context).apply {
                    radius = UiUtils.dpF(context, 12f)
                    strokeWidth = UiUtils.dp(context, if (active) 2 else 1)
                    setStrokeColor(if (active) UiUtils.colorPrimary(context) else UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.LTGRAY))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiUtils.dp(context, 8)
                    }
                    setOnClickListener {
                        current = current.copy(activePaletteId = pal.id)
                        onUpdateSettings(current)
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
                top.addView(TextView(context).apply {
                    text = if (active) "${pal.name} (Active)" else pal.name
                    textSize = 14f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                if (!pal.builtIn) {
                    top.addView(TextView(context).apply {
                        text = "Delete"
                        textSize = 12f
                        setTextColor(Color.parseColor("#FFDC2626"))
                        setOnClickListener {
                            val nextCustom = current.customPalettes.filterNot { it.id == pal.id }
                            val nextId = if (current.activePaletteId == pal.id) DefaultPalettes.CLASSIC.id else current.activePaletteId
                            current = current.copy(customPalettes = nextCustom, activePaletteId = nextId)
                            onUpdateSettings(current)
                            rebuild()
                        }
                    })
                }
                inner.addView(top)

                val dots = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, UiUtils.dp(context, 8), 0, 0)
                }
                pal.colors.forEach { c ->
                    dots.addView(View(context).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(c)
                            setStroke(UiUtils.dp(context, 1), Color.argb(70, 128, 128, 128))
                        }
                        layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 24), UiUtils.dp(context, 24)).apply {
                            marginEnd = UiUtils.dp(context, 6)
                        }
                    })
                }
                inner.addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(dots) })
                card.addView(inner)
                listCol.addView(card)
            }
        }
        rebuild()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 16)
            setPadding(p, UiUtils.dp(context, 8), p, UiUtils.dp(context, 4))
            addView(ScrollView(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(context, 300))
                addView(listCol)
            })
            addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                text = "+ Create Custom Palette"
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = UiUtils.dp(context, 8)
                }
                setOnClickListener {
                    showCreatePaletteDialog(context) { created ->
                        current = current.copy(customPalettes = current.customPalettes + created, activePaletteId = created.id)
                        onUpdateSettings(current)
                        rebuild()
                    }
                }
            })
        }

        dialog = MaterialAlertDialogBuilder(context)
            .setTitle("Color Palettes")
            .setView(root)
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showCreatePaletteDialog(context: Context, onCreate: (ColorPalette) -> Unit) {
        val nameInput = EditText(context).apply { hint = "Palette name"; setSingleLine(true) }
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
                        ColorPickerDialog.show(context, "Edit Swatch", c) { picked ->
                            colors[idx] = picked; rebuildDots()
                        }
                    }
                })
            }
            if (colors.size < 10) {
                row.addView(TextView(context).apply {
                    text = "+"; textSize = 16f; gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.LTGRAY))
                    }
                    layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 30), UiUtils.dp(context, 30))
                    setOnClickListener {
                        ColorPickerDialog.show(context, "Add Swatch", Color.BLACK) { picked ->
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
            .setTitle("New Palette")
            .setView(body)
            .setPositiveButton("Create") { _, _ ->
                val name = nameInput.text.toString().trim().ifEmpty { "My Palette" }
                onCreate(ColorPalette(UUID.randomUUID().toString(), name, colors.toList(), builtIn = false))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
