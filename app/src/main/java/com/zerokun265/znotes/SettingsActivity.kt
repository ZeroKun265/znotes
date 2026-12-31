package com.zerokun265.znotes

import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zerokun265.znotes.core.AppIconChoice
import com.zerokun265.znotes.core.AppLanguage
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.ColorTheme
import com.zerokun265.znotes.core.OcrModelCatalog
import com.zerokun265.znotes.core.PalmRejectionMode
import com.zerokun265.znotes.core.StylusGestureAction
import com.zerokun265.znotes.core.SyncConflictPolicy
import com.zerokun265.znotes.core.SyncProviderType
import com.zerokun265.znotes.core.TrashRetention
import com.zerokun265.znotes.core.ViewMode

/**
 * Application settings screen covering Display & Theme, Cloud Storage & Backup,
 * Handwriting & Stylus (button remapping + palm rejection), Language, and About.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var store: SettingsStore
    private lateinit var settings: AppSettings
    private lateinit var stylusTester: StylusInputHandler
    private lateinit var scrollView: ScrollView
    private lateinit var contentCol: LinearLayout
    private var stylusTestStatusView: TextView? = null

    private val exportBackupLauncher = registerForActivityResult(CreateDocument("application/zip")) { uri ->
        if (uri != null) runBackupExport(uri)
    }
    private val importBackupLauncher = registerForActivityResult(OpenDocument()) { uri ->
        if (uri != null) runBackupRestore(uri)
    }
    private val exportSettingsLauncher = registerForActivityResult(CreateDocument("application/json")) { uri ->
        if (uri != null) runSettingsProfileExport(uri)
    }
    private val importSettingsLauncher = registerForActivityResult(OpenDocument()) { uri ->
        if (uri != null) runSettingsProfileImport(uri)
    }
    private val pickSyncFolderLauncher = registerForActivityResult(OpenDocumentTree()) { uri ->
        if (uri != null) handleLocalSyncFolderPicked(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        store = SettingsStore(this)
        settings = store.load()
        ThemeHelper.applyBeforeCreate(this, settings)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ThemeHelper.applyWindowFlags(this, settings)

        stylusTester = StylusInputHandler(
            onTrigger = { trigger, action, src ->
                val actName = SettingsDialogs.stylusGestureLabel(this@SettingsActivity, action)
                stylusTestStatusView?.text = getString(R.string.stylus_detected_status, LocalizedLabels.stylusTrigger(this@SettingsActivity, trigger), src, actName)
            },
            onHoldEraseChanged = { holding ->
                stylusTestStatusView?.text = getString(if (holding) R.string.stylus_holding_erase else R.string.stylus_released_erase)
            }
        ).apply {
            this.settings = this@SettingsActivity.settings
            captureAllForTesting = true
        }

        setContentView(buildContent())
        savedInstanceState?.getInt("scrollY", 0)?.let { y ->
            if (y > 0) scrollView.post { scrollView.scrollTo(0, y) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::scrollView.isInitialized) outState.putInt("scrollY", scrollView.scrollY)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::stylusTester.isInitialized) {
            if (stylusTester.onKeyEvent(event)) return true
            val code = event.keyCode
            val isNavOrVol = code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_HOME ||
                code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN ||
                code == KeyEvent.KEYCODE_POWER
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && (!isNavOrVol || StylusInputHandler.isStylusDevice(event.device))) {
                val dev = event.device?.name ?: "unknown"
                stylusTestStatusView?.text = getString(R.string.stylus_raw_key, KeyEvent.keyCodeToString(code), code, event.scanCode, dev)
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (::stylusTester.isInitialized && stylusTester.onGenericMotionEvent(ev)) {
            return true
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun onDestroy() {
        if (::stylusTester.isInitialized) stylusTester.release()
        saveExecutor.shutdown()
        super.onDestroy()
    }

    private fun buildContent(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ThemeHelper.surfaceColor(this@SettingsActivity, settings))
        }

        val toolbar = MaterialToolbar(this).apply {
            title = getString(R.string.settings_title)
            navigationIcon = ContextCompat.getDrawable(this@SettingsActivity, R.drawable.ic_arrow_back)
            setNavigationOnClickListener { finish() }
            setBackgroundColor(ThemeHelper.surfaceColor(this@SettingsActivity, settings))
        }
        ViewCompat.setOnApplyWindowInsetsListener(toolbar) { v, insets ->
            val top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            v.setPadding(v.paddingLeft, top, v.paddingRight, 0)
            insets
        }
        root.addView(toolbar)

        contentCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val h = UiUtils.dp(context, 16)
            setPadding(h, UiUtils.dp(context, 4), h, UiUtils.dp(context, 32))
            UiUtils.applyBottomInsets(this, UiUtils.dp(context, 32))
        }
        populateSections()

        scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(contentCol)
        }
        root.addView(scrollView)
        return root
    }

    private fun populateSections() {
        val ui = SettingsUiBuilder(this, settings)
        contentCol.removeAllViews()
        addDisplaySection(contentCol, ui)
        addCloudBackupSection(contentCol, ui)
        addStylusSection(contentCol, ui)
        addOcrSection(contentCol, ui)
        addLanguageSection(contentCol, ui)
        addAboutSection(contentCol, ui)
    }

    private fun addDisplaySection(col: LinearLayout, ui: SettingsUiBuilder) {
        col.addView(ui.sectionHeader(getString(R.string.section_display)))
        col.addView(ui.sectionCard {
            val tplLabel = settings.defaultNotebookTemplate.customTemplateId?.let { cid ->
                CustomMediaStore.list(this@SettingsActivity, CustomMediaKind.TEMPLATE).firstOrNull { it.id == cid }?.name
            } ?: LocalizedLabels.template(this@SettingsActivity, settings.defaultNotebookTemplate.template)
            val covLabel = settings.defaultNotebookCustomCoverId?.let { cid ->
                CustomMediaStore.list(this@SettingsActivity, CustomMediaKind.COVER).firstOrNull { it.id == cid }?.name
            } ?: LocalizedLabels.coverStyle(this@SettingsActivity, settings.defaultNotebookCover)
            addView(ui.actionRow(
                getString(R.string.default_template),
                "$tplLabel · ${settings.defaultNotebookTemplate.pageSize.label} · $covLabel",
                R.drawable.ic_notebook
            ) {
                NotebookDialogs.showDefaultTemplateDialog(
                    this@SettingsActivity,
                    settings.defaultNotebookTemplate,
                    settings.defaultNotebookCover,
                    settings.defaultNotebookCustomCoverId
                ) { spec, cover, customCoverId ->
                    updateSettings(
                        settings.copy(
                            defaultNotebookTemplate = spec,
                            defaultNotebookCover = cover,
                            defaultNotebookCustomCoverId = customCoverId
                        ),
                        recreateUi = true
                    )
                }
            })
            addView(ui.divider())
            addView(ui.switchRow(
                getString(R.string.keep_screen_on),
                getString(R.string.keep_screen_on_sub),
                settings.keepScreenOn,
                R.drawable.ic_brightness
            ) { updateSettings(settings.copy(keepScreenOn = it), recreateUi = false) })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.view_mode), SettingsDialogs.viewModeLabel(this@SettingsActivity, settings.viewMode), R.drawable.ic_dark_mode) {
                SettingsDialogs.pickEnum(this@SettingsActivity, getString(R.string.view_mode),
                    ViewMode.entries.map { it to SettingsDialogs.viewModeLabel(this@SettingsActivity, it) }, settings.viewMode) {
                    updateSettings(settings.copy(viewMode = it), recreateUi = true)
                }
            })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.color_theme), SettingsDialogs.colorThemeLabel(this@SettingsActivity, settings.colorTheme), R.drawable.ic_palette) {
                SettingsDialogs.pickEnum(this@SettingsActivity, getString(R.string.color_theme),
                    ColorTheme.entries.map { it to SettingsDialogs.colorThemeLabel(this@SettingsActivity, it) }, settings.colorTheme) {
                    updateSettings(settings.copy(colorTheme = it), recreateUi = true)
                }
            })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.app_icon), SettingsDialogs.iconLabel(this@SettingsActivity, settings.appIcon), R.drawable.ic_star) {
                SettingsDialogs.pickAppIcon(this@SettingsActivity, settings.appIcon) {
                    AppIconManager.applyIcon(this@SettingsActivity, it)
                    Toast.makeText(this@SettingsActivity, getString(R.string.app_icon_updated), Toast.LENGTH_SHORT).show()
                    updateSettings(settings.copy(appIcon = it), recreateUi = true)
                }
            })
        })
    }

    private fun addCloudBackupSection(col: LinearLayout, ui: SettingsUiBuilder) {
        col.addView(ui.sectionHeader(getString(R.string.section_cloud)))
        val syncActive = CloudSyncManager.isConfigured(settings)
        col.addView(ui.sectionCard {
            if (syncActive) {
                addView(ui.actionRow(
                    getString(R.string.sync_now_title),
                    SyncUiHelper.formatLastSyncSubtitle(this@SettingsActivity, settings),
                    R.drawable.ic_cloud
                ) {
                    SyncUiHelper.runSyncWithDialog(this@SettingsActivity) {
                        settings = store.load()
                        populateSections()
                    }
                })
                addView(ui.divider())
            }

            val webDavSub = SyncUiHelper.formatWebDavConnectionSummary(this@SettingsActivity, settings)
            addView(ui.actionRow(getString(R.string.sync_webdav_title), webDavSub, R.drawable.ic_cloud) {
                SyncUiHelper.showWebDavConfigDialog(
                    context = this@SettingsActivity,
                    settings = settings,
                    onSave = { url, user, pass, folder, viaFlow ->
                        val targetChanged = settings.syncProvider != SyncProviderType.WEBDAV ||
                            settings.syncWebDavUrl != url ||
                            settings.syncWebDavUsername != user ||
                            settings.syncWebDavRemoteFolder != folder
                        CloudSyncManager.saveWebDavCredentials(this@SettingsActivity, pass, viaFlow)
                        if (targetChanged) CloudSyncManager.resetSyncState(this@SettingsActivity)
                        updateSettings(
                            settings.copy(
                                syncProvider = SyncProviderType.WEBDAV,
                                syncWebDavUrl = url,
                                syncWebDavUsername = user,
                                syncWebDavRemoteFolder = folder,
                                syncLastStatus = ""
                            ),
                            recreateUi = true
                        )
                        Toast.makeText(this@SettingsActivity, getString(R.string.sync_configured_toast), Toast.LENGTH_SHORT).show()
                    },
                    onDisconnect = {
                        CloudSyncManager.disconnectWebDavAsync(this@SettingsActivity, settings) {
                            if (isFinishing || isDestroyed) return@disconnectWebDavAsync
                            updateSettings(
                                settings.copy(
                                    syncProvider = SyncProviderType.NONE,
                                    syncLastTimestampMs = 0L,
                                    syncLastStatus = ""
                                ),
                                recreateUi = true
                            )
                            Toast.makeText(this@SettingsActivity, getString(R.string.sync_disconnected_toast), Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            })
            addView(ui.divider())

            if (settings.syncProvider == SyncProviderType.WEBDAV && settings.syncWebDavUrl.isNotBlank()) {
                addView(ui.actionRow(
                    getString(R.string.sync_remote_folder_row_title),
                    SyncUiHelper.formatRemoteFolderDisplay(this@SettingsActivity, settings.syncWebDavRemoteFolder),
                    R.drawable.ic_folder
                ) {
                    SyncUiHelper.showRemoteFolderPickerDialog(
                        context = this@SettingsActivity,
                        serverUrl = settings.syncWebDavUrl,
                        username = settings.syncWebDavUsername,
                        password = CloudSyncManager.loadWebDavPassword(this@SettingsActivity),
                        initialFolder = settings.syncWebDavRemoteFolder
                    ) { chosenFolder, resolvedUser ->
                        val nextUser = resolvedUser?.takeIf { it.isNotBlank() } ?: settings.syncWebDavUsername
                        val changed = chosenFolder != settings.syncWebDavRemoteFolder || nextUser != settings.syncWebDavUsername
                        if (changed) {
                            CloudSyncManager.resetSyncState(this@SettingsActivity)
                            updateSettings(
                                settings.copy(
                                    syncWebDavUsername = nextUser,
                                    syncWebDavRemoteFolder = chosenFolder,
                                    syncLastStatus = ""
                                ),
                                recreateUi = true
                            )
                            Toast.makeText(this@SettingsActivity, getString(R.string.sync_folder_updated_toast), Toast.LENGTH_SHORT).show()
                        }
                    }
                })
                addView(ui.divider())
            }

            val localSub = if (settings.syncProvider == SyncProviderType.LOCAL_FOLDER && settings.syncLocalFolderUri.isNotBlank()) {
                getString(R.string.sync_connected_sub, settings.syncLocalFolderLabel.ifBlank { settings.syncLocalFolderUri })
            } else {
                getString(R.string.sync_local_folder_sub)
            }
            addView(ui.actionRow(getString(R.string.sync_local_folder_title), localSub, R.drawable.ic_folder) {
                if (settings.syncProvider == SyncProviderType.LOCAL_FOLDER && settings.syncLocalFolderUri.isNotBlank()) {
                    MaterialAlertDialogBuilder(this@SettingsActivity)
                        .setTitle(getString(R.string.sync_local_folder_title))
                        .setItems(
                            arrayOf(
                                getString(R.string.sync_change_folder),
                                getString(R.string.sync_disconnect)
                            )
                        ) { _, which ->
                            if (which == 0) {
                                pickSyncFolderLauncher.launch(null)
                            } else {
                                CloudSyncManager.resetSyncState(this@SettingsActivity)
                                updateSettings(
                                    settings.copy(
                                        syncProvider = SyncProviderType.NONE,
                                        syncLocalFolderUri = "",
                                        syncLocalFolderLabel = "",
                                        syncLastTimestampMs = 0L,
                                        syncLastStatus = ""
                                    ),
                                    recreateUi = true
                                )
                                Toast.makeText(this@SettingsActivity, getString(R.string.sync_disconnected_toast), Toast.LENGTH_SHORT).show()
                            }
                        }
                        .setNegativeButton(getString(R.string.cancel), null)
                        .show()
                } else {
                    pickSyncFolderLauncher.launch(null)
                }
            })
            addView(ui.divider())

            if (syncActive) {
                addView(ui.switchRow(
                    getString(R.string.sync_auto_launch),
                    getString(R.string.sync_auto_launch_sub),
                    settings.syncAutoOnLaunch,
                    R.drawable.ic_restore
                ) { updateSettings(settings.copy(syncAutoOnLaunch = it), recreateUi = false) })
                addView(ui.divider())
                addView(ui.switchRow(
                    getString(R.string.sync_auto_save),
                    getString(R.string.sync_auto_save_sub),
                    settings.syncAutoOnSave,
                    R.drawable.ic_cloud
                ) { updateSettings(settings.copy(syncAutoOnSave = it), recreateUi = false) })
                addView(ui.divider())
                addView(ui.switchRow(
                    getString(R.string.sync_include_settings),
                    getString(R.string.sync_include_settings_sub),
                    settings.syncIncludeSettings,
                    R.drawable.ic_palette
                ) { updateSettings(settings.copy(syncIncludeSettings = it), recreateUi = false) })
                addView(ui.divider())
                addView(ui.actionRow(
                    getString(R.string.sync_conflict_policy_title),
                    SyncUiHelper.conflictPolicyLabel(this@SettingsActivity, settings.syncConflictPolicy),
                    R.drawable.ic_merge
                ) {
                    SettingsDialogs.pickEnum(
                        this@SettingsActivity,
                        getString(R.string.sync_conflict_policy_title),
                        SyncConflictPolicy.entries.map { it to SyncUiHelper.conflictPolicyLabel(this@SettingsActivity, it) },
                        settings.syncConflictPolicy
                    ) { chosen ->
                        updateSettings(settings.copy(syncConflictPolicy = chosen), recreateUi = true)
                    }
                })
                addView(ui.divider())
            }

            val gdriveSub = GoogleDriveUiHelper.formatConnectionSummary(this@SettingsActivity, settings)
            addView(ui.actionRow("Google Drive", gdriveSub, R.drawable.ic_cloud) {
                GoogleDriveUiHelper.showConfigDialog(
                    context = this@SettingsActivity,
                    settings = settings,
                    onSave = { creds, email, folderId, folderName ->
                        val targetChanged = settings.syncProvider != SyncProviderType.GOOGLE_DRIVE ||
                            settings.syncGoogleDriveEmail != email ||
                            settings.syncGoogleDriveFolderId != folderId ||
                            settings.syncGoogleDriveFolderName != folderName
                        CloudSyncManager.saveGoogleDriveCredentials(this@SettingsActivity, creds)
                        if (targetChanged) CloudSyncManager.resetSyncState(this@SettingsActivity)
                        updateSettings(
                            settings.copy(
                                syncProvider = SyncProviderType.GOOGLE_DRIVE,
                                syncGoogleDriveEmail = email,
                                syncGoogleDriveFolderId = folderId,
                                syncGoogleDriveFolderName = folderName,
                                syncLastStatus = ""
                            ),
                            recreateUi = true
                        )
                        Toast.makeText(this@SettingsActivity, getString(R.string.sync_configured_toast), Toast.LENGTH_SHORT).show()
                    },
                    onDisconnect = {
                        CloudSyncManager.disconnectGoogleDriveAsync(this@SettingsActivity) {
                            if (isFinishing || isDestroyed) return@disconnectGoogleDriveAsync
                            updateSettings(
                                settings.copy(
                                    syncProvider = SyncProviderType.NONE,
                                    syncGoogleDriveEmail = "",
                                    syncGoogleDriveFolderId = "",
                                    syncLastTimestampMs = 0L,
                                    syncLastStatus = ""
                                ),
                                recreateUi = true
                            )
                            Toast.makeText(this@SettingsActivity, getString(R.string.sync_disconnected_toast), Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            })
            addView(ui.divider())

            if (settings.syncProvider == SyncProviderType.GOOGLE_DRIVE && CloudSyncManager.loadGoogleDriveCredentials(this@SettingsActivity).isSignedIn) {
                addView(ui.actionRow(
                    getString(R.string.sync_gdrive_folder_row_title),
                    SyncUiHelper.formatRemoteFolderDisplay(this@SettingsActivity, settings.syncGoogleDriveFolderName),
                    R.drawable.ic_folder
                ) {
                    GoogleDriveUiHelper.showFolderPickerDialog(
                        context = this@SettingsActivity,
                        creds = CloudSyncManager.loadGoogleDriveCredentials(this@SettingsActivity)
                    ) { folderId, folderName ->
                        if (folderId != settings.syncGoogleDriveFolderId || folderName != settings.syncGoogleDriveFolderName) {
                            CloudSyncManager.resetSyncState(this@SettingsActivity)
                            updateSettings(
                                settings.copy(
                                    syncGoogleDriveFolderId = folderId,
                                    syncGoogleDriveFolderName = folderName,
                                    syncLastStatus = ""
                                ),
                                recreateUi = true
                            )
                            Toast.makeText(this@SettingsActivity, getString(R.string.sync_folder_updated_toast), Toast.LENGTH_SHORT).show()
                        }
                    }
                })
                addView(ui.divider())
            }

            addView(ui.actionRow("Microsoft OneDrive", getString(R.string.not_connected_coming_soon), R.drawable.ic_cloud) {
                SettingsDialogs.showCloudPlaceholder(this@SettingsActivity, "OneDrive", getString(R.string.cloud_onedrive_detail))
            })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.export_settings_profile), getString(R.string.export_settings_profile_sub), R.drawable.ic_export) {
                exportSettingsLauncher.launch("znotes-settings.json")
            })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.import_settings_profile), getString(R.string.import_settings_profile_sub), R.drawable.ic_restore) {
                importSettingsLauncher.launch(arrayOf("application/json", "application/zip", "*/*"))
            })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.export_backup), getString(R.string.export_backup_sub), R.drawable.ic_export) {
                exportBackupLauncher.launch("znotes-backup.zip")
            })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.import_backup), getString(R.string.import_backup_sub), R.drawable.ic_restore) {
                importBackupLauncher.launch(arrayOf("application/zip", "*/*"))
            })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.trash_retention), SettingsDialogs.trashRetentionLabel(this@SettingsActivity, settings.trashRetention), R.drawable.ic_delete) {
                SettingsDialogs.pickEnum(this@SettingsActivity, getString(R.string.trash_retention),
                    TrashRetention.entries.map { it to SettingsDialogs.trashRetentionLabel(this@SettingsActivity, it) }, settings.trashRetention) {
                    updateSettings(settings.copy(trashRetention = it), recreateUi = true)
                }
            })
        })
    }

    private fun handleLocalSyncFolderPicked(uri: android.net.Uri) {
        val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
            android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { contentResolver.takePersistableUriPermission(uri, flags) }
        val label = uri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')
            ?.ifBlank { uri.lastPathSegment } ?: getString(R.string.sync_local_folder_title)
        if (settings.syncProvider != SyncProviderType.LOCAL_FOLDER || settings.syncLocalFolderUri != uri.toString()) {
            CloudSyncManager.resetSyncState(this)
        }
        updateSettings(
            settings.copy(
                syncProvider = SyncProviderType.LOCAL_FOLDER,
                syncLocalFolderUri = uri.toString(),
                syncLocalFolderLabel = label,
                syncLastStatus = ""
            ),
            recreateUi = true
        )
        Toast.makeText(this, getString(R.string.sync_configured_toast), Toast.LENGTH_SHORT).show()
    }

    private fun addStylusSection(col: LinearLayout, ui: SettingsUiBuilder) {
        col.addView(ui.sectionHeader(getString(R.string.section_stylus)))
        col.addView(ui.sectionCard {
            addView(ui.actionRow(getString(R.string.palm_rejection), SettingsDialogs.palmLabel(this@SettingsActivity, settings.palmRejection), R.drawable.ic_pan) {
                SettingsDialogs.pickEnum(this@SettingsActivity, getString(R.string.palm_rejection),
                    PalmRejectionMode.entries.map { it to SettingsDialogs.palmLabel(this@SettingsActivity, it) }, settings.palmRejection) {
                    updateSettings(settings.copy(palmRejection = it), recreateUi = true)
                }
            })
            addView(ui.divider())
            addView(ui.switchRow(getString(R.string.finger_pan), getString(R.string.finger_pan_sub), settings.fingerPanWhenStylus, R.drawable.ic_move) {
                updateSettings(settings.copy(fingerPanWhenStylus = it), recreateUi = false)
            })
            addView(ui.divider())
            addView(ui.switchRow(getString(R.string.hover_reject), getString(R.string.hover_reject_sub), settings.rejectTouchDuringHover, R.drawable.ic_pen) {
                updateSettings(settings.copy(rejectTouchDuringHover = it), recreateUi = false)
            })
            addView(ui.divider())
            addView(ui.switchRow(getString(R.string.es_two_finger_undo), getString(R.string.es_two_finger_undo_sub), settings.twoFingerTapUndo, R.drawable.ic_undo) {
                updateSettings(settings.copy(twoFingerTapUndo = it), recreateUi = false)
            })
            addView(ui.divider())
            addView(ui.switchRow(getString(R.string.es_three_finger_redo), getString(R.string.es_three_finger_redo_sub), settings.threeFingerTapRedo, R.drawable.ic_redo) {
                updateSettings(settings.copy(threeFingerTapRedo = it), recreateUi = false)
            })
            addView(ui.divider())
            addView(ui.switchRow(getString(R.string.es_double_tap_zoom), getString(R.string.es_double_tap_zoom_sub), settings.doubleTapZoom, R.drawable.ic_select) {
                updateSettings(settings.copy(doubleTapZoom = it), recreateUi = false)
            })
            addView(ui.divider())
            addView(ui.switchRow(getString(R.string.es_hold_spot_eraser), getString(R.string.es_hold_spot_eraser_sub), settings.holdSpotForEraser, R.drawable.ic_eraser) {
                updateSettings(settings.copy(holdSpotForEraser = it), recreateUi = false)
            })
        })

        // Brand-agnostic Stylus Button Detection, Action (including Hold to Erase) & Double-Click Trigger
        val gestureOptions = StylusGestureAction.entries.map { it to SettingsDialogs.stylusGestureLabel(this@SettingsActivity, it) }

        col.addView(brandSubheader(getString(R.string.stylus_button_header)))
        col.addView(ui.sectionCard {
            val boundSub = if (settings.customStylusKeyCode != 0 || settings.customStylusScanCode != 0) {
                val keyName = if (settings.customStylusKeyCode != 0) KeyEvent.keyCodeToString(settings.customStylusKeyCode) else "NONE"
                getString(R.string.stylus_bound_sub, keyName, settings.customStylusKeyCode, settings.customStylusScanCode)
            } else {
                getString(R.string.stylus_detect_sub)
            }
            addView(ui.actionRow(getString(R.string.stylus_detect_btn), boundSub, R.drawable.ic_fountain) {
                showCustomStylusDetectorDialog()
            })
            addView(ui.divider())
            addView(ui.actionRow(
                getString(R.string.stylus_debug_title),
                getString(R.string.stylus_debug_sub),
                R.drawable.ic_site_controls
            ) {
                SettingsDialogs.showStylusDebuggerDialog(this@SettingsActivity) { keyCode, scanCode ->
                    updateSettings(
                        settings.copy(customStylusKeyCode = keyCode, customStylusScanCode = scanCode),
                        recreateUi = true
                    )
                    Toast.makeText(this@SettingsActivity, getString(R.string.stylus_bound_toast), Toast.LENGTH_SHORT).show()
                }
            })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.stylus_custom_action), SettingsDialogs.stylusGestureLabel(this@SettingsActivity, settings.customStylusAction), R.drawable.ic_settings) {
                SettingsDialogs.pickEnum(this@SettingsActivity, getString(R.string.stylus_custom_action), gestureOptions, settings.customStylusAction) {
                    updateSettings(settings.copy(customStylusAction = it), recreateUi = true)
                }
            })
            addView(ui.divider())
            addView(ui.switchRow(
                getString(R.string.stylus_require_double_click),
                getString(R.string.stylus_require_double_click_sub),
                settings.customStylusRequireDoubleClick,
                R.drawable.ic_lock
            ) {
                updateSettings(settings.copy(customStylusRequireDoubleClick = it), recreateUi = false)
            })
            addView(ui.divider())
            val testText = TextView(this@SettingsActivity).apply {
                text = getString(R.string.stylus_test_prompt)
                textSize = 12f
                setTextColor(UiUtils.themeColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY))
                setPadding(UiUtils.dp(context, 16), UiUtils.dp(context, 12), UiUtils.dp(context, 16), UiUtils.dp(context, 12))
            }
            stylusTestStatusView = testText
            addView(testText)
        })
    }

    private fun brandSubheader(label: String): TextView = TextView(this).apply {
        text = label
        textSize = 12f
        setTextColor(UiUtils.themeColor(this@SettingsActivity, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY))
        setPadding(UiUtils.dp(context, 6), UiUtils.dp(context, 12), UiUtils.dp(context, 6), UiUtils.dp(context, 4))
    }

    private fun showCustomStylusDetectorDialog() {
        var detectedKeyCode = settings.customStylusKeyCode
        var detectedScanCode = settings.customStylusScanCode
        val status = TextView(this).apply {
            text = getString(R.string.stylus_detect_dialog_msg)
            textSize = 14f
            val p = UiUtils.dp(context, 20)
            setPadding(p, UiUtils.dp(context, 12), p, UiUtils.dp(context, 8))
        }
        val dlg = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.stylus_detect_dialog_title))
            .setView(status)
            .setPositiveButton(getString(R.string.stylus_bind_detected)) { _, _ ->
                if (detectedKeyCode != 0 || detectedScanCode != 0) {
                    updateSettings(
                        settings.copy(
                            customStylusKeyCode = detectedKeyCode,
                            customStylusScanCode = detectedScanCode
                        ),
                        recreateUi = true
                    )
                    Toast.makeText(this, getString(R.string.stylus_bound_toast), Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, getString(R.string.stylus_none_detected_toast), Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton(getString(R.string.stylus_clear_binding)) { _, _ ->
                updateSettings(settings.copy(customStylusKeyCode = 0, customStylusScanCode = 0), recreateUi = true)
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .create()

        dlg.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK) return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                detectedKeyCode = keyCode
                detectedScanCode = event.scanCode
                val dev = event.device?.name ?: "unknown"
                status.text = getString(R.string.stylus_detected_raw_detail, KeyEvent.keyCodeToString(keyCode), keyCode, event.scanCode, dev)
            }
            true
        }
        stylusTester.onRawEventObserved = { desc, keyCode, scanCode ->
            if (keyCode != 0 || scanCode != 0) {
                detectedKeyCode = keyCode
                detectedScanCode = scanCode
            }
            status.post { status.text = getString(R.string.stylus_detected_desc_detail, desc) }
        }
        dlg.setOnDismissListener { stylusTester.onRawEventObserved = null }
        dlg.show()
    }

    private fun addOcrSection(col: LinearLayout, ui: SettingsUiBuilder) {
        col.addView(ui.sectionHeader(getString(R.string.section_ocr)))
        val installedCount = OcrModelCatalog.ALL.count { OcrModelManager.isInstalled(this, it.id) }
        val textModelName = OcrModelCatalog.byId(settings.ocrTextModelId)?.displayName ?: settings.ocrTextModelId
        val mathModelName = OcrModelCatalog.byId(settings.ocrMathModelId)?.displayName ?: settings.ocrMathModelId

        col.addView(ui.sectionCard {
            addView(ui.actionRow(
                getString(R.string.ocr_manage_models),
                getString(R.string.ocr_manage_models_sub, installedCount, OcrModelCatalog.ALL.size),
                R.drawable.ic_ocr
            ) {
                OcrUiHelper.showModelManagerDialog(this@SettingsActivity, settings) { updated ->
                    updateSettings(updated, recreateUi = true)
                }
            })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.ocr_text_model), textModelName, R.drawable.ic_text) {
                SettingsDialogs.pickEnum(
                    this@SettingsActivity,
                    getString(R.string.ocr_text_model),
                    OcrModelCatalog.textModels().map { it.id to it.displayName },
                    settings.ocrTextModelId
                ) { chosen ->
                    updateSettings(settings.copy(ocrTextModelId = chosen), recreateUi = true)
                }
            })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.ocr_math_model), mathModelName, R.drawable.ic_latex) {
                SettingsDialogs.pickEnum(
                    this@SettingsActivity,
                    getString(R.string.ocr_math_model),
                    OcrModelCatalog.mathModels().map { it.id to it.displayName },
                    settings.ocrMathModelId
                ) { chosen ->
                    updateSettings(settings.copy(ocrMathModelId = chosen), recreateUi = true)
                }
            })
            addView(ui.divider())
            addView(ui.actionRow(
                getString(R.string.ocr_fuzzy_cleanup),
                SettingsDialogs.ocrFuzzyLabel(this@SettingsActivity, settings.ocrFuzzyCleanupLevel),
                R.drawable.ic_settings
            ) {
                SettingsDialogs.pickEnum(
                    this@SettingsActivity,
                    getString(R.string.ocr_fuzzy_cleanup),
                    (0..3).map { it to SettingsDialogs.ocrFuzzyLabel(this@SettingsActivity, it) },
                    settings.ocrFuzzyCleanupLevel
                ) { lvl ->
                    updateSettings(settings.copy(ocrFuzzyCleanupLevel = lvl), recreateUi = true)
                }
            })
            addView(ui.divider())
            addView(ui.actionRow(
                getString(R.string.ocr_language),
                SettingsDialogs.ocrLanguageLabel(this@SettingsActivity, settings.ocrLanguage),
                R.drawable.ic_language
            ) {
                SettingsDialogs.pickEnum(
                    this@SettingsActivity,
                    getString(R.string.ocr_language),
                    listOf("auto", "it", "en").map { it to SettingsDialogs.ocrLanguageLabel(this@SettingsActivity, it) },
                    settings.ocrLanguage
                ) { lang ->
                    updateSettings(settings.copy(ocrLanguage = lang), recreateUi = true)
                }
            })
            addView(ui.divider())
            addView(ui.actionRow(
                getString(R.string.ocr_shorthands),
                getString(R.string.ocr_shorthands_sub, settings.ocrCustomShorthands.size),
                R.drawable.ic_tag
            ) {
                OcrUiHelper.showShorthandsDialog(this@SettingsActivity, settings.ocrCustomShorthands) { updatedMap ->
                    updateSettings(settings.copy(ocrCustomShorthands = updatedMap), recreateUi = true)
                }
            })
            addView(ui.divider())
            addView(ui.switchRow(
                getString(R.string.ocr_bg_index_title),
                getString(R.string.ocr_bg_index_sub),
                settings.ocrBackgroundIndexing,
                R.drawable.ic_ocr
            ) { enabled ->
                updateSettings(settings.copy(ocrBackgroundIndexing = enabled), recreateUi = false)
            })
        })
    }

    private fun addLanguageSection(col: LinearLayout, ui: SettingsUiBuilder) {
        col.addView(ui.sectionHeader(getString(R.string.section_language)))
        col.addView(ui.sectionCard {
            addView(ui.actionRow(getString(R.string.app_language), SettingsDialogs.languageLabel(this@SettingsActivity, settings.language), R.drawable.ic_language) {
                SettingsDialogs.pickEnum(this@SettingsActivity, getString(R.string.app_language),
                    AppLanguage.entries.map { it to SettingsDialogs.languageLabel(this@SettingsActivity, it) }, settings.language) {
                    updateSettings(settings.copy(language = it), recreateUi = true)
                }
            })
        })
    }

    private fun addAboutSection(col: LinearLayout, ui: SettingsUiBuilder) {
        col.addView(ui.sectionHeader(getString(R.string.section_about)))
        col.addView(ui.aboutCard(appVersionString()))
        col.addView(ui.sectionCard {
            addView(ui.actionRow(
                getString(R.string.credits_title),
                getString(R.string.credits_sub),
                R.drawable.ic_document
            ) {
                SettingsDialogs.showCreditsDialog(this@SettingsActivity, appVersionString())
            })
            addView(ui.divider())
            addView(ui.actionRow(
                getString(R.string.keyboard_shortcuts_title),
                getString(R.string.keyboard_shortcuts_sub),
                R.drawable.ic_settings
            ) {
                SettingsDialogs.showKeyboardShortcutsDialog(this@SettingsActivity)
            })
        }.apply {
            (layoutParams as? LinearLayout.LayoutParams)?.topMargin = UiUtils.dp(this@SettingsActivity, 10)
        })
    }

    private fun updateSettings(updated: AppSettings, recreateUi: Boolean) {
        val themeOrLangChanged = updated.viewMode != settings.viewMode ||
            updated.colorTheme != settings.colorTheme ||
            updated.language != settings.language
        settings = updated
        if (::stylusTester.isInitialized) stylusTester.settings = updated
        ThemeHelper.applyWindowFlags(this, settings)
        if (!saveExecutor.isShutdown) saveExecutor.execute { store.save(updated) }
        if (themeOrLangChanged) {
            ThemeHelper.applyNightMode(updated.viewMode)
            ThemeHelper.applyLanguage(updated.language)
            recreate()
        } else if (recreateUi && ::contentCol.isInitialized) {
            // Refresh labels in-place while keeping exact scroll position!
            val savedY = scrollView.scrollY
            populateSections()
            scrollView.post { scrollView.scrollTo(0, savedY) }
        }
    }

    private val saveExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

    private fun runSettingsProfileExport(uri: android.net.Uri) {
        Thread {
            val res = runCatching { BackupManager.exportSettingsProfile(this, uri) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                res.onSuccess { Toast.makeText(this, getString(R.string.settings_exported_toast), Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(this, it.message ?: getString(R.string.export_failed), Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun runSettingsProfileImport(uri: android.net.Uri) {
        Thread {
            val res = runCatching { BackupManager.importSettingsProfile(this, uri) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                res.onSuccess { loaded ->
                    settings = loaded
                    ThemeHelper.applyNightMode(loaded.viewMode)
                    ThemeHelper.applyLanguage(loaded.language)
                    Toast.makeText(this, getString(R.string.settings_imported_toast), Toast.LENGTH_SHORT).show()
                    recreate()
                }.onFailure {
                    Toast.makeText(this, it.message ?: getString(R.string.import_failed), Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun runBackupExport(uri: android.net.Uri) {
        Thread {
            val res = runCatching { BackupManager.exportBackup(this, uri) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                res.onSuccess { Toast.makeText(this, getString(R.string.backup_exported_toast), Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(this, it.message ?: getString(R.string.export_failed), Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun runBackupRestore(uri: android.net.Uri) {
        Thread {
            val res = runCatching { BackupManager.restoreBackup(this, uri) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                res.onSuccess { count ->
                    MaterialAlertDialogBuilder(this)
                        .setTitle(getString(R.string.backup_restored_title))
                        .setMessage(getString(R.string.backup_restored_msg, count))
                        .setPositiveButton(getString(R.string.ok)) { _, _ -> recreate() }
                        .show()
                }.onFailure {
                    Toast.makeText(this, it.message ?: getString(R.string.restore_failed), Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun appVersionString(): String {
        val info = if (Build.VERSION.SDK_INT >= 33) {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0)
        }
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        return "v${info.versionName ?: "0.1"} ($code)"
    }
}
