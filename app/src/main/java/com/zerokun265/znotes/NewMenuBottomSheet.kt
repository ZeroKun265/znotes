package com.zerokun265.znotes

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.R as MaterialR

enum class NewAction {
    QUICK_NOTE,
    NEW_NOTEBOOK,
    NEW_WHITEBOARD,
    NEW_FOLDER,
    IMPORT_PDF,
    IMPORT_EDITABLE_PDF,
    IMPORT_PPT,
    IMPORT_WORD,
    IMPORT_EPUB,
    IMPORT_IMAGE,
    IMPORT_SVG,
    IMPORT_FREENOTES
}

/**
 * Material 3 bottom sheet shown when tapping the Home FAB (+).
 */
object NewMenuBottomSheet {

    fun show(context: Context, onSelect: (NewAction) -> Unit) {
        val dialog = BottomSheetDialog(context)
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 16)
            setPadding(p, UiUtils.dp(context, 12), p, UiUtils.dp(context, 24))
        }

        val handle = android.view.View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 2f)
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.LTGRAY))
            }
            layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 36), UiUtils.dp(context, 4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = UiUtils.dp(context, 14)
            }
        }
        container.addView(handle)

        container.addView(sectionLabel(context, "Create"))
        container.addView(row(context, dialog, R.drawable.ic_add, 0xFF10B981.toInt(),
            "Quick Note", "Instant note using your default template (no cover)", NewAction.QUICK_NOTE, onSelect))
        container.addView(row(context, dialog, R.drawable.ic_notebook, 0xFF2563EB.toInt(),
            "New Notebook", "Multi-page notebook with custom template", NewAction.NEW_NOTEBOOK, onSelect))
        container.addView(row(context, dialog, R.drawable.ic_whiteboard, 0xFF7C3AED.toInt(),
            "New Whiteboard", "Infinite canvas for freeform notes & diagrams", NewAction.NEW_WHITEBOARD, onSelect))
        container.addView(row(context, dialog, R.drawable.ic_folder, 0xFFF59E0B.toInt(),
            "New Folder", "Organize notebooks and imported files", NewAction.NEW_FOLDER, onSelect))

        container.addView(sectionLabel(context, "Import"))
        container.addView(row(context, dialog, R.drawable.ic_document, 0xFFDC2626.toInt(),
            "Import PDF", "Fast crisp vector PDF rendering at any zoom", NewAction.IMPORT_PDF, onSelect))
        container.addView(row(context, dialog, R.drawable.ic_document, 0xFFB91C1C.toInt(),
            "Import Editable PDF", "Extract vector paths & text from PDF into editable objects", NewAction.IMPORT_EDITABLE_PDF, onSelect))
        container.addView(row(context, dialog, R.drawable.ic_document, 0xFFEA580C.toInt(),
            "Import PowerPoint", "Convert PPTX / PPT slides into pages", NewAction.IMPORT_PPT, onSelect))
        container.addView(row(context, dialog, R.drawable.ic_document, 0xFF1D4ED8.toInt(),
            "Import Word Document", "Convert DOCX / DOC into annotatable pages", NewAction.IMPORT_WORD, onSelect))
        container.addView(row(context, dialog, R.drawable.ic_notebook, 0xFF059669.toInt(),
            "Import EPUB", "Read and mark up e-book chapters", NewAction.IMPORT_EPUB, onSelect))
        container.addView(row(context, dialog, R.drawable.ic_image, 0xFF0891B2.toInt(),
            "Import Image", "Create a page from a PNG, JPG, or WebP", NewAction.IMPORT_IMAGE, onSelect))
        container.addView(row(context, dialog, R.drawable.ic_document, 0xFF9333EA.toInt(),
            "Import SVG", "Import editable vector strokes, eraser masks & text", NewAction.IMPORT_SVG, onSelect))
        container.addView(row(context, dialog, R.drawable.ic_notebook, 0xFF0D9488.toInt(),
            "Import from FreeNotes", "Import .freenotes, SVG/ZIP, JSON, or PDF exports", NewAction.IMPORT_FREENOTES, onSelect))

        val scroll = ScrollView(context).apply { addView(container) }
        dialog.setContentView(scroll)
        dialog.show()
    }

    private fun sectionLabel(context: Context, text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 12f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(UiUtils.colorPrimary(context))
        setPadding(UiUtils.dp(context, 4), UiUtils.dp(context, 8), 0, UiUtils.dp(context, 4))
    }

    private fun row(
        context: Context,
        dialog: BottomSheetDialog,
        iconRes: Int,
        tint: Int,
        title: String,
        subtitle: String,
        action: NewAction,
        onSelect: (NewAction) -> Unit
    ): LinearLayout {
        val outValue = android.util.TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(outValue.resourceId)
            isClickable = true
            isFocusable = true
            val vPad = UiUtils.dp(context, 10)
            setPadding(UiUtils.dp(context, 4), vPad, UiUtils.dp(context, 4), vPad)

            val iconBox = ImageView(context).apply {
                setImageDrawable(ContextCompat.getDrawable(context, iconRes))
                imageTintList = ColorStateList.valueOf(tint)
                val p = UiUtils.dp(context, 9)
                setPadding(p, p, p, p)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(28, Color.red(tint), Color.green(tint), Color.blue(tint)))
                }
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 42), UiUtils.dp(context, 42)).apply {
                    marginEnd = UiUtils.dp(context, 14)
                }
            }
            addView(iconBox)

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(TextView(context).apply {
                this.text = title
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
            })
            textCol.addView(TextView(context).apply {
                this.text = subtitle
                textSize = 12f
                setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
            })
            addView(textCol)

            setOnClickListener {
                dialog.dismiss()
                onSelect(action)
            }
        }
    }
}
