package com.zerokun265.znotes

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.R as MaterialR
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zerokun265.znotes.core.AudioClip
import com.zerokun265.znotes.core.NotebookDoc
import com.zerokun265.znotes.core.SpeechModelCatalog
import com.zerokun265.znotes.core.SpeechModelSpec
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Full-featured Material 3 Recordings Manager bottom sheet:
 * - Manage all voice notes in the current notebook (Play/Pause, -10s/+10s, variable speed 0.75x–2x, scrub)
 * - Rename, Export `.m4a`, and Delete clips
 * - Offline on-device Speech-to-Text transcription powered by Telegram TinyASR ONNX INT4 models
 * - Editable saved transcripts with Copy and Insert-as-Text-Box onto the canvas
 */
object RecordingsManagerSheet {

    private val SPEEDS = floatArrayOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

    fun show(
        context: Context,
        getDoc: () -> NotebookDoc,
        onStartNewRecording: () -> Unit,
        onUpdateClip: (AudioClip) -> Unit,
        onDeleteClip: (String) -> Unit,
        onExportClip: (AudioClip) -> Unit,
        onInsertTranscriptText: (String) -> Unit
    ) {
        val dialog = BottomSheetDialog(context)
        val mainHandler = Handler(Looper.getMainLooper())
        var player: MediaPlayer? = null
        var playingClipId: String? = null
        var speedIdx = 1 // 1.0x
        var activeSeekBar: SeekBar? = null
        var activeTimeTv: TextView? = null
        var activePlayBtn: MaterialButton? = null

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 14)
            setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 18))
        }
        val handle = UiUtils.sheetDragHandle(context)
        root.addView(handle)

        val titleTv = TextView(context).apply {
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val modelsBtn = MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
            text = context.getString(R.string.speech_models_btn)
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = UiUtils.dp(context, 6)
            }
            setOnClickListener { showSpeechModelsDialog(context) }
        }
        val newRecBtn = MaterialButton(context).apply {
            text = context.getString(R.string.audio_new_recording_btn)
            textSize = 12f
            setOnClickListener {
                dialog.dismiss()
                onStartNewRecording()
            }
        }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiUtils.dp(context, 10)
            }
            addView(titleTv)
            addView(modelsBtn)
            addView(newRecBtn)
        }
        root.addView(header)

        val listCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiUtils.responsiveHeightPx(context, 0.62f, 220, 480)
            )
            addView(listCol)
        }
        root.addView(scroll)

        fun formatTime(ms: Long): String {
            val s = (ms / 1000L).coerceAtLeast(0L)
            return "%02d:%02d".format(s / 60L, s % 60L)
        }

        val tickRunnable = object : Runnable {
            override fun run() {
                val p = player ?: return
                val dur = runCatching { p.duration }.getOrDefault(1).coerceAtLeast(1)
                val pos = runCatching { p.currentPosition }.getOrDefault(0).coerceIn(0, dur)
                activeSeekBar?.let { sb ->
                    sb.max = dur
                    sb.progress = pos
                }
                activeTimeTv?.text = "${formatTime(pos.toLong())} / ${formatTime(dur.toLong())}"
                if (runCatching { p.isPlaying }.getOrDefault(false)) {
                    mainHandler.postDelayed(this, 100L)
                }
            }
        }

        fun stopPlayback() {
            mainHandler.removeCallbacks(tickRunnable)
            runCatching { player?.stop() }
            runCatching { player?.release() }
            player = null
            playingClipId = null
            activePlayBtn?.text = "▶"
            activeSeekBar = null
            activeTimeTv = null
            activePlayBtn = null
        }

        dialog.setOnDismissListener { stopPlayback() }

        lateinit var renderClips: () -> Unit

        fun startTranscriptionFlow(clip: AudioClip) {
            val installed = SpeechModelManager.installedModels(context)
            if (installed.isEmpty()) {
                MaterialAlertDialogBuilder(context)
                    .setTitle(context.getString(R.string.speech_no_model_title))
                    .setMessage(context.getString(R.string.speech_no_model_msg))
                    .setPositiveButton(context.getString(R.string.speech_models_btn)) { _, _ ->
                        showSpeechModelsDialog(context) {
                            // Immediately offer transcription once installed
                            if (SpeechModelManager.installedModels(context).isNotEmpty()) {
                                startTranscriptionFlow(clip)
                            }
                        }
                    }
                    .setNegativeButton(context.getString(R.string.cancel), null)
                    .show()
                return
            }

            // Build list of available (modelSpec, langCode) choices from all downloaded packs
            val choices = ArrayList<Pair<SpeechModelSpec, String>>()
            val seenLangs = HashSet<String>()
            for (spec in installed) {
                for (lang in spec.languages) {
                    if (seenLangs.add(lang)) choices.add(spec to lang)
                }
            }
            val labels = choices.map { (_, code) -> SpeechModelCatalog.languageDisplayName(code) }.toTypedArray()
            val defaultLang = Locale.getDefault().language.lowercase()
            val preChecked = choices.indexOfFirst { it.second == defaultLang }.coerceAtLeast(0)

            MaterialAlertDialogBuilder(context)
                .setTitle(context.getString(R.string.speech_pick_language_title))
                .setSingleChoiceItems(labels, preChecked) { langDlg, which ->
                    langDlg.dismiss()
                    val (spec, langCode) = choices[which]
                    runTranscription(context, getDoc(), clip, spec, langCode) { updatedClip ->
                        onUpdateClip(updatedClip)
                        renderClips()
                    }
                }
                .setNegativeButton(context.getString(R.string.cancel), null)
                .show()
        }

        renderClips = {
            listCol.removeAllViews()
            val doc = getDoc()
            val clips = doc.audioClips
            titleTv.text = context.getString(R.string.recordings_manager_header, clips.size)

            val onSurface = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
            val onVar = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
            val outline = UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.LTGRAY)
            val cardBg = UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerLow, Color.WHITE)
            val transcriptBg = UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHighest, Color.LTGRAY)
            val primary = UiUtils.colorPrimary(context)

            if (clips.isEmpty()) {
                listCol.addView(TextView(context).apply {
                    text = context.getString(R.string.recordings_empty_hint)
                    textSize = 13.5f
                    setTextColor(onVar)
                    gravity = Gravity.CENTER
                    setPadding(UiUtils.dp(context, 16), UiUtils.dp(context, 48), UiUtils.dp(context, 16), UiUtils.dp(context, 48))
                })
            } else {
                val dateFmt = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
                for (clip in clips.asReversed()) {
                    val syncedStrokes = doc.pages.sumOf { p -> p.strokes.count { it.audioClipId == clip.id } }
                    val card = MaterialCardView(context).apply {
                        radius = UiUtils.dpF(context, 14f)
                        strokeWidth = UiUtils.dp(context, 1)
                        setStrokeColor(if (playingClipId == clip.id) primary else outline)
                        setCardBackgroundColor(cardBg)
                        cardElevation = 0f
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = UiUtils.dp(context, 10)
                        }
                    }
                    val inner = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        val p = UiUtils.dp(context, 14)
                        setPadding(p, UiUtils.dp(context, 12), p, UiUtils.dp(context, 12))
                    }

                    // Header row: title + meta
                    val metaText = buildString {
                        if (clip.created > 0L) append(dateFmt.format(Date(clip.created))).append(" · ")
                        append(formatTime(clip.durationMs))
                        if (syncedStrokes > 0) append(" · ").append(context.getString(R.string.recordings_synced_strokes, syncedStrokes))
                    }
                    inner.addView(TextView(context).apply {
                        text = clip.title
                        textSize = 15f
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(onSurface)
                    })
                    inner.addView(TextView(context).apply {
                        text = metaText
                        textSize = 12f
                        setTextColor(onVar)
                        setPadding(0, UiUtils.dp(context, 2), 0, UiUtils.dp(context, 8))
                    })

                    // Playback row
                    val isThisPlaying = playingClipId == clip.id && runCatching { player?.isPlaying == true }.getOrDefault(false)
                    val timeTv = TextView(context).apply {
                        text = "00:00 / ${formatTime(clip.durationMs)}"
                        textSize = 11.5f
                        typeface = Typeface.MONOSPACE
                        setTextColor(onVar)
                    }
                    val seekBar = SeekBar(context).apply {
                        max = clip.durationMs.toInt().coerceAtLeast(1)
                        progress = if (playingClipId == clip.id) runCatching { player?.currentPosition ?: 0 }.getOrDefault(0) else 0
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginStart = UiUtils.dp(context, 4)
                            marginEnd = UiUtils.dp(context, 4)
                        }
                        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                                if (fromUser && playingClipId == clip.id) {
                                    runCatching { player?.seekTo(progress) }
                                    timeTv.text = "${formatTime(progress.toLong())} / ${formatTime((sb?.max ?: 1).toLong())}"
                                }
                            }
                            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
                        })
                    }
                    lateinit var playBtn: MaterialButton
                    playBtn = MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
                        text = if (isThisPlaying) "❚❚" else "▶"
                        minWidth = 0; minimumWidth = 0
                        setPadding(UiUtils.dp(context, 12), 0, UiUtils.dp(context, 12), 0)
                        setOnClickListener {
                            if (playingClipId == clip.id && player != null) {
                                val mp = player!!
                                if (runCatching { mp.isPlaying }.getOrDefault(false)) {
                                    runCatching { mp.pause() }
                                    text = "▶"
                                    mainHandler.removeCallbacks(tickRunnable)
                                } else {
                                    runCatching { mp.start() }
                                    text = "❚❚"
                                    mainHandler.post(tickRunnable)
                                }
                                return@setOnClickListener
                            }
                            stopPlayback()
                            val bytes = getDoc().assets[clip.assetPath]
                            if (bytes == null || bytes.isEmpty()) {
                                Toast.makeText(context, context.getString(R.string.audio_data_missing, clip.title), Toast.LENGTH_SHORT).show()
                                return@setOnClickListener
                            }
                            runCatching {
                                val tmp = File(context.cacheDir, "mgr_play_${clip.id}.m4a").apply { writeBytes(bytes) }
                                val mp = MediaPlayer().apply {
                                    setAudioAttributes(
                                        AudioAttributes.Builder()
                                            .setUsage(AudioAttributes.USAGE_MEDIA)
                                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                            .build()
                                    )
                                    setDataSource(tmp.absolutePath)
                                    setOnCompletionListener { stopPlayback() }
                                    prepare()
                                    runCatching { playbackParams = PlaybackParams().setSpeed(SPEEDS[speedIdx]) }
                                    start()
                                }
                                player = mp
                                playingClipId = clip.id
                                activeSeekBar = seekBar
                                activeTimeTv = timeTv
                                activePlayBtn = playBtn
                                playBtn.text = "❚❚"
                                mainHandler.post(tickRunnable)
                            }.onFailure {
                                Toast.makeText(context, context.getString(R.string.audio_cannot_play, it.message ?: ""), Toast.LENGTH_SHORT).show()
                                stopPlayback()
                            }
                        }
                    }
                    if (playingClipId == clip.id) {
                        activeSeekBar = seekBar
                        activeTimeTv = timeTv
                        activePlayBtn = playBtn
                    }
                    val back10Btn = MaterialButton(context, null, android.R.attr.borderlessButtonStyle).apply {
                        text = "-10s"
                        textSize = 11f
                        minWidth = 0; minimumWidth = 0
                        setPadding(UiUtils.dp(context, 6), 0, UiUtils.dp(context, 6), 0)
                        setOnClickListener {
                            if (playingClipId == clip.id) {
                                val p = player ?: return@setOnClickListener
                                val next = (p.currentPosition - 10_000).coerceAtLeast(0)
                                runCatching { p.seekTo(next) }
                            }
                        }
                    }
                    val fwd10Btn = MaterialButton(context, null, android.R.attr.borderlessButtonStyle).apply {
                        text = "+10s"
                        textSize = 11f
                        minWidth = 0; minimumWidth = 0
                        setPadding(UiUtils.dp(context, 6), 0, UiUtils.dp(context, 6), 0)
                        setOnClickListener {
                            if (playingClipId == clip.id) {
                                val p = player ?: return@setOnClickListener
                                val next = (p.currentPosition + 10_000).coerceAtMost(p.duration.coerceAtLeast(0))
                                runCatching { p.seekTo(next) }
                            }
                        }
                    }
                    val speedBtn = MaterialButton(context, null, android.R.attr.borderlessButtonStyle).apply {
                        text = "${SPEEDS[speedIdx]}×"
                        textSize = 11f
                        minWidth = 0; minimumWidth = 0
                        setPadding(UiUtils.dp(context, 6), 0, UiUtils.dp(context, 6), 0)
                        setOnClickListener {
                            speedIdx = (speedIdx + 1) % SPEEDS.size
                            text = "${SPEEDS[speedIdx]}×"
                            if (playingClipId == clip.id) {
                                runCatching { player?.playbackParams = PlaybackParams().setSpeed(SPEEDS[speedIdx]) }
                            }
                        }
                    }

                    val playRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(playBtn)
                        addView(back10Btn)
                        addView(seekBar)
                        addView(fwd10Btn)
                        addView(speedBtn)
                    }
                    inner.addView(playRow)
                    inner.addView(timeTv)

                    // Action buttons row
                    val actionsRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, UiUtils.dp(context, 8), 0, 0)
                    }
                    actionsRow.addView(MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
                        text = context.getString(
                            if (clip.transcript.isBlank()) R.string.speech_transcribe_btn else R.string.speech_retranscribe_btn
                        )
                        textSize = 11.5f
                        minWidth = 0; minimumWidth = 0
                        setPadding(UiUtils.dp(context, 10), 0, UiUtils.dp(context, 10), 0)
                        setOnClickListener { startTranscriptionFlow(clip) }
                    })
                    actionsRow.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                        text = context.getString(R.string.rename)
                        textSize = 11.5f
                        minWidth = 0; minimumWidth = 0
                        setPadding(UiUtils.dp(context, 10), 0, UiUtils.dp(context, 10), 0)
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            marginStart = UiUtils.dp(context, 6)
                        }
                        setOnClickListener {
                            NotebookDialogs.showRenameDialog(context, context.getString(R.string.recordings_rename_title), clip.title) { newTitle ->
                                onUpdateClip(clip.copy(title = newTitle))
                                renderClips()
                            }
                        }
                    })
                    actionsRow.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                        text = context.getString(R.string.action_export)
                        textSize = 11.5f
                        minWidth = 0; minimumWidth = 0
                        setPadding(UiUtils.dp(context, 10), 0, UiUtils.dp(context, 10), 0)
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            marginStart = UiUtils.dp(context, 6)
                        }
                        setOnClickListener { onExportClip(clip) }
                    })
                    actionsRow.addView(MaterialButton(context, null, android.R.attr.borderlessButtonStyle).apply {
                        text = context.getString(R.string.action_delete)
                        textSize = 11.5f
                        setTextColor(Color.parseColor("#FFDC2626"))
                        minWidth = 0; minimumWidth = 0
                        setPadding(UiUtils.dp(context, 8), 0, UiUtils.dp(context, 8), 0)
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            marginStart = UiUtils.dp(context, 4)
                        }
                        setOnClickListener {
                            NotebookDialogs.showDeleteConfirm(
                                context,
                                context.getString(R.string.recordings_delete_title),
                                context.getString(R.string.audio_delete_clip, clip.title)
                            ) {
                                if (playingClipId == clip.id) stopPlayback()
                                onDeleteClip(clip.id)
                                renderClips()
                            }
                        }
                    })
                    inner.addView(android.widget.HorizontalScrollView(context).apply {
                        isHorizontalScrollBarEnabled = false
                        addView(actionsRow)
                    })

                    // Transcript panel when available
                    if (clip.transcript.isNotBlank()) {
                        val trBox = LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            val tp = UiUtils.dp(context, 10)
                            setPadding(tp, UiUtils.dp(context, 8), tp, UiUtils.dp(context, 8))
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                cornerRadius = UiUtils.dpF(context, 10f)
                                setColor(transcriptBg)
                            }
                            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                                topMargin = UiUtils.dp(context, 8)
                            }
                        }
                        trBox.addView(TextView(context).apply {
                            text = clip.transcript
                            textSize = 13f
                            setTextIsSelectable(true)
                            setTextColor(onSurface)
                        })
                        val trActions = LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            setPadding(0, UiUtils.dp(context, 6), 0, 0)
                        }
                        trActions.addView(MaterialButton(context, null, android.R.attr.borderlessButtonStyle).apply {
                            text = context.getString(R.string.action_copy)
                            textSize = 11.5f
                            minWidth = 0; minimumWidth = 0
                            setPadding(UiUtils.dp(context, 8), 0, UiUtils.dp(context, 8), 0)
                            setOnClickListener {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText(clip.title, clip.transcript))
                                Toast.makeText(context, context.getString(R.string.copied), Toast.LENGTH_SHORT).show()
                            }
                        })
                        trActions.addView(MaterialButton(context, null, android.R.attr.borderlessButtonStyle).apply {
                            text = context.getString(R.string.speech_insert_text_box)
                            textSize = 11.5f
                            minWidth = 0; minimumWidth = 0
                            setPadding(UiUtils.dp(context, 8), 0, UiUtils.dp(context, 8), 0)
                            setOnClickListener {
                                dialog.dismiss()
                                onInsertTranscriptText(clip.transcript)
                            }
                        })
                        trActions.addView(MaterialButton(context, null, android.R.attr.borderlessButtonStyle).apply {
                            text = context.getString(R.string.action_edit)
                            textSize = 11.5f
                            minWidth = 0; minimumWidth = 0
                            setPadding(UiUtils.dp(context, 8), 0, UiUtils.dp(context, 8), 0)
                            setOnClickListener {
                                val edit = EditText(context).apply {
                                    setText(clip.transcript)
                                    minLines = 4
                                }
                                val wrap = LinearLayout(context).apply {
                                    val ep = UiUtils.dp(context, 20)
                                    setPadding(ep, UiUtils.dp(context, 8), ep, 0)
                                    addView(edit, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                                }
                                MaterialAlertDialogBuilder(context)
                                    .setTitle(context.getString(R.string.speech_edit_transcript))
                                    .setView(wrap)
                                    .setPositiveButton(context.getString(R.string.save)) { _, _ ->
                                        onUpdateClip(clip.copy(transcript = edit.text.toString().trim()))
                                        renderClips()
                                    }
                                    .setNegativeButton(context.getString(R.string.cancel), null)
                                    .show()
                            }
                        })
                        trBox.addView(trActions)
                        inner.addView(trBox)
                    }

                    card.addView(inner)
                    listCol.addView(card)
                }
            }
        }

        renderClips()
        UiUtils.attachSheetScrollGuard(dialog, scroll, handle, header)
        dialog.setContentView(root)
        UiUtils.configureBottomSheet(dialog, context)
        dialog.show()
    }

    private fun runTranscription(
        context: Context,
        doc: NotebookDoc,
        clip: AudioClip,
        spec: SpeechModelSpec,
        langCode: String,
        onDone: (AudioClip) -> Unit
    ) {
        val bytes = doc.assets[clip.assetPath]
        if (bytes == null || bytes.isEmpty()) {
            Toast.makeText(context, context.getString(R.string.audio_data_missing, clip.title), Toast.LENGTH_SHORT).show()
            return
        }
        val statusTv = TextView(context).apply {
            text = context.getString(R.string.speech_transcribing_progress, 1, 1)
            textSize = 13.5f
            setPadding(UiUtils.dp(context, 14), 0, 0, 0)
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val p = UiUtils.dp(context, 20)
            setPadding(p, p, p, p)
            addView(ProgressBar(context))
            addView(statusTv)
        }
        val dlg = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.speech_transcribing_title))
            .setView(row)
            .setCancelable(false)
            .show()

        val main = Handler(Looper.getMainLooper())
        Thread {
            val res = runCatching {
                SpeechAsrEngine.transcribe(context, bytes, spec.id, langCode) { idx, total ->
                    main.post {
                        if (dlg.isShowing) statusTv.text = context.getString(R.string.speech_transcribing_progress, idx, total)
                    }
                }
            }
            main.post {
                runCatching { if (dlg.isShowing) dlg.dismiss() }
                res.onSuccess { tr ->
                    if (tr.text.isBlank()) {
                        Toast.makeText(context, context.getString(R.string.speech_empty_result), Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(context, context.getString(R.string.speech_done_toast, tr.elapsedMs / 1000f), Toast.LENGTH_SHORT).show()
                        onDone(clip.copy(transcript = tr.text, language = langCode))
                    }
                }.onFailure { err ->
                    Toast.makeText(context, err.message ?: context.getString(R.string.error_generic), Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    /** Offline Telegram TinyASR Speech-to-Text Model Manager dialog. */
    fun showSpeechModelsDialog(context: Context, onChanged: () -> Unit = {}) {
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 16)
            setPadding(p, UiUtils.dp(context, 8), p, UiUtils.dp(context, 8))
        }
        val onSurface = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
        val onVar = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
        val outline = UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.LTGRAY)
        val cardBg = UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerLow, Color.WHITE)

        lateinit var render: () -> Unit
        render = {
            col.removeAllViews()
            col.addView(TextView(context).apply {
                text = context.getString(R.string.speech_models_desc)
                textSize = 12.5f
                setTextColor(onVar)
                setPadding(0, 0, 0, UiUtils.dp(context, 10))
            })

            for (spec in SpeechModelCatalog.ALL) {
                val installed = SpeechModelManager.isInstalled(context, spec.id)
                val sizeMb = if (installed) SpeechModelManager.installedSizeBytes(context, spec.id) / (1024f * 1024f) else spec.approxSizeMb
                val card = MaterialCardView(context).apply {
                    radius = UiUtils.dpF(context, 12f)
                    strokeWidth = UiUtils.dp(context, 1)
                    setStrokeColor(outline)
                    setCardBackgroundColor(cardBg)
                    cardElevation = 0f
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiUtils.dp(context, 8)
                    }
                }
                val inner = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    val ip = UiUtils.dp(context, 12)
                    setPadding(ip, UiUtils.dp(context, 10), ip, UiUtils.dp(context, 10))
                }
                inner.addView(TextView(context).apply {
                    text = spec.displayName
                    textSize = 14f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(onSurface)
                })
                val langNames = spec.languages.joinToString(", ") { SpeechModelCatalog.languageDisplayName(it) }
                inner.addView(TextView(context).apply {
                    text = "$langNames · ${"%.1f".format(sizeMb)} MB · ${spec.license}"
                    textSize = 12f
                    setTextColor(onVar)
                    setPadding(0, UiUtils.dp(context, 2), 0, UiUtils.dp(context, 8))
                })

                val progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    visibility = View.GONE
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiUtils.dp(context, 6)
                    }
                }
                val dlStatus = TextView(context).apply {
                    textSize = 11.5f
                    setTextColor(onVar)
                    visibility = View.GONE
                }
                inner.addView(progressBar)
                inner.addView(dlStatus)

                val btnRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END
                }
                if (installed) {
                    btnRow.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                        text = context.getString(R.string.action_delete)
                        setTextColor(Color.parseColor("#FFDC2626"))
                        setOnClickListener {
                            SpeechModelManager.deleteModel(context, spec.id)
                            render()
                            onChanged()
                        }
                    })
                } else {
                    val cancelled = AtomicBoolean(false)
                    lateinit var dlBtn: MaterialButton
                    dlBtn = MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
                        text = context.getString(R.string.ocr_download_now)
                        setOnClickListener {
                            dlBtn.isEnabled = false
                            progressBar.visibility = View.VISIBLE
                            dlStatus.visibility = View.VISIBLE
                            dlStatus.text = context.getString(R.string.speech_downloading_label)
                            SpeechModelManager.downloadModelAsync(
                                context = context,
                                spec = spec,
                                cancelled = cancelled,
                                onProgress = { done, total, fname ->
                                    val pct = ((done * 100L) / total.coerceAtLeast(1L)).toInt().coerceIn(0, 100)
                                    progressBar.progress = pct
                                    dlStatus.text = "$fname ($pct%)"
                                },
                                onComplete = { res ->
                                    res.onSuccess {
                                        Toast.makeText(context, context.getString(R.string.speech_model_ready, spec.displayName), Toast.LENGTH_SHORT).show()
                                        render()
                                        onChanged()
                                    }.onFailure { err ->
                                        dlBtn.isEnabled = true
                                        progressBar.visibility = View.GONE
                                        dlStatus.text = err.message ?: context.getString(R.string.error_generic)
                                    }
                                }
                            )
                        }
                    }
                    btnRow.addView(dlBtn)
                }
                inner.addView(btnRow)
                card.addView(inner)
                col.addView(card)
            }
        }
        render()

        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.speech_models_title))
            .setView(ScrollView(context).apply { addView(col) })
            .setPositiveButton(context.getString(R.string.close), null)
            .show()
    }
}
