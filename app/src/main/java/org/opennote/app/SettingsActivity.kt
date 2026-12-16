package org.opennote.app

import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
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
import org.opennote.core.AppIconChoice
import org.opennote.core.AppLanguage
import org.opennote.core.AppSettings
import org.opennote.core.ColorTheme
import org.opennote.core.PalmRejectionMode
import org.opennote.core.StylusButtonAction
import org.opennote.core.TrashRetention
import org.opennote.core.ViewMode

/**
 * Application settings screen covering Display & Theme, Cloud Storage & Backup,
 * Handwriting & Stylus (button remapping + palm rejection), Language, and About.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var store: SettingsStore
    private lateinit var settings: AppSettings

    private val exportBackupLauncher = registerForActivityResult(CreateDocument("application/zip")) { uri ->
        if (uri != null) runBackupExport(uri)
    }
    private val importBackupLauncher = registerForActivityResult(OpenDocument()) { uri ->
        if (uri != null) runBackupRestore(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        store = SettingsStore(this)
        settings = store.load()
        ThemeHelper.applyBeforeCreate(this, settings)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ThemeHelper.applyWindowFlags(this, settings)

        setContentView(buildContent())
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

        val ui = SettingsUiBuilder(this, settings)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val h = UiUtils.dp(context, 16)
            setPadding(h, UiUtils.dp(context, 4), h, UiUtils.dp(context, 32))
            UiUtils.applyBottomInsets(this, UiUtils.dp(context, 32))
        }

        addDisplaySection(col, ui)
        addCloudBackupSection(col, ui)
        addStylusSection(col, ui)
        addLanguageSection(col, ui)
        addAboutSection(col, ui)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(col)
        }
        root.addView(scroll)
        return root
    }

    private fun addDisplaySection(col: LinearLayout, ui: SettingsUiBuilder) {
        col.addView(ui.sectionHeader(getString(R.string.section_display)))
        col.addView(ui.sectionCard {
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
                    Toast.makeText(this@SettingsActivity, "App icon updated", Toast.LENGTH_SHORT).show()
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
            addView(ui.actionRow(getString(R.string.export_backup), getString(R.string.export_backup_sub)) {
                exportBackupLauncher.launch("opennote-backup.zip")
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
            addView(ui.actionRow(getString(R.string.stylus_primary), SettingsDialogs.stylusActionLabel(settings.stylusPrimaryAction)) {
                SettingsDialogs.pickEnum(this@SettingsActivity, getString(R.string.stylus_primary),
                    StylusButtonAction.entries.map { it to SettingsDialogs.stylusActionLabel(it) }, settings.stylusPrimaryAction) {
                    updateSettings(settings.copy(stylusPrimaryAction = it), recreateUi = true)
                }
            })
            addView(ui.divider())
            addView(ui.actionRow(getString(R.string.stylus_secondary), SettingsDialogs.stylusActionLabel(settings.stylusSecondaryAction)) {
                SettingsDialogs.pickEnum(this@SettingsActivity, getString(R.string.stylus_secondary),
                    StylusButtonAction.entries.map { it to SettingsDialogs.stylusActionLabel(it) }, settings.stylusSecondaryAction) {
                    updateSettings(settings.copy(stylusSecondaryAction = it), recreateUi = true)
                }
            })
            addView(ui.divider())
            addView(ui.switchRow("2-Finger Tap to Undo", "Quickly tap canvas with two fingers to undo", settings.twoFingerTapUndo) {
                updateSettings(settings.copy(twoFingerTapUndo = it), recreateUi = false)
            })
            addView(ui.divider())
            addView(ui.switchRow("3-Finger Tap to Redo", "Quickly tap canvas with three fingers to redo", settings.threeFingerTapRedo) {
                updateSettings(settings.copy(threeFingerTapRedo = it), recreateUi = false)
            })
            addView(ui.divider())
            addView(ui.switchRow("Double-Tap to Zoom", "Double-tap canvas in Hand mode to toggle zoom", settings.doubleTapZoom) {
                updateSettings(settings.copy(doubleTapZoom = it), recreateUi = false)
            })
        })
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
        settings = updated
        ThemeHelper.applyWindowFlags(this, settings)
        Thread { store.save(updated) }.start()
        if (recreateUi) {
            ThemeHelper.applyNightMode(updated.viewMode)
            ThemeHelper.applyLanguage(updated.language)
            recreate()
        }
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
