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
import com.zerokun265.znotes.core.PalmRejectionMode
import com.zerokun265.znotes.core.StylusGestureAction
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

    override fun onCreate(savedInstanceState: Bundle?) {
        store = SettingsStore(this)
        settings = store.load()
        ThemeHelper.applyBeforeCreate(this, settings)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ThemeHelper.applyWindowFlags(this, settings)

        stylusTester = StylusInputHandler { trigger, action, src ->
            val actName = SettingsDialogs.stylusGestureLabel(action)
            stylusTestStatusView?.text = "Detected: ${trigger.label} ($src) → $actName"
        }.apply {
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
                stylusTestStatusView?.text = "Raw key: ${KeyEvent.keyCodeToString(code)} (code=$code, scan=${event.scanCode}, dev=$dev)"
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
        addLanguageSection(contentCol, ui)
        addAboutSection(contentCol, ui)
    }

    private fun addDisplaySection(col: LinearLayout, ui: SettingsUiBuilder) {
        col.addView(ui.sectionHeader(getString(R.string.section_display)))
        col.addView(ui.sectionCard {
            addView(ui.actionRow(
                getString(R.string.default_template),
                "${settings.defaultNotebookTemplate.template.name.lowercase().replaceFirstChar { it.uppercase() }} · ${settings.defaultNotebookTemplate.pageSize.label} · ${settings.defaultNotebookCover.label}"
            ) {
                NotebookDialogs.showDefaultTemplateDialog(
                    this@SettingsActivity,
                    settings.defaultNotebookTemplate,
                    settings.defaultNotebookCover
                ) { spec, cover ->
                    updateSettings(
                        settings.copy(defaultNotebookTemplate = spec, defaultNotebookCover = cover),
                        recreateUi = true
                    )
                }
            })
            addView(ui.divider())
            addView(ui.switchRow(
                getString(R.string.keep_screen_on),
                getString(R.string.keep_screen_on_sub),
                settings.keepScreenOn
            ) { updateSettings(settings.copy(keepScreenOn = it), recreateUi = false) })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.view_mode), SettingsDialogs.viewModeLabel(settings.viewMode)) {
                SettingsDialogs.pickEnum(this@SettingsActivity, getString(R.string.view_mode),
                    ViewMode.entries.map { it to SettingsDialogs.viewModeLabel(it) }, settings.viewMode) {
                    updateSettings(settings.copy(viewMode = it), recreateUi = true)
                }
            })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.color_theme), SettingsDialogs.colorThemeLabel(settings.colorTheme)) {
                SettingsDialogs.pickEnum(this@SettingsActivity, getString(R.string.color_theme),
                    ColorTheme.entries.map { it to SettingsDialogs.colorThemeLabel(it) }, settings.colorTheme) {
                    updateSettings(settings.copy(colorTheme = it), recreateUi = true)
                }
            })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.app_icon), SettingsDialogs.iconLabel(settings.appIcon)) {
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
        col.addView(ui.sectionCard {
            addView(ui.actionRow("Google Drive", getString(R.string.not_connected)) {
                SettingsDialogs.showCloudPlaceholder(this@SettingsActivity, "Google Drive",
                    "Google Drive sync is planned for a future update. Use local ZIP backup below to transfer your notes anytime.")
            })
            addView(ui.divider())
            addView(ui.actionRow("Microsoft OneDrive", getString(R.string.not_connected)) {
                SettingsDialogs.showCloudPlaceholder(this@SettingsActivity, "OneDrive",
                    "OneDrive sync is planned for a future update. Use local ZIP backup below to transfer your notes anytime.")
            })
            addView(ui.divider())
            addView(ui.actionRow("Nextcloud (WebDAV)", getString(R.string.not_connected)) {
                SettingsDialogs.showCloudPlaceholder(this@SettingsActivity, "Nextcloud",
                    "Nextcloud WebDAV sync is planned for a future FOSS release.")
            })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.export_settings_profile), getString(R.string.export_settings_profile_sub)) {
                exportSettingsLauncher.launch("znotes-settings.json")
            })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.import_settings_profile), getString(R.string.import_settings_profile_sub)) {
                importSettingsLauncher.launch(arrayOf("application/json", "application/zip", "*/*"))
            })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.export_backup), getString(R.string.export_backup_sub)) {
                exportBackupLauncher.launch("znotes-backup.zip")
            })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.import_backup), getString(R.string.import_backup_sub)) {
                importBackupLauncher.launch(arrayOf("application/zip", "*/*"))
            })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.trash_retention), SettingsDialogs.trashRetentionLabel(settings.trashRetention)) {
                SettingsDialogs.pickEnum(this@SettingsActivity, getString(R.string.trash_retention),
                    TrashRetention.entries.map { it to SettingsDialogs.trashRetentionLabel(it) }, settings.trashRetention) {
                    updateSettings(settings.copy(trashRetention = it), recreateUi = true)
                }
            })
        })
    }

    private fun addStylusSection(col: LinearLayout, ui: SettingsUiBuilder) {
        col.addView(ui.sectionHeader(getString(R.string.section_stylus)))
        col.addView(ui.sectionCard {
            addView(ui.actionRow(getString(R.string.palm_rejection), SettingsDialogs.palmLabel(settings.palmRejection)) {
                SettingsDialogs.pickEnum(this@SettingsActivity, getString(R.string.palm_rejection),
                    PalmRejectionMode.entries.map { it to SettingsDialogs.palmLabel(it) }, settings.palmRejection) {
                    updateSettings(settings.copy(palmRejection = it), recreateUi = true)
                }
            })
            addView(ui.divider())
            addView(ui.switchRow(getString(R.string.finger_pan), getString(R.string.finger_pan_sub), settings.fingerPanWhenStylus) {
                updateSettings(settings.copy(fingerPanWhenStylus = it), recreateUi = false)
            })
            addView(ui.divider())
            addView(ui.switchRow(getString(R.string.hover_reject), getString(R.string.hover_reject_sub), settings.rejectTouchDuringHover) {
                updateSettings(settings.copy(rejectTouchDuringHover = it), recreateUi = false)
            })
            addView(ui.divider())
            addView(ui.switchRow(getString(R.string.es_two_finger_undo), getString(R.string.es_two_finger_undo_sub), settings.twoFingerTapUndo) {
                updateSettings(settings.copy(twoFingerTapUndo = it), recreateUi = false)
            })
            addView(ui.divider())
            addView(ui.switchRow(getString(R.string.es_three_finger_redo), getString(R.string.es_three_finger_redo_sub), settings.threeFingerTapRedo) {
                updateSettings(settings.copy(threeFingerTapRedo = it), recreateUi = false)
            })
            addView(ui.divider())
            addView(ui.switchRow(getString(R.string.es_double_tap_zoom), getString(R.string.es_double_tap_zoom_sub), settings.doubleTapZoom) {
                updateSettings(settings.copy(doubleTapZoom = it), recreateUi = false)
            })
        })

        // Brand-grouped Stylus Button & Gesture Mapping
        val gestureOptions = StylusGestureAction.entries.map { it to SettingsDialogs.stylusGestureLabel(it) }

        col.addView(brandSubheader("Huawei / Honor / OPPO / OnePlus / vivo / Xiaomi Stylus"))
        col.addView(ui.sectionCard {
            addView(ui.actionRow("Stylus (Double Tap)", SettingsDialogs.stylusGestureLabel(settings.stylusDoubleTapAction)) {
                SettingsDialogs.pickEnum(this@SettingsActivity, "Stylus (Double Tap)", gestureOptions, settings.stylusDoubleTapAction) {
                    updateSettings(settings.copy(stylusDoubleTapAction = it), recreateUi = true)
                }
            })
        })

        col.addView(brandSubheader(getString(R.string.stylus_custom_header)))
        col.addView(ui.sectionCard {
            val boundSub = if (settings.customStylusKeyCode != 0 || settings.customStylusScanCode != 0) {
                val keyName = if (settings.customStylusKeyCode != 0) KeyEvent.keyCodeToString(settings.customStylusKeyCode) else "NONE"
                "Bound: $keyName (code=${settings.customStylusKeyCode}, scan=${settings.customStylusScanCode})"
            } else {
                getString(R.string.stylus_detect_sub)
            }
            addView(ui.actionRow(getString(R.string.stylus_detect_btn), boundSub) {
                showCustomStylusDetectorDialog()
            })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.stylus_custom_action), SettingsDialogs.stylusGestureLabel(settings.customStylusAction)) {
                SettingsDialogs.pickEnum(this@SettingsActivity, getString(R.string.stylus_custom_action), gestureOptions, settings.customStylusAction) {
                    updateSettings(settings.copy(customStylusAction = it), recreateUi = true)
                }
            })
        })

        col.addView(brandSubheader("Lenovo Stylus / vivo First Generation Pen / Samsung S-Pen"))
        col.addView(ui.sectionCard {
            addView(ui.actionRow("Button (Long Press)", SettingsDialogs.stylusGestureLabel(settings.stylusLongPressAction)) {
                SettingsDialogs.pickEnum(this@SettingsActivity, "Button (Long Press)", gestureOptions, settings.stylusLongPressAction) {
                    updateSettings(settings.copy(stylusLongPressAction = it), recreateUi = true)
                }
            })
        })

        col.addView(brandSubheader("Xiaomi Stylus / vivo Pencil 2S / USI 2.0"))
        col.addView(ui.sectionCard {
            addView(ui.actionRow("Main Button (Single Click)", SettingsDialogs.stylusGestureLabel(settings.stylusMainClickAction)) {
                SettingsDialogs.pickEnum(this@SettingsActivity, "Main Button (Single Click)", gestureOptions, settings.stylusMainClickAction) {
                    updateSettings(settings.copy(stylusMainClickAction = it), recreateUi = true)
                }
            })
            addView(ui.divider())
            addView(ui.actionRow("Secondary Button (Single Click)", SettingsDialogs.stylusGestureLabel(settings.stylusSecondaryClickAction)) {
                SettingsDialogs.pickEnum(this@SettingsActivity, "Secondary Button (Single Click)", gestureOptions, settings.stylusSecondaryClickAction) {
                    updateSettings(settings.copy(stylusSecondaryClickAction = it), recreateUi = true)
                }
            })
        })

        col.addView(brandSubheader("Xiaomi Focus Pen Pro"))
        col.addView(ui.sectionCard {
            addView(ui.actionRow("Up/Down Swipe", SettingsDialogs.stylusGestureLabel(settings.stylusSwipeAction)) {
                SettingsDialogs.pickEnum(this@SettingsActivity, "Up/Down Swipe", gestureOptions, settings.stylusSwipeAction) {
                    updateSettings(settings.copy(stylusSwipeAction = it), recreateUi = true)
                }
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
            text = "Press or double-tap your stylus button now...\n\n" +
                "Note: If your tablet's system stylus shortcut intercepts the button before apps see it, check Tablet Settings → Stylus / Pen shortcuts."
            textSize = 14f
            val p = UiUtils.dp(context, 20)
            setPadding(p, UiUtils.dp(context, 12), p, UiUtils.dp(context, 8))
        }
        val dlg = MaterialAlertDialogBuilder(this)
            .setTitle("Detect Stylus Button")
            .setView(status)
            .setPositiveButton("Bind Detected") { _, _ ->
                if (detectedKeyCode != 0 || detectedScanCode != 0) {
                    updateSettings(
                        settings.copy(
                            customStylusKeyCode = detectedKeyCode,
                            customStylusScanCode = detectedScanCode
                        ),
                        recreateUi = true
                    )
                    Toast.makeText(this, "Stylus button bound!", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "No button press detected yet", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("Clear Binding") { _, _ ->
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
                status.text = "Detected!\n\nKey: ${KeyEvent.keyCodeToString(keyCode)}\nkeyCode = $keyCode\nscanCode = ${event.scanCode}\nDevice: $dev\n\nTap 'Bind Detected' to save."
            }
            true
        }
        stylusTester.onRawEventObserved = { desc, keyCode, scanCode ->
            if (keyCode != 0 || scanCode != 0) {
                detectedKeyCode = keyCode
                detectedScanCode = scanCode
            }
            status.post { status.text = "Detected!\n\n$desc\n\nTap 'Bind Detected' to save." }
        }
        dlg.setOnDismissListener { stylusTester.onRawEventObserved = null }
        dlg.show()
    }

    private fun addLanguageSection(col: LinearLayout, ui: SettingsUiBuilder) {
        col.addView(ui.sectionHeader(getString(R.string.section_language)))
        col.addView(ui.sectionCard {
            addView(ui.actionRow(getString(R.string.app_language), SettingsDialogs.languageLabel(settings.language)) {
                SettingsDialogs.pickEnum(this@SettingsActivity, getString(R.string.app_language),
                    AppLanguage.entries.map { it to SettingsDialogs.languageLabel(it) }, settings.language) {
                    updateSettings(settings.copy(language = it), recreateUi = true)
                }
            })
        })
    }

    private fun addAboutSection(col: LinearLayout, ui: SettingsUiBuilder) {
        col.addView(ui.sectionHeader(getString(R.string.section_about)))
        col.addView(ui.aboutCard(appVersionString()))
    }

    private fun updateSettings(updated: AppSettings, recreateUi: Boolean) {
        val themeOrLangChanged = updated.viewMode != settings.viewMode ||
            updated.colorTheme != settings.colorTheme ||
            updated.language != settings.language
        settings = updated
        if (::stylusTester.isInitialized) stylusTester.settings = updated
        ThemeHelper.applyWindowFlags(this, settings)
        Thread { store.save(updated) }.start()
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

    private fun runSettingsProfileExport(uri: android.net.Uri) {
        Thread {
            val res = runCatching { BackupManager.exportSettingsProfile(this, uri) }
            runOnUiThread {
                res.onSuccess { Toast.makeText(this, "Settings, templates & palettes exported", Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(this, it.message ?: "Export failed", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun runSettingsProfileImport(uri: android.net.Uri) {
        Thread {
            val res = runCatching { BackupManager.importSettingsProfile(this, uri) }
            runOnUiThread {
                res.onSuccess { loaded ->
                    settings = loaded
                    ThemeHelper.applyNightMode(loaded.viewMode)
                    ThemeHelper.applyLanguage(loaded.language)
                    Toast.makeText(this, "Settings, templates & palettes imported", Toast.LENGTH_SHORT).show()
                    recreate()
                }.onFailure {
                    Toast.makeText(this, it.message ?: "Import failed", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun runBackupExport(uri: android.net.Uri) {
        Thread {
            val res = runCatching { BackupManager.exportBackup(this, uri) }
            runOnUiThread {
                res.onSuccess { Toast.makeText(this, "Backup exported", Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(this, it.message ?: "Export failed", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun runBackupRestore(uri: android.net.Uri) {
        Thread {
            val res = runCatching { BackupManager.restoreBackup(this, uri) }
            runOnUiThread {
                res.onSuccess { count ->
                    MaterialAlertDialogBuilder(this)
                        .setTitle("Backup restored")
                        .setMessage("Restored library and $count notebooks.")
                        .setPositiveButton("OK") { _, _ -> recreate() }
                        .show()
                }.onFailure {
                    Toast.makeText(this, it.message ?: "Restore failed", Toast.LENGTH_LONG).show()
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
