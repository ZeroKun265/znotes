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
import com.zerokun265.znotes.core.HighlighterBlendMode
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
            .setNegativeButton(context.getString(R.string.cancel), null)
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
            val title = iconLabel(context, choice)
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
                    text = if (choice == current) context.getString(R.string.selected_suffix, title) else title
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
            .setNegativeButton(context.getString(R.string.close), null)
            .show()
    }

    fun showCloudPlaceholder(context: Context, providerName: String, detail: String) {
        MaterialAlertDialogBuilder(context)
            .setTitle(providerName)
            .setMessage(detail)
            .setPositiveButton(context.getString(R.string.ok), null)
            .show()
    }

    fun viewModeLabel(context: Context, m: ViewMode): String = context.getString(
        when (m) {
            ViewMode.SYSTEM -> R.string.view_mode_system
            ViewMode.LIGHT -> R.string.view_mode_light
            ViewMode.DARK -> R.string.view_mode_dark
            ViewMode.OLED -> R.string.view_mode_oled
        }
    )

    fun colorThemeLabel(context: Context, c: ColorTheme): String = context.getString(
        when (c) {
            ColorTheme.DYNAMIC -> R.string.theme_dynamic
            ColorTheme.BLUE -> R.string.theme_blue
            ColorTheme.PURPLE -> R.string.theme_purple
            ColorTheme.EMERALD -> R.string.theme_emerald
            ColorTheme.AMBER -> R.string.theme_amber
            ColorTheme.ROSE -> R.string.theme_rose
            ColorTheme.TEAL -> R.string.theme_teal
            ColorTheme.INDIGO -> R.string.theme_indigo
            ColorTheme.ORANGE -> R.string.theme_orange
            ColorTheme.SLATE -> R.string.theme_slate
            ColorTheme.MINT -> R.string.theme_mint
            ColorTheme.PINK -> R.string.theme_pink
        }
    )

    fun iconLabel(context: Context, i: AppIconChoice): String = context.getString(
        when (i) {
            AppIconChoice.DEFAULT_BLUE -> R.string.icon_blue
            AppIconChoice.MINIMAL_LIGHT -> R.string.icon_light
            AppIconChoice.OLED_BLACK -> R.string.icon_oled
            AppIconChoice.WARM_PAPER -> R.string.icon_amber
            AppIconChoice.EMERALD -> R.string.icon_emerald
            AppIconChoice.PURPLE -> R.string.icon_purple
            AppIconChoice.ROSE -> R.string.icon_rose
            AppIconChoice.TEAL -> R.string.icon_teal
        }
    )

    fun palmLabel(context: Context, p: PalmRejectionMode): String = context.getString(
        when (p) {
            PalmRejectionMode.STRICT -> R.string.palm_strict
            PalmRejectionMode.BALANCED -> R.string.palm_balanced
            PalmRejectionMode.OFF -> R.string.palm_off
        }
    )

    fun stylusActionLabel(context: Context, a: StylusButtonAction): String = context.getString(
        when (a) {
            StylusButtonAction.ERASER_HOLD -> R.string.stylus_act_eraser_hold
            StylusButtonAction.TOGGLE_PEN_ERASER -> R.string.stylus_act_toggle_pen_eraser
            StylusButtonAction.HIGHLIGHTER_HOLD -> R.string.stylus_act_highlighter_hold
            StylusButtonAction.PAN_HOLD -> R.string.stylus_act_pan_hold
            StylusButtonAction.UNDO -> R.string.stylus_act_undo
            StylusButtonAction.NONE -> R.string.stylus_act_none
        }
    )

    fun stylusGestureLabel(context: Context, a: StylusGestureAction): String = context.getString(
        when (a) {
            StylusGestureAction.NONE -> R.string.stylus_act_off
            StylusGestureAction.HOLD_ERASER -> R.string.stylus_act_hold_eraser
            StylusGestureAction.SWITCH_ERASER -> R.string.stylus_act_switch_eraser
            StylusGestureAction.SWITCH_LASSO -> R.string.stylus_act_switch_lasso
            StylusGestureAction.SWITCH_BRUSH -> R.string.stylus_act_switch_brush
            StylusGestureAction.SWITCH_LAST_TOOL -> R.string.stylus_act_switch_last_tool
            StylusGestureAction.UNDO -> R.string.stylus_act_undo
            StylusGestureAction.REDO -> R.string.stylus_act_redo
        }
    )

    fun languageLabel(context: Context, l: AppLanguage): String = context.getString(
        when (l) {
            AppLanguage.SYSTEM -> R.string.lang_system
            AppLanguage.ENGLISH -> R.string.lang_english
            AppLanguage.ITALIAN -> R.string.lang_italian
        }
    )

    fun trashRetentionLabel(context: Context, t: TrashRetention): String = context.getString(
        when (t) {
            TrashRetention.INSTANT -> R.string.trash_instant
            TrashRetention.DAYS_7 -> R.string.trash_7d
            TrashRetention.DAYS_14 -> R.string.trash_14d
            TrashRetention.DAYS_30 -> R.string.trash_30d
            TrashRetention.DAYS_60 -> R.string.trash_60d
            TrashRetention.DAYS_90 -> R.string.trash_90d
            TrashRetention.NEVER -> R.string.trash_never
        }
    )

    fun highlighterBlendLabel(context: Context, m: HighlighterBlendMode): String = context.getString(
        when (m) {
            HighlighterBlendMode.NORMAL -> R.string.blend_normal
            HighlighterBlendMode.MULTIPLY -> R.string.blend_multiply
            HighlighterBlendMode.SCREEN -> R.string.blend_screen
        }
    )

    fun ocrFuzzyLabel(context: Context, level: Int): String = context.getString(
        when (level.coerceIn(0, 3)) {
            0 -> R.string.ocr_fuzzy_off
            1 -> R.string.ocr_fuzzy_gentle
            2 -> R.string.ocr_fuzzy_balanced
            else -> R.string.ocr_fuzzy_aggressive
        }
    )

    fun ocrLanguageLabel(context: Context, lang: String): String = context.getString(
        when (lang.lowercase()) {
            "it" -> R.string.ocr_lang_it
            "en" -> R.string.ocr_lang_en
            else -> R.string.ocr_lang_auto
        }
    )
}
