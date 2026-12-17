package com.zerokun265.znotes

import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zerokun265.znotes.core.NoteCodec
import com.zerokun265.znotes.core.NotebookDoc
import java.io.File
import java.security.MessageDigest
import java.text.DateFormat
import java.util.Date

/**
 * Handles notebook PIN locking (SHA-256) and saving/restoring manual history
 * snapshots under filesDir/history/<noteId>/.
 */
object NoteSecurityHelper {

    fun hashPin(pin: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(pin.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun promptUnlock(context: Context, expectedHash: String, onSuccess: () -> Unit, onCancel: () -> Unit) {
        val input = EditText(context).apply {
            hint = context.getString(R.string.enter_pin_hint)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20); setPadding(p, UiUtils.dp(context, 10), p, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.notebook_locked_title))
            .setMessage(context.getString(R.string.enter_pin_msg))
            .setView(box)
            .setCancelable(false)
            .setPositiveButton(context.getString(R.string.unlock)) { _, _ ->
                if (hashPin(input.text.toString()) == expectedHash) {
                    onSuccess()
                } else {
                    Toast.makeText(context, context.getString(R.string.incorrect_pin), Toast.LENGTH_SHORT).show()
                    onCancel()
                }
            }
            .setNegativeButton(context.getString(R.string.cancel)) { _, _ -> onCancel() }
            .show()
    }

    fun configureLockDialog(context: Context, currentlyLocked: Boolean, onApplyHash: (String?) -> Unit) {
        if (currentlyLocked) {
            MaterialAlertDialogBuilder(context)
                .setTitle(context.getString(R.string.notebook_lock_title))
                .setItems(arrayOf(context.getString(R.string.set_pin_title), context.getString(R.string.remove))) { _, which ->
                    if (which == 1) onApplyHash(null)
                    else promptNewPin(context, onApplyHash)
                }
                .setNegativeButton(context.getString(R.string.cancel), null)
                .show()
        } else {
            promptNewPin(context, onApplyHash)
        }
    }

    private fun promptNewPin(context: Context, onApplyHash: (String?) -> Unit) {
        val input = EditText(context).apply {
            hint = context.getString(R.string.enter_4_digit_pin_hint)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20); setPadding(p, UiUtils.dp(context, 10), p, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.set_pin_title))
            .setView(box)
            .setPositiveButton(context.getString(R.string.save)) { _, _ ->
                val pin = input.text.toString().trim()
                if (pin.length >= 4) onApplyHash(hashPin(pin))
                else Toast.makeText(context, context.getString(R.string.pin_min_4_digits), Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    fun saveHistorySnapshot(context: Context, noteId: String, doc: NotebookDoc) {
        val dir = File(File(context.filesDir, "history"), noteId)
        dir.mkdirs()
        val file = File(dir, "${System.currentTimeMillis()}.onote")
        val tmp = File(dir, "${file.name}.tmp")
        tmp.outputStream().use { NoteCodec.writeDoc(doc, it) }
        if (!tmp.renameTo(file)) {
            file.outputStream().use { NoteCodec.writeDoc(doc, it) }
            tmp.delete()
        }
    }

    fun showRestoreHistoryDialog(context: Context, noteId: String, onRestore: (NotebookDoc) -> Unit) {
        val dir = File(File(context.filesDir, "history"), noteId)
        val files = dir.listFiles()?.filter { it.name.endsWith(".onote") }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()
        if (files.isEmpty()) {
            Toast.makeText(context, context.getString(R.string.no_history_versions), Toast.LENGTH_SHORT).show()
            return
        }
        val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        val labels = files.map { f ->
            val ts = f.nameWithoutExtension.toLongOrNull() ?: f.lastModified()
            fmt.format(Date(ts))
        }.toTypedArray()

        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.restore_history_title))
            .setItems(labels) { _, idx ->
                Thread {
                    val doc = runCatching { files[idx].inputStream().use { NoteCodec.readDoc(it) } }.getOrNull()
                    (context as? android.app.Activity)?.runOnUiThread {
                        if (doc != null) onRestore(doc)
                        else Toast.makeText(context, context.getString(R.string.could_not_read_snapshot), Toast.LENGTH_SHORT).show()
                    }
                }.start()
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }
}
