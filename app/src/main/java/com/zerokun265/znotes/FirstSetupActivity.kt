package com.zerokun265.znotes

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.SyncProviderType

/**
 * First-boot onboarding screen letting new users optionally connect one of the 4 sync targets
 * (Nextcloud/WebDAV, Local Sync Folder, or preview upcoming Google Drive / OneDrive)
 * or continue immediately offline.
 */
class FirstSetupActivity : AppCompatActivity() {

    private lateinit var store: SettingsStore
    private lateinit var settings: AppSettings
    private lateinit var contentColumn: LinearLayout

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

        val bg = UiUtils.themeColor(this, android.R.attr.colorBackground, Color.WHITE)
        val scroll = ScrollView(this).apply {
            setBackgroundColor(bg)
            isFillViewport = true
        }
        val frame = FrameLayout(this)
        val maxWidthPx = UiUtils.dp(this, 560)
        val horizontalPad = UiUtils.dp(this, 20)
        contentColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(horizontalPad, UiUtils.dp(this@FirstSetupActivity, 28), horizontalPad, UiUtils.dp(this@FirstSetupActivity, 28))
            layoutParams = FrameLayout.LayoutParams(
                resources.displayMetrics.widthPixels.coerceAtMost(maxWidthPx),
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL
            )
        }
        frame.addView(contentColumn)
        scroll.addView(frame)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(scroll)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                completeAndFinish()
            }
        })

        render()
    }

    private fun render() {
        contentColumn.removeAllViews()
        val onSurface = UiUtils.themeColor(this, MaterialR.attr.colorOnSurface, Color.BLACK)
        val onVar = UiUtils.themeColor(this, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
        val primary = UiUtils.colorPrimary(this)
        val primaryContainer = UiUtils.themeColor(this, MaterialR.attr.colorPrimaryContainer, Color.LTGRAY)
        val onPrimaryContainer = UiUtils.themeColor(this, MaterialR.attr.colorOnPrimaryContainer, Color.BLACK)
        val surfaceContainer = UiUtils.themeColor(this, MaterialR.attr.colorSurfaceContainerLow, Color.WHITE)
        val surfaceVariant = UiUtils.themeColor(this, MaterialR.attr.colorSurfaceContainerHighest, Color.LTGRAY)
        val outline = UiUtils.themeColor(this, MaterialR.attr.colorOutlineVariant, Color.LTGRAY)

        // App icon + headline
        contentColumn.addView(ImageView(this).apply {
            setImageDrawable(ContextCompat.getDrawable(this@FirstSetupActivity, R.drawable.ic_app_logo))
            val sz = UiUtils.dp(this@FirstSetupActivity, 68)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                bottomMargin = UiUtils.dp(this@FirstSetupActivity, 14)
            }
        })
        contentColumn.addView(TextView(this).apply {
            text = getString(R.string.setup_welcome_title)
            textSize = 24f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(onSurface)
            gravity = Gravity.CENTER
        })
        contentColumn.addView(TextView(this).apply {
            text = getString(R.string.setup_welcome_subtitle)
            textSize = 14f
            setTextColor(onVar)
            gravity = Gravity.CENTER
            setPadding(UiUtils.dp(this@FirstSetupActivity, 8), UiUtils.dp(this@FirstSetupActivity, 8), UiUtils.dp(this@FirstSetupActivity, 8), UiUtils.dp(this@FirstSetupActivity, 20))
        })

        val isWebDavConnected = settings.syncProvider == SyncProviderType.WEBDAV && settings.syncWebDavUrl.isNotBlank()
        val isLocalConnected = settings.syncProvider == SyncProviderType.LOCAL_FOLDER && settings.syncLocalFolderUri.isNotBlank()
        val isGDriveConnected = settings.syncProvider == SyncProviderType.GOOGLE_DRIVE &&
            CloudSyncManager.loadGoogleDriveCredentials(this).isSignedIn

        // 1. Nextcloud / WebDAV
        contentColumn.addView(buildSyncOptionCard(
            iconRes = R.drawable.ic_cloud,
            title = getString(R.string.sync_webdav_title),
            subtitle = if (isWebDavConnected) {
                SyncUiHelper.formatWebDavConnectionSummary(this, settings)
            } else {
                getString(R.string.setup_opt_nextcloud_sub)
            },
            badgeText = getString(if (isWebDavConnected) R.string.setup_badge_connected else R.string.setup_badge_available),
            badgeBg = if (isWebDavConnected) Color.parseColor("#1A059669") else primaryContainer,
            badgeFg = if (isWebDavConnected) Color.parseColor("#FF059669") else onPrimaryContainer,
            iconTint = if (isWebDavConnected) Color.parseColor("#FF059669") else primary,
            cardBg = surfaceContainer,
            strokeColor = if (isWebDavConnected) Color.parseColor("#FF059669") else outline,
            dimmed = false
        ) {
            SyncUiHelper.showWebDavConfigDialog(
                context = this,
                settings = settings,
                onSave = { url, user, pass, folder, viaFlow ->
                    CloudSyncManager.saveWebDavCredentials(this, pass, viaFlow)
                    CloudSyncManager.resetSyncState(this)
                    settings = settings.copy(
                        syncProvider = SyncProviderType.WEBDAV,
                        syncWebDavUrl = url,
                        syncWebDavUsername = user,
                        syncWebDavRemoteFolder = folder,
                        syncAutoOnLaunch = true,
                        syncAutoOnSave = true,
                        syncLastStatus = ""
                    )
                    store.save(settings)
                    render()
                    runInitialSyncAndFinish()
                },
                onDisconnect = {
                    CloudSyncManager.disconnectWebDavAsync(this, settings) {
                        if (isFinishing || isDestroyed) return@disconnectWebDavAsync
                        settings = settings.copy(
                            syncProvider = SyncProviderType.NONE,
                            syncLastTimestampMs = 0L,
                            syncLastStatus = ""
                        )
                        store.save(settings)
                        render()
                    }
                }
            )
        })

        // 2. Local Sync Folder (Syncthing / SAF)
        contentColumn.addView(buildSyncOptionCard(
            iconRes = R.drawable.ic_folder,
            title = getString(R.string.sync_local_folder_title),
            subtitle = if (isLocalConnected) {
                getString(R.string.sync_connected_sub, settings.syncLocalFolderLabel.ifBlank { settings.syncLocalFolderUri })
            } else {
                getString(R.string.setup_opt_local_sub)
            },
            badgeText = getString(if (isLocalConnected) R.string.setup_badge_connected else R.string.setup_badge_available),
            badgeBg = if (isLocalConnected) Color.parseColor("#1A059669") else primaryContainer,
            badgeFg = if (isLocalConnected) Color.parseColor("#FF059669") else onPrimaryContainer,
            iconTint = if (isLocalConnected) Color.parseColor("#FF059669") else primary,
            cardBg = surfaceContainer,
            strokeColor = if (isLocalConnected) Color.parseColor("#FF059669") else outline,
            dimmed = false
        ) {
            pickSyncFolderLauncher.launch(null)
        })

        // 3. Google Drive
        contentColumn.addView(buildSyncOptionCard(
            iconRes = R.drawable.ic_cloud,
            title = "Google Drive",
            subtitle = if (isGDriveConnected) {
                GoogleDriveUiHelper.formatConnectionSummary(this, settings)
            } else {
                getString(R.string.setup_opt_gdrive_sub)
            },
            badgeText = getString(if (isGDriveConnected) R.string.setup_badge_connected else R.string.setup_badge_available),
            badgeBg = if (isGDriveConnected) Color.parseColor("#1A059669") else primaryContainer,
            badgeFg = if (isGDriveConnected) Color.parseColor("#FF059669") else onPrimaryContainer,
            iconTint = if (isGDriveConnected) Color.parseColor("#FF059669") else primary,
            cardBg = surfaceContainer,
            strokeColor = if (isGDriveConnected) Color.parseColor("#FF059669") else outline,
            dimmed = false
        ) {
            GoogleDriveUiHelper.showConfigDialog(
                context = this,
                settings = settings,
                onSave = { creds, email, folderId, folderName ->
                    CloudSyncManager.saveGoogleDriveCredentials(this, creds)
                    CloudSyncManager.resetSyncState(this)
                    settings = settings.copy(
                        syncProvider = SyncProviderType.GOOGLE_DRIVE,
                        syncGoogleDriveEmail = email,
                        syncGoogleDriveFolderId = folderId,
                        syncGoogleDriveFolderName = folderName,
                        syncAutoOnLaunch = true,
                        syncAutoOnSave = true,
                        syncLastStatus = ""
                    )
                    store.save(settings)
                    render()
                    runInitialSyncAndFinish()
                },
                onDisconnect = {
                    CloudSyncManager.disconnectGoogleDriveAsync(this) {
                        if (isFinishing || isDestroyed) return@disconnectGoogleDriveAsync
                        settings = settings.copy(
                            syncProvider = SyncProviderType.NONE,
                            syncGoogleDriveEmail = "",
                            syncGoogleDriveFolderId = "",
                            syncLastTimestampMs = 0L,
                            syncLastStatus = ""
                        )
                        store.save(settings)
                        render()
                    }
                }
            )
        })

        // 4. Microsoft OneDrive (coming soon)
        contentColumn.addView(buildSyncOptionCard(
            iconRes = R.drawable.ic_cloud,
            title = "Microsoft OneDrive",
            subtitle = getString(R.string.setup_opt_coming_soon_sub),
            badgeText = getString(R.string.setup_badge_coming_soon),
            badgeBg = surfaceVariant,
            badgeFg = onVar,
            iconTint = onVar,
            cardBg = surfaceContainer,
            strokeColor = outline,
            dimmed = true
        ) {
            SettingsDialogs.showCloudPlaceholder(this, "OneDrive", getString(R.string.cloud_onedrive_detail))
        })

        // Bottom CTA buttons
        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(this@FirstSetupActivity, 14))
        }
        contentColumn.addView(spacer)

        if (CloudSyncManager.isConfigured(settings)) {
            contentColumn.addView(MaterialButton(this).apply {
                text = getString(R.string.setup_sync_and_continue)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiUtils.dp(this@FirstSetupActivity, 8)
                }
                setOnClickListener { runInitialSyncAndFinish() }
            })
            contentColumn.addView(MaterialButton(this, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                text = getString(R.string.setup_continue_without_sync)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                setOnClickListener { completeAndFinish() }
            })
        } else {
            contentColumn.addView(MaterialButton(this, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                text = getString(R.string.setup_skip_offline)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                setOnClickListener { completeAndFinish() }
            })
        }

        contentColumn.addView(TextView(this).apply {
            text = getString(R.string.setup_change_later_hint)
            textSize = 12f
            setTextColor(onVar)
            gravity = Gravity.CENTER
            setPadding(0, UiUtils.dp(this@FirstSetupActivity, 12), 0, 0)
        })
    }

    private fun buildSyncOptionCard(
        iconRes: Int,
        title: String,
        subtitle: String,
        badgeText: String,
        badgeBg: Int,
        badgeFg: Int,
        iconTint: Int,
        cardBg: Int,
        strokeColor: Int,
        dimmed: Boolean,
        onClick: () -> Unit
    ): MaterialCardView {
        val onSurface = UiUtils.themeColor(this, MaterialR.attr.colorOnSurface, Color.BLACK)
        val onVar = UiUtils.themeColor(this, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
        return MaterialCardView(this).apply {
            radius = UiUtils.dpF(this@FirstSetupActivity, 16f)
            strokeWidth = UiUtils.dp(this@FirstSetupActivity, 1)
            setStrokeColor(strokeColor)
            setCardBackgroundColor(cardBg)
            cardElevation = 0f
            alpha = if (dimmed) 0.72f else 1f
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiUtils.dp(this@FirstSetupActivity, 10)
            }
            setOnClickListener { onClick() }

            val row = LinearLayout(this@FirstSetupActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val p = UiUtils.dp(this@FirstSetupActivity, 16)
                setPadding(p, UiUtils.dp(this@FirstSetupActivity, 14), p, UiUtils.dp(this@FirstSetupActivity, 14))

                val iconWrap = FrameLayout(this@FirstSetupActivity).apply {
                    val sz = UiUtils.dp(this@FirstSetupActivity, 44)
                    layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                        marginEnd = UiUtils.dp(this@FirstSetupActivity, 14)
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(badgeBg)
                    }
                    addView(ImageView(this@FirstSetupActivity).apply {
                        setImageDrawable(ContextCompat.getDrawable(this@FirstSetupActivity, iconRes))
                        imageTintList = ColorStateList.valueOf(iconTint)
                        val isz = UiUtils.dp(this@FirstSetupActivity, 22)
                        layoutParams = FrameLayout.LayoutParams(isz, isz, Gravity.CENTER)
                    })
                }
                addView(iconWrap)

                val textCol = LinearLayout(this@FirstSetupActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)

                    val titleRow = LinearLayout(this@FirstSetupActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(TextView(this@FirstSetupActivity).apply {
                            text = title
                            textSize = 15.5f
                            setTypeface(typeface, Typeface.BOLD)
                            setTextColor(onSurface)
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                marginEnd = UiUtils.dp(this@FirstSetupActivity, 8)
                            }
                        })
                        addView(TextView(this@FirstSetupActivity).apply {
                            text = badgeText
                            textSize = 11f
                            setTypeface(typeface, Typeface.BOLD)
                            setTextColor(badgeFg)
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                cornerRadius = UiUtils.dpF(this@FirstSetupActivity, 99f)
                                setColor(badgeBg)
                            }
                            setPadding(
                                UiUtils.dp(this@FirstSetupActivity, 8),
                                UiUtils.dp(this@FirstSetupActivity, 3),
                                UiUtils.dp(this@FirstSetupActivity, 8),
                                UiUtils.dp(this@FirstSetupActivity, 3)
                            )
                        })
                    }
                    addView(titleRow)
                    addView(TextView(this@FirstSetupActivity).apply {
                        text = subtitle
                        textSize = 12.5f
                        setTextColor(onVar)
                        setPadding(0, UiUtils.dp(this@FirstSetupActivity, 4), 0, 0)
                    })
                }
                addView(textCol)
            }
            addView(row)
        }
    }

    private fun handleLocalSyncFolderPicked(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { contentResolver.takePersistableUriPermission(uri, flags) }
        val label = uri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')
            ?.ifBlank { uri.lastPathSegment } ?: getString(R.string.sync_local_folder_title)
        CloudSyncManager.resetSyncState(this)
        settings = settings.copy(
            syncProvider = SyncProviderType.LOCAL_FOLDER,
            syncLocalFolderUri = uri.toString(),
            syncLocalFolderLabel = label,
            syncAutoOnLaunch = true,
            syncAutoOnSave = true,
            syncLastStatus = ""
        )
        store.save(settings)
        render()
        runInitialSyncAndFinish()
    }

    private fun runInitialSyncAndFinish() {
        SyncUiHelper.runSyncWithDialog(this) { res ->
            if (isFinishing || isDestroyed) return@runSyncWithDialog
            settings = store.load()
            if (res.isSuccess) {
                completeAndFinish()
            } else {
                render()
            }
        }
    }

    private fun completeAndFinish() {
        val latest = store.load()
        if (!latest.hasCompletedFirstSetup) {
            store.save(latest.copy(hasCompletedFirstSetup = true))
        }
        setResult(RESULT_OK)
        finish()
    }
}
