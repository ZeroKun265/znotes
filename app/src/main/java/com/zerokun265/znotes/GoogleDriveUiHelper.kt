package com.zerokun265.znotes

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.InputType
import android.text.TextUtils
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
import com.zerokun265.znotes.core.GoogleDriveItem
import com.zerokun265.znotes.core.SyncProviderType
import com.zerokun265.znotes.core.SyncUrlHelper

/**
 * Material 3 Google Drive OAuth 2.0 PKCE setup dialog, setup guide,
 * and interactive Drive folder picker (zero proprietary Google Play Services SDKs).
 */
object GoogleDriveUiHelper {

    fun formatConnectionSummary(context: Context, settings: AppSettings): String {
        if (settings.syncProvider != SyncProviderType.GOOGLE_DRIVE || settings.syncGoogleDriveEmail.isBlank()) {
            return context.getString(R.string.not_connected)
        }
        val folder = SyncUiHelper.formatRemoteFolderDisplay(context, settings.syncGoogleDriveFolderName)
        return context.getString(R.string.sync_connected_sub, "${settings.syncGoogleDriveEmail} · $folder")
    }

    fun showConfigDialog(
        context: Context,
        settings: AppSettings,
        onSave: (
            creds: CloudSyncManager.GoogleDriveCreds,
            email: String,
            folderId: String,
            folderName: String
        ) -> Unit,
        onDisconnect: () -> Unit
    ) {
        val existingCreds = CloudSyncManager.loadGoogleDriveCredentials(context)
        val isCurrentlyConnected = settings.syncProvider == SyncProviderType.GOOGLE_DRIVE && existingCreds.isSignedIn

        var activeCreds = existingCreds
        var activeEmail = if (settings.syncProvider == SyncProviderType.GOOGLE_DRIVE) settings.syncGoogleDriveEmail else ""
        var activeFolderId = if (settings.syncProvider == SyncProviderType.GOOGLE_DRIVE) settings.syncGoogleDriveFolderId else ""

        val onVar = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
        val primary = UiUtils.colorPrimary(context)

        val descTv = TextView(context).apply {
            text = context.getString(R.string.sync_gdrive_desc)
            textSize = 12f
            setTextColor(onVar)
            setPadding(0, 0, 0, UiUtils.dp(context, 8))
        }

        val signedInBadge = TextView(context).apply {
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

        val hasCustomClientOverride = existingCreds.clientId.isNotBlank() &&
            existingCreds.clientId != GoogleDriveAuthClient.DEFAULT_CLIENT_ID
        var advancedExpanded = hasCustomClientOverride

        val clientIdInput = EditText(context).apply {
            hint = context.getString(R.string.sync_gdrive_client_id_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setText(if (hasCustomClientOverride) existingCreds.clientId else "")
        }

        var secretVisible = false
        val clientSecretInput = EditText(context).apply {
            hint = context.getString(R.string.sync_gdrive_client_secret_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            setText(if (hasCustomClientOverride) existingCreds.clientSecret else "")
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val toggleSecretBtn = MaterialButton(context, null, android.R.attr.borderlessButtonStyle).apply {
            text = context.getString(R.string.sync_show_password)
            textSize = 11.5f
            minWidth = 0
            minimumWidth = 0
            setPadding(UiUtils.dp(context, 8), 0, UiUtils.dp(context, 8), 0)
            setOnClickListener {
                secretVisible = !secretVisible
                val sel = clientSecretInput.selectionEnd.coerceAtLeast(0)
                clientSecretInput.inputType = if (secretVisible) {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                } else {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
                clientSecretInput.setSelection(sel.coerceAtMost(clientSecretInput.text.length))
                text = context.getString(if (secretVisible) R.string.sync_hide_password else R.string.sync_show_password)
            }
        }
        val secretRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(clientSecretInput)
            addView(toggleSecretBtn)
        }

        val guideBtn = MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.sync_gdrive_setup_guide_btn)
            textSize = 12f
            setOnClickListener {
                MaterialAlertDialogBuilder(context)
                    .setTitle(context.getString(R.string.sync_gdrive_setup_guide_title))
                    .setMessage(context.getString(R.string.sync_gdrive_setup_guide_body))
                    .setPositiveButton(context.getString(R.string.ok), null)
                    .show()
            }
        }

        val signInBtn = MaterialButton(context).apply {
            text = context.getString(R.string.sync_gdrive_sign_in_btn)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = UiUtils.dp(context, 6)
            }
        }

        val folderInput = EditText(context).apply {
            hint = "ZNotes"
            setSingleLine(true)
            setText(settings.syncGoogleDriveFolderName.ifBlank { "ZNotes" })
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val browseDriveBtn = MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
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
            addView(browseDriveBtn)
        }

        val statusTv = TextView(context).apply {
            textSize = 12.5f
            setTextColor(primary)
            setPadding(0, UiUtils.dp(context, 6), 0, UiUtils.dp(context, 4))
        }

        fun refreshUi() {
            if (activeCreds.isSignedIn) {
                signedInBadge.visibility = View.VISIBLE
                val who = activeEmail.ifBlank { context.getString(R.string.sync_gdrive_signed_in_generic) }
                signedInBadge.text = context.getString(R.string.sync_gdrive_signed_in_as, who)
                signInBtn.text = context.getString(R.string.sync_gdrive_reauth_btn)
            } else {
                signedInBadge.visibility = View.GONE
                signInBtn.text = context.getString(R.string.sync_gdrive_sign_in_btn)
            }
            browseDriveBtn.isEnabled = activeCreds.isSignedIn
        }

        signInBtn.setOnClickListener {
            val customCid = clientIdInput.text.toString().trim()
            val customSec = clientSecretInput.text.toString().trim()
            val useDefaultAndroidClient = customCid.isEmpty() && GoogleDriveAuthClient.DEFAULT_CLIENT_ID.isNotBlank()
            if (!useDefaultAndroidClient && customCid.isEmpty()) {
                statusTv.setTextColor(Color.parseColor("#FFDC2626"))
                statusTv.text = context.getString(R.string.sync_gdrive_client_id_required)
                return@setOnClickListener
            }
            val onAuthDone: (Result<GoogleDriveAuthClient.AuthResult>) -> Unit = { res ->
                res.onSuccess { auth ->
                    activeCreds = CloudSyncManager.GoogleDriveCreds(
                        clientId = auth.clientId,
                        clientSecret = auth.clientSecret,
                        accessToken = auth.accessToken,
                        refreshToken = auth.refreshToken.ifBlank { activeCreds.refreshToken },
                        expiresAtMs = auth.expiresAtMs
                    )
                    activeEmail = auth.email.ifBlank { auth.displayName }
                    statusTv.setTextColor(Color.parseColor("#FF059669"))
                    statusTv.text = context.getString(R.string.sync_gdrive_login_success, activeEmail)
                    refreshUi()
                }.onFailure { err ->
                    statusTv.setTextColor(Color.parseColor("#FFDC2626"))
                    statusTv.text = err.message ?: context.getString(R.string.sync_failed_generic)
                }
            }
            if (useDefaultAndroidClient) {
                startGoogleAndroidCustomSchemeSignIn(context, GoogleDriveAuthClient.DEFAULT_CLIENT_ID, onAuthDone)
            } else {
                startGoogleBrowserSignIn(context, customCid, customSec, onAuthDone)
            }
        }

        browseDriveBtn.setOnClickListener {
            if (!activeCreds.isSignedIn) return@setOnClickListener
            showFolderPickerDialog(
                context = context,
                creds = activeCreds
            ) { chosenId, chosenName ->
                activeFolderId = chosenId
                folderInput.setText(chosenName)
            }
        }

        val testBtn = MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
            text = context.getString(R.string.sync_test_connection)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = UiUtils.dp(context, 6)
            }
            setOnClickListener {
                if (!activeCreds.isSignedIn) {
                    statusTv.setTextColor(Color.parseColor("#FFDC2626"))
                    statusTv.text = context.getString(R.string.sync_gdrive_signin_first)
                    return@setOnClickListener
                }
                isEnabled = false
                statusTv.setTextColor(onVar)
                statusTv.text = context.getString(R.string.sync_step_connecting)
                CloudSyncManager.testGoogleDriveAsync(
                    context = context,
                    creds = activeCreds,
                    folderId = activeFolderId,
                    folderName = folderInput.text.toString().trim().ifBlank { "ZNotes" }
                ) { res ->
                    isEnabled = true
                    res.onSuccess {
                        statusTv.setTextColor(Color.parseColor("#FF059669"))
                        statusTv.text = context.getString(R.string.sync_test_success)
                    }.onFailure { err ->
                        statusTv.setTextColor(Color.parseColor("#FFDC2626"))
                        statusTv.text = err.message ?: context.getString(R.string.sync_failed_generic)
                    }
                }
            }
        }

        val advancedSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (advancedExpanded) View.VISIBLE else View.GONE
            addView(fieldLabel(context, R.string.sync_gdrive_client_id_label))
            addView(clientIdInput)
            addView(fieldLabel(context, R.string.sync_gdrive_client_secret_label))
            addView(secretRow)
            addView(guideBtn)
        }
        val advancedToggleBtn = MaterialButton(context, null, android.R.attr.borderlessButtonStyle).apply {
            text = context.getString(R.string.sync_gdrive_advanced_toggle)
            textSize = 11.5f
            setTextColor(onVar)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnClickListener {
                advancedExpanded = !advancedExpanded
                advancedSection.visibility = if (advancedExpanded) View.VISIBLE else View.GONE
            }
        }

        val form = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 18)
            setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 4))
            addView(descTv)
            addView(signedInBadge)
            addView(signInBtn)
            addView(fieldLabel(context, R.string.sync_webdav_folder_label))
            addView(folderRow)
            addView(testBtn)
            addView(statusTv)
            addView(advancedToggleBtn)
            addView(advancedSection)
        }
        refreshUi()

        val builder = MaterialAlertDialogBuilder(context)
            .setTitle("Google Drive")
            .setView(ScrollView(context).apply { addView(form) })
            .setPositiveButton(context.getString(R.string.save), null)
            .setNegativeButton(context.getString(R.string.cancel), null)

        if (isCurrentlyConnected) {
            builder.setNeutralButton(context.getString(R.string.sync_disconnect)) { _, _ -> onDisconnect() }
        }

        val dlg = builder.create()
        dlg.show()

        dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            if (!activeCreds.isSignedIn) {
                statusTv.setTextColor(Color.parseColor("#FFDC2626"))
                statusTv.text = context.getString(R.string.sync_gdrive_signin_first)
                return@setOnClickListener
            }
            val typedFolder = SyncUrlHelper.normalizeRemoteFolder(folderInput.text.toString()).ifBlank { "ZNotes" }
            // If user typed a different folder name manually than before, clear folderId so transport resolves/creates it
            val finalFolderId = if (typedFolder != settings.syncGoogleDriveFolderName && activeFolderId == settings.syncGoogleDriveFolderId) {
                ""
            } else {
                activeFolderId
            }
            dlg.dismiss()
            onSave(activeCreds, activeEmail, finalFolderId, typedFolder)
        }
    }

    private fun startGoogleAndroidCustomSchemeSignIn(
        context: Context,
        clientId: String,
        onComplete: (Result<GoogleDriveAuthClient.AuthResult>) -> Unit
    ) {
        val msgTv = TextView(context).apply {
            text = context.getString(R.string.sync_gdrive_waiting_browser)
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

        var finished = false
        lateinit var dlg: AlertDialog
        lateinit var session: GoogleDriveAuthClient.CustomSchemeOAuthSession

        session = GoogleDriveAuthClient.CustomSchemeOAuthSession(clientId) { res ->
            if (finished) return@CustomSchemeOAuthSession
            finished = true
            runCatching { if (dlg.isShowing) dlg.dismiss() }
            onComplete(res)
        }
        session.register()

        fun openBrowser() {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(session.authUrl)))
            }.onFailure {
                Toast.makeText(context, context.getString(R.string.sync_nextcloud_no_browser), Toast.LENGTH_LONG).show()
            }
        }

        dlg = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.sync_gdrive_sign_in_btn))
            .setView(row)
            .setNeutralButton(context.getString(R.string.sync_nextcloud_reopen_browser), null)
            .setNegativeButton(context.getString(R.string.cancel)) { _, _ ->
                finished = true
                session.cancel()
            }
            .setOnCancelListener {
                finished = true
                session.cancel()
            }
            .create()

        dlg.setOnDismissListener {
            if (!finished) {
                finished = true
                session.cancel()
            }
        }
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener { openBrowser() }

        openBrowser()
    }

    private fun startGoogleBrowserSignIn(
        context: Context,
        clientId: String,
        clientSecret: String,
        onComplete: (Result<GoogleDriveAuthClient.AuthResult>) -> Unit
    ) {
        val session = try {
            GoogleDriveAuthClient.LoopbackOAuthSession(clientId, clientSecret)
        } catch (t: Throwable) {
            onComplete(Result.failure(t))
            return
        }

        fun openBrowser() {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(session.authUrl)))
            }.onFailure {
                Toast.makeText(context, context.getString(R.string.sync_nextcloud_no_browser), Toast.LENGTH_LONG).show()
            }
        }

        val msgTv = TextView(context).apply {
            text = context.getString(R.string.sync_gdrive_waiting_browser)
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

        var finished = false
        val dlg = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.sync_gdrive_sign_in_btn))
            .setView(row)
            .setNeutralButton(context.getString(R.string.sync_nextcloud_reopen_browser), null)
            .setNegativeButton(context.getString(R.string.cancel)) { _, _ ->
                finished = true
                session.cancel()
            }
            .setOnCancelListener {
                finished = true
                session.cancel()
            }
            .create()

        dlg.setOnDismissListener {
            if (!finished) {
                finished = true
                session.cancel()
            }
        }
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener { openBrowser() }

        openBrowser()

        CloudSyncManager.runGoogleOAuthSessionAsync(session) { res ->
            if (finished) return@runGoogleOAuthSessionAsync
            finished = true
            runCatching { if (dlg.isShowing) dlg.dismiss() }
            onComplete(res)
        }
    }

    /**
     * Interactive Google Drive folder browser starting at "My Drive" (`root`),
     * supporting folder navigation, creating new folders, and 1-tap `ZNotes` folder creation.
     */
    fun showFolderPickerDialog(
        context: Context,
        creds: CloudSyncManager.GoogleDriveCreds,
        onFolderPicked: (folderId: String, folderName: String) -> Unit
    ) {
        val onSurface = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
        val onVar = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
        val primary = UiUtils.colorPrimary(context)
        val outline = UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.LTGRAY)
        val surfaceLow = UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerLow, Color.LTGRAY)

        val stack = ArrayDeque<Pair<String, String>>() // (folderId, displayName)
        var loadGen = 0

        fun currentId(): String = stack.lastOrNull()?.first ?: "root"
        fun currentBreadcrumb(): String =
            if (stack.isEmpty()) context.getString(R.string.sync_gdrive_my_drive)
            else stack.joinToString("/") { it.second }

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
        lateinit var loadCurrent: () -> Unit

        fun updateHeader() {
            val isRoot = stack.isEmpty()
            pathTv.text = if (isRoot) "/${context.getString(R.string.sync_gdrive_my_drive)}" else "/${currentBreadcrumb()}"
            upBtn.isEnabled = !isRoot
            upBtn.alpha = if (isRoot) 0.35f else 1f
            dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = !isRoot
        }

        fun promptCreateFolder(suggested: String = "") {
            val input = EditText(context).apply {
                hint = "ZNotes"
                setSingleLine(true)
                setText(suggested)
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
                    CloudSyncManager.createGoogleDriveFolderAsync(context, creds, name, currentId()) { res ->
                        res.onSuccess { created ->
                            stack.addLast(created.id to created.name)
                            loadCurrent()
                        }.onFailure { err ->
                            Toast.makeText(context, err.message ?: context.getString(R.string.sync_failed_generic), Toast.LENGTH_LONG).show()
                        }
                    }
                }
                .setNegativeButton(context.getString(R.string.cancel), null)
                .show()
        }

        fun renderEntries(entries: List<GoogleDriveItem>) {
            listCol.removeAllViews()
            if (stack.isEmpty() && entries.none { it.name.equals("ZNotes", ignoreCase = true) }) {
                listCol.addView(MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
                    text = context.getString(R.string.sync_folder_quick_create_znotes)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiUtils.dp(context, 8)
                    }
                    setOnClickListener {
                        isEnabled = false
                        CloudSyncManager.createGoogleDriveFolderAsync(context, creds, "ZNotes", "root") { res ->
                            res.onSuccess { created ->
                                if (dlg.isShowing) dlg.dismiss()
                                onFolderPicked(created.id, created.name)
                            }.onFailure { err ->
                                isEnabled = true
                                Toast.makeText(context, err.message ?: context.getString(R.string.sync_failed_generic), Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                })
            }

            if (entries.isEmpty()) {
                listCol.addView(TextView(context).apply {
                    text = context.getString(
                        if (stack.isEmpty()) R.string.sync_gdrive_root_empty_hint else R.string.sync_folder_empty_hint
                    )
                    textSize = 13f
                    setTextColor(onVar)
                    gravity = Gravity.CENTER
                    setPadding(UiUtils.dp(context, 12), UiUtils.dp(context, 24), UiUtils.dp(context, 12), UiUtils.dp(context, 24))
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
                    setOnClickListener {
                        stack.addLast(entry.id to entry.name)
                        loadCurrent()
                    }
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

        loadCurrent = {
            val myGen = ++loadGen
            updateHeader()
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
            CloudSyncManager.listGoogleDriveFoldersAsync(context, creds, currentId()) { res ->
                if (myGen != loadGen || !dlg.isShowing) return@listGoogleDriveFoldersAsync
                res.onSuccess { entries ->
                    renderEntries(entries)
                }.onFailure { err ->
                    listCol.removeAllViews()
                    listCol.addView(TextView(context).apply {
                        text = err.message ?: context.getString(R.string.sync_failed_generic)
                        textSize = 13f
                        setTextColor(Color.parseColor("#FFDC2626"))
                        setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 16), UiUtils.dp(context, 8), UiUtils.dp(context, 10))
                    })
                    listCol.addView(MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
                        text = context.getString(R.string.sync_retry)
                        setOnClickListener { loadCurrent() }
                    })
                }
            }
        }

        upBtn.setOnClickListener {
            if (stack.isNotEmpty()) {
                stack.removeLast()
                loadCurrent()
            }
        }
        newFolderBtn.setOnClickListener {
            promptCreateFolder(if (stack.isEmpty()) "ZNotes" else "")
        }

        dlg = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.sync_folder_picker_title))
            .setView(rootCol)
            .setPositiveButton(context.getString(R.string.sync_folder_select_this)) { _, _ ->
                if (stack.isNotEmpty()) {
                    onFolderPicked(currentId(), currentBreadcrumb())
                }
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .create()
        dlg.show()

        loadCurrent()
    }

    private fun fieldLabel(context: Context, resId: Int): TextView = TextView(context).apply {
        text = context.getString(resId)
        textSize = 12f
        setPadding(0, UiUtils.dp(context, 8), 0, 0)
        setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
    }
}
