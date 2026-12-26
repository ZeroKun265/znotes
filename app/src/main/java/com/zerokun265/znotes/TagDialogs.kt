package com.zerokun265.znotes

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.ColorHex
import com.zerokun265.znotes.core.Library
import com.zerokun265.znotes.core.Note
import com.zerokun265.znotes.core.Tag

/**
 * Dialogs and dropdown filter menu for creating colored tags and assigning
 * tags to notebooks and whiteboards.
 */
object TagDialogs {

    fun showAssignTagsDialog(
        context: Context,
        library: Library,
        notes: List<Note>,
        onApplied: () -> Unit
    ) {
        if (notes.isEmpty()) return
        val commonSelected = notes.first().tagIds.toMutableSet()
        if (notes.size > 1) {
            notes.drop(1).forEach { commonSelected.retainAll(it.tagIds.toSet()) }
        }

        val listCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun rebuildList() {
            listCol.removeAllViews()
            if (library.tags.isEmpty()) {
                listCol.addView(TextView(context).apply {
                    text = context.getString(R.string.no_tags_yet_hint)
                    textSize = 13f
                    setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
                    setPadding(0, UiUtils.dp(context, 6), 0, UiUtils.dp(context, 10))
                })
            } else {
                library.tags.sortedBy { it.name.lowercase() }.forEach { tag ->
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, UiUtils.dp(context, 4), 0, UiUtils.dp(context, 4))
                    }
                    row.addView(colorDot(context, tag.color, 16))
                    val cb = CheckBox(context).apply {
                        text = tag.name
                        isChecked = tag.id in commonSelected
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        setOnCheckedChangeListener { _, checked ->
                            if (checked) commonSelected.add(tag.id) else commonSelected.remove(tag.id)
                        }
                    }
                    row.addView(cb)
                    val del = TextView(context).apply {
                        text = "✕"
                        textSize = 14f
                        setPadding(UiUtils.dp(context, 10), UiUtils.dp(context, 4), UiUtils.dp(context, 6), UiUtils.dp(context, 4))
                        setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
                        setOnClickListener {
                            library.deleteTag(tag.id)
                            commonSelected.remove(tag.id)
                            rebuildList()
                        }
                    }
                    row.addView(del)
                    listCol.addView(row)
                }
            }
        }
        rebuildList()

        val newTagBtn = MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.new_tag_btn)
            setOnClickListener {
                showCreateTagDialog(context) { name, colorHex ->
                    val created = library.createTag(name, colorHex)
                    commonSelected.add(created.id)
                    rebuildList()
                }
            }
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20)
            setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 4))
            addView(ScrollView(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    UiUtils.responsiveHeightPx(context, 0.36f, 150, 260)
                )
                addView(listCol)
            })
            addView(newTagBtn.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = UiUtils.dp(context, 8)
                }
            })
        }

        val title = if (notes.size == 1) context.getString(R.string.tags_single_title, notes.first().title) else context.getString(R.string.tags_multi_title, notes.size)
        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(root)
            .setPositiveButton(context.getString(R.string.apply)) { _, _ ->
                notes.forEach { note ->
                    if (notes.size == 1) library.setNoteTags(note.id, commonSelected.toList())
                    else library.setNoteTags(note.id, (note.tagIds + commonSelected).distinct())
                }
                onApplied()
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    fun showCreateTagDialog(context: Context, onCreate: (name: String, colorHex: String) -> Unit) {
        var selectedColor = UiUtils.FOLDER_COLORS.first()
        val input = EditText(context).apply { hint = context.getString(R.string.tag_name_hint); setSingleLine(true) }
        val swatches = mutableListOf<Pair<Int, View>>()
        val ring = UiUtils.colorPrimary(context)

        fun refresh() {
            val selInt = runCatching { ColorHex.parse(selectedColor) }.getOrDefault(Color.BLUE)
            swatches.forEach { (c, v) ->
                v.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(c)
                    setStroke(UiUtils.dp(context, if (c == selInt) 3 else 1),
                        if (c == selInt) ring else Color.argb(70, 128, 128, 128))
                }
            }
        }

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, UiUtils.dp(context, 10), 0, UiUtils.dp(context, 4))
        }
        val size = UiUtils.dp(context, 32)
        val gap = UiUtils.dp(context, 10)
        UiUtils.FOLDER_COLORS.forEach { hex ->
            val c = ColorHex.parse(hex)
            val v = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = gap }
                setOnClickListener { selectedColor = hex; refresh() }
            }
            swatches.add(c to v)
            row.addView(v)
        }
        row.addView(TextView(context).apply {
            text = "+"
            textSize = 16f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.LTGRAY))
            }
            layoutParams = LinearLayout.LayoutParams(size, size)
            setOnClickListener {
                ColorPickerDialog.show(context, context.getString(R.string.tag_color_title), ColorHex.parse(selectedColor)) { picked ->
                    selectedColor = ColorHex.format(picked)
                    refresh()
                }
            }
        })
        refresh()

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20)
            setPadding(p, UiUtils.dp(context, 12), p, UiUtils.dp(context, 6))
            addView(input)
            addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(row) })
        }

        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.new_tag_title))
            .setView(body)
            .setPositiveButton(context.getString(R.string.create)) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) onCreate(name, selectedColor)
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    fun showTagFilterDropdown(
        context: Context,
        anchor: View,
        tags: List<Tag>,
        selectedIds: Set<String>,
        onToggle: (String) -> Unit,
        onClear: () -> Unit
    ) {
        val card = MaterialCardView(context).apply {
            radius = UiUtils.dpF(context, 12f)
            cardElevation = UiUtils.dpF(context, 6f)
            setCardBackgroundColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.WHITE))
        }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 10)
            setPadding(p, p, p, p)
        }
        lateinit var popup: PopupWindow

        if (tags.isEmpty()) {
            col.addView(TextView(context).apply {
                text = context.getString(R.string.no_tags_created_yet)
                textSize = 13f
                setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 8), UiUtils.dp(context, 8), UiUtils.dp(context, 8))
            })
        } else {
            if (selectedIds.isNotEmpty()) {
                col.addView(TextView(context).apply {
                    text = context.getString(R.string.clear_tag_filters)
                    textSize = 13f
                    setTextColor(UiUtils.colorPrimary(context))
                    setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 6), UiUtils.dp(context, 8), UiUtils.dp(context, 8))
                    setOnClickListener { popup.dismiss(); onClear() }
                })
            }
            tags.sortedBy { it.name.lowercase() }.forEach { tag ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(UiUtils.dp(context, 6), UiUtils.dp(context, 6), UiUtils.dp(context, 8), UiUtils.dp(context, 6))
                    addView(colorDot(context, tag.color, 14))
                    addView(TextView(context).apply {
                        text = tag.name
                        textSize = 14f
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
                    })
                    addView(TextView(context).apply {
                        text = if (tag.id in selectedIds) "✓" else ""
                        textSize = 14f
                        setTextColor(UiUtils.colorPrimary(context))
                        setPadding(UiUtils.dp(context, 8), 0, 0, 0)
                    })
                    setOnClickListener { popup.dismiss(); onToggle(tag.id) }
                }
                col.addView(row)
            }
        }

        card.addView(ScrollView(context).apply {
            addView(col)
        })
        popup = PopupWindow(card, UiUtils.dp(context, 220), LinearLayout.LayoutParams.WRAP_CONTENT, true).apply {
            elevation = UiUtils.dpF(context, 8f)
            showAsDropDown(anchor)
        }
    }

    fun colorDot(context: Context, colorHex: String, sizeDp: Int): View {
        val c = runCatching { ColorHex.parse(colorHex) }.getOrDefault(Color.BLUE)
        val (_, border, _) = UiUtils.contrastingTagColors(context, c)
        return View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(c)
                setStroke(UiUtils.dp(context, 1), border)
            }
            layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, sizeDp), UiUtils.dp(context, sizeDp)).apply {
                marginEnd = UiUtils.dp(context, 8)
            }
        }
    }
}
