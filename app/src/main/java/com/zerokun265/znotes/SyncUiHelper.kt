package com.zerokun265.znotes

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.NextcloudLoginFlowCredentials
import com.zerokun265.znotes.core.NextcloudLoginFlowInit
import com.zerokun265.znotes.core.SyncConflictPolicy
import com.zerokun265.znotes.core.SyncProviderType
import com.zerokun265.znotes.core.SyncReport
import com.zerokun265.znotes.core.SyncUrlHelper
import com.zerokun265.znotes.core.WebDavEntry
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Material 3 configuration, Nextcloud Login Flow v2 browser sign-in,
 * interactive remote WebDAV folder browser, and live sync progress UI.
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
            SyncProviderType.WEBDAV -> if (CloudSyncManager.isNextcloudLoginFlow(context)) "Nextcloud" else "Nextcloud / WebDAV"
            SyncProviderType.LOCAL_FOLDER -> settings.syncLocalFolderLabel.ifBlank { context.getString(R.string.sync_local_folder_title) }
            SyncProviderType.GOOGLE_DRIVE -> "Google Drive"
            SyncProviderType.NONE -> return context.getString(R.string.not_connected)
        }
        if (settings.syncLastTimestampMs <= 0L) {
            return "$providerName · ${context.getString(R.string.sync_never_synced)}"
        }
        val ts = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(settings.syncLastTimestampMs))
        val detail = settings.syncLastStatus.takeIf { it.isNotBlank() } ?: context.getString(R.string.sync_up_to_date)
        return "$providerName · $ts · $detail"
    }

    fun formatWebDavConnectionSummary(context: Context, settings: AppSettings): String {
        if (settings.syncProvider != SyncProviderType.WEBDAV || settings.syncWebDavUrl.isBlank()) {
            return context.getString(R.string.not_connected)
        }
        val host = runCatching { URL(settings.syncWebDavUrl).host }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: settings.syncWebDavUrl
        val user = settings.syncWebDavUsername.trim()
        val folder = formatRemoteFolderDisplay(context, settings.syncWebDavRemoteFolder)
        val account = if (user.isNotBlank()) "$user@$host" else host
        return context.getString(R.string.sync_connected_sub, "$account · $folder")
    }

    fun formatRemoteFolderDisplay(context: Context, remoteFolder: String): String {
        val norm = SyncUrlHelper.normalizeRemoteFolder(remoteFolder)
        return if (norm.isEmpty()) context.getString(R.string.sync_folder_root_label) else "/$norm"
    }

    /**
     * Unified Nextcloud & WebDAV configuration dialog supporting:
     * 1. **Nextcloud Login** (official Login Flow v2 browser sign-in with 2FA/SSO)
     * 2. **Manual WebDAV** (custom WebDAV or Nextcloud App Password)
     * 3. **Interactive Remote Folder Picker** + live connection test
     */
    fun showWebDavConfigDialog(
        context: Context,
        settings: AppSettings,
        onSave: (serverUrl: String, username: String, password: String, remoteFolder: String, viaNextcloudFlow: Boolean) -> Unit,
        onDisconnect: () -> Unit
    ) {
        val existingPw = CloudSyncManager.loadWebDavPassword(context)
        val existingViaFlow = CloudSyncManager.isNextcloudLoginFlow(context)
        val isCurrentlyConnected = settings.syncProvider == SyncProviderType.WEBDAV && settings.syncWebDavUrl.isNotBlank()

        var useNextcloudFlowMode = if (isCurrentlyConnected) existingViaFlow else true
        var flowSignedIn = isCurrentlyConnected && existingViaFlow && existingPw.isNotBlank()
        var flowServer = if (flowSignedIn) settings.syncWebDavUrl else ""
        var flowLoginName = if (flowSignedIn) settings.syncWebDavUsername else ""
        var flowAppPassword = if (flowSignedIn) existingPw else ""

        val onSurface = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
        val onVar = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
        val primary = UiUtils.colorPrimary(context)
        val primaryContainer = UiUtils.themeColor(context, MaterialR.attr.colorPrimaryContainer, Color.LTGRAY)
        val onPrimaryContainer = UiUtils.themeColor(context, MaterialR.attr.colorOnPrimaryContainer, Color.BLACK)
        val surfaceLow = UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerLow, Color.LTGRAY)
        val outline = UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.GRAY)

        // --- Mode Switcher (Nextcloud Login vs Manual WebDAV) ---
        val ncTabBtn = MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.sync_mode_nextcloud_login)
            textSize = 12.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = UiUtils.dp(context, 4)
            }
        }
        val manualTabBtn = MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.sync_mode_manual_webdav)
            textSize = 12.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = UiUtils.dp(context, 4)
            }
        }
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiUtils.dp(context, 8)
            }
            addView(ncTabBtn)
            addView(manualTabBtn)
        }

        // --- Shared inputs ---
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
        var passwordVisible = false
        val passInput = EditText(context).apply {
            hint = context.getString(R.string.sync_webdav_pass_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            setText(existingPw)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val togglePwBtn = MaterialButton(context, null, android.R.attr.borderlessButtonStyle).apply {
            text = context.getString(R.string.sync_show_password)
            textSize = 11.5f
            minWidth = 0
            minimumWidth = 0
            setPadding(UiUtils.dp(context, 8), 0, UiUtils.dp(context, 8), 0)
            setOnClickListener {
                passwordVisible = !passwordVisible
                val sel = passInput.selectionEnd.coerceAtLeast(0)
                passInput.inputType = if (passwordVisible) {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                } else {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
                passInput.setSelection(sel.coerceAtMost(passInput.text.length))
                text = context.getString(if (passwordVisible) R.string.sync_hide_password else R.string.sync_show_password)
            }
        }
        val passRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(passInput)
            addView(togglePwBtn)
        }

        // --- Nextcloud Login Flow v2 Section ---
        val ncHintText = TextView(context).apply {
            text = context.getString(R.string.sync_nextcloud_login_desc)
            textSize = 12f
            setTextColor(onVar)
            setPadding(0, UiUtils.dp(context, 4), 0, UiUtils.dp(context, 8))
        }
        val ncSignedInBadge = TextView(context).apply {
            textSize = 12.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#FF059669"))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 10f)
                setColor(Color.parseColor("#1A059669"))
                setStroke(UiUtils.dp(context, 1), Color.parseColor("#55059669"))
            }
            val p = UiUtils.dp(context, 10)
            setPadding(p, UiUtils.dp(context, 8), p, UiUtils.dp(context, 8))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiUtils.dp(context, 8)
            }
        }
        val ncSignInBtn = MaterialButton(context).apply {
            text = context.getString(R.string.sync_nextcloud_sign_in_btn)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val ncSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(ncHintText)
            addView(ncSignedInBadge)
            addView(ncSignInBtn)
        }

        // --- Manual WebDAV Credentials Section ---
        val manualSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(fieldLabel(context, R.string.sync_webdav_user_label))
            addView(userInput)
            addView(fieldLabel(context, R.string.sync_webdav_pass_label))
            addView(passRow)
            addView(TextView(context).apply {
                text = context.getString(R.string.sync_webdav_app_pw_tip)
                textSize = 11.5f
                setTextColor(onVar)
                setPadding(0, UiUtils.dp(context, 4), 0, 0)
            })
        }

        // --- Remote Folder Row + Interactive Browse Button ---
        val folderInput = EditText(context).apply {
            hint = "ZNotes"
            setSingleLine(true)
            setText(settings.syncWebDavRemoteFolder.ifBlank { "ZNotes" })
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val browseFoldersBtn = MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
            text = context.getString(R.string.sync_browse_folders)
            textSize = 12.5f
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiUtils.dp(context, 8)
            }
        }
        val folderRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(folderInput)
            addView(browseFoldersBtn)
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

        fun activeServer(): String =
            if (useNextcloudFlowMode && flowSignedIn && flowServer.isNotBlank()) flowServer
            else urlInput.text.toString().trim()

        fun activeUser(): String =
            if (useNextcloudFlowMode && flowSignedIn) flowLoginName
            else userInput.text.toString().trim()

        fun activePassword(): String =
            if (useNextcloudFlowMode && flowSignedIn) flowAppPassword
            else passInput.text.toString()

        fun updatePreview() {
            val resolved = SyncUrlHelper.buildWebDavBaseUrl(
                activeServer(),
                activeUser(),
                folderInput.text.toString()
            )
            previewUrl.text = if (resolved.isNotBlank()) {
                context.getString(R.string.sync_webdav_endpoint_preview, resolved)
            } else {
                ""
            }
        }

        fun refreshModeUi() {
            // Highlight selected mode pill
            fun styleTab(btn: MaterialButton, selected: Boolean) {
                btn.backgroundTintList = ColorStateList.valueOf(if (selected) primaryContainer else Color.TRANSPARENT)
                btn.setTextColor(if (selected) onPrimaryContainer else onSurface)
                btn.strokeColor = ColorStateList.valueOf(if (selected) primary else outline)
            }
            styleTab(ncTabBtn, useNextcloudFlowMode)
            styleTab(manualTabBtn, !useNextcloudFlowMode)

            ncSection.visibility = if (useNextcloudFlowMode) View.VISIBLE else View.GONE
            manualSection.visibility = if (useNextcloudFlowMode) View.GONE else View.VISIBLE

            if (flowSignedIn && flowLoginName.isNotBlank()) {
                val host = runCatching { URL(flowServer).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: flowServer
                ncSignedInBadge.visibility = View.VISIBLE
                ncSignedInBadge.text = context.getString(R.string.sync_nextcloud_signed_in_as, flowLoginName, host)
                ncSignInBtn.text = context.getString(R.string.sync_nextcloud_reauth_btn)
            } else {
                ncSignedInBadge.visibility = View.GONE
                ncSignInBtn.text = context.getString(R.string.sync_nextcloud_sign_in_btn)
            }
            browseFoldersBtn.isEnabled = activeServer().isNotBlank() && (!useNextcloudFlowMode || flowSignedIn)
            updatePreview()
        }

        ncTabBtn.setOnClickListener {
            useNextcloudFlowMode = true
            refreshModeUi()
        }
        manualTabBtn.setOnClickListener {
            useNextcloudFlowMode = false
            // If user already authenticated via flow, pre-fill manual fields for inspection
            if (flowSignedIn && userInput.text.isNullOrBlank()) {
                userInput.setText(flowLoginName)
                passInput.setText(flowAppPassword)
            }
            refreshModeUi()
        }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                // If user edits server URL away from signed-in Nextcloud server, mark flow as needing re-auth
                if (useNextcloudFlowMode && flowSignedIn) {
                    val typed = urlInput.text.toString().trim().trimEnd('/')
                    if (typed.isNotEmpty() && !typed.equals(flowServer.trimEnd('/'), ignoreCase = true)) {
                        flowSignedIn = false
                        refreshModeUi()
                        return
                    }
                }
                browseFoldersBtn.isEnabled = activeServer().isNotBlank() && (!useNextcloudFlowMode || flowSignedIn)
                updatePreview()
            }
        }
        urlInput.addTextChangedListener(watcher)
        userInput.addTextChangedListener(watcher)
        folderInput.addTextChangedListener(watcher)

        // --- Nextcloud Login Flow v2 Button Action ---
        ncSignInBtn.setOnClickListener {
            val rawServer = urlInput.text.toString().trim()
            if (rawServer.isEmpty()) {
                testStatus.setTextColor(Color.parseColor("#FFDC2626"))
                testStatus.text = context.getString(R.string.sync_webdav_url_required)
                return@setOnClickListener
            }
            ncSignInBtn.isEnabled = false
            testStatus.setTextColor(onVar)
            testStatus.text = context.getString(R.string.sync_nextcloud_starting_login)
            CloudSyncManager.startNextcloudLoginFlowAsync(rawServer) { res ->
                ncSignInBtn.isEnabled = true
                res.onSuccess { init ->
                    testStatus.text = ""
                    showNextcloudBrowserPollDialog(context, init) { creds ->
                        flowSignedIn = true
                        flowServer = creds.server.trimEnd('/')
                        flowLoginName = creds.loginName
                        flowAppPassword = creds.appPassword
                        urlInput.setText(flowServer)
                        userInput.setText(flowLoginName)
                        passInput.setText(flowAppPassword)
                        testStatus.setTextColor(Color.parseColor("#FF059669"))
                        testStatus.text = context.getString(R.string.sync_nextcloud_login_success, creds.loginName)
                        refreshModeUi()
                    }
                }.onFailure { err ->
                    testStatus.setTextColor(Color.parseColor("#FFDC2626"))
                    testStatus.text = err.message ?: context.getString(R.string.sync_failed_generic)
                }
            }
        }

        // --- Remote Folder Picker Button Action ---
        browseFoldersBtn.setOnClickListener {
            val srv = activeServer()
            if (srv.isEmpty()) {
                Toast.makeText(context, context.getString(R.string.sync_webdav_url_required), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            showRemoteFolderPickerDialog(
                context = context,
                serverUrl = srv,
                username = activeUser(),
                password = activePassword(),
                initialFolder = folderInput.text.toString()
            ) { chosenFolder, resolvedUser ->
                if (!resolvedUser.isNullOrBlank()) {
                    if (useNextcloudFlowMode && flowSignedIn) flowLoginName = resolvedUser
                    userInput.setText(resolvedUser)
                }
                folderInput.setText(chosenFolder)
                updatePreview()
            }
        }

        // --- Test Connection Button ---
        val testBtn = MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
            text = context.getString(R.string.sync_test_connection)
            setOnClickListener {
                val u = activeServer()
                if (u.isEmpty()) {
                    testStatus.setTextColor(Color.parseColor("#FFDC2626"))
                    testStatus.text = context.getString(R.string.sync_webdav_url_required)
                    return@setOnClickListener
                }
                if (useNextcloudFlowMode && !flowSignedIn) {
                    testStatus.setTextColor(Color.parseColor("#FFDC2626"))
                    testStatus.text = context.getString(R.string.sync_nextcloud_signin_first)
                    return@setOnClickListener
                }
                isEnabled = false
                testStatus.setTextColor(onVar)
                testStatus.text = context.getString(R.string.sync_step_connecting)
                CloudSyncManager.testWebDavAsync(
                    serverUrl = u,
                    username = activeUser(),
                    password = activePassword(),
                    remoteFolder = folderInput.text.toString()
                ) { res ->
                    isEnabled = true
                    res.onSuccess { result ->
                        if (!result.resolvedUsername.isNullOrBlank()) {
                            userInput.setText(result.resolvedUsername)
                            if (useNextcloudFlowMode && flowSignedIn) flowLoginName = result.resolvedUsername
                            updatePreview()
                        }
                        testStatus.setTextColor(Color.parseColor("#FF059669"))
                        testStatus.text = if (!result.displayName.isNullOrBlank() && !result.resolvedUsername.isNullOrBlank()) {
                            context.getString(R.string.sync_test_success_user, result.displayName, result.resolvedUsername)
                        } else {
                            context.getString(R.string.sync_test_success)
                        }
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
            setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 4))
            addView(modeRow)
            addView(fieldLabel(context, R.string.sync_webdav_url_label))
            addView(urlInput)
            addView(ncSection)
            addView(manualSection)
            addView(fieldLabel(context, R.string.sync_webdav_folder_label))
            addView(folderRow)
            addView(previewUrl)
            addView(testBtn)
            addView(testStatus)
        }
        refreshModeUi()

        val builder = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.sync_webdav_title))
            .setView(ScrollView(context).apply { addView(form) })
            .setPositiveButton(context.getString(R.string.save), null)
            .setNegativeButton(context.getString(R.string.cancel), null)

        if (isCurrentlyConnected) {
            builder.setNeutralButton(context.getString(R.string.sync_disconnect)) { _, _ -> onDisconnect() }
        }

        val dlg = builder.create()
        dlg.show()

        // Override Positive button so validation errors don't dismiss the dialog
        dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            val url = activeServer()
            if (url.isEmpty()) {
                testStatus.setTextColor(Color.parseColor("#FFDC2626"))
                testStatus.text = context.getString(R.string.sync_webdav_url_required)
                return@setOnClickListener
            }
            if (useNextcloudFlowMode && !flowSignedIn) {
                testStatus.setTextColor(Color.parseColor("#FFDC2626"))
                testStatus.text = context.getString(R.string.sync_nextcloud_signin_first)
                return@setOnClickListener
            }
            val rawFolder = folderInput.text.toString().trim()
            val cleanFolder = if (rawFolder == "/") "" else SyncUrlHelper.normalizeRemoteFolder(rawFolder)
            dlg.dismiss()
            onSave(
                url,
                activeUser(),
                activePassword(),
                cleanFolder,
                useNextcloudFlowMode && flowSignedIn
            )
        }
    }

    /**
     * Opens the Nextcloud Login Flow v2 URL in the system browser and polls the poll endpoint
     * until the user finishes authorizing (including 2FA / SSO) or cancels.
     */
    private fun showNextcloudBrowserPollDialog(
        context: Context,
        init: NextcloudLoginFlowInit,
        onAuthorized: (NextcloudLoginFlowCredentials) -> Unit
    ) {
        fun openBrowser() {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(init.login)))
            }.onFailure {
                Toast.makeText(context, context.getString(R.string.sync_nextcloud_no_browser), Toast.LENGTH_LONG).show()
            }
        }

        val msgTv = TextView(context).apply {
            text = context.getString(R.string.sync_nextcloud_waiting_browser)
            textSize = 13.5f
            setPadding(UiUtils.dp(context, 14), 0, 0, 0)
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val p = UiUtils.dp(context, 20)
            setPadding(p, p, p, p)
            addView(ProgressBar(context))
            addView(msgTv)
        }

        var cancelled = false
        val handler = Handler(Looper.getMainLooper())
        val deadlineMs = System.currentTimeMillis() + 5 * 60_000L

        val dlg = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.sync_mode_nextcloud_login))
            .setView(row)
            .setNeutralButton(context.getString(R.string.sync_nextcloud_reopen_browser), null)
            .setNegativeButton(context.getString(R.string.cancel)) { _, _ -> cancelled = true }
            .setOnCancelListener { cancelled = true }
            .create()

        dlg.setOnDismissListener {
            cancelled = true
            handler.removeCallbacksAndMessages(null)
        }
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener { openBrowser() }

        openBrowser()

        fun schedulePoll(delayMs: Long) {
            handler.postDelayed({
                if (cancelled || !dlg.isShowing) return@postDelayed
                if (System.currentTimeMillis() > deadlineMs) {
                    runCatching { dlg.dismiss() }
                    Toast.makeText(context, context.getString(R.string.sync_nextcloud_login_timeout), Toast.LENGTH_LONG).show()
                    return@postDelayed
                }
                CloudSyncManager.pollNextcloudLoginFlowAsync(init.poll.endpoint, init.poll.token) { outcome ->
                    if (cancelled || !dlg.isShowing) return@pollNextcloudLoginFlowAsync
                    when (outcome) {
                        is NextcloudAuthClient.PollOutcome.Pending -> schedulePoll(2_000L)
                        is NextcloudAuthClient.PollOutcome.Authorized -> {
                            cancelled = true
                            runCatching { dlg.dismiss() }
                            onAuthorized(outcome.credentials)
                        }
                        is NextcloudAuthClient.PollOutcome.Failed -> {
                            // Keep retrying briefly on transient network hiccups while user switches back from browser
                            schedulePoll(3_000L)
                        }
                    }
                }
            }, delayMs)
        }
        schedulePoll(2_000L)
    }

    /**
     * Interactive Material 3 Remote Folder Picker over Nextcloud / WebDAV (`PROPFIND` + `MKCOL`).
     * Allows navigating into folders, going up, creating new subfolders, and picking a sync target.
     */
    fun showRemoteFolderPickerDialog(
        context: Context,
        serverUrl: String,
        username: String,
        password: String,
        initialFolder: String = "",
        onFolderPicked: (relFolder: String, resolvedUsername: String?) -> Unit
    ) {
        val onSurface = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
        val onVar = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
        val primary = UiUtils.colorPrimary(context)
        val outline = UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.LTGRAY)
        val surfaceLow = UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerLow, Color.LTGRAY)

        var currentPath = SyncUrlHelper.normalizeRemoteFolder(initialFolder)
        var effectiveUser = username
        var resolvedUserOut: String? = null
        var loadGen = 0

        val upBtn = ImageButton(context).apply {
            setImageResource(R.drawable.ic_arrow_back)
            background = null
            imageTintList = ColorStateList.valueOf(onSurface)
            contentDescription = context.getString(R.string.sync_folder_up)
            val s = UiUtils.dp(context, 40)
            layoutParams = LinearLayout.LayoutParams(s, s)
        }
        val pathTv = TextView(context).apply {
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(onSurface)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
            setPadding(UiUtils.dp(context, 6), 0, UiUtils.dp(context, 6), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val newFolderBtn = ImageButton(context).apply {
            setImageResource(R.drawable.ic_add)
            background = null
            imageTintList = ColorStateList.valueOf(primary)
            contentDescription = context.getString(R.string.sync_folder_create)
            val s = UiUtils.dp(context, 40)
            layoutParams = LinearLayout.LayoutParams(s, s)
        }
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 6), UiUtils.dp(context, 8), UiUtils.dp(context, 6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 10f)
                setColor(surfaceLow)
                setStroke(UiUtils.dp(context, 1), outline)
            }
            addView(upBtn)
            addView(pathTv)
            addView(newFolderBtn)
        }

        val listCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 6)
            setPadding(0, p, 0, p)
        }
        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiUtils.responsiveHeightPx(context, 0.42f, 200, 360)
            ).apply {
                topMargin = UiUtils.dp(context, 10)
            }
            addView(listCol)
        }

        val rootCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 16)
            setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 4))
            addView(headerRow)
            addView(scroll)
        }

        lateinit var dlg: AlertDialog

        fun updateHeaderAndButtons() {
            val isRoot = currentPath.isEmpty()
            pathTv.text = if (isRoot) "/" else "/$currentPath"
            upBtn.isEnabled = !isRoot
            upBtn.alpha = if (isRoot) 0.35f else 1f
            dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.text = if (isRoot) {
                context.getString(R.string.sync_folder_select_root)
            } else {
                context.getString(R.string.sync_folder_select_this)
            }
        }

        lateinit var loadFolder: (String, Boolean) -> Unit

        fun promptCreateFolder(suggestedName: String = "") {
            val input = EditText(context).apply {
                hint = "ZNotes"
                setSingleLine(true)
                setText(suggestedName)
                setSelection(text.length)
            }
            val wrap = LinearLayout(context).apply {
                val p = UiUtils.dp(context, 20)
                setPadding(p, UiUtils.dp(context, 8), p, 0)
                addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }
            MaterialAlertDialogBuilder(context)
                .setTitle(context.getString(R.string.sync_folder_create))
                .setView(wrap)
                .setPositiveButton(context.getString(R.string.create)) { _, _ ->
                    val name = SyncUrlHelper.normalizeRemoteFolder(input.text.toString())
                    if (name.isEmpty()) return@setPositiveButton
                    val targetRel = if (currentPath.isEmpty()) name else "$currentPath/$name"
                    CloudSyncManager.createRemoteFolderAsync(serverUrl, effectiveUser, password, targetRel) { res ->
                        res.onSuccess {
                            loadFolder(targetRel, false)
                        }.onFailure { err ->
                            Toast.makeText(context, err.message ?: context.getString(R.string.sync_failed_generic), Toast.LENGTH_LONG).show()
                        }
                    }
                }
                .setNegativeButton(context.getString(R.string.cancel), null)
                .show()
        }

        fun renderEntries(entries: List<WebDavEntry>) {
            listCol.removeAllViews()
            // At root, if no ZNotes folder exists yet, offer a quick 1-tap button to create & select it
            if (currentPath.isEmpty() && entries.none { it.name.equals("ZNotes", ignoreCase = true) }) {
                val quickBtn = MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
                    text = context.getString(R.string.sync_folder_quick_create_znotes)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiUtils.dp(context, 8)
                    }
                    setOnClickListener {
                        isEnabled = false
                        CloudSyncManager.createRemoteFolderAsync(serverUrl, effectiveUser, password, "ZNotes") { res ->
                            res.onSuccess {
                                if (dlg.isShowing) dlg.dismiss()
                                onFolderPicked("ZNotes", resolvedUserOut)
                            }.onFailure { err ->
                                isEnabled = true
                                Toast.makeText(context, err.message ?: context.getString(R.string.sync_failed_generic), Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
                listCol.addView(quickBtn)
            }

            if (entries.isEmpty()) {
                listCol.addView(TextView(context).apply {
                    text = context.getString(R.string.sync_folder_empty_hint)
                    textSize = 13f
                    setTextColor(onVar)
                    gravity = Gravity.CENTER
                    setPadding(UiUtils.dp(context, 12), UiUtils.dp(context, 28), UiUtils.dp(context, 12), UiUtils.dp(context, 28))
                })
                return
            }

            for (entry in entries) {
                val card = MaterialCardView(context).apply {
                    radius = UiUtils.dpF(context, 10f)
                    strokeWidth = UiUtils.dp(context, 1)
                    setStrokeColor(outline)
                    setCardBackgroundColor(Color.TRANSPARENT)
                    cardElevation = 0f
                    isClickable = true
                    isFocusable = true
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiUtils.dp(context, 6)
                    }
                    setOnClickListener { loadFolder(entry.relPath, false) }
                }
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    val p = UiUtils.dp(context, 12)
                    setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 10))
                    addView(ImageView(context).apply {
                        setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_folder))
                        imageTintList = ColorStateList.valueOf(primary)
                        layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 22), UiUtils.dp(context, 22)).apply {
                            marginEnd = UiUtils.dp(context, 12)
                        }
                    })
                    addView(TextView(context).apply {
                        text = entry.name
                        textSize = 14.5f
                        setTextColor(onSurface)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                }
                card.addView(row)
                listCol.addView(card)
            }
        }

        loadFolder = { relPath: String, fallbackToRootOn404: Boolean ->
            val myGen = ++loadGen
            currentPath = SyncUrlHelper.normalizeRemoteFolder(relPath)
            updateHeaderAndButtons()
            listCol.removeAllViews()
            listCol.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(0, UiUtils.dp(context, 32), 0, UiUtils.dp(context, 32))
                addView(ProgressBar(context))
                addView(TextView(context).apply {
                    text = context.getString(R.string.sync_folder_loading)
                    setTextColor(onVar)
                    setPadding(UiUtils.dp(context, 12), 0, 0, 0)
                })
            })

            CloudSyncManager.listRemoteFoldersAsync(serverUrl, effectiveUser, password, currentPath) { res ->
                if (myGen != loadGen || !dlg.isShowing) return@listRemoteFoldersAsync
                res.onSuccess { folderRes ->
                    if (!folderRes.resolvedUsername.isNullOrBlank()) {
                        effectiveUser = folderRes.resolvedUsername
                        resolvedUserOut = folderRes.resolvedUsername
                    }
                    renderEntries(folderRes.entries)
                }.onFailure { err ->
                    // If initialFolder doesn't exist yet on server (e.g. default "ZNotes"), gracefully fall back to root "/"
                    if (fallbackToRootOn404 && currentPath.isNotEmpty() && (err.message?.contains("404") == true)) {
                        loadFolder("", false)
                        return@onFailure
                    }
                    listCol.removeAllViews()
                    listCol.addView(TextView(context).apply {
                        text = err.message ?: context.getString(R.string.sync_failed_generic)
                        textSize = 13f
                        setTextColor(Color.parseColor("#FFDC2626"))
                        setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 16), UiUtils.dp(context, 8), UiUtils.dp(context, 10))
                    })
                    listCol.addView(MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
                        text = context.getString(R.string.sync_retry)
                        setOnClickListener { loadFolder(currentPath, false) }
                    })
                }
            }
        }

        upBtn.setOnClickListener {
            if (currentPath.isEmpty()) return@setOnClickListener
            val parent = currentPath.substringBeforeLast('/', "")
            loadFolder(parent, false)
        }
        newFolderBtn.setOnClickListener {
            promptCreateFolder(if (currentPath.isEmpty()) "ZNotes" else "")
        }

        dlg = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.sync_folder_picker_title))
            .setView(rootCol)
            .setPositiveButton(context.getString(R.string.sync_folder_select_this)) { _, _ ->
                onFolderPicked(currentPath, resolvedUserOut)
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .create()
        dlg.show()

        loadFolder(currentPath, true)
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
