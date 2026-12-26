package com.zerokun265.znotes

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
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

    /**
     * Interactive live Stylus & Input Event Debugger.
     * Captures raw KeyEvents, MotionEvents (touch, hover, generic motion, button presses),
     * and enumerates connected stylus/Bluetooth input devices so OEM-specific pen buttons
     * (like OnePlus / OPPO / Huawei / Samsung pens) can be inspected, copied, or bound.
     */
    fun showStylusDebuggerDialog(
        context: Context,
        onBindKey: (keyCode: Int, scanCode: Int) -> Unit
    ) {
        val logLines = ArrayList<String>()
        var lastKeyCode = 0
        var lastScanCode = 0
        var lastButtonState = -1
        var lastToolType = -1
        val startMs = android.os.SystemClock.uptimeMillis()

        // Enumerate connected input devices of interest
        val devSummary = StringBuilder()
        InputDevice.getDeviceIds().forEach { id ->
            val d = InputDevice.getDevice(id) ?: return@forEach
            val src = d.sources
            val interesting = (src and InputDevice.SOURCE_STYLUS) != 0 ||
                (src and InputDevice.SOURCE_BLUETOOTH_STYLUS) != 0 ||
                (src and InputDevice.SOURCE_KEYBOARD) != 0 ||
                StylusInputHandler.isStylusDevice(d)
            if (interesting) {
                devSummary.append("• ${d.name} [vid=0x${d.vendorId.toString(16)} pid=0x${d.productId.toString(16)} src=0x${src.toString(16)}]\n")
            }
        }
        if (devSummary.isEmpty()) {
            devSummary.append(context.getString(R.string.stylus_debug_no_devices)).append('\n')
        }

        val logView = TextView(context).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
            setPadding(UiUtils.dp(context, 10), UiUtils.dp(context, 8), UiUtils.dp(context, 10), UiUtils.dp(context, 8))
        }
        val logScroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiUtils.responsiveHeightPx(context, 0.28f, 140, 240)
            )
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 10f)
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerLow, Color.LTGRAY))
                setStroke(UiUtils.dp(context, 1), UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.GRAY))
            }
            addView(logView)
        }

        fun refreshLog() {
            val header = "${context.getString(R.string.stylus_debug_devices_header)}\n$devSummary\n${context.getString(R.string.stylus_debug_events_header)}\n"
            logView.text = header + if (logLines.isEmpty()) context.getString(R.string.stylus_debug_waiting) else logLines.joinToString("\n")
            logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
        }

        fun appendLog(line: String) {
            val dt = android.os.SystemClock.uptimeMillis() - startMs
            logLines.add(String.format("[%6dms] %s", dt, line))
            if (logLines.size > 160) logLines.removeAt(0)
            refreshLog()
        }

        fun toolTypeName(tt: Int): String = when (tt) {
            MotionEvent.TOOL_TYPE_STYLUS -> "STYLUS"
            MotionEvent.TOOL_TYPE_ERASER -> "ERASER"
            MotionEvent.TOOL_TYPE_FINGER -> "FINGER"
            MotionEvent.TOOL_TYPE_MOUSE -> "MOUSE"
            else -> "TYPE($tt)"
        }

        fun logMotion(tag: String, ev: MotionEvent) {
            val act = ev.actionMasked
            val tt = if (ev.pointerCount > 0) ev.getToolType(0) else -1
            val btnState = ev.buttonState
            val actBtn = ev.actionButton
            val isMove = act == MotionEvent.ACTION_MOVE || act == MotionEvent.ACTION_HOVER_MOVE
            // Avoid flooding the log on steady pointer moves; log whenever action/button/tool changes!
            if (isMove && btnState == lastButtonState && tt == lastToolType) return
            lastButtonState = btnState
            lastToolType = tt
            val tilt = runCatching { ev.getAxisValue(MotionEvent.AXIS_TILT) }.getOrDefault(0f)
            val devName = ev.device?.name ?: "null"
            appendLog(
                "$tag ${MotionEvent.actionToString(act)} tool=${toolTypeName(tt)} " +
                    "btnState=0x${btnState.toString(16)} actBtn=0x${actBtn.toString(16)} " +
                    "p=${String.format("%.2f", ev.pressure)} tilt=${String.format("%.2f", tilt)} " +
                    "src=0x${ev.source.toString(16)} dev=$devName"
            )
        }

        val pad = TextView(context).apply {
            text = context.getString(R.string.stylus_debug_pad_hint)
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnPrimaryContainer, Color.BLACK))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 12f)
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorPrimaryContainer, Color.LTGRAY))
                setStroke(UiUtils.dp(context, 1), UiUtils.colorPrimary(context))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiUtils.dp(context, 92)
            ).apply { bottomMargin = UiUtils.dp(context, 10) }
            isFocusable = true
            isFocusableInTouchMode = true
            setOnTouchListener { _, ev -> logMotion("TOUCH", ev); true }
            setOnHoverListener { _, ev -> logMotion("HOVER", ev); true }
            setOnGenericMotionListener { _, ev -> logMotion("GEN", ev); true }
        }

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = UiUtils.dp(context, 8)
            }
        }
        btnRow.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.action_clear)
            setOnClickListener {
                logLines.clear()
                lastButtonState = -1
                lastToolType = -1
                refreshLog()
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = UiUtils.dp(context, 8)
            }
        })
        btnRow.addView(MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
            text = context.getString(R.string.stylus_debug_copy_log)
            setOnClickListener {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("ZNotes Stylus Debug Log", logView.text.toString()))
                Toast.makeText(context, context.getString(R.string.stylus_debug_copied), Toast.LENGTH_SHORT).show()
            }
        })

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 16)
            setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 4))
            addView(pad)
            addView(logScroll)
            addView(btnRow)
        }
        refreshLog()

        val dlg = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.stylus_debug_title))
            .setView(body)
            .setPositiveButton(context.getString(R.string.stylus_bind_detected)) { _, _ ->
                if (lastKeyCode != 0 || lastScanCode != 0) {
                    onBindKey(lastKeyCode, lastScanCode)
                } else {
                    Toast.makeText(context, context.getString(R.string.stylus_none_detected_toast), Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(context.getString(R.string.close), null)
            .create()

        dlg.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK) return@setOnKeyListener false
            val actName = when (event.action) {
                KeyEvent.ACTION_DOWN -> "DOWN"
                KeyEvent.ACTION_UP -> "UP"
                else -> "ACT(${event.action})"
            }
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                lastKeyCode = keyCode
                lastScanCode = event.scanCode
            }
            val devName = event.device?.name ?: "null"
            appendLog(
                "KEY $actName ${KeyEvent.keyCodeToString(keyCode)} (code=$keyCode scan=${event.scanCode} " +
                    "rep=${event.repeatCount} meta=0x${event.metaState.toString(16)} src=0x${event.source.toString(16)} dev=$devName)"
            )
            true
        }
        dlg.show()
        pad.requestFocus()
    }

    /** Shows ZNotes' GPL v3 license & open-source library/model attributions. */
    fun showCreditsDialog(context: Context, versionText: String) {
        val entries = listOf(
            "ZNotes $versionText" to context.getString(R.string.credit_znotes_body),
            "Kotlin & kotlinx.serialization" to "Apache License 2.0 — JetBrains",
            "AndroidX & Material Components" to "Apache License 2.0 — Google",
            "MathJax 3 (tex-svg.js)" to context.getString(R.string.credit_mathjax_body),
            "ONNX Runtime for Android" to context.getString(R.string.credit_ort_body),
            context.getString(R.string.credit_ocr_models_title) to context.getString(R.string.credit_ocr_models_body)
        )
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 18)
            setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 10))
        }
        val onSurface = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
        val onVar = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
        val outline = UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.LTGRAY)
        val cardBg = UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerLow, Color.WHITE)

        entries.forEach { (title, body) ->
            val card = MaterialCardView(context).apply {
                radius = UiUtils.dpF(context, 12f)
                strokeWidth = UiUtils.dp(context, 1)
                setStrokeColor(outline)
                setCardBackgroundColor(cardBg)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiUtils.dp(context, 8)
                }
            }
            val inner = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                val ip = UiUtils.dp(context, 12)
                setPadding(ip, UiUtils.dp(context, 10), ip, UiUtils.dp(context, 10))
                addView(TextView(context).apply {
                    text = title
                    textSize = 14f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(onSurface)
                })
                addView(TextView(context).apply {
                    text = body
                    textSize = 12.5f
                    setPadding(0, UiUtils.dp(context, 3), 0, 0)
                    setTextColor(onVar)
                })
            }
            card.addView(inner)
            col.addView(card)
        }

        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.credits_title))
            .setView(ScrollView(context).apply { addView(col) })
            .setPositiveButton(context.getString(R.string.close), null)
            .show()
    }

    /** Shows hardware keyboard shortcuts available inside the note editor. */
    fun showKeyboardShortcutsDialog(context: Context) {
        val shortcuts = listOf(
            "Ctrl + Z" to context.getString(R.string.ks_undo),
            "Ctrl + Y / Ctrl + Shift + Z" to context.getString(R.string.ks_redo),
            "Ctrl + C / Ctrl + X / Ctrl + V" to context.getString(R.string.ks_clipboard),
            "Ctrl + D" to context.getString(R.string.ks_duplicate),
            "Delete / Backspace" to context.getString(R.string.ks_delete),
            "Esc" to context.getString(R.string.ks_deselect),
            "Ctrl + F" to context.getString(R.string.ks_search),
            "Ctrl + + / Ctrl + - / Ctrl + 0" to context.getString(R.string.ks_zoom),
            "PageUp / PageDown" to context.getString(R.string.ks_page_nav),
            "1 – 9" to context.getString(R.string.ks_tool_slots),
            "Ctrl + [" to context.getString(R.string.zorder_send_backward),
            "Ctrl + ]" to context.getString(R.string.zorder_bring_forward),
            "Ctrl + Shift + [" to context.getString(R.string.zorder_send_to_back),
            "Ctrl + Shift + ]" to context.getString(R.string.zorder_bring_to_front)
        )
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 18)
            setPadding(p, UiUtils.dp(context, 8), p, UiUtils.dp(context, 8))
        }
        val primary = UiUtils.colorPrimary(context)
        val onSurface = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
        shortcuts.forEach { (keys, desc) ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, UiUtils.dp(context, 6), 0, UiUtils.dp(context, 6))
                addView(TextView(context).apply {
                    text = keys
                    textSize = 12f
                    typeface = Typeface.MONOSPACE
                    setTextColor(primary)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.9f)
                })
                addView(TextView(context).apply {
                    text = desc
                    textSize = 13f
                    setTextColor(onSurface)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.1f)
                })
            }
            col.addView(row)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.keyboard_shortcuts_title))
            .setView(ScrollView(context).apply { addView(col) })
            .setPositiveButton(context.getString(R.string.close), null)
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
