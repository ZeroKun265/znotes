package com.zerokun265.znotes

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.AudioClip
import com.zerokun265.znotes.core.NotebookDoc
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Non-blocking floating Audio Recording & Playback widget that sits unobtrusively
 * over the canvas so you can take handwritten notes while recording or replaying.
 *
 * Features:
 * - Real-time [AudioWaveformView] for both live mic input and scrubbable playback.
 * - Live stroke timestamp tagging ("Tag Strokes" toggle during recording).
 * - Synchronized stroke replay ("Sync Replay" toggle during playback).
 * - Always resolves audio bytes dynamically from [getDoc] so freshly recorded
 *   clips play immediately without reopening the note.
 */
class AudioOverlayWidget(
    private val context: Context,
    private val getDoc: () -> NotebookDoc,
    private val onRequestPermission: () -> Unit,
    private val onAddClip: (AudioClip, ByteArray) -> Unit,
    private val onDeleteClip: (String) -> Unit,
    private val onOpenManager: () -> Unit = {},
    private val onRecordingStateChanged: (recording: Boolean, clipId: String?, tagStrokes: Boolean, startUptimeMs: Long) -> Unit,
    private val onReplayTick: (clipId: String?, posMs: Long?) -> Unit,
    private val onActiveIndicatorChanged: (active: Boolean) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var recorder: MediaRecorder? = null
    private var recordingFile: File? = null
    private var recordingClipId: String? = null
    private var recordStartWallMs = 0L
    private var recordStartUptimeMs = 0L
    private val rawAmplitudes = mutableListOf<Int>()

    private var player: MediaPlayer? = null
    private var playingClip: AudioClip? = null
    private var isPaused = false

    var tagStrokesDuringRecord: Boolean = true
        private set
    var replayStrokesDuringPlay: Boolean = true
        private set

    private var selectedClipId: String? = null

    val isRecording: Boolean get() = recorder != null
    val isPlaying: Boolean get() = player != null && runCatching { player?.isPlaying == true }.getOrDefault(false)

    private val waveformView = AudioWaveformView(context).apply {
        layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 156), UiUtils.dp(context, 30)).apply {
            marginStart = UiUtils.dp(context, 8)
            marginEnd = UiUtils.dp(context, 8)
        }
        onSeekFraction = { frac ->
            val p = player
            val clip = playingClip
            if (p != null && clip != null) {
                val dur = p.duration.coerceAtLeast(1)
                val target = (dur * frac).roundToInt().coerceIn(0, dur)
                runCatching { p.seekTo(target) }
                updatePlaybackUi()
            }
        }
    }

    private val recBtn = TextView(context)
    private val playBtn = TextView(context)
    private val timerLabel = TextView(context)
    private val clipPickerBtn = TextView(context)
    private val managerBtn = TextView(context)
    private val tagToggleBtn = TextView(context)
    private val syncReplayBtn = TextView(context)
    private val closeBtn = TextView(context)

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

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (recorder != null) {
                val amp = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
                val norm = ((amp / 22000f) * 100f).roundToInt().coerceIn(4, 100)
                rawAmplitudes.add(norm)
                waveformView.pushLiveBar(norm)
                val elapsed = (SystemClock.uptimeMillis() - recordStartUptimeMs).coerceAtLeast(0L)
                timerLabel.text = formatTime(elapsed)
                handler.postDelayed(this, 60L)
            } else if (player != null) {
                updatePlaybackUi()
                if (isPlaying) {
                    handler.postDelayed(this, 50L)
                }
            }
        }
    }

    init {
        val onSurface = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.WHITE)
        val muted = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.LTGRAY)

        fun styleChip(tv: TextView, bgColor: Int, textColor: Int) {
            tv.textSize = 11.5f
            tv.setTypeface(tv.typeface, android.graphics.Typeface.BOLD)
            tv.setTextColor(textColor)
            tv.gravity = Gravity.CENTER
            tv.setPadding(UiUtils.dp(context, 9), UiUtils.dp(context, 4), UiUtils.dp(context, 9), UiUtils.dp(context, 4))
            tv.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 12f)
                setColor(bgColor)
            }
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dragGrip = TextView(context).apply {
            text = "⋮⋮"
            textSize = 14f
            setTextColor(muted)
            setPadding(UiUtils.dp(context, 2), UiUtils.dp(context, 2), UiUtils.dp(context, 6), UiUtils.dp(context, 2))
        }
        topRow.addView(dragGrip)
        UiUtils.attachDragToMove(dragGrip, view)
        UiUtils.attachDragToMove(timerLabel, view)
        UiUtils.attachDragToMove(view, view)

        recBtn.apply {
            text = context.getString(R.string.audio_rec_btn)
            styleChip(this, Color.parseColor("#FFDC2626"), Color.WHITE)
            setOnClickListener { toggleRecording() }
        }
        playBtn.apply {
            text = "▶"
            styleChip(this, UiUtils.colorPrimary(context), Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiUtils.dp(context, 6)
            }
            setOnClickListener { togglePlaySelected() }
        }
        timerLabel.apply {
            text = "00:00"
            textSize = 11.5f
            setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
            setTextColor(onSurface)
            minWidth = UiUtils.dp(context, 44)
        }
        closeBtn.apply {
            text = "✕"
            textSize = 14f
            setTextColor(muted)
            setPadding(UiUtils.dp(context, 6), UiUtils.dp(context, 2), UiUtils.dp(context, 2), UiUtils.dp(context, 2))
            setOnClickListener { hide() }
        }

        topRow.addView(recBtn)
        topRow.addView(playBtn)
        topRow.addView(waveformView)
        topRow.addView(timerLabel)
        topRow.addView(closeBtn)

        val bottomRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiUtils.dp(context, 5), 0, 0)
        }

        clipPickerBtn.apply {
            text = context.getString(R.string.no_audio_clips)
            textSize = 11f
            setTextColor(onSurface)
            setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 3), UiUtils.dp(context, 8), UiUtils.dp(context, 3))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 10f)
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHighest, Color.GRAY))
            }
            setOnClickListener { showClipMenu() }
        }

        tagToggleBtn.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiUtils.dp(context, 6)
            }
            setOnClickListener {
                tagStrokesDuringRecord = !tagStrokesDuringRecord
                refreshUi()
                if (isRecording) {
                    onRecordingStateChanged(true, recordingClipId, tagStrokesDuringRecord, recordStartUptimeMs)
                }
            }
        }

        syncReplayBtn.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiUtils.dp(context, 6)
            }
            setOnClickListener {
                replayStrokesDuringPlay = !replayStrokesDuringPlay
                refreshUi()
                updatePlaybackUi()
            }
        }

        managerBtn.apply {
            text = context.getString(R.string.audio_manage_btn)
            textSize = 10.5f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(onSurface)
            setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 3), UiUtils.dp(context, 8), UiUtils.dp(context, 3))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 10f)
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHighest, Color.GRAY))
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiUtils.dp(context, 6)
            }
            setOnClickListener {
                stopPlayback()
                onOpenManager()
            }
        }

        bottomRow.addView(clipPickerBtn)
        bottomRow.addView(managerBtn)
        bottomRow.addView(tagToggleBtn)
        bottomRow.addView(syncReplayBtn)

        view.addView(topRow)
        view.addView(bottomRow)
        refreshUi()
    }

    fun toggleVisibility() {
        if (view.visibility == View.VISIBLE) hide() else show()
    }

    fun show() {
        view.visibility = View.VISIBLE
        ensureSelectedClip()
        refreshUi()
    }

    fun showAndStartRecording() {
        show()
        if (!isRecording) toggleRecording()
    }

    fun hide() {
        view.visibility = View.GONE
    }

    fun onDocumentSwitched() {
        stopRecording(save = true)
        stopPlayback()
        selectedClipId = null
        ensureSelectedClip()
        refreshUi()
    }

    fun release() {
        handler.removeCallbacks(pollRunnable)
        stopRecording(save = false)
        stopPlayback()
    }

    private fun ensureSelectedClip() {
        val clips = getDoc().audioClips
        if (selectedClipId == null || clips.none { it.id == selectedClipId }) {
            selectedClipId = clips.lastOrNull()?.id
        }
        val sel = clips.firstOrNull { it.id == selectedClipId }
        if (!isRecording && !isPlaying && sel != null) {
            waveformView.setStaticWaveform(sel.waveform, 0f)
            timerLabel.text = formatTime(sel.durationMs)
        } else if (!isRecording && !isPlaying) {
            waveformView.setStaticWaveform(emptyList(), 0f)
            timerLabel.text = "00:00"
        }
    }

    fun onPermissionGranted() {
        if (!isRecording) toggleRecording()
    }

    private fun toggleRecording() {
        if (recorder != null) {
            stopRecording(save = true)
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onRequestPermission()
            return
        }
        stopPlayback()
        val id = UUID.randomUUID().toString().take(8)
        val outFile = File(context.cacheDir, "rec_${id}_${System.currentTimeMillis()}.m4a")
        var r: MediaRecorder? = null
        runCatching {
            val rec = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
            r = rec
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioSamplingRate(44100)
            rec.setAudioEncodingBitRate(96000)
            rec.setOutputFile(outFile.absolutePath)
            rec.prepare()
            rec.start()
            recorder = rec
            recordingFile = outFile
            recordingClipId = id
            recordStartWallMs = System.currentTimeMillis()
            recordStartUptimeMs = SystemClock.uptimeMillis()
            rawAmplitudes.clear()
            waveformView.startLiveMode()
            onRecordingStateChanged(true, id, tagStrokesDuringRecord, recordStartUptimeMs)
            onActiveIndicatorChanged(true)
            refreshUi()
            handler.removeCallbacks(pollRunnable)
            handler.post(pollRunnable)
        }.onFailure {
            runCatching { r?.release() }
            runCatching { outFile.delete() }
            recorder = null
            Toast.makeText(context, context.getString(R.string.audio_mic_unavailable, it.message ?: context.getString(R.string.error_generic)), Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopRecording(save: Boolean) {
        val r = recorder ?: return
        handler.removeCallbacks(pollRunnable)
        runCatching { r.stop() }
        runCatching { r.release() }
        recorder = null
        val f = recordingFile
        recordingFile = null
        val id = recordingClipId ?: UUID.randomUUID().toString().take(8)
        recordingClipId = null
        onRecordingStateChanged(false, null, tagStrokesDuringRecord, 0L)
        onActiveIndicatorChanged(isPlaying)

        if (save && f != null && f.exists() && f.length() > 0) {
            val bytes = f.readBytes()
            val durMs = (System.currentTimeMillis() - recordStartWallMs).coerceAtLeast(500L)
            val bars = downsampleWaveform(rawAmplitudes, 64)
            val clipNum = getDoc().audioClips.size + 1
            val clip = AudioClip(
                id = id,
                title = context.getString(R.string.audio_recording_default, clipNum),
                assetPath = "assets/audio_$id.m4a",
                durationMs = durMs,
                created = recordStartWallMs,
                waveform = bars
            )
            onAddClip(clip, bytes)
            selectedClipId = clip.id
            waveformView.setStaticWaveform(bars, 0f)
            timerLabel.text = formatTime(durMs)
        }
        runCatching { f?.delete() }
        refreshUi()
    }

    private fun togglePlaySelected() {
        if (isRecording) {
            stopRecording(save = true)
        }
        val doc = getDoc()
        val clip = doc.audioClips.firstOrNull { it.id == selectedClipId } ?: doc.audioClips.lastOrNull()
        if (clip == null) {
            Toast.makeText(context, context.getString(R.string.audio_no_recordings_hint), Toast.LENGTH_SHORT).show()
            return
        }
        selectedClipId = clip.id

        // Pause / resume same clip
        val curPlayer = player
        if (curPlayer != null && playingClip?.id == clip.id) {
            if (isPlaying) {
                runCatching { curPlayer.pause() }
                isPaused = true
                handler.removeCallbacks(pollRunnable)
                onActiveIndicatorChanged(false)
                refreshUi()
                return
            } else if (isPaused) {
                runCatching { curPlayer.start() }
                isPaused = false
                onActiveIndicatorChanged(true)
                refreshUi()
                handler.removeCallbacks(pollRunnable)
                handler.post(pollRunnable)
                return
            }
        }

        // Start fresh playback using live document assets!
        stopPlayback()
        val bytes = doc.assets[clip.assetPath]
        if (bytes == null || bytes.isEmpty()) {
            Toast.makeText(context, context.getString(R.string.audio_data_missing, clip.title), Toast.LENGTH_SHORT).show()
            return
        }
        runCatching {
            val tmp = File(context.cacheDir, "play_${clip.id}.m4a").apply { writeBytes(bytes) }
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(tmp.absolutePath)
                setOnCompletionListener {
                    stopPlayback()
                }
                setOnErrorListener { _, what, extra ->
                    Toast.makeText(context, context.getString(R.string.audio_playback_error, what, extra), Toast.LENGTH_SHORT).show()
                    stopPlayback()
                    true
                }
                prepare()
                start()
            }
            player = mp
            playingClip = clip
            isPaused = false
            waveformView.setStaticWaveform(clip.waveform, 0f)
            onActiveIndicatorChanged(true)
            refreshUi()
            handler.removeCallbacks(pollRunnable)
            handler.post(pollRunnable)
        }.onFailure {
            Toast.makeText(context, context.getString(R.string.audio_cannot_play, it.message ?: context.getString(R.string.error_generic)), Toast.LENGTH_SHORT).show()
            stopPlayback()
        }
    }

    private fun stopPlayback() {
        handler.removeCallbacks(pollRunnable)
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        playingClip = null
        isPaused = false
        onReplayTick(null, null)
        onActiveIndicatorChanged(isRecording)
        ensureSelectedClip()
        refreshUi()
    }

    private fun updatePlaybackUi() {
        val p = player ?: return
        val clip = playingClip ?: return
        val dur = runCatching { p.duration }.getOrDefault(clip.durationMs.toInt()).coerceAtLeast(1)
        val pos = runCatching { p.currentPosition }.getOrDefault(0).coerceIn(0, dur)
        waveformView.setProgress(pos.toFloat() / dur.toFloat())
        timerLabel.text = "${formatTime(pos.toLong())}/${formatTime(dur.toLong())}"
        if (replayStrokesDuringPlay) {
            onReplayTick(clip.id, pos.toLong())
        } else {
            onReplayTick(null, null)
        }
    }

    private fun showClipMenu() {
        val clips = getDoc().audioClips
        if (clips.isEmpty()) {
            Toast.makeText(context, context.getString(R.string.audio_none_in_note), Toast.LENGTH_SHORT).show()
            return
        }
        val popup = PopupMenu(context, clipPickerBtn)
        clips.forEachIndexed { idx, clip ->
            val mark = if (clip.id == selectedClipId) "✓ " else ""
            popup.menu.add(0, idx, idx, "$mark${clip.title} (${formatTime(clip.durationMs)})")
        }
        val sel = clips.firstOrNull { it.id == selectedClipId }
        if (sel != null) {
            popup.menu.add(1, 9999, 9999, context.getString(R.string.audio_delete_clip, sel.title))
        }
        popup.setOnMenuItemClickListener { item ->
            if (item.itemId == 9999 && sel != null) {
                if (playingClip?.id == sel.id) stopPlayback()
                onDeleteClip(sel.id)
                selectedClipId = null
                ensureSelectedClip()
                refreshUi()
            } else {
                val chosen = clips.getOrNull(item.itemId) ?: return@setOnMenuItemClickListener false
                if (playingClip?.id != chosen.id) stopPlayback()
                selectedClipId = chosen.id
                ensureSelectedClip()
                refreshUi()
            }
            true
        }
        popup.show()
    }

    private fun refreshUi() {
        val primary = UiUtils.colorPrimary(context)
        val chipOffBg = UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHighest, Color.GRAY)
        val chipOffFg = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.LTGRAY)

        recBtn.text = context.getString(if (isRecording) R.string.audio_stop_btn else R.string.audio_rec_btn)
        (recBtn.background as? GradientDrawable)?.setColor(
            if (isRecording) Color.parseColor("#FFB91C1C") else Color.parseColor("#FFDC2626")
        )

        playBtn.text = if (isPlaying) "❚❚" else "▶"
        playBtn.alpha = if (getDoc().audioClips.isNotEmpty()) 1f else 0.45f

        val clips = getDoc().audioClips
        val sel = clips.firstOrNull { it.id == selectedClipId } ?: clips.lastOrNull()
        clipPickerBtn.text = if (sel != null) "${sel.title} (${clips.size}) ▾" else context.getString(R.string.audio_no_clips_picker)

        tagToggleBtn.text = context.getString(if (tagStrokesDuringRecord) R.string.audio_tag_on else R.string.audio_tag_off)
        tagToggleBtn.textSize = 10.5f
        tagToggleBtn.setPadding(UiUtils.dp(context, 7), UiUtils.dp(context, 3), UiUtils.dp(context, 7), UiUtils.dp(context, 3))
        tagToggleBtn.setTextColor(if (tagStrokesDuringRecord) Color.WHITE else chipOffFg)
        tagToggleBtn.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = UiUtils.dpF(context, 10f)
            setColor(if (tagStrokesDuringRecord) primary else chipOffBg)
        }

        syncReplayBtn.text = context.getString(if (replayStrokesDuringPlay) R.string.audio_sync_on else R.string.audio_sync_off)
        syncReplayBtn.textSize = 10.5f
        syncReplayBtn.setPadding(UiUtils.dp(context, 7), UiUtils.dp(context, 3), UiUtils.dp(context, 7), UiUtils.dp(context, 3))
        syncReplayBtn.setTextColor(if (replayStrokesDuringPlay) Color.WHITE else chipOffFg)
        syncReplayBtn.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = UiUtils.dpF(context, 10f)
            setColor(if (replayStrokesDuringPlay) primary else chipOffBg)
        }
    }

    private fun downsampleWaveform(samples: List<Int>, targetBars: Int): List<Int> {
        if (samples.isEmpty()) return List(targetBars) { 12 }
        if (samples.size <= targetBars) return samples
        val out = ArrayList<Int>(targetBars)
        val bucket = samples.size.toFloat() / targetBars
        for (i in 0 until targetBars) {
            val start = (i * bucket).toInt().coerceIn(0, samples.lastIndex)
            val end = ((i + 1) * bucket).toInt().coerceIn(start + 1, samples.size)
            var peak = 0
            for (j in start until end) peak = maxOf(peak, samples[j])
            out.add(peak.coerceIn(4, 100))
        }
        return out
    }

    private fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return "%02d:%02d".format(min, sec)
    }

    /** Compact scrubbable waveform visualizer supporting both live mic levels and static playback progress. */
    private class AudioWaveformView(context: Context) : View(context) {
        var onSeekFraction: ((Float) -> Unit)? = null
        private val liveBars = ArrayDeque<Int>(48)
        private var staticBars: List<Int> = emptyList()
        private var liveMode = false
        private var progress = 0f

        private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFEF4444")
            strokeCap = Paint.Cap.ROUND
        }
        private val playedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = UiUtils.colorPrimary(context)
            strokeCap = Paint.Cap.ROUND
        }
        private val idlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(110, 148, 163, 184)
            strokeCap = Paint.Cap.ROUND
        }

        fun startLiveMode() {
            liveMode = true
            liveBars.clear()
            invalidate()
        }

        fun pushLiveBar(level: Int) {
            liveMode = true
            if (liveBars.size >= 40) liveBars.removeFirst()
            liveBars.addLast(level.coerceIn(4, 100))
            invalidate()
        }

        fun setStaticWaveform(bars: List<Int>, prog: Float) {
            liveMode = false
            staticBars = bars
            progress = prog.coerceIn(0f, 1f)
            invalidate()
        }

        fun setProgress(prog: Float) {
            progress = prog.coerceIn(0f, 1f)
            invalidate()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (liveMode || width <= 0) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    val frac = (event.x / width.toFloat()).coerceIn(0f, 1f)
                    progress = frac
                    onSeekFraction?.invoke(frac)
                    invalidate()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cy = h * 0.5f
            val bars: List<Int> = when {
                liveMode && liveBars.isNotEmpty() -> liveBars.toList()
                liveMode -> List(28) { 8 }
                staticBars.isNotEmpty() -> staticBars
                else -> List(28) { 10 }
            }
            val count = bars.size
            if (count == 0) return
            val step = w / count
            val barW = (step * 0.58f).coerceIn(2f, 6f)
            activePaint.strokeWidth = barW
            playedPaint.strokeWidth = barW
            idlePaint.strokeWidth = barW

            for (i in 0 until count) {
                val x = (i + 0.5f) * step
                val frac = bars[i] / 100f
                val halfH = (h * 0.44f * frac).coerceAtLeast(2.5f)
                val p = when {
                    liveMode && liveBars.isNotEmpty() -> activePaint
                    !liveMode && i.toFloat() / count <= progress -> playedPaint
                    else -> idlePaint
                }
                canvas.drawLine(x, cy - halfH, x, cy + halfH, p)
            }
        }
    }
}
