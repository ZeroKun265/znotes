package com.zerokun265.znotes

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.ColorHex
import com.zerokun265.znotes.core.CoverStyle
import com.zerokun265.znotes.core.Folder
import com.zerokun265.znotes.core.NoteKind
import com.zerokun265.znotes.core.TemplateSpec

/**
 * Material 3 dialogs for creating/editing folders, notebooks, whiteboards,
 * moving items across folders, and editing page templates.
 */
object NotebookDialogs {

    fun showCreateNotebook(
        context: Context,
        kind: NoteKind,
        initialSpec: TemplateSpec? = null,
        initialCover: CoverStyle = CoverStyle.NONE,
        initialCustomCoverId: String? = null,
        onCreate: (title: String, spec: TemplateSpec, cover: CoverStyle, customCoverId: String?) -> Unit
    ) {
        val isWhiteboard = kind == NoteKind.WHITEBOARD
        val defaultSpec = initialSpec ?: TemplateSpec(
            template = if (isWhiteboard) com.zerokun265.znotes.core.PageTemplate.DOTS else com.zerokun265.znotes.core.PageTemplate.RULE
        )
        val picker = TemplatePickerHelper(
            context,
            defaultSpec,
            if (isWhiteboard) CoverStyle.NONE else initialCover,
            showSizeAndCover = !isWhiteboard,
            initialCustomCoverId = if (isWhiteboard) null else initialCustomCoverId
        )
        val titleInput = EditText(context).apply {
            hint = context.getString(if (isWhiteboard) R.string.whiteboard_title_hint else R.string.notebook_title_hint)
            setSingleLine(true)
            setText(context.getString(if (isWhiteboard) R.string.kind_whiteboard else R.string.kind_notebook))
            selectAll()
        }

        val content = paddedColumn(context).apply {
            addView(titleInput)
            addView(spacer(context, 12))
            addView(picker.view)
        }
        val scroll = ScrollView(context).apply { addView(content) }

        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(if (isWhiteboard) R.string.new_whiteboard else R.string.new_notebook))
            .setView(scroll)
            .setPositiveButton(context.getString(R.string.create)) { _, _ ->
                val title = titleInput.text.toString().trim().ifEmpty {
                    context.getString(R.string.untitled)
                }
                onCreate(
                    title,
                    picker.spec,
                    if (isWhiteboard) CoverStyle.NONE else picker.cover,
                    if (isWhiteboard) null else picker.customCoverId
                )
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    fun showDefaultTemplateDialog(
        context: Context,
        currentSpec: TemplateSpec,
        currentCover: CoverStyle,
        currentCustomCoverId: String? = null,
        onSave: (spec: TemplateSpec, cover: CoverStyle, customCoverId: String?) -> Unit
    ) {
        val picker = TemplatePickerHelper(context, currentSpec, currentCover, showSizeAndCover = true, initialCustomCoverId = currentCustomCoverId)
        val content = paddedColumn(context).apply { addView(picker.view) }
        val scroll = ScrollView(context).apply { addView(content) }

        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.default_template))
            .setView(scroll)
            .setPositiveButton(context.getString(R.string.save)) { _, _ -> onSave(picker.spec, picker.cover, picker.customCoverId) }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    fun showEditTemplate(
        context: Context,
        initial: TemplateSpec,
        onApply: (TemplateSpec, applyAllPages: Boolean) -> Unit
    ) {
        val picker = TemplatePickerHelper(context, initial, showSizeAndCover = false)
        val content = paddedColumn(context).apply { addView(picker.view) }
        val scroll = ScrollView(context).apply { addView(content) }

        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.page_template_title))
            .setView(scroll)
            .setPositiveButton(context.getString(R.string.this_page)) { _, _ -> onApply(picker.spec, false) }
            .setNeutralButton(context.getString(R.string.all_pages)) { _, _ -> onApply(picker.spec, true) }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    fun showFolderDialog(
        context: Context,
        existing: Folder? = null,
        onSave: (name: String, colorHex: String) -> Unit
    ) {
        var selectedColor = existing?.color ?: UiUtils.FOLDER_COLORS.first()
        val nameInput = EditText(context).apply {
            hint = context.getString(R.string.folder_name_hint)
            setSingleLine(true)
            setText(existing?.name.orEmpty())
            setSelection(text.length)
        }

        val swatches = mutableListOf<Pair<String, View>>()
        val ring = UiUtils.colorPrimary(context)
        fun refreshSwatches() {
            swatches.forEach { (hex, v) ->
                val c = runCatching { ColorHex.parse(hex) }.getOrDefault(Color.BLUE)
                v.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(c)
                    setStroke(UiUtils.dp(context, if (hex == selectedColor) 3 else 1),
                        if (hex == selectedColor) ring else Color.argb(60, 128, 128, 128))
                }
            }
        }

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, UiUtils.dp(context, 10), 0, UiUtils.dp(context, 4))
        }
        val size = UiUtils.dp(context, 34)
        val gap = UiUtils.dp(context, 10)
        UiUtils.FOLDER_COLORS.forEach { hex ->
            val v = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = gap }
                setOnClickListener {
                    selectedColor = hex
                    refreshSwatches()
                }
            }
            swatches.add(hex to v)
            row.addView(v)
        }
        val customBtn = TextView(context).apply {
            text = "+"
            textSize = 16f
            gravity = android.view.Gravity.CENTER
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.LTGRAY))
                setStroke(UiUtils.dp(context, 1), Color.argb(80, 128, 128, 128))
            }
            layoutParams = LinearLayout.LayoutParams(size, size)
            setOnClickListener {
                val initInt = runCatching { ColorHex.parse(selectedColor) }.getOrDefault(Color.BLUE)
                ColorPickerDialog.show(context, context.getString(R.string.folder_color_label), initInt) { picked ->
                    selectedColor = ColorHex.format(picked)
                    refreshSwatches()
                }
            }
        }
        row.addView(customBtn)
        refreshSwatches()

        val body = paddedColumn(context).apply {
            addView(nameInput)
            addView(TextView(context).apply {
                text = context.getString(R.string.folder_color_label)
                textSize = 13f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, UiUtils.dp(context, 14), 0, 0)
            })
            addView(HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            })
        }

        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(if (existing == null) R.string.new_folder else R.string.action_edit_folder))
            .setView(body)
            .setPositiveButton(context.getString(if (existing == null) R.string.create else R.string.save)) { _, _ ->
                val name = nameInput.text.toString().trim()
                if (name.isNotEmpty()) onSave(name, selectedColor)
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    fun showRenameDialog(context: Context, title: String, initial: String, onRename: (String) -> Unit) {
        val input = EditText(context).apply {
            setSingleLine(true)
            setText(initial)
            setSelection(initial.length)
        }
        val body = paddedColumn(context).apply { addView(input) }
        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(body)
            .setPositiveButton(context.getString(R.string.rename)) { _, _ ->
                val v = input.text.toString().trim()
                if (v.isNotEmpty()) onRename(v)
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    fun showDeleteConfirm(context: Context, title: String, message: String, onConfirm: () -> Unit) {
        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(context.getString(R.string.action_delete)) { _, _ -> onConfirm() }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    private fun paddedColumn(context: Context) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val p = UiUtils.dp(context, 20)
        setPadding(p, UiUtils.dp(context, 12), p, UiUtils.dp(context, 8))
    }

    private fun spacer(context: Context, heightDp: Int) = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(1, UiUtils.dp(context, heightDp))
    }
}
