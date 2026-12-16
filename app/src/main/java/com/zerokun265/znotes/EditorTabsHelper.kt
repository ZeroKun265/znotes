package com.zerokun265.znotes

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.TooltipCompat
import androidx.core.content.ContextCompat
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.Library

/**
 * Compact unified top header & multi-tab bar for [EditorActivity].
 * Eliminates the wasted tall folder/title bar above tabs by placing Back,
 * scrollable open note tabs (+), Undo/Redo, Pages, Layers, Search, and Settings
 * in a single sleek row directly under the status bar.
 */
class EditorTabsHelper(
    private val context: Context,
    private val settings: AppSettings,
    private val onBack: () -> Unit,
    private val onSwitchTab: (String) -> Unit,
    private val onCloseTab: (String) -> Unit,
    private val onAddTab: () -> Unit,
    private val onUndo: () -> Unit,
    private val onRedo: () -> Unit,
    private val onPages: () -> Unit,
    private val onLayers: () -> Unit,
    private val onSearch: () -> Unit,
    private val onAudio: () -> Unit,
    private val onToggleReadingMode: () -> Unit,
    private val onSettings: () -> Unit
) {
    private val tabRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(UiUtils.dp(context, 2), UiUtils.dp(context, 4), UiUtils.dp(context, 4), UiUtils.dp(context, 4))
    }

    private val undoBtn: ImageButton
    private val redoBtn: ImageButton
    private val pagesBtn: ImageButton
    private val layersBtn: ImageButton
    private val audioBtn: ImageButton
    private val searchBtn: ImageButton
    private val readBtn: ImageButton
    private val settingsBtn: ImageButton
    private val editModePill: TextView
    private var showPagesFlag: Boolean = true
    private var inReadingMode: Boolean = false

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(ThemeHelper.barColor(context, settings))
        setPadding(UiUtils.dp(context, 4), UiUtils.dp(context, 2), UiUtils.dp(context, 4), UiUtils.dp(context, 2))
    }

    init {
        val iconTint = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
        fun navIcon(res: Int, desc: String, onClick: () -> Unit) = ImageButton(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, res))
            imageTintList = ColorStateList.valueOf(iconTint)
            background = null
            contentDescription = desc
            TooltipCompat.setTooltipText(this, desc)
            val s = UiUtils.dp(context, 34)
            layoutParams = LinearLayout.LayoutParams(s, s)
            setOnClickListener { onClick() }
        }

        view.addView(navIcon(R.drawable.ic_arrow_back, "Back", onBack))

        val tabScroller = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(tabRow)
        }
        view.addView(tabScroller)

        undoBtn = navIcon(R.drawable.ic_undo, "Undo", onUndo)
        redoBtn = navIcon(R.drawable.ic_redo, "Redo", onRedo)
        pagesBtn = navIcon(R.drawable.ic_pages, "Pages", onPages)
        layersBtn = navIcon(R.drawable.ic_layers, "Layers", onLayers)
        audioBtn = navIcon(R.drawable.ic_mic, "Audio Notes", onAudio)
        searchBtn = navIcon(android.R.drawable.ic_menu_search, "Search", onSearch)
        readBtn = navIcon(R.drawable.ic_read_mode, "Reading Mode", onToggleReadingMode)
        settingsBtn = navIcon(R.drawable.ic_settings, "Editor Settings", onSettings)
        editModePill = TextView(context).apply {
            text = "✎ Edit"
            textSize = 12f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnPrimaryContainer, Color.BLACK))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 14f)
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorPrimaryContainer, Color.LTGRAY))
            }
            setPadding(UiUtils.dp(context, 12), UiUtils.dp(context, 5), UiUtils.dp(context, 12), UiUtils.dp(context, 5))
            visibility = View.GONE
            setOnClickListener { onToggleReadingMode() }
        }
        view.addView(undoBtn)
        view.addView(redoBtn)
        view.addView(pagesBtn)
        view.addView(layersBtn)
        view.addView(audioBtn)
        view.addView(searchBtn)
        view.addView(readBtn)
        view.addView(settingsBtn)
        view.addView(editModePill)
    }

    fun setReadingMode(enabled: Boolean) {
        inReadingMode = enabled
        val editVis = if (enabled) View.GONE else View.VISIBLE
        undoBtn.visibility = editVis
        redoBtn.visibility = editVis
        pagesBtn.visibility = if (enabled) View.GONE else if (showPagesFlag) View.VISIBLE else View.GONE
        layersBtn.visibility = editVis
        audioBtn.visibility = editVis
        searchBtn.visibility = editVis
        readBtn.visibility = editVis
        settingsBtn.visibility = editVis
        editModePill.visibility = if (enabled) View.VISIBLE else View.GONE
    }

    fun setAudioActive(active: Boolean) {
        val tint = if (active) Color.parseColor("#FFEF4444") else UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
        audioBtn.imageTintList = ColorStateList.valueOf(tint)
    }

    fun updateActionState(canUndo: Boolean, canRedo: Boolean, showPages: Boolean) {
        showPagesFlag = showPages
        undoBtn.isEnabled = canUndo
        undoBtn.alpha = if (canUndo) 1f else 0.35f
        redoBtn.isEnabled = canRedo
        redoBtn.alpha = if (canRedo) 1f else 0.35f
        if (!inReadingMode) {
            pagesBtn.visibility = if (showPages) View.VISIBLE else View.GONE
        }
    }

    fun render(tabIds: List<String>, activeId: String?, library: Library) {
        tabRow.removeAllViews()
        val liveTabIds = tabIds.filter { id ->
            val n = library.note(id)
            n != null && n.deletedAt == null
        }
        liveTabIds.forEach { id ->
            val note = library.note(id) ?: return@forEach
            val active = id == activeId
            val pill = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(UiUtils.dp(context, 10), UiUtils.dp(context, 4), UiUtils.dp(context, 6), UiUtils.dp(context, 4))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = UiUtils.dpF(context, 10f)
                    setColor(
                        if (active) UiUtils.themeColor(context, MaterialR.attr.colorPrimaryContainer, Color.LTGRAY)
                        else UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.DKGRAY)
                    )
                }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = UiUtils.dp(context, 5)
                }
            }
            pill.addView(TextView(context).apply {
                text = note.title
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = UiUtils.dp(context, 124)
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
            tabRow.addView(pill)
        }

        tabRow.addView(TextView(context).apply {
            text = "+"
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 2), UiUtils.dp(context, 8), UiUtils.dp(context, 2))
            setTextColor(UiUtils.colorPrimary(context))
            setOnClickListener { onAddTab() }
        })
    }
}
