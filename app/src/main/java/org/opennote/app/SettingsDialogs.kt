package org.opennote.app

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import org.opennote.core.AppIconChoice
import org.opennote.core.AppLanguage
import org.opennote.core.ColorTheme
import org.opennote.core.PalmRejectionMode
import org.opennote.core.StylusButtonAction
import org.opennote.core.TrashRetention
import org.opennote.core.ViewMode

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
        val items = listOf(
            Triple(AppIconChoice.DEFAULT_BLUE, "Classic Blue", 0xFF2563EB.toInt()),
            Triple(AppIconChoice.MINIMAL_LIGHT, "Minimal Light", 0xFFE2E8F0.toInt()),
            Triple(AppIconChoice.OLED_BLACK, "OLED Black", 0xFF0A0A0A.toInt()),
            Triple(AppIconChoice.WARM_PAPER, "Warm Paper", 0xFFF59E0B.toInt())
        )
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 16)
            setPadding(p, UiUtils.dp(context, 8), p, UiUtils.dp(context, 8))
        }
        lateinit var dialog: androidx.appcompat.app.AlertDialog
        items.forEach { (choice, title, swatchColor) ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 10), UiUtils.dp(context, 8), UiUtils.dp(context, 10))
                val box = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = UiUtils.dpF(context, 10f)
                        setColor(swatchColor)
                        setStroke(UiUtils.dp(context, if (choice == current) 3 else 1),
                            if (choice == current) UiUtils.colorPrimary(context) else Color.GRAY)
                    }
                    layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 36), UiUtils.dp(context, 36)).apply {
                        marginEnd = UiUtils.dp(context, 14)
                    }
                }
                addView(box)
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
        container.addView(TextView(context).apply {
            text = "Launcher icon alias switching will be enabled in release builds."
            textSize = 12f
            setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 8), UiUtils.dp(context, 8), 0)
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
        })
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.app_icon))
            .setView(container)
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
    }

    fun iconLabel(i: AppIconChoice): String = when (i) {
        AppIconChoice.DEFAULT_BLUE -> "Classic Blue"
        AppIconChoice.MINIMAL_LIGHT -> "Minimal Light"
        AppIconChoice.OLED_BLACK -> "OLED Black"
        AppIconChoice.WARM_PAPER -> "Warm Paper"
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
