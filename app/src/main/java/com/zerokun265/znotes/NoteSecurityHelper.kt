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
            hint = "Enter PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20); setPadding(p, UiUtils.dp(context, 10), p, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle("Notebook Locked")
            .setMessage("Enter PIN to open this notebook.")
            .setView(box)
            .setCancelable(false)
            .setPositiveButton("Unlock") { _, _ ->
                if (hashPin(input.text.toString()) == expectedHash) {
                    onSuccess()
                } else {
                    Toast.makeText(context, "Incorrect PIN", Toast.LENGTH_SHORT).show()
                    onCancel()
                }
            }
            .setNegativeButton("Cancel") { _, _ -> onCancel() }
            .show()
    }

    fun configureLockDialog(context: Context, currentlyLocked: Boolean, onApplyHash: (String?) -> Unit) {
        if (currentlyLocked) {
            MaterialAlertDialogBuilder(context)
                .setTitle("Notebook Lock")
                .setItems(arrayOf("Change PIN", "Remove Lock")) { _, which ->
                    if (which == 1) onApplyHash(null)
                    else promptNewPin(context, onApplyHash)
                }
                .setNegativeButton("Cancel", null)
                .show()
        } else {
            promptNewPin(context, onApplyHash)
        }
    }

    private fun promptNewPin(context: Context, onApplyHash: (String?) -> Unit) {
        val input = EditText(context).apply {
            hint = "Enter 4+ digit PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20); setPadding(p, UiUtils.dp(context, 10), p, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle("Set Notebook PIN")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val pin = input.text.toString().trim()
                if (pin.length >= 4) onApplyHash(hashPin(pin))
                else Toast.makeText(context, "PIN must be at least 4 digits", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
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
            Toast.makeText(context, "No history versions saved yet", Toast.LENGTH_SHORT).show()
            return
        }
        val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        val labels = files.map { f ->
            val ts = f.nameWithoutExtension.toLongOrNull() ?: f.lastModified()
            fmt.format(Date(ts))
        }.toTypedArray()

        MaterialAlertDialogBuilder(context)
            .setTitle("Restore History Version")
            .setItems(labels) { _, idx ->
                Thread {
                    val doc = runCatching { files[idx].inputStream().use { NoteCodec.readDoc(it) } }.getOrNull()
                    (context as? android.app.Activity)?.runOnUiThread {
                        if (doc != null) onRestore(doc)
                        else Toast.makeText(context, "Could not read snapshot", Toast.LENGTH_SHORT).show()
                    }
                }.start()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
