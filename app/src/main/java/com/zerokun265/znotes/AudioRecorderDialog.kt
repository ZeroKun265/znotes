package com.zerokun265.znotes

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.AudioClip
import com.zerokun265.znotes.core.NotebookDoc
import java.io.File
import java.util.UUID

/**
 * Records and plays voice memos stored directly inside the .onote archive's
 * assets/ directory so lecture audio travels with the notebook.
 */
object AudioRecorderDialog {

    fun show(
        context: Context,
        doc: NotebookDoc,
        onRequestPermission: () -> Unit,
        onAddClip: (AudioClip, ByteArray) -> Unit,
        onDeleteClip: (String) -> Unit
    ) {
        var recorder: MediaRecorder? = null
        var player: MediaPlayer? = null
        var recordingFile: File? = null
        var recordStartMs = 0L

        val statusLabel = TextView(context).apply {
            text = "Ready to record (${doc.audioClips.size} clip(s))"
            textSize = 14f
            setPadding(0, 0, 0, UiUtils.dp(context, 10))
        }
        val listCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val clips = doc.audioClips.toMutableList()
        lateinit var dialog: androidx.appcompat.app.AlertDialog

        fun rebuildClips() {
            listCol.removeAllViews()
            clips.forEach { clip ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, UiUtils.dp(context, 4), 0, UiUtils.dp(context, 4))
                }
                row.addView(TextView(context).apply {
                    text = "${clip.title} (${(clip.durationMs / 1000L).coerceAtLeast(1)}s)"
                    textSize = 13f
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                    text = context.getString(R.string.play)
                    setOnClickListener {
                        val bytes = doc.assets[clip.assetPath] ?: return@setOnClickListener
                        player?.release()
                        val tmp = File(context.cacheDir, "play_${clip.id}.m4a").apply { writeBytes(bytes) }
                        player = MediaPlayer().apply {
                            setDataSource(tmp.absolutePath)
                            prepare()
                            start()
                            statusLabel.text = "Playing ${clip.title}..."
                            setOnCompletionListener { statusLabel.text = "Finished ${clip.title}" }
                        }
                    }
                })
                row.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                    text = context.getString(R.string.action_delete)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        marginStart = UiUtils.dp(context, 6)
                    }
                    setOnClickListener {
                        clips.removeAll { it.id == clip.id }
                        onDeleteClip(clip.id)
                        rebuildClips()
                    }
                })
                listCol.addView(row)
            }
        }
        rebuildClips()

        val recBtn = MaterialButton(context)
        recBtn.text = context.getString(R.string.start_recording)
        recBtn.setOnClickListener {
            if (recorder == null) {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    onRequestPermission()
                    return@setOnClickListener
                }
                val outFile = File(context.cacheDir, "rec_${System.currentTimeMillis()}.m4a")
                val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
                runCatching {
                    r.setAudioSource(MediaRecorder.AudioSource.MIC)
                    r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    r.setOutputFile(outFile.absolutePath)
                    r.prepare()
                    r.start()
                    recorder = r
                    recordingFile = outFile
                    recordStartMs = System.currentTimeMillis()
                    recBtn.text = context.getString(R.string.stop_recording)
                    statusLabel.text = context.getString(R.string.recording_status)
                }.onFailure {
                    r.release()
                    Toast.makeText(context, context.getString(R.string.mic_unavailable, it.message ?: ""), Toast.LENGTH_SHORT).show()
                }
            } else {
                runCatching { recorder?.stop() }
                recorder?.release()
                recorder = null
                recBtn.text = context.getString(R.string.start_recording)
                val f = recordingFile
                if (f != null && f.exists() && f.length() > 0) {
                    val bytes = f.readBytes()
                    f.delete()
                    val id = UUID.randomUUID().toString().take(8)
                    val clip = AudioClip(
                        id = id,
                        title = "Recording ${clips.size + 1}",
                        assetPath = "assets/audio_$id.m4a",
                        durationMs = (System.currentTimeMillis() - recordStartMs).coerceAtLeast(1000L),
                        created = System.currentTimeMillis()
                    )
                    clips.add(clip)
                    onAddClip(clip, bytes)
                    statusLabel.text = "Saved ${clip.title}"
                    rebuildClips()
                }
            }
        }

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20); setPadding(p, UiUtils.dp(context, 12), p, UiUtils.dp(context, 8))
            addView(statusLabel)
            addView(recBtn)
            addView(ScrollView(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(context, 180)).apply {
                    topMargin = UiUtils.dp(context, 10)
                }
                addView(listCol)
            })
        }

        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.es_audio_notes))
            .setView(body)
            .setOnDismissListener {
                runCatching { recorder?.stop() }
                recorder?.release()
                player?.release()
            }
            .setPositiveButton(context.getString(R.string.close), null)
            .show()
    }
}
