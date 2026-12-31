package com.zerokun265.znotes

import android.content.Context
import android.graphics.Color
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.SyncConflictPolicy
import com.zerokun265.znotes.core.SyncProviderType
import com.zerokun265.znotes.core.SyncReport
import com.zerokun265.znotes.core.SyncUrlHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Material 3 configuration and progress dialogs for Nextcloud/WebDAV
 * and Local Folder (SAF / Syncthing) two-way cloud synchronization.
 */
object SyncUiHelper {

    fun conflictPolicyLabel(context: Context, policy: SyncConflictPolicy): String = context.getString(
        when (policy) {
            SyncConflictPolicy.KEEP_BOTH -> R.string.sync_conflict_keep_both
            SyncConflictPolicy.NEWEST_WINS -> R.string.sync_conflict_newest
            SyncConflictPolicy.LOCAL_WINS -> R.string.sync_conflict_local
            SyncConflictPolicy.REMOTE_WINS -> R.string.sync_conflict_remote
        }
    )

    fun formatLastSyncSubtitle(context: Context, settings: AppSettings): String {
        val providerName = when (settings.syncProvider) {
            SyncProviderType.WEBDAV -> "Nextcloud / WebDAV"
            SyncProviderType.LOCAL_FOLDER -> settings.syncLocalFolderLabel.ifBlank { context.getString(R.string.sync_local_folder_title) }
            SyncProviderType.NONE -> return context.getString(R.string.not_connected)
        }
        if (settings.syncLastTimestampMs <= 0L) {
            return "$providerName · ${context.getString(R.string.sync_never_synced)}"
        }
        val ts = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(settings.syncLastTimestampMs))
        val detail = settings.syncLastStatus.takeIf { it.isNotBlank() } ?: context.getString(R.string.sync_up_to_date)
        return "$providerName · $ts · $detail"
    }

    fun showWebDavConfigDialog(
        context: Context,
        settings: AppSettings,
        onSave: (serverUrl: String, username: String, password: String, remoteFolder: String) -> Unit,
        onDisconnect: () -> Unit
    ) {
        val existingPw = CloudSyncManager.loadWebDavPassword(context)
        val onVar = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
        val primary = UiUtils.colorPrimary(context)

        val urlInput = EditText(context).apply {
            hint = context.getString(R.string.sync_webdav_url_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setText(settings.syncWebDavUrl)
        }
        val userInput = EditText(context).apply {
            hint = context.getString(R.string.sync_webdav_user_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setSingleLine(true)
            setText(settings.syncWebDavUsername)
        }
        val passInput = EditText(context).apply {
            hint = context.getString(R.string.sync_webdav_pass_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            setText(existingPw)
        }
        val folderInput = EditText(context).apply {
            hint = "ZNotes"
            setSingleLine(true)
            setText(settings.syncWebDavRemoteFolder.ifBlank { "ZNotes" })
        }
        val previewUrl = TextView(context).apply {
            textSize = 11.5f
            setTextColor(onVar)
            setPadding(0, UiUtils.dp(context, 6), 0, UiUtils.dp(context, 6))
        }
        val testStatus = TextView(context).apply {
            textSize = 12.5f
            setTextColor(primary)
            setPadding(0, UiUtils.dp(context, 4), 0, UiUtils.dp(context, 4))
        }

        fun updatePreview() {
            val resolved = SyncUrlHelper.buildWebDavBaseUrl(
                urlInput.text.toString(),
                userInput.text.toString(),
                folderInput.text.toString()
            )
            previewUrl.text = if (resolved.isNotBlank()) {
                context.getString(R.string.sync_webdav_endpoint_preview, resolved)
            } else {
                context.getString(R.string.sync_webdav_app_pw_tip)
            }
        }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = updatePreview()
        }
        urlInput.addTextChangedListener(watcher)
        userInput.addTextChangedListener(watcher)
        folderInput.addTextChangedListener(watcher)
        updatePreview()

        val testBtn = MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
            text = context.getString(R.string.sync_test_connection)
            setOnClickListener {
                val u = urlInput.text.toString().trim()
                if (u.isEmpty()) {
                    testStatus.text = context.getString(R.string.sync_webdav_url_required)
                    return@setOnClickListener
                }
                isEnabled = false
                testStatus.setTextColor(onVar)
                testStatus.text = context.getString(R.string.sync_step_connecting)
                CloudSyncManager.testWebDavAsync(
                    serverUrl = u,
                    username = userInput.text.toString().trim(),
                    password = passInput.text.toString(),
                    remoteFolder = folderInput.text.toString().trim().ifBlank { "ZNotes" }
                ) { res ->
                    isEnabled = true
                    res.onSuccess {
                        testStatus.setTextColor(Color.parseColor("#FF059669"))
                        testStatus.text = context.getString(R.string.sync_test_success)
                    }.onFailure { err ->
                        testStatus.setTextColor(Color.parseColor("#FFDC2626"))
                        testStatus.text = err.message ?: context.getString(R.string.sync_failed_generic)
                    }
                }
            }
        }

        val form = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 18)
            setPadding(p, UiUtils.dp(context, 8), p, UiUtils.dp(context, 4))
            addView(fieldLabel(context, R.string.sync_webdav_url_label))
            addView(urlInput)
            addView(fieldLabel(context, R.string.sync_webdav_user_label))
            addView(userInput)
            addView(fieldLabel(context, R.string.sync_webdav_pass_label))
            addView(passInput)
            addView(fieldLabel(context, R.string.sync_webdav_folder_label))
            addView(folderInput)
            addView(previewUrl)
            addView(testBtn)
            addView(testStatus)
        }

        val builder = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.sync_webdav_title))
            .setView(ScrollView(context).apply { addView(form) })
            .setPositiveButton(context.getString(R.string.save)) { _, _ ->
                val url = urlInput.text.toString().trim()
                if (url.isEmpty()) {
                    Toast.makeText(context, context.getString(R.string.sync_webdav_url_required), Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                onSave(
                    url,
                    userInput.text.toString().trim(),
                    passInput.text.toString(),
                    folderInput.text.toString().trim().ifBlank { "ZNotes" }
                )
            }
            .setNegativeButton(context.getString(R.string.cancel), null)

        if (settings.syncProvider == SyncProviderType.WEBDAV) {
            builder.setNeutralButton(context.getString(R.string.sync_disconnect)) { _, _ -> onDisconnect() }
        }
        builder.show()
    }

    /** Shows a live Material 3 progress dialog while running a full two-way sync. */
    fun runSyncWithDialog(
        context: Context,
        onComplete: (Result<SyncReport>) -> Unit = {}
    ) {
        val statusTv = TextView(context).apply {
            text = context.getString(R.string.sync_step_connecting)
            textSize = 14f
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
            .setTitle(context.getString(R.string.sync_now_title))
            .setView(row)
            .setCancelable(false)
            .show()

        CloudSyncManager.syncNowAsync(
            context = context,
            onProgress = { msg, _, _ ->
                if (dlg.isShowing) statusTv.text = msg
            },
            onComplete = { res ->
                runCatching { if (dlg.isShowing) dlg.dismiss() }
                res.onSuccess { report ->
                    Toast.makeText(context, CloudSyncManager.formatReportSummary(context, report), Toast.LENGTH_LONG).show()
                }.onFailure { err ->
                    Toast.makeText(context, err.message ?: context.getString(R.string.sync_failed_generic), Toast.LENGTH_LONG).show()
                }
                onComplete(res)
            }
        )
    }

    private fun fieldLabel(context: Context, resId: Int): TextView = TextView(context).apply {
        text = context.getString(resId)
        textSize = 12f
        setPadding(0, UiUtils.dp(context, 8), 0, 0)
        setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
    }
}
