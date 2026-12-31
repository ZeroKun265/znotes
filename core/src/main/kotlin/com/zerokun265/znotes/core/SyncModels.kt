package com.zerokun265.znotes.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class SyncProviderType {
    NONE,
    WEBDAV,
    LOCAL_FOLDER,
    GOOGLE_DRIVE
}

@Serializable
enum class SyncConflictPolicy {
    KEEP_BOTH,
    NEWEST_WINS,
    LOCAL_WINS,
    REMOTE_WINS
}

enum class SyncActionKind {
    UPLOAD,
    DOWNLOAD,
    DELETE_REMOTE,
    DELETE_LOCAL,
    CONFLICT_DUPLICATE,
    NOOP
}

@Serializable
data class SyncFileMeta(
    val path: String,
    val sha256: String,
    val modifiedMs: Long,
    val sizeBytes: Long
)

/** Stored locally in `filesDir/sync_state.json` to enable true 3-way sync & deletion tracking. */
@Serializable
data class SyncStateSnapshot(
    val version: Int = 1,
    val lastSyncMs: Long = 0L,
    val files: Map<String, SyncFileMeta> = emptyMap(),
    val baseLibraryJson: String? = null,
    val lastSettingsHash: String? = null
)

/** Stored on the remote sync target as `sync_manifest.json` for single-request diffing. */
@Serializable
data class SyncManifest(
    val version: Int = 1,
    val updatedMs: Long = 0L,
    val files: Map<String, SyncFileMeta> = emptyMap()
)

data class SyncPlanItem(
    val path: String,
    val kind: SyncActionKind,
    val localMeta: SyncFileMeta? = null,
    val remoteMeta: SyncFileMeta? = null
)

data class SyncReport(
    val uploaded: Int = 0,
    val downloaded: Int = 0,
    val deletedLocal: Int = 0,
    val deletedRemote: Int = 0,
    val conflicts: Int = 0,
    val skipped: Int = 0,
    val syncedAtMs: Long = 0L,
    val settingsSynced: Boolean = false
) {
    val totalChanges: Int get() = uploaded + downloaded + deletedLocal + deletedRemote + conflicts
}

object SyncStateCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    fun encodeState(state: SyncStateSnapshot): String =
        json.encodeToString(SyncStateSnapshot.serializer(), state)

    fun decodeState(raw: String): SyncStateSnapshot =
        runCatching { json.decodeFromString(SyncStateSnapshot.serializer(), raw) }
            .getOrDefault(SyncStateSnapshot())

    fun encodeManifest(manifest: SyncManifest): String =
        json.encodeToString(SyncManifest.serializer(), manifest)

    fun decodeManifest(raw: String): SyncManifest? =
        runCatching { json.decodeFromString(SyncManifest.serializer(), raw) }.getOrNull()
}

/**
 * Normalizes Nextcloud & generic WebDAV endpoints cleanly.
 *
 * - If the user pastes a Nextcloud base URL (e.g. `https://cloud.example.com`) with username `alice`
 *   and remote folder `ZNotes`, builds `https://cloud.example.com/remote.php/dav/files/alice/ZNotes/`.
 * - If the URL already contains `/dav/` or `/webdav` (generic WebDAV or full Nextcloud DAV URL),
 *   appends the optional remote folder cleanly without duplicating segments.
 */
object SyncUrlHelper {

    /** Cleans a user-entered remote folder path (e.g. `"/My Notes/Uni/"` -> `"My Notes/Uni"`). */
    fun normalizeRemoteFolder(remoteFolder: String): String =
        remoteFolder.trim().replace('\\', '/').trim('/')
            .split('/')
            .filter { it.isNotBlank() && it != "." && it != ".." }
            .joinToString("/")

    /**
     * Builds the root WebDAV directory URL (WITHOUT any remote sync subfolder appended),
     * used for browsing the user's Nextcloud/WebDAV root in the folder picker.
     */
    fun buildWebDavRootUrl(serverUrl: String, username: String): String {
        var base = serverUrl.trim().trimEnd('/')
        if (base.isEmpty()) return ""
        if (!base.startsWith("http://", ignoreCase = true) && !base.startsWith("https://", ignoreCase = true)) {
            base = "https://$base"
        }
        val lower = base.lowercase()
        val isFullDav = lower.contains("/remote.php/dav/") || lower.contains("/remote.php/webdav") ||
            lower.contains("/dav/") || lower.contains("/webdav")

        val davRoot = if (isFullDav) {
            base
        } else {
            val cleanBase = NextcloudProtocol.normalizeServerBase(base)
            val userSeg = encodePathSegment(username.trim())
            if (userSeg.isNotEmpty()) "$cleanBase/remote.php/dav/files/$userSeg" else cleanBase
        }
        return "$davRoot/"
    }

    fun buildWebDavBaseUrl(serverUrl: String, username: String, remoteFolder: String): String {
        val rootWithSlash = buildWebDavRootUrl(serverUrl, username)
        if (rootWithSlash.isEmpty()) return ""
        val davRoot = rootWithSlash.trimEnd('/')
        val cleanFolder = normalizeRemoteFolder(remoteFolder)
            .split('/')
            .filter { it.isNotBlank() }
            .joinToString("/") { encodePathSegment(it) }

        val joined = if (cleanFolder.isEmpty()) {
            davRoot
        } else if (davRoot.endsWith("/$cleanFolder", ignoreCase = true)) {
            davRoot
        } else {
            "$davRoot/$cleanFolder"
        }
        return "$joined/"
    }

    /**
     * Returns the first URL path segment index that should be created via `MKCOL`.
     * Handles root and subpath Nextcloud deployments (e.g. `/nextcloud/remote.php/dav/files/alice/ZNotes`).
     */
    fun davMkcolStartSegmentIndex(segments: List<String>): Int {
        for (i in 0..segments.size - 4) {
            if (segments[i].equals("remote.php", ignoreCase = true) &&
                segments[i + 1].equals("dav", ignoreCase = true) &&
                segments[i + 2].equals("files", ignoreCase = true)
            ) {
                return i + 4
            }
        }
        for (i in 0..segments.size - 2) {
            if (segments[i].equals("remote.php", ignoreCase = true) &&
                segments[i + 1].equals("webdav", ignoreCase = true)
            ) {
                return i + 2
            }
        }
        return (segments.size - 2).coerceAtLeast(0)
    }

    fun resolveChildUrl(baseUrlWithSlash: String, relPath: String): String {
        val base = if (baseUrlWithSlash.endsWith("/")) baseUrlWithSlash else "$baseUrlWithSlash/"
        val encoded = relPath.trim('/').split('/').filter { it.isNotBlank() && it != "." && it != ".." }
            .joinToString("/") { encodePathSegment(it) }
        return base + encoded
    }

    fun encodePathSegment(segment: String): String {
        val sb = StringBuilder(segment.length)
        for (b in segment.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            val safe = (c in 'A'.code..'Z'.code) || (c in 'a'.code..'z'.code) ||
                (c in '0'.code..'9'.code) || c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
            if (safe) sb.append(c.toChar())
            else sb.append(String.format("%%%02X", c))
        }
        return sb.toString()
    }
}
