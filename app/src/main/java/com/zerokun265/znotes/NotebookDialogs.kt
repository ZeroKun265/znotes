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
        onCreate: (title: String, spec: TemplateSpec, cover: CoverStyle) -> Unit
    ) {
        val isWhiteboard = kind == NoteKind.WHITEBOARD
        val defaultSpec = initialSpec ?: TemplateSpec(
            template = if (isWhiteboard) com.zerokun265.znotes.core.PageTemplate.DOTS else com.zerokun265.znotes.core.PageTemplate.RULE
        )
        val picker = TemplatePickerHelper(
            context,
            defaultSpec,
            if (isWhiteboard) CoverStyle.NONE else initialCover,
            showSizeAndCover = !isWhiteboard
        )
        val titleInput = EditText(context).apply {
            hint = if (isWhiteboard) "Whiteboard title" else "Notebook title"
            setSingleLine(true)
            setText(if (isWhiteboard) "Whiteboard" else "Notebook")
            selectAll()
        }

        val content = paddedColumn(context).apply {
            addView(titleInput)
            addView(spacer(context, 12))
            addView(picker.view)
        }
        val scroll = ScrollView(context).apply { addView(content) }

        MaterialAlertDialogBuilder(context)
            .setTitle(if (isWhiteboard) "New Whiteboard" else "New Notebook")
            .setView(scroll)
            .setPositiveButton("Create") { _, _ ->
                val title = titleInput.text.toString().trim().ifEmpty {
                    if (isWhiteboard) "Untitled Whiteboard" else "Untitled Notebook"
                }
                onCreate(title, picker.spec, if (isWhiteboard) CoverStyle.NONE else picker.cover)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun showDefaultTemplateDialog(
        context: Context,
        currentSpec: TemplateSpec,
        currentCover: CoverStyle,
        onSave: (spec: TemplateSpec, cover: CoverStyle) -> Unit
    ) {
        val picker = TemplatePickerHelper(context, currentSpec, currentCover, showSizeAndCover = true)
        val content = paddedColumn(context).apply { addView(picker.view) }
        val scroll = ScrollView(context).apply { addView(content) }

        MaterialAlertDialogBuilder(context)
            .setTitle("Default Template for New Notebooks")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ -> onSave(picker.spec, picker.cover) }
            .setNegativeButton("Cancel", null)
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
            .setTitle("Page Template")
            .setView(scroll)
            .setPositiveButton("This Page") { _, _ -> onApply(picker.spec, false) }
            .setNeutralButton("All Pages") { _, _ -> onApply(picker.spec, true) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun showFolderDialog(
        context: Context,
        existing: Folder? = null,
        onSave: (name: String, colorHex: String) -> Unit
    ) {
        var selectedColor = existing?.color ?: UiUtils.FOLDER_COLORS.first()
        val nameInput = EditText(context).apply {
            hint = "Folder name"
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
        refreshSwatches()

        val body = paddedColumn(context).apply {
            addView(nameInput)
            addView(TextView(context).apply {
                text = "Folder color"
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
            .setTitle(if (existing == null) "New Folder" else "Edit Folder")
            .setView(body)
            .setPositiveButton(if (existing == null) "Create" else "Save") { _, _ ->
                val name = nameInput.text.toString().trim()
                if (name.isNotEmpty()) onSave(name, selectedColor)
            }
            .setNegativeButton("Cancel", null)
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
            .setPositiveButton("Rename") { _, _ ->
                val v = input.text.toString().trim()
                if (v.isNotEmpty()) onRename(v)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun showMoveDialog(
        context: Context,
        title: String,
        folders: List<Folder>,
        onPickFolder: (String?) -> Unit
    ) {
        val names = arrayOf("Library (Root)") + folders.map { it.name }.toTypedArray()
        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setItems(names) { _, idx ->
                val targetId = if (idx == 0) null else folders[idx - 1].id
                onPickFolder(targetId)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun showDeleteConfirm(context: Context, title: String, message: String, onConfirm: () -> Unit) {
        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("Delete") { _, _ -> onConfirm() }
            .setNegativeButton("Cancel", null)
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
