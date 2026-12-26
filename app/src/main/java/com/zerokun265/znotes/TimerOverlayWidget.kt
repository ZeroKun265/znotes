package com.zerokun265.znotes

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.R as MaterialR
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.Locale

/**
 * Floating, movable non-blocking Study Timer & Stopwatch widget matching
 * [AudioOverlayWidget]. Supports:
 * - **Pomodoro** (custom work/break durations + quick presets)
 * - **Timer** (countdown with custom minutes/seconds + presets)
 * - **Stopwatch** (count up with lap readout)
 * - Drag-to-move anywhere on the canvas + collapse-to-pill mode.
 */
class TimerOverlayWidget(private val context: Context) {

    enum class Mode { POMODORO, TIMER, STOPWATCH }

    private val handler = Handler(Looper.getMainLooper())
    private var mode: Mode = Mode.POMODORO
    private var running: Boolean = false
    private var minimized: Boolean = false

    // Pomodoro config (seconds)
    private var pomoWorkSec: Int = 25 * 60
    private var pomoBreakSec: Int = 5 * 60
    private var pomoInBreak: Boolean = false

    // Regular countdown timer config (seconds)
    private var timerTotalSec: Int = 15 * 60

    // Runtime accumulators (ms)
    private var remainingMs: Long = pomoWorkSec * 1000L
    private var stopwatchElapsedMs: Long = 0L
    private var lastTickUptimeMs: Long = 0L
    private var lastLapText: String = ""

    private val modePomoBtn = TextView(context)
    private val modeTimerBtn = TextView(context)
    private val modeSwBtn = TextView(context)
    private val phaseLabel = TextView(context)
    private val timeDisplay = TextView(context)
    private val lapLabel = TextView(context)
    private val playPauseBtn = TextView(context)
    private val resetBtn = TextView(context)
    private val customOrLapBtn = TextView(context)
    private val presetsRow = LinearLayout(context)
    private val expandedControls = LinearLayout(context)
    private val minBtn = TextView(context)

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(UiUtils.dp(context, 10), UiUtils.dp(context, 7), UiUtils.dp(context, 10), UiUtils.dp(context, 7))
        elevation = UiUtils.dpF(context, 8f)
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = UiUtils.dpF(context, 18f)
            setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.DKGRAY))
            setStroke(UiUtils.dp(context, 1), UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.GRAY))
        }
        visibility = View.GONE
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            val now = SystemClock.uptimeMillis()
            val dt = (now - lastTickUptimeMs).coerceAtLeast(0L)
            lastTickUptimeMs = now

            if (mode == Mode.STOPWATCH) {
                stopwatchElapsedMs += dt
                updateTimeText()
                handler.postDelayed(this, 100L)
            } else {
                remainingMs = (remainingMs - dt).coerceAtLeast(0L)
                updateTimeText()
                if (remainingMs <= 0L) {
                    onCountdownFinished()
                } else {
                    handler.postDelayed(this, 200L)
                }
            }
        }
    }

    init {
        val onSurface = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.WHITE)
        val muted = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.LTGRAY)
        val primary = UiUtils.colorPrimary(context)

        // Header row: drag grip + live readout + play/pause + minimize + close
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dragGrip = TextView(context).apply {
            text = "⋮⋮"
            textSize = 14f
            setTextColor(muted)
            setPadding(UiUtils.dp(context, 2), UiUtils.dp(context, 2), UiUtils.dp(context, 6), UiUtils.dp(context, 2))
        }
        phaseLabel.apply {
            textSize = 10.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(primary)
            setPadding(0, 0, UiUtils.dp(context, 6), 0)
        }
        timeDisplay.apply {
            textSize = 17f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(onSurface)
            setPadding(0, 0, UiUtils.dp(context, 8), 0)
        }
        playPauseBtn.apply {
            styleChip(this, primary, Color.WHITE)
            setOnClickListener { toggleRun() }
        }
        resetBtn.apply {
            text = "↺"
            styleChip(this, Color.argb(38, 128, 128, 128), onSurface)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiUtils.dp(context, 5)
            }
            setOnClickListener { resetCurrent() }
        }
        customOrLapBtn.apply {
            styleChip(this, Color.argb(38, 128, 128, 128), onSurface)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiUtils.dp(context, 5)
            }
            setOnClickListener {
                if (mode == Mode.STOPWATCH) recordLap() else promptCustomDuration()
            }
        }
        minBtn.apply {
            text = "−"
            textSize = 14f
            setTextColor(muted)
            setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 2), UiUtils.dp(context, 4), UiUtils.dp(context, 2))
            setOnClickListener {
                minimized = !minimized
                expandedControls.visibility = if (minimized) View.GONE else View.VISIBLE
                minBtn.text = if (minimized) "+" else "−"
            }
        }
        val closeBtn = TextView(context).apply {
            text = "✕"
            textSize = 14f
            setTextColor(muted)
            setPadding(UiUtils.dp(context, 6), UiUtils.dp(context, 2), UiUtils.dp(context, 2), UiUtils.dp(context, 2))
            setOnClickListener { hide() }
        }

        header.addView(dragGrip)
        header.addView(phaseLabel)
        header.addView(timeDisplay)
        header.addView(playPauseBtn)
        header.addView(resetBtn)
        header.addView(customOrLapBtn)
        header.addView(minBtn)
        header.addView(closeBtn)
        view.addView(header)

        // Expanded controls: Mode selector (Pomodoro / Timer / Stopwatch) + Presets + Lap label
        expandedControls.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, UiUtils.dp(context, 6), 0, 0)
        }

        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        modePomoBtn.apply {
            text = context.getString(R.string.timer_mode_pomodoro)
            setOnClickListener { switchMode(Mode.POMODORO) }
        }
        modeTimerBtn.apply {
            text = context.getString(R.string.timer_mode_timer)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiUtils.dp(context, 5)
            }
            setOnClickListener { switchMode(Mode.TIMER) }
        }
        modeSwBtn.apply {
            text = context.getString(R.string.timer_mode_stopwatch)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiUtils.dp(context, 5)
            }
            setOnClickListener { switchMode(Mode.STOPWATCH) }
        }
        modeRow.addView(modePomoBtn)
        modeRow.addView(modeTimerBtn)
        modeRow.addView(modeSwBtn)
        expandedControls.addView(modeRow)

        presetsRow.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiUtils.dp(context, 6), 0, 0)
        }
        expandedControls.addView(presetsRow)

        lapLabel.apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(muted)
            setPadding(0, UiUtils.dp(context, 4), 0, 0)
            visibility = View.GONE
        }
        expandedControls.addView(lapLabel)
        view.addView(expandedControls)

        // Drag anywhere on the grip, time readout, or container to reposition freely over the canvas!
        UiUtils.attachDragToMove(dragGrip, view)
        UiUtils.attachDragToMove(timeDisplay, view)
        UiUtils.attachDragToMove(phaseLabel, view)
        UiUtils.attachDragToMove(view, view)

        refreshUi()
    }

    fun show() {
        view.visibility = View.VISIBLE
        refreshUi()
    }

    fun hide() {
        pause()
        view.visibility = View.GONE
    }

    fun toggleVisibility() {
        if (view.visibility == View.VISIBLE) hide() else show()
    }

    fun release() {
        running = false
        handler.removeCallbacks(tickRunnable)
    }

    private fun switchMode(next: Mode) {
        if (mode == next) return
        pause()
        mode = next
        if (mode == Mode.POMODORO) {
            pomoInBreak = false
            remainingMs = pomoWorkSec * 1000L
        } else if (mode == Mode.TIMER) {
            remainingMs = timerTotalSec * 1000L
        }
        refreshUi()
    }

    private fun toggleRun() {
        if (running) {
            pause()
        } else {
            if (mode != Mode.STOPWATCH && remainingMs <= 0L) {
                remainingMs = if (mode == Mode.POMODORO) {
                    (if (pomoInBreak) pomoBreakSec else pomoWorkSec) * 1000L
                } else {
                    timerTotalSec * 1000L
                }
            }
            running = true
            lastTickUptimeMs = SystemClock.uptimeMillis()
            handler.removeCallbacks(tickRunnable)
            handler.post(tickRunnable)
            refreshUi()
        }
    }

    private fun pause() {
        running = false
        handler.removeCallbacks(tickRunnable)
        refreshUi()
    }

    private fun resetCurrent() {
        pause()
        when (mode) {
            Mode.POMODORO -> {
                pomoInBreak = false
                remainingMs = pomoWorkSec * 1000L
            }
            Mode.TIMER -> {
                remainingMs = timerTotalSec * 1000L
            }
            Mode.STOPWATCH -> {
                stopwatchElapsedMs = 0L
                lastLapText = ""
            }
        }
        refreshUi()
    }

    private fun recordLap() {
        lastLapText = context.getString(R.string.timer_lap_value, formatMs(stopwatchElapsedMs, tenths = true))
        lapLabel.text = lastLapText
        lapLabel.visibility = View.VISIBLE
    }

    private fun onCountdownFinished() {
        if (mode == Mode.POMODORO) {
            pomoInBreak = !pomoInBreak
            remainingMs = (if (pomoInBreak) pomoBreakSec else pomoWorkSec) * 1000L
            val msg = if (pomoInBreak) context.getString(R.string.timer_break_started) else context.getString(R.string.timer_focus_started)
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            lastTickUptimeMs = SystemClock.uptimeMillis()
            refreshUi()
            handler.postDelayed(tickRunnable, 200L)
        } else {
            pause()
            Toast.makeText(context, context.getString(R.string.timer_finished), Toast.LENGTH_LONG).show()
        }
    }

    private fun promptCustomDuration() {
        val pad = UiUtils.dp(context, 18)
        if (mode == Mode.POMODORO) {
            val workInput = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                hint = context.getString(R.string.timer_work_min_hint)
                setText((pomoWorkSec / 60).toString())
            }
            val breakInput = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                hint = context.getString(R.string.timer_break_min_hint)
                setText((pomoBreakSec / 60).toString())
            }
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, UiUtils.dp(context, 10), pad, UiUtils.dp(context, 4))
                addView(TextView(context).apply { text = context.getString(R.string.timer_work_min_hint); textSize = 12f })
                addView(workInput)
                addView(TextView(context).apply {
                    text = context.getString(R.string.timer_break_min_hint); textSize = 12f
                    setPadding(0, UiUtils.dp(context, 8), 0, 0)
                })
                addView(breakInput)
            }
            MaterialAlertDialogBuilder(context)
                .setTitle(context.getString(R.string.timer_custom_pomodoro))
                .setView(box)
                .setPositiveButton(R.string.ok) { _, _ ->
                    val w = workInput.text.toString().toIntOrNull()?.coerceIn(1, 180) ?: 25
                    val b = breakInput.text.toString().toIntOrNull()?.coerceIn(1, 60) ?: 5
                    pomoWorkSec = w * 60
                    pomoBreakSec = b * 60
                    resetCurrent()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        } else {
            val minInput = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                hint = context.getString(R.string.timer_minutes_hint)
                setText((timerTotalSec / 60).toString())
            }
            val secInput = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                hint = context.getString(R.string.timer_seconds_hint)
                setText((timerTotalSec % 60).toString())
            }
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, UiUtils.dp(context, 10), pad, UiUtils.dp(context, 4))
                addView(TextView(context).apply { text = context.getString(R.string.timer_minutes_hint); textSize = 12f })
                addView(minInput)
                addView(TextView(context).apply {
                    text = context.getString(R.string.timer_seconds_hint); textSize = 12f
                    setPadding(0, UiUtils.dp(context, 8), 0, 0)
                })
                addView(secInput)
            }
            MaterialAlertDialogBuilder(context)
                .setTitle(context.getString(R.string.timer_custom_duration))
                .setView(box)
                .setPositiveButton(R.string.ok) { _, _ ->
                    val m = minInput.text.toString().toIntOrNull()?.coerceIn(0, 600) ?: 15
                    val s = secInput.text.toString().toIntOrNull()?.coerceIn(0, 59) ?: 0
                    timerTotalSec = (m * 60 + s).coerceAtLeast(5)
                    resetCurrent()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun refreshUi() {
        val primary = UiUtils.colorPrimary(context)
        val onSurface = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.WHITE)
        val inactiveBg = Color.argb(34, 128, 128, 128)

        fun styleMode(tv: TextView, active: Boolean) {
            styleChip(tv, if (active) primary else inactiveBg, if (active) Color.WHITE else onSurface)
        }
        styleMode(modePomoBtn, mode == Mode.POMODORO)
        styleMode(modeTimerBtn, mode == Mode.TIMER)
        styleMode(modeSwBtn, mode == Mode.STOPWATCH)

        playPauseBtn.text = if (running) "❚❚" else "▶"
        customOrLapBtn.text = if (mode == Mode.STOPWATCH) context.getString(R.string.timer_lap) else "⚙"

        phaseLabel.text = when (mode) {
            Mode.POMODORO -> if (pomoInBreak) context.getString(R.string.timer_break_badge) else context.getString(R.string.timer_focus_badge)
            Mode.TIMER -> "⏱"
            Mode.STOPWATCH -> "⏲"
        }

        presetsRow.removeAllViews()
        when (mode) {
            Mode.POMODORO -> {
                presetsRow.visibility = View.VISIBLE
                listOf(15 to 3, 25 to 5, 50 to 10).forEach { (w, b) ->
                    presetsRow.addView(TextView(context).apply {
                        text = "$w/$b"
                        val active = pomoWorkSec == w * 60 && pomoBreakSec == b * 60
                        styleChip(this, if (active) Color.argb(65, Color.red(primary), Color.green(primary), Color.blue(primary)) else inactiveBg, onSurface)
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            marginEnd = UiUtils.dp(context, 4)
                        }
                        setOnClickListener {
                            pomoWorkSec = w * 60; pomoBreakSec = b * 60; resetCurrent()
                        }
                    })
                }
            }
            Mode.TIMER -> {
                presetsRow.visibility = View.VISIBLE
                listOf(5, 10, 15, 30, 45, 60).forEach { mins ->
                    presetsRow.addView(TextView(context).apply {
                        text = "${mins}m"
                        val active = timerTotalSec == mins * 60
                        styleChip(this, if (active) Color.argb(65, Color.red(primary), Color.green(primary), Color.blue(primary)) else inactiveBg, onSurface)
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            marginEnd = UiUtils.dp(context, 4)
                        }
                        setOnClickListener {
                            timerTotalSec = mins * 60; resetCurrent()
                        }
                    })
                }
            }
            Mode.STOPWATCH -> {
                presetsRow.visibility = View.GONE
            }
        }
        lapLabel.visibility = if (mode == Mode.STOPWATCH && lastLapText.isNotEmpty()) View.VISIBLE else View.GONE
        updateTimeText()
    }

    private fun updateTimeText() {
        timeDisplay.text = if (mode == Mode.STOPWATCH) {
            formatMs(stopwatchElapsedMs, tenths = true)
        } else {
            formatMs(remainingMs, tenths = false)
        }
    }

    private fun formatMs(ms: Long, tenths: Boolean): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val hrs = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hrs > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
        } else if (tenths) {
            val d = (ms % 1000L) / 100L
            String.format(Locale.US, "%02d:%02d.%d", mins, secs, d)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }

    private fun styleChip(tv: TextView, bgColor: Int, textColor: Int) {
        tv.textSize = 11.5f
        tv.setTypeface(tv.typeface, Typeface.BOLD)
        tv.setTextColor(textColor)
        tv.gravity = Gravity.CENTER
        tv.setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 4), UiUtils.dp(context, 8), UiUtils.dp(context, 4))
        tv.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = UiUtils.dpF(context, 10f)
            setColor(bgColor)
        }
    }
}
