package org.opennote.app

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.R as MaterialR
import org.opennote.core.AppSettings
import org.opennote.core.Library

/**
 * Multi-tab open-notes bar at the top of [EditorActivity], allowing instant
 * switching between open notebooks/PDFs without returning to the library.
 */
class EditorTabsHelper(
    private val context: Context,
    private val settings: AppSettings,
    private val onSwitchTab: (String) -> Unit,
    private val onCloseTab: (String) -> Unit,
    private val onAddTab: () -> Unit
) {
    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 4), UiUtils.dp(context, 8), UiUtils.dp(context, 4))
    }

    val view: HorizontalScrollView = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        setBackgroundColor(ThemeHelper.barColor(context, settings))
        addView(row)
    }

    fun render(tabIds: List<String>, activeId: String?, library: Library) {
        row.removeAllViews()
        tabIds.forEach { id ->
            val note = library.note(id) ?: return@forEach
            val active = id == activeId
            val pill = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(UiUtils.dp(context, 10), UiUtils.dp(context, 5), UiUtils.dp(context, 6), UiUtils.dp(context, 5))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = UiUtils.dpF(context, 10f)
                    setColor(
                        if (active) UiUtils.themeColor(context, MaterialR.attr.colorPrimaryContainer, Color.LTGRAY)
                        else UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.DKGRAY)
                    )
                }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = UiUtils.dp(context, 6)
                }
            }
            pill.addView(TextView(context).apply {
                text = note.title
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = UiUtils.dp(context, 130)
                setTypeface(typeface, if (active) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                setTextColor(
                    if (active) UiUtils.themeColor(context, MaterialR.attr.colorOnPrimaryContainer, Color.BLACK)
                    else UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
                )
                setOnClickListener { if (!active) onSwitchTab(id) }
            })
            if (tabIds.size > 1) {
                pill.addView(TextView(context).apply {
                    text = " ✕"
                    textSize = 12f
                    setPadding(UiUtils.dp(context, 4), 0, UiUtils.dp(context, 2), 0)
                    setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
                    setOnClickListener { onCloseTab(id) }
                })
            }
            row.addView(pill)
        }

        row.addView(TextView(context).apply {
            text = "+"
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(UiUtils.dp(context, 10), UiUtils.dp(context, 2), UiUtils.dp(context, 10), UiUtils.dp(context, 2))
            setTextColor(UiUtils.colorPrimary(context))
            setOnClickListener { onAddTab() }
        })
    }
}
