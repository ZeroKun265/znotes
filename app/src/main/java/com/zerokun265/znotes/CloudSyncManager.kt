package com.zerokun265.znotes

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.GoogleDriveItem
import com.zerokun265.znotes.core.Library
import com.zerokun265.znotes.core.LibraryCodec
import com.zerokun265.znotes.core.LibraryMerger
import com.zerokun265.znotes.core.NextcloudLoginFlowInit
import com.zerokun265.znotes.core.NoteCodec
import com.zerokun265.znotes.core.NoteKind
import com.zerokun265.znotes.core.SettingsCodec
import com.zerokun265.znotes.core.SettingsSyncHelper
import com.zerokun265.znotes.core.SyncActionKind
import com.zerokun265.znotes.core.SyncFileMeta
import com.zerokun265.znotes.core.SyncManifest
import com.zerokun265.znotes.core.SyncPlanner
import com.zerokun265.znotes.core.SyncProviderType
import com.zerokun265.znotes.core.SyncReport
import com.zerokun265.znotes.core.SyncStateCodec
import com.zerokun265.znotes.core.SyncStateSnapshot
import com.zerokun265.znotes.core.WebDavEntry
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Coordinates conflict-safe two-way synchronization of individual `.onote` files,
 * `library.json`, custom templates/covers/stickers, and portable `AppSettings`
 * across Nextcloud/WebDAV or a Local Sync Folder (SAF / Syncthing).
 */
object CloudSyncManager {

    data class WebDavTestResult(
        val message: String,
        val resolvedUsername: String? = null,
        val displayName: String? = null
    )

    private const val STATE_FILE = "sync_state.json"
    private const val CREDS_FILE = "sync_credentials.json"
    private const val HASH_CACHE_FILE = "sync_hash_cache.json"
    private const val KEYSTORE_ALIAS = "znotes_sync_creds_v1"
    private const val REMOTE_MANIFEST = "sync_manifest.json"
    private const val REMOTE_LIBRARY = "library.json"
    private const val REMOTE_SETTINGS = "settings_sync.json"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val syncExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "znotes-cloud-sync").apply { isDaemon = true }
    }
    private val uiNetExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "znotes-sync-net").apply { isDaemon = true }
    }
    private val syncing = AtomicBoolean(false)

    fun isSyncing(): Boolean = syncing.get()

    data class GoogleDriveCreds(
        val clientId: String = "",
        val clientSecret: String = "",
        val accessToken: String = "",
        val refreshToken: String = "",
        val expiresAtMs: Long = 0L
    ) {
        val isSignedIn: Boolean get() = accessToken.isNotBlank() || refreshToken.isNotBlank()
    }

    fun isConfigured(settings: AppSettings): Boolean = when (settings.syncProvider) {
        SyncProviderType.WEBDAV -> settings.syncWebDavUrl.isNotBlank()
        SyncProviderType.LOCAL_FOLDER -> settings.syncLocalFolderUri.isNotBlank()
        SyncProviderType.GOOGLE_DRIVE -> settings.syncGoogleDriveEmail.isNotBlank() || settings.syncGoogleDriveFolderId.isNotBlank()
        SyncProviderType.NONE -> false
    }

    // ---- Private Keystore-encrypted credential storage (never exported with settings profiles) ----

    @Synchronized
    fun saveWebDavPassword(context: Context, password: String) {
        saveWebDavCredentials(context, password, isNextcloudLoginFlow(context))
    }

    @Synchronized
    fun saveWebDavCredentials(context: Context, password: String, viaNextcloudFlow: Boolean) {
        val obj = readCredsJson(context) ?: JSONObject()
        obj.put("webdav_password", password)
        obj.put("via_login_flow", viaNextcloudFlow)
        writeCredsJson(context, obj)
    }

    @Synchronized
    fun saveGoogleDriveCredentials(context: Context, creds: GoogleDriveCreds) {
        val obj = readCredsJson(context) ?: JSONObject()
        obj.put("gdrive_client_id", creds.clientId)
        obj.put("gdrive_client_secret", creds.clientSecret)
        obj.put("gdrive_access_token", creds.accessToken)
        obj.put("gdrive_refresh_token", creds.refreshToken)
        obj.put("gdrive_expires_at_ms", creds.expiresAtMs)
        writeCredsJson(context, obj)
    }

    @Synchronized
    fun loadGoogleDriveCredentials(context: Context): GoogleDriveCreds {
        val obj = readCredsJson(context) ?: return GoogleDriveCreds(
            clientId = GoogleDriveAuthClient.DEFAULT_CLIENT_ID,
            clientSecret = GoogleDriveAuthClient.DEFAULT_CLIENT_SECRET
        )
        return GoogleDriveCreds(
            clientId = obj.optString("gdrive_client_id", "").ifBlank { GoogleDriveAuthClient.DEFAULT_CLIENT_ID },
            clientSecret = obj.optString("gdrive_client_secret", "").ifBlank { GoogleDriveAuthClient.DEFAULT_CLIENT_SECRET },
            accessToken = obj.optString("gdrive_access_token", ""),
            refreshToken = obj.optString("gdrive_refresh_token", ""),
            expiresAtMs = obj.optLong("gdrive_expires_at_ms", 0L)
        )
    }

    @Synchronized
    fun getValidGoogleAccessToken(context: Context, forceRefresh: Boolean = false): String {
        val appCtx = context.applicationContext
        val creds = loadGoogleDriveCredentials(appCtx)
        val now = System.currentTimeMillis()
        if (!forceRefresh && creds.accessToken.isNotBlank() && now < creds.expiresAtMs - 60_000L) {
            return creds.accessToken
        }
        if (creds.refreshToken.isBlank()) {
            if (!forceRefresh && creds.accessToken.isNotBlank()) return creds.accessToken
            throw IllegalStateException("Google Drive session expired — please sign in again")
        }
        val refreshed = GoogleDriveAuthClient.refreshAccessToken(
            clientId = creds.clientId,
            clientSecret = creds.clientSecret,
            refreshToken = creds.refreshToken
        ).getOrThrow()
        val updated = creds.copy(
            accessToken = refreshed.accessToken,
            refreshToken = refreshed.refreshToken ?: creds.refreshToken,
            expiresAtMs = System.currentTimeMillis() + (refreshed.expiresInSec * 1000L)
        )
        saveGoogleDriveCredentials(appCtx, updated)
        return updated.accessToken
    }

    @Synchronized
    private fun writeCredsJson(context: Context, obj: JSONObject) {
        val f = File(context.applicationContext.filesDir, CREDS_FILE)
        val payload = obj.toString()
        val encrypted = encryptWithKeystore(payload.toByteArray(Charsets.UTF_8))
        val storedJson = if (encrypted != null) {
            JSONObject()
                .put("v", 2)
                .put("iv", Base64.encodeToString(encrypted.first, Base64.NO_WRAP))
                .put("ct", Base64.encodeToString(encrypted.second, Base64.NO_WRAP))
                .toString()
        } else {
            payload
        }
        atomicWrite(f, storedJson.toByteArray(Charsets.UTF_8))
    }

    @Synchronized
    fun loadWebDavPassword(context: Context): String =
        readCredsJson(context)?.optString("webdav_password", "").orEmpty()

    @Synchronized
    fun isNextcloudLoginFlow(context: Context): Boolean =
        readCredsJson(context)?.optBoolean("via_login_flow", false) ?: false

    private fun readCredsJson(context: Context): JSONObject? {
        val f = File(context.applicationContext.filesDir, CREDS_FILE)
        if (!f.exists()) return null
        return runCatching {
            val outer = JSONObject(f.readText(Charsets.UTF_8))
            if (outer.optInt("v", 1) == 2) {
                val iv = Base64.decode(outer.getString("iv"), Base64.NO_WRAP)
                val ct = Base64.decode(outer.getString("ct"), Base64.NO_WRAP)
                val plain = decryptWithKeystore(iv, ct) ?: return null
                JSONObject(String(plain, Charsets.UTF_8))
            } else {
                // Legacy v1 plaintext file — migrate transparently on next save
                outer
            }
        }.getOrNull()
    }

    private fun getOrCreateKeystoreKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey)?.let { return@runCatching it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        gen.generateKey()
    }.getOrNull()

    private fun encryptWithKeystore(plain: ByteArray): Pair<ByteArray, ByteArray>? = runCatching {
        val key = getOrCreateKeystoreKey() ?: return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val ct = cipher.doFinal(plain)
        cipher.iv to ct
    }.getOrNull()

    private fun decryptWithKeystore(iv: ByteArray, ct: ByteArray): ByteArray? = runCatching {
        val key = getOrCreateKeystoreKey() ?: return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        cipher.doFinal(ct)
    }.getOrNull()

    @Synchronized
    fun clearStateAndCredentials(context: Context) {
        val dir = context.applicationContext.filesDir
        File(dir, CREDS_FILE).delete()
        File(dir, STATE_FILE).delete()
        File(dir, HASH_CACHE_FILE).delete()
    }

    /**
     * Disconnects WebDAV/Nextcloud sync. If connected via Nextcloud Login Flow v2,
     * makes a best-effort call to revoke the issued App Password on the Nextcloud server.
     */
    fun disconnectWebDavAsync(context: Context, settings: AppSettings, onDone: () -> Unit) {
        val appCtx = context.applicationContext
        val viaFlow = isNextcloudLoginFlow(appCtx)
        val pw = loadWebDavPassword(appCtx)
        val server = settings.syncWebDavUrl
        val user = settings.syncWebDavUsername
        clearStateAndCredentials(appCtx)
        if (viaFlow && server.isNotBlank() && pw.isNotBlank()) {
            uiNetExecutor.execute {
                NextcloudAuthClient.revokeAppPassword(server, user, pw)
                mainHandler.post { onDone() }
            }
        } else {
            mainHandler.post { onDone() }
        }
    }

    /** Disconnects Google Drive sync, revoking the OAuth token best-effort before clearing local credentials. */
    fun disconnectGoogleDriveAsync(context: Context, onDone: () -> Unit) {
        val appCtx = context.applicationContext
        val creds = loadGoogleDriveCredentials(appCtx)
        val tokenToRevoke = creds.refreshToken.ifBlank { creds.accessToken }
        clearStateAndCredentials(appCtx)
        if (tokenToRevoke.isNotBlank()) {
            uiNetExecutor.execute {
                GoogleDriveAuthClient.revokeToken(tokenToRevoke)
                mainHandler.post { onDone() }
            }
        } else {
            mainHandler.post { onDone() }
        }
    }

    @Synchronized
    fun resetSyncState(context: Context) {
        val dir = context.applicationContext.filesDir
        File(dir, STATE_FILE).delete()
        File(dir, HASH_CACHE_FILE).delete()
    }

    fun buildTransport(context: Context, settings: AppSettings): SyncTransport? = when (settings.syncProvider) {
        SyncProviderType.WEBDAV -> {
            if (settings.syncWebDavUrl.isBlank()) null
            else WebDavSyncTransport(
                serverUrl = settings.syncWebDavUrl,
                username = settings.syncWebDavUsername,
                password = loadWebDavPassword(context),
                remoteFolder = settings.syncWebDavRemoteFolder
            )
        }
        SyncProviderType.LOCAL_FOLDER -> {
            if (settings.syncLocalFolderUri.isBlank()) null
            else LocalFolderSyncTransport(context.applicationContext, Uri.parse(settings.syncLocalFolderUri))
        }
        SyncProviderType.GOOGLE_DRIVE -> {
            val appCtx = context.applicationContext
            if (!loadGoogleDriveCredentials(appCtx).isSignedIn) null
            else GoogleDriveSyncTransport(
                configuredFolderId = settings.syncGoogleDriveFolderId,
                configuredFolderName = settings.syncGoogleDriveFolderName.ifBlank { "ZNotes" },
                getAccessToken = { force -> getValidGoogleAccessToken(appCtx, force) },
                onRootFolderResolved = { resolvedId ->
                    val sStore = SettingsStore(appCtx)
                    val cur = sStore.load()
                    if (cur.syncProvider == SyncProviderType.GOOGLE_DRIVE && cur.syncGoogleDriveFolderId != resolvedId) {
                        sStore.save(cur.copy(syncGoogleDriveFolderId = resolvedId))
                    }
                }
            )
        }
        SyncProviderType.NONE -> null
    }

    fun runGoogleOAuthSessionAsync(
        session: GoogleDriveAuthClient.LoopbackOAuthSession,
        onResult: (Result<GoogleDriveAuthClient.AuthResult>) -> Unit
    ) {
        uiNetExecutor.execute {
            val res = session.awaitAuthorizationBlocking()
            mainHandler.post { onResult(res) }
        }
    }

    fun testGoogleDriveAsync(
        context: Context,
        creds: GoogleDriveCreds,
        folderId: String,
        folderName: String,
        onResult: (Result<String>) -> Unit
    ) {
        val appCtx = context.applicationContext
        uiNetExecutor.execute {
            val res = runCatching {
                val transport = GoogleDriveSyncTransport(
                    configuredFolderId = folderId,
                    configuredFolderName = folderName.ifBlank { "ZNotes" },
                    getAccessToken = { force ->
                        val now = System.currentTimeMillis()
                        if (!force && creds.accessToken.isNotBlank() && now < creds.expiresAtMs - 60_000L) {
                            creds.accessToken
                        } else if (creds.refreshToken.isNotBlank()) {
                            val fresh = GoogleDriveAuthClient.refreshAccessToken(
                                creds.clientId, creds.clientSecret, creds.refreshToken
                            ).getOrThrow()
                            saveGoogleDriveCredentials(
                                appCtx,
                                creds.copy(
                                    accessToken = fresh.accessToken,
                                    refreshToken = fresh.refreshToken ?: creds.refreshToken,
                                    expiresAtMs = System.currentTimeMillis() + (fresh.expiresInSec * 1000L)
                                )
                            )
                            fresh.accessToken
                        } else {
                            creds.accessToken.ifBlank {
                                throw IllegalStateException("Please sign in with Google first")
                            }
                        }
                    }
                )
                transport.testConnection().getOrThrow()
            }
            mainHandler.post { onResult(res) }
        }
    }

    fun listGoogleDriveFoldersAsync(
        context: Context,
        creds: GoogleDriveCreds,
        parentId: String = "root",
        onResult: (Result<List<GoogleDriveItem>>) -> Unit
    ) {
        val appCtx = context.applicationContext
        uiNetExecutor.execute {
            val res = runCatching {
                val transport = buildTempGoogleTransport(appCtx, creds)
                transport.listSubfolders(parentId).getOrThrow()
            }
            mainHandler.post { onResult(res) }
        }
    }

    fun createGoogleDriveFolderAsync(
        context: Context,
        creds: GoogleDriveCreds,
        name: String,
        parentId: String = "root",
        onResult: (Result<GoogleDriveItem>) -> Unit
    ) {
        val appCtx = context.applicationContext
        uiNetExecutor.execute {
            val res = runCatching {
                val transport = buildTempGoogleTransport(appCtx, creds)
                transport.createSubfolder(name, parentId).getOrThrow()
            }
            mainHandler.post { onResult(res) }
        }
    }

    private fun buildTempGoogleTransport(appCtx: Context, creds: GoogleDriveCreds): GoogleDriveSyncTransport =
        GoogleDriveSyncTransport(
            configuredFolderId = "",
            configuredFolderName = "ZNotes",
            getAccessToken = { force ->
                val now = System.currentTimeMillis()
                if (!force && creds.accessToken.isNotBlank() && now < creds.expiresAtMs - 60_000L) {
                    creds.accessToken
                } else if (creds.refreshToken.isNotBlank()) {
                    val fresh = GoogleDriveAuthClient.refreshAccessToken(
                        creds.clientId, creds.clientSecret, creds.refreshToken
                    ).getOrThrow()
                    saveGoogleDriveCredentials(
                        appCtx,
                        creds.copy(
                            accessToken = fresh.accessToken,
                            refreshToken = fresh.refreshToken ?: creds.refreshToken,
                            expiresAtMs = System.currentTimeMillis() + (fresh.expiresInSec * 1000L)
                        )
                    )
                    fresh.accessToken
                } else {
                    creds.accessToken.ifBlank { throw IllegalStateException("Please sign in with Google first") }
                }
            }
        )

    fun testWebDavAsync(
        serverUrl: String,
        username: String,
        password: String,
        remoteFolder: String,
        onResult: (Result<WebDavTestResult>) -> Unit
    ) {
        uiNetExecutor.execute {
            val res = runCatching {
                val primary = WebDavSyncTransport(serverUrl, username, password, remoteFolder).testConnection()
                if (primary.isSuccess) {
                    return@runCatching WebDavTestResult(primary.getOrThrow())
                }
                // If user entered an email/alias on Nextcloud, resolve canonical OCS user ID and retry
                val lower = serverUrl.lowercase()
                val looksGenericDav = lower.contains("/remote.php/dav/") || lower.contains("/dav/") || lower.contains("/webdav")
                if (!looksGenericDav && username.isNotBlank() && password.isNotBlank()) {
                    val ocs = NextcloudAuthClient.resolveOcsUser(serverUrl, username, password)
                    if (ocs != null && ocs.id.isNotBlank() && ocs.id != username) {
                        val retry = WebDavSyncTransport(serverUrl, ocs.id, password, remoteFolder).testConnection()
                        if (retry.isSuccess) {
                            return@runCatching WebDavTestResult(
                                message = retry.getOrThrow(),
                                resolvedUsername = ocs.id,
                                displayName = ocs.displayName
                            )
                        }
                    }
                }
                throw primary.exceptionOrNull()!!
            }
            mainHandler.post { onResult(res) }
        }
    }

    data class FolderListResult(
        val entries: List<WebDavEntry>,
        val resolvedUsername: String? = null
    )

    fun listRemoteFoldersAsync(
        serverUrl: String,
        username: String,
        password: String,
        relDir: String = "",
        onResult: (Result<FolderListResult>) -> Unit
    ) {
        uiNetExecutor.execute {
            val res = runCatching {
                val primary = WebDavSyncTransport(serverUrl, username, password, "").listSubfolders(relDir)
                if (primary.isSuccess) {
                    return@runCatching FolderListResult(primary.getOrThrow())
                }
                val lower = serverUrl.lowercase()
                val looksGenericDav = lower.contains("/remote.php/dav/") || lower.contains("/dav/") || lower.contains("/webdav")
                if (!looksGenericDav && username.isNotBlank() && password.isNotBlank()) {
                    val ocs = NextcloudAuthClient.resolveOcsUser(serverUrl, username, password)
                    if (ocs != null && ocs.id.isNotBlank() && ocs.id != username) {
                        val retry = WebDavSyncTransport(serverUrl, ocs.id, password, "").listSubfolders(relDir)
                        if (retry.isSuccess) {
                            return@runCatching FolderListResult(retry.getOrThrow(), resolvedUsername = ocs.id)
                        }
                    }
                }
                throw primary.exceptionOrNull()!!
            }
            mainHandler.post { onResult(res) }
        }
    }

    fun createRemoteFolderAsync(
        serverUrl: String,
        username: String,
        password: String,
        relDir: String,
        onResult: (Result<Unit>) -> Unit
    ) {
        uiNetExecutor.execute {
            val res = WebDavSyncTransport(serverUrl, username, password, "").createSubfolder(relDir)
            mainHandler.post { onResult(res) }
        }
    }

    fun startNextcloudLoginFlowAsync(
        serverUrl: String,
        onResult: (Result<NextcloudLoginFlowInit>) -> Unit
    ) {
        uiNetExecutor.execute {
            val res = NextcloudAuthClient.startLoginFlowV2(serverUrl)
            mainHandler.post { onResult(res) }
        }
    }

    fun pollNextcloudLoginFlowAsync(
        pollEndpoint: String,
        token: String,
        onResult: (NextcloudAuthClient.PollOutcome) -> Unit
    ) {
        uiNetExecutor.execute {
            val outcome = NextcloudAuthClient.pollLoginFlowV2(pollEndpoint, token)
            mainHandler.post { onResult(outcome) }
        }
    }

    /**
     * Runs a full two-way sync asynchronously. Safe to invoke from Home, Editor, or Settings;
     * concurrent calls are coalesced cleanly.
     */
    fun syncNowAsync(
        context: Context,
        onProgress: (message: String, step: Int, total: Int) -> Unit = { _, _, _ -> },
        onComplete: (Result<SyncReport>) -> Unit = {}
    ) {
        val appCtx = context.applicationContext
        val currentSettings = SettingsStore(appCtx).load()
        if (!isConfigured(currentSettings)) {
            mainHandler.post { onComplete(Result.failure(IllegalStateException("Sync is not configured"))) }
            return
        }
        if (!syncing.compareAndSet(false, true)) {
            mainHandler.post { onComplete(Result.failure(IllegalStateException("Sync already in progress"))) }
            return
        }
        syncExecutor.execute {
            try {
                val report = syncBlocking(appCtx) { msg, step, total ->
                    mainHandler.post { onProgress(msg, step, total) }
                }
                mainHandler.post { onComplete(Result.success(report)) }
            } catch (t: Throwable) {
                android.util.Log.w("ZNotesSync", "Sync failed", t)
                val latest = SettingsStore(appCtx).load()
                SettingsStore(appCtx).save(
                    latest.copy(syncLastStatus = t.message ?: "Sync failed")
                )
                mainHandler.post { onComplete(Result.failure(t)) }
            } finally {
                syncing.set(false)
            }
        }
    }

    private fun syncBlocking(
        context: Context,
        onProgress: (message: String, step: Int, total: Int) -> Unit
    ): SyncReport {
        val settingsStore = SettingsStore(context)
        val settings = settingsStore.load()
        val transport = buildTransport(context, settings)
            ?: throw IllegalStateException("Sync provider is not configured")
        val libStore = LibraryStore(context)

        onProgress(context.getString(R.string.sync_step_connecting), 0, 1)
        transport.ensureStructure()

        // 1. Load local sync state + hash cache
        val state = loadState(context)
        val hashCache = loadHashCache(context)

        // 2. Read remote manifest (and discover any newly dropped remote files without a manifest)
        onProgress(context.getString(R.string.sync_step_scanning), 0, 1)
        val remoteManifestBytes = transport.readBytes(REMOTE_MANIFEST)
        val remoteManifest = remoteManifestBytes?.let { SyncStateCodec.decodeManifest(it.toString(Charsets.UTF_8)) }
        val remoteFiles = LinkedHashMap<String, SyncFileMeta>()
        if (remoteManifest != null) {
            remoteFiles.putAll(remoteManifest.files)
        } else {
            // Fallback discovery when connecting to a pre-existing folder without sync_manifest.json
            val discovered = transport.listFallbackFiles()
            for (rel in discovered) {
                val bytes = transport.readBytes(rel) ?: continue
                remoteFiles[rel] = SyncFileMeta(
                    path = rel,
                    sha256 = SyncTransport.sha256Hex(bytes),
                    modifiedMs = System.currentTimeMillis(),
                    sizeBytes = bytes.size.toLong()
                )
            }
        }

        // 3. Scan local syncable files
        val localFiles = scanLocalFiles(context, libStore, hashCache)

        // 4. Plan 3-way file actions
        val plan = SyncPlanner.plan(localFiles, remoteFiles, state.files, settings.syncConflictPolicy)
        val activeItems = plan.filter { it.kind != SyncActionKind.NOOP }
        val totalSteps = (activeItems.size + 2).coerceAtLeast(1)

        val finalManifestFiles = LinkedHashMap<String, SyncFileMeta>(remoteFiles)
        val hadLocalLibrary = libStore.exists()
        val localLib = libStore.loadExistingOrEmpty()
        var uploaded = 0
        var downloaded = 0
        var deletedLocal = 0
        var deletedRemote = 0
        var conflicts = 0
        val skipped = plan.count { it.kind == SyncActionKind.NOOP }

        // 5. Execute file transfers
        activeItems.forEachIndexed { idx, item ->
            onProgress(
                context.getString(R.string.sync_step_transferring, idx + 1, activeItems.size),
                idx + 1,
                totalSteps
            )
            when (item.kind) {
                SyncActionKind.UPLOAD -> {
                    val bytes = readLocalPortableBytes(context, libStore, item.path) ?: return@forEachIndexed
                    transport.writeBytes(item.path, bytes)
                    val meta = SyncFileMeta(
                        path = item.path,
                        sha256 = SyncTransport.sha256Hex(bytes),
                        modifiedMs = item.localMeta?.modifiedMs ?: System.currentTimeMillis(),
                        sizeBytes = bytes.size.toLong()
                    )
                    finalManifestFiles[item.path] = meta
                    uploaded++
                }
                SyncActionKind.DOWNLOAD -> {
                    val bytes = transport.readBytes(item.path) ?: return@forEachIndexed
                    writeLocalFile(context, item.path, bytes)
                    val localFile = resolveLocalFile(context, item.path)
                    val hash = SyncTransport.sha256Hex(bytes)
                    val meta = SyncFileMeta(
                        path = item.path,
                        sha256 = hash,
                        modifiedMs = localFile.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis(),
                        sizeBytes = bytes.size.toLong()
                    )
                    finalManifestFiles[item.path] = meta
                    updateHashCacheEntry(hashCache, item.path, localFile, hash)
                    invalidateThumbIfNote(context, item.path)
                    downloaded++
                }
                SyncActionKind.DELETE_REMOTE -> {
                    transport.delete(item.path)
                    finalManifestFiles.remove(item.path)
                    deletedRemote++
                }
                SyncActionKind.DELETE_LOCAL -> {
                    val localFile = resolveLocalFile(context, item.path)
                    localFile.delete()
                    hashCache.remove(item.path)
                    finalManifestFiles.remove(item.path)
                    invalidateThumbIfNote(context, item.path)
                    deletedLocal++
                }
                SyncActionKind.CONFLICT_DUPLICATE -> {
                    handleConflictDuplicate(
                        context = context,
                        libStore = libStore,
                        transport = transport,
                        localLib = localLib,
                        item = item,
                        finalManifestFiles = finalManifestFiles,
                        hashCache = hashCache
                    )
                    conflicts++
                }
                SyncActionKind.NOOP -> Unit
            }
        }

        // 6. Three-way Library metadata merge
        onProgress(context.getString(R.string.sync_step_merging), activeItems.size + 1, totalSteps)
        val remoteLibBytes = transport.readBytes(REMOTE_LIBRARY)
        val remoteLib = remoteLibBytes?.let {
            runCatching { LibraryCodec.read(ByteArrayInputStream(it)) }.getOrNull()
        }
        val baseLib = state.baseLibraryJson?.let {
            runCatching { LibraryCodec.read(ByteArrayInputStream(it.toByteArray(Charsets.UTF_8))) }.getOrNull()
        }
        val freshlySeeded = remoteLib == null && !hadLocalLibrary && localLib.notes.isEmpty() && localLib.folders.isEmpty()
        val mergedLib = when {
            remoteLib != null -> LibraryMerger.merge(localLib, remoteLib, baseLib)
            freshlySeeded -> libStore.load() // Brand-new local + brand-new empty remote: seed Welcome note once
            else -> localLib
        }
        if (freshlySeeded) {
            for (n in mergedLib.notes) {
                val rel = "notes/${n.id}.onote"
                if (rel !in finalManifestFiles) {
                    val bytes = readLocalPortableBytes(context, libStore, rel) ?: continue
                    transport.writeBytes(rel, bytes)
                    val hash = SyncTransport.sha256Hex(bytes)
                    val f = resolveLocalFile(context, rel)
                    finalManifestFiles[rel] = SyncFileMeta(
                        path = rel,
                        sha256 = hash,
                        modifiedMs = f.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis(),
                        sizeBytes = bytes.size.toLong()
                    )
                    updateHashCacheEntry(hashCache, rel, f, hash)
                    uploaded++
                }
            }
        }

        // Ensure every downloaded notes/<id>.onote has a corresponding Library entry
        val finalLib = ensureOrphanNotesRegistered(context, mergedLib, finalManifestFiles.keys)
        libStore.save(finalLib)
        val mergedLibBytes = ByteArrayOutputStream().also { LibraryCodec.write(finalLib, it) }.toByteArray()
        transport.writeBytes(REMOTE_LIBRARY, mergedLibBytes)

        // 7. Optional portable settings sync
        var settingsSynced = false
        var latestSettings = settingsStore.load()
        var nextSettingsHash = state.lastSettingsHash
        if (latestSettings.syncIncludeSettings) {
            val localPortable = SettingsSyncHelper.toPortableSettings(latestSettings)
            val localPortableBytes = ByteArrayOutputStream().also { SettingsCodec.write(localPortable, it) }.toByteArray()
            val localPortableHash = SyncTransport.sha256Hex(localPortableBytes)

            val remoteSettingsBytes = transport.readBytes(REMOTE_SETTINGS)
            val remoteSettingsHash = remoteSettingsBytes?.let { SyncTransport.sha256Hex(it) }

            when {
                remoteSettingsBytes == null -> {
                    transport.writeBytes(REMOTE_SETTINGS, localPortableBytes)
                    nextSettingsHash = localPortableHash
                    settingsSynced = true
                }
                remoteSettingsHash == localPortableHash -> {
                    nextSettingsHash = localPortableHash
                }
                state.lastSettingsHash != null && localPortableHash == state.lastSettingsHash -> {
                    // Remote settings changed while local untouched -> pull remote portable settings
                    val parsedRemote = runCatching {
                        SettingsCodec.read(ByteArrayInputStream(remoteSettingsBytes))
                    }.getOrNull()
                    if (parsedRemote != null) {
                        latestSettings = SettingsSyncHelper.applyPortableOntoLocal(latestSettings, parsedRemote)
                        settingsStore.save(latestSettings)
                        nextSettingsHash = remoteSettingsHash
                        settingsSynced = true
                    }
                }
                else -> {
                    // Local settings changed (or first sync with local edits) -> upload local portable settings
                    transport.writeBytes(REMOTE_SETTINGS, localPortableBytes)
                    nextSettingsHash = localPortableHash
                    settingsSynced = true
                }
            }
        }

        // 8. Persist remote manifest & local 3-way base snapshot
        val now = System.currentTimeMillis()
        val manifest = SyncManifest(version = 1, updatedMs = now, files = finalManifestFiles)
        transport.writeBytes(REMOTE_MANIFEST, SyncStateCodec.encodeManifest(manifest).toByteArray(Charsets.UTF_8))

        val nextState = SyncStateSnapshot(
            version = 1,
            lastSyncMs = now,
            files = finalManifestFiles,
            baseLibraryJson = mergedLibBytes.toString(Charsets.UTF_8),
            lastSettingsHash = nextSettingsHash
        )
        saveState(context, nextState)
        saveHashCache(context, hashCache)

        val report = SyncReport(
            uploaded = uploaded,
            downloaded = downloaded,
            deletedLocal = deletedLocal,
            deletedRemote = deletedRemote,
            conflicts = conflicts,
            skipped = skipped,
            syncedAtMs = now,
            settingsSynced = settingsSynced
        )
        val statusMsg = formatReportSummary(context, report)
        settingsStore.save(
            settingsStore.load().copy(
                syncLastTimestampMs = now,
                syncLastStatus = statusMsg
            )
        )
        return report
    }

    private fun handleConflictDuplicate(
        context: Context,
        libStore: LibraryStore,
        transport: SyncTransport,
        localLib: Library,
        item: com.zerokun265.znotes.core.SyncPlanItem,
        finalManifestFiles: MutableMap<String, SyncFileMeta>,
        hashCache: MutableMap<String, CachedHash>
    ) {
        val remoteBytes = transport.readBytes(item.path) ?: return
        if (item.path.startsWith("notes/") && item.path.endsWith(".onote")) {
            val origNoteId = item.path.removePrefix("notes/").removeSuffix(".onote")
            val localPortable = readLocalPortableBytes(context, libStore, item.path)
            if (localPortable != null) {
                val origNote = localLib.note(origNoteId)
                val ts = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
                val baseTitle = origNote?.title ?: origNoteId
                val conflictTitle = "$baseTitle (${context.getString(R.string.sync_conflict_suffix)} $ts)"
                val conflictNote = localLib.createNote(
                    title = conflictTitle,
                    folderId = origNote?.folderId,
                    tagIds = origNote?.tagIds.orEmpty(),
                    kind = origNote?.kind ?: NoteKind.NOTEBOOK,
                    template = origNote?.template ?: com.zerokun265.znotes.core.PageTemplate.PLAIN,
                    patternSpacing = origNote?.patternSpacing ?: com.zerokun265.znotes.core.TemplateSpec.DEFAULT_SPACING,
                    patternColor = origNote?.patternColor ?: "#FF808080",
                    paperColor = origNote?.paperColor ?: "#FFFFFFFF",
                    pageCount = origNote?.pageCount ?: 1,
                    cover = origNote?.cover ?: com.zerokun265.znotes.core.CoverStyle.NONE
                )
                val conflictRel = "notes/${conflictNote.id}.onote"
                writeLocalFile(context, conflictRel, localPortable)
                transport.writeBytes(conflictRel, localPortable)
                val conflictHash = SyncTransport.sha256Hex(localPortable)
                val conflictFile = resolveLocalFile(context, conflictRel)
                finalManifestFiles[conflictRel] = SyncFileMeta(
                    path = conflictRel,
                    sha256 = conflictHash,
                    modifiedMs = conflictFile.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis(),
                    sizeBytes = localPortable.size.toLong()
                )
                updateHashCacheEntry(hashCache, conflictRel, conflictFile, conflictHash)
            }
        }
        // Now save remote version cleanly to item.path
        writeLocalFile(context, item.path, remoteBytes)
        val localFile = resolveLocalFile(context, item.path)
        val rHash = SyncTransport.sha256Hex(remoteBytes)
        finalManifestFiles[item.path] = SyncFileMeta(
            path = item.path,
            sha256 = rHash,
            modifiedMs = localFile.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis(),
            sizeBytes = remoteBytes.size.toLong()
        )
        updateHashCacheEntry(hashCache, item.path, localFile, rHash)
        invalidateThumbIfNote(context, item.path)
    }

    private fun ensureOrphanNotesRegistered(context: Context, library: Library, syncedPaths: Set<String>): Library {
        val knownIds = library.notes.map { it.id }.toHashSet()
        val extras = ArrayList<com.zerokun265.znotes.core.Note>()
        for (path in syncedPaths) {
            if (!path.startsWith("notes/") || !path.endsWith(".onote")) continue
            val id = path.removePrefix("notes/").removeSuffix(".onote")
            if (id in knownIds) continue
            val f = resolveLocalFile(context, path)
            if (!f.exists()) continue
            val doc = runCatching { f.inputStream().use { NoteCodec.readDoc(it) } }.getOrNull() ?: continue
            extras.add(
                com.zerokun265.znotes.core.Note(
                    id = id,
                    title = id,
                    modified = f.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis(),
                    created = f.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis(),
                    kind = doc.kind,
                    template = doc.defaultTemplate.template,
                    patternSpacing = doc.defaultTemplate.spacing,
                    pageCount = doc.pages.size,
                    cover = doc.cover
                )
            )
        }
        return if (extras.isEmpty()) library else Library(library.folders, library.notes + extras, library.tags)
    }

    private fun scanLocalFiles(
        context: Context,
        libStore: LibraryStore,
        hashCache: MutableMap<String, CachedHash>
    ): Map<String, SyncFileMeta> {
        val out = LinkedHashMap<String, SyncFileMeta>()
        val root = context.filesDir
        for (sub in SyncTransport.SYNC_SUBDIRS) {
            val dir = File(root, sub)
            if (!dir.isDirectory) continue
            val files = dir.listFiles()?.filter { it.isFile } ?: continue
            for (f in files) {
                val name = f.name
                if (name.endsWith(".tmp")) continue
                if (sub == "notes" && !name.endsWith(".onote")) continue // sidecar PDFs are materialized inside .onote on upload
                val rel = "$sub/$name"
                val mtime = f.lastModified()
                val size = f.length()
                val cached = hashCache[rel]
                val hash = if (cached != null && cached.mtime == mtime && cached.size == size) {
                    cached.sha256
                } else {
                    val portable = readLocalPortableBytes(context, libStore, rel) ?: continue
                    val h = SyncTransport.sha256Hex(portable)
                    hashCache[rel] = CachedHash(mtime, size, h)
                    h
                }
                out[rel] = SyncFileMeta(path = rel, sha256 = hash, modifiedMs = mtime, sizeBytes = size)
            }
        }
        return out
    }

    private fun readLocalPortableBytes(context: Context, libStore: LibraryStore, relPath: String): ByteArray? {
        val f = resolveLocalFile(context, relPath)
        if (!f.exists()) return null
        if (relPath.startsWith("notes/") && relPath.endsWith(".onote")) {
            val raw = runCatching { f.readBytes() }.getOrNull() ?: return null
            // Check if this .onote references a local sidecar PDF; if so, materialize into a portable .onote
            val doc = runCatching { NoteCodec.readDoc(ByteArrayInputStream(raw)) }.getOrNull() ?: return raw
            val hasSidecar = doc.pages.any { it.pdfAssetPath?.startsWith(LibraryStore.PDF_SIDECAR_PREFIX) == true }
            if (!hasSidecar) return raw
            val materialized = libStore.materializeForExport(doc)
            return ByteArrayOutputStream().also { NoteCodec.writeDoc(materialized, it) }.toByteArray()
        }
        return runCatching { f.readBytes() }.getOrNull()
    }

    private fun resolveLocalFile(context: Context, relPath: String): File {
        val clean = relPath.trim('/').replace('\\', '/')
        require(!clean.contains("..")) { "Invalid sync path: $relPath" }
        return File(context.filesDir, clean)
    }

    private fun writeLocalFile(context: Context, relPath: String, bytes: ByteArray) {
        val target = resolveLocalFile(context, relPath)
        target.parentFile?.mkdirs()
        atomicWrite(target, bytes)
    }

    private fun atomicWrite(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
    }

    private fun invalidateThumbIfNote(context: Context, relPath: String) {
        if (relPath.startsWith("notes/") && relPath.endsWith(".onote")) {
            val id = relPath.removePrefix("notes/").removeSuffix(".onote")
            ThumbnailCache.invalidate(context, id)
        }
    }

    private fun loadState(context: Context): SyncStateSnapshot {
        val f = File(context.filesDir, STATE_FILE)
        if (!f.exists()) return SyncStateSnapshot()
        return runCatching { SyncStateCodec.decodeState(f.readText(Charsets.UTF_8)) }
            .getOrDefault(SyncStateSnapshot())
    }

    private fun saveState(context: Context, state: SyncStateSnapshot) {
        val f = File(context.filesDir, STATE_FILE)
        atomicWrite(f, SyncStateCodec.encodeState(state).toByteArray(Charsets.UTF_8))
    }

    private data class CachedHash(val mtime: Long, val size: Long, val sha256: String)

    private fun updateHashCacheEntry(cache: MutableMap<String, CachedHash>, rel: String, f: File, sha256: String) {
        cache[rel] = CachedHash(f.lastModified(), f.length(), sha256)
    }

    private fun loadHashCache(context: Context): MutableMap<String, CachedHash> {
        val f = File(context.filesDir, HASH_CACHE_FILE)
        val out = HashMap<String, CachedHash>()
        if (!f.exists()) return out
        runCatching {
            val root = JSONObject(f.readText(Charsets.UTF_8))
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val o = root.optJSONObject(k) ?: continue
                out[k] = CachedHash(o.optLong("m", 0L), o.optLong("s", 0L), o.optString("h", ""))
            }
        }
        return out
    }

    private fun saveHashCache(context: Context, cache: Map<String, CachedHash>) {
        val root = JSONObject()
        cache.forEach { (k, v) ->
            root.put(k, JSONObject().put("m", v.mtime).put("s", v.size).put("h", v.sha256))
        }
        atomicWrite(File(context.filesDir, HASH_CACHE_FILE), root.toString().toByteArray(Charsets.UTF_8))
    }

    fun formatReportSummary(context: Context, report: SyncReport): String {
        if (report.totalChanges == 0 && !report.settingsSynced) {
            return context.getString(R.string.sync_up_to_date)
        }
        val parts = ArrayList<String>()
        if (report.uploaded > 0) parts.add("↑${report.uploaded}")
        if (report.downloaded > 0) parts.add("↓${report.downloaded}")
        if (report.deletedLocal + report.deletedRemote > 0) parts.add("−${report.deletedLocal + report.deletedRemote}")
        if (report.conflicts > 0) parts.add(context.getString(R.string.sync_conflicts_short, report.conflicts))
        if (report.settingsSynced && parts.isEmpty()) parts.add(context.getString(R.string.sync_settings_updated))
        return context.getString(R.string.sync_done_summary, parts.joinToString(" · "))
    }
}
