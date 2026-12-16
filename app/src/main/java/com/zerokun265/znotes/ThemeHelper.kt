package com.zerokun265.znotes

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.view.WindowManager
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.AppLanguage
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.ColorTheme
import com.zerokun265.znotes.core.ViewMode

/**
 * Applies display mode (Light / Dark / True OLED), color theme overlay,
 * keep-screen-on flag, and app locale from [AppSettings].
 */
object ThemeHelper {

    fun applyBeforeCreate(activity: Activity, settings: AppSettings) {
        applyNightMode(settings.viewMode)
        applyLanguage(settings.language)
        val styleRes = when (settings.colorTheme) {
            ColorTheme.DYNAMIC -> R.style.Theme_ZNotes
            ColorTheme.BLUE -> R.style.Theme_ZNotes_Blue
            ColorTheme.PURPLE -> R.style.Theme_ZNotes_Purple
            ColorTheme.EMERALD -> R.style.Theme_ZNotes_Emerald
            ColorTheme.AMBER -> R.style.Theme_ZNotes_Amber
            ColorTheme.ROSE -> R.style.Theme_ZNotes_Rose
            ColorTheme.TEAL -> R.style.Theme_ZNotes_Teal
            ColorTheme.INDIGO -> R.style.Theme_ZNotes_Indigo
            ColorTheme.ORANGE -> R.style.Theme_ZNotes_Orange
            ColorTheme.SLATE -> R.style.Theme_ZNotes_Slate
            ColorTheme.MINT -> R.style.Theme_ZNotes_Mint
            ColorTheme.PINK -> R.style.Theme_ZNotes_Pink
        }
        activity.setTheme(styleRes)
    }

    fun applyWindowFlags(activity: Activity, settings: AppSettings) {
        if (settings.keepScreenOn) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        if (settings.viewMode == ViewMode.OLED) {
            activity.window.decorView.setBackgroundColor(Color.BLACK)
        }
    }

    fun applyNightMode(mode: ViewMode) {
        val desired = when (mode) {
            ViewMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            ViewMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            ViewMode.DARK, ViewMode.OLED -> AppCompatDelegate.MODE_NIGHT_YES
        }
        if (AppCompatDelegate.getDefaultNightMode() != desired) {
            AppCompatDelegate.setDefaultNightMode(desired)
        }
    }

    fun applyLanguage(language: AppLanguage) {
        val target = if (language == AppLanguage.SYSTEM || language.tag.isEmpty()) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(language.tag)
        }
        if (AppCompatDelegate.getApplicationLocales() != target) {
            AppCompatDelegate.setApplicationLocales(target)
        }
    }

    fun surfaceColor(context: Context, settings: AppSettings): Int =
        if (settings.viewMode == ViewMode.OLED) Color.BLACK
        else UiUtils.themeColor(context, MaterialR.attr.colorSurface, Color.WHITE)

    fun cardColor(context: Context, settings: AppSettings): Int =
        if (settings.viewMode == ViewMode.OLED) Color.parseColor("#FF0B0B0B")
        else UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerLow, Color.WHITE)

    fun barColor(context: Context, settings: AppSettings): Int =
        if (settings.viewMode == ViewMode.OLED) Color.parseColor("#FF0A0A0A")
        else UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainer, Color.WHITE)

    fun canvasBackdropColor(settings: AppSettings): Int =
        if (settings.viewMode == ViewMode.OLED) Color.BLACK
        else if (settings.viewMode == ViewMode.DARK) Color.parseColor("#FF181A1F")
        else Color.parseColor("#FFE5E7EB")
}
