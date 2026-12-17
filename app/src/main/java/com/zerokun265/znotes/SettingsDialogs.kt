package com.zerokun265.znotes

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.AppIconChoice
import com.zerokun265.znotes.core.AppLanguage
import com.zerokun265.znotes.core.ColorTheme
import com.zerokun265.znotes.core.PalmRejectionMode
import com.zerokun265.znotes.core.StylusButtonAction
import com.zerokun265.znotes.core.StylusGestureAction
import com.zerokun265.znotes.core.TrashRetention
import com.zerokun265.znotes.core.ViewMode

/**
 * Option-picker and placeholder dialogs for [SettingsActivity].
 */
object SettingsDialogs {

    fun <T> pickEnum(
        context: Context,
        title: String,
        options: List<Pair<T, String>>,
        current: T,
        onSelect: (T) -> Unit
    ) {
        val labels = options.map { it.second }.toTypedArray()
        val checked = options.indexOfFirst { it.first == current }.coerceAtLeast(0)
        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setSingleChoiceItems(labels, checked) { d, idx ->
                d.dismiss()
                onSelect(options[idx].first)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun pickAppIcon(context: Context, current: AppIconChoice, onSelect: (AppIconChoice) -> Unit) {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 16)
            setPadding(p, UiUtils.dp(context, 8), p, UiUtils.dp(context, 8))
        }
        lateinit var dialog: androidx.appcompat.app.AlertDialog
        AppIconChoice.entries.forEach { choice ->
            val title = iconLabel(choice)
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 8), UiUtils.dp(context, 8), UiUtils.dp(context, 8))
                val iconView = ImageView(context).apply {
                    setImageDrawable(ContextCompat.getDrawable(context, AppIconManager.drawableFor(choice)))
                    layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 40), UiUtils.dp(context, 40)).apply {
                        marginEnd = UiUtils.dp(context, 14)
                    }
                }
                addView(iconView)
                addView(TextView(context).apply {
                    text = if (choice == current) "$title (Selected)" else title
                    textSize = 15f
                    setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
                })
                setOnClickListener {
                    dialog.dismiss()
                    onSelect(choice)
                }
            }
            container.addView(row)
        }
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.app_icon))
            .setView(ScrollView(context).apply { addView(container) })
            .setNegativeButton("Close", null)
            .show()
    }

    fun showCloudPlaceholder(context: Context, providerName: String, detail: String) {
        MaterialAlertDialogBuilder(context)
            .setTitle(providerName)
            .setMessage(detail)
            .setPositiveButton("OK", null)
            .show()
    }

    fun viewModeLabel(m: ViewMode): String = when (m) {
        ViewMode.SYSTEM -> "Follow System"
        ViewMode.LIGHT -> "White (Light)"
        ViewMode.DARK -> "Dark"
        ViewMode.OLED -> "True Dark (OLED)"
    }

    fun colorThemeLabel(c: ColorTheme): String = when (c) {
        ColorTheme.DYNAMIC -> "Dynamic (Material You)"
        ColorTheme.BLUE -> "Ocean Blue"
        ColorTheme.PURPLE -> "Royal Purple"
        ColorTheme.EMERALD -> "Emerald Green"
        ColorTheme.AMBER -> "Warm Amber"
        ColorTheme.ROSE -> "Crimson Rose"
        ColorTheme.TEAL -> "Deep Teal"
        ColorTheme.INDIGO -> "Indigo"
        ColorTheme.ORANGE -> "Sunset Orange"
        ColorTheme.SLATE -> "Graphite Slate"
        ColorTheme.MINT -> "Fresh Mint"
        ColorTheme.PINK -> "Magenta Pink"
    }

    fun iconLabel(i: AppIconChoice): String = when (i) {
        AppIconChoice.DEFAULT_BLUE -> "Classic Blue"
        AppIconChoice.MINIMAL_LIGHT -> "Minimal Light"
        AppIconChoice.OLED_BLACK -> "OLED Black"
        AppIconChoice.WARM_PAPER -> "Warm Amber"
        AppIconChoice.EMERALD -> "Emerald Green"
        AppIconChoice.PURPLE -> "Royal Purple"
        AppIconChoice.ROSE -> "Crimson Rose"
        AppIconChoice.TEAL -> "Deep Teal"
    }

    fun palmLabel(p: PalmRejectionMode): String = when (p) {
        PalmRejectionMode.STRICT -> "Strict (Recommended)"
        PalmRejectionMode.BALANCED -> "Balanced"
        PalmRejectionMode.OFF -> "Off"
    }

    fun stylusActionLabel(a: StylusButtonAction): String = when (a) {
        StylusButtonAction.ERASER_HOLD -> "Eraser (Hold)"
        StylusButtonAction.TOGGLE_PEN_ERASER -> "Toggle Pen / Eraser"
        StylusButtonAction.HIGHLIGHTER_HOLD -> "Highlighter (Hold)"
        StylusButtonAction.PAN_HOLD -> "Pan / Hand (Hold)"
        StylusButtonAction.UNDO -> "Undo"
        StylusButtonAction.NONE -> "None"
    }

    fun stylusGestureLabel(a: StylusGestureAction): String = when (a) {
        StylusGestureAction.NONE -> "Off"
        StylusGestureAction.HOLD_ERASER -> "Hold to Erase"
        StylusGestureAction.SWITCH_ERASER -> "Switch Eraser"
        StylusGestureAction.SWITCH_LASSO -> "Switch Lasso"
        StylusGestureAction.SWITCH_BRUSH -> "Switch Brush"
        StylusGestureAction.SWITCH_LAST_TOOL -> "Switch to Last Tool"
        StylusGestureAction.UNDO -> "Undo"
        StylusGestureAction.REDO -> "Redo"
    }

    fun languageLabel(l: AppLanguage): String = when (l) {
        AppLanguage.SYSTEM -> "Follow System"
        AppLanguage.ENGLISH -> "English"
        AppLanguage.ITALIAN -> "Italiano"
    }

    fun trashRetentionLabel(t: TrashRetention): String = when (t) {
        TrashRetention.INSTANT -> "Instant (Disable Trash)"
        TrashRetention.DAYS_7 -> "7 days"
        TrashRetention.DAYS_14 -> "14 days"
        TrashRetention.DAYS_30 -> "30 days"
        TrashRetention.DAYS_60 -> "60 days"
        TrashRetention.DAYS_90 -> "90 days"
        TrashRetention.NEVER -> "Never"
    }
}
