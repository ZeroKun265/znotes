package com.zerokun265.znotes.core

/**
 * Strips device-local fields before uploading [AppSettings] to cloud sync,
 * and merges downloaded portable preferences onto this device's local [AppSettings]
 * without clobbering device-specific hardware bindings, open tabs, or sync credentials.
 */
object SettingsSyncHelper {

    /** Returns a sanitized portable copy safe to upload to a shared sync target. */
    fun toPortableSettings(local: AppSettings): AppSettings = local.copy(
        customStylusKeyCode = 0,
        customStylusScanCode = 0,
        hasStylusEverBeenUsed = false,
        openTabNoteIds = emptyList(),
        tabGroups = emptyList(),
        lastNotebookPositions = emptyMap(),
        syncProvider = SyncProviderType.NONE,
        syncWebDavUrl = "",
        syncWebDavUsername = "",
        syncWebDavRemoteFolder = "ZNotes",
        syncLocalFolderUri = "",
        syncLocalFolderLabel = "",
        syncGoogleDriveEmail = "",
        syncGoogleDriveFolderId = "",
        syncGoogleDriveFolderName = "ZNotes",
        syncLastTimestampMs = 0L,
        syncLastStatus = "",
        hasCompletedFirstSetup = false
    )

    /** Applies portable preferences from [remote] onto [local], preserving all device-local state. */
    fun applyPortableOntoLocal(local: AppSettings, remote: AppSettings): AppSettings = remote.copy(
        customStylusKeyCode = local.customStylusKeyCode,
        customStylusScanCode = local.customStylusScanCode,
        customStylusAction = local.customStylusAction,
        customStylusRequireDoubleClick = local.customStylusRequireDoubleClick,
        hasStylusEverBeenUsed = local.hasStylusEverBeenUsed,
        openTabNoteIds = local.openTabNoteIds,
        tabGroups = local.tabGroups,
        lastNotebookPositions = local.lastNotebookPositions,
        syncProvider = local.syncProvider,
        syncWebDavUrl = local.syncWebDavUrl,
        syncWebDavUsername = local.syncWebDavUsername,
        syncWebDavRemoteFolder = local.syncWebDavRemoteFolder,
        syncLocalFolderUri = local.syncLocalFolderUri,
        syncLocalFolderLabel = local.syncLocalFolderLabel,
        syncGoogleDriveEmail = local.syncGoogleDriveEmail,
        syncGoogleDriveFolderId = local.syncGoogleDriveFolderId,
        syncGoogleDriveFolderName = local.syncGoogleDriveFolderName,
        syncAutoOnLaunch = local.syncAutoOnLaunch,
        syncAutoOnSave = local.syncAutoOnSave,
        syncIncludeSettings = local.syncIncludeSettings,
        syncConflictPolicy = local.syncConflictPolicy,
        syncLastTimestampMs = local.syncLastTimestampMs,
        syncLastStatus = local.syncLastStatus,
        hasCompletedFirstSetup = local.hasCompletedFirstSetup
    )
}
