package com.zerokun265.znotes

import com.zerokun265.znotes.core.GoogleDriveItem
import com.zerokun265.znotes.core.GoogleDriveProtocol
import com.zerokun265.znotes.core.SyncUrlHelper
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.ProtocolException
import java.net.URL
import java.util.UUID

/**
 * Pure-JDK Google Drive REST API v3 [SyncTransport] (zero third-party SDKs).
 *
 * Uses `drive.file` scope (visible folder inside "My Drive" such as `/ZNotes`),
 * automatic OAuth 2.0 access-token refresh on expiry or 401, multipart creates,
 * in-place media updates, and interactive folder browsing/creation.
 */
class GoogleDriveSyncTransport(
    private val configuredFolderId: String,
    private val configuredFolderName: String,
    private val getAccessToken: (forceRefresh: Boolean) -> String,
    private val onRootFolderResolved: (folderId: String) -> Unit = {}
) : SyncTransport {

    private var resolvedRootFolderId: String? = configuredFolderId.takeIf { it.isNotBlank() }
    private val dirIdCache = HashMap<String, String>()
    private val fileIdCache = HashMap<String, String>()

    override fun testConnection(): Result<String> = runCatching {
        val token = getAccessToken(false)
        val user = GoogleDriveAuthClient.fetchAboutUser(token).getOrElse {
            val fresh = getAccessToken(true)
            GoogleDriveAuthClient.fetchAboutUser(fresh).getOrThrow()
        }
        val rootId = ensureRootFolderId()
        "Connected as ${user.email} (folder $rootId)"
    }

    override fun ensureStructure() {
        dirIdCache.clear()
        fileIdCache.clear()
        val rootId = ensureRootFolderId()
        dirIdCache[""] = rootId
        for (sub in SyncTransport.SYNC_SUBDIRS) {
            ensureSubDir(sub)
        }
    }

    /** Lists accessible subfolders under [parentId] (`"root"` for My Drive root). */
    fun listSubfolders(parentId: String = "root"): Result<List<GoogleDriveItem>> = runCatching {
        val q = GoogleDriveProtocol.buildChildQuery(
            parentId = parentId.ifBlank { "root" },
            mimeType = GoogleDriveProtocol.FOLDER_MIME_TYPE
        )
        listAllFilesMatching(q).sortedBy { it.name.lowercase() }
    }

    /** Creates a new Drive folder named [name] under [parentId]. */
    fun createSubfolder(name: String, parentId: String = "root"): Result<GoogleDriveItem> = runCatching {
        val cleanName = SyncUrlHelper.normalizeRemoteFolder(name)
        require(cleanName.isNotEmpty()) { "Folder name is empty" }
        val metaJson = GoogleDriveProtocol.buildCreateFolderMetadataJson(cleanName, parentId.ifBlank { "root" })
        val url = "${GoogleDriveProtocol.DRIVE_API_BASE}/files?fields=id,name,mimeType,size,modifiedTime"
        val (code, bytes) = executeDriveRequest(
            method = "POST",
            urlStr = url,
            body = metaJson.toByteArray(Charsets.UTF_8),
            contentType = "application/json; charset=utf-8"
        )
        val text = bytes.toString(Charsets.UTF_8)
        if (code !in 200..299) {
            throw IOException(GoogleDriveProtocol.parseErrorMessage(text) ?: "Could not create Drive folder (HTTP $code)")
        }
        GoogleDriveProtocol.parseFileItem(text)
            ?: throw IOException("Google Drive returned invalid folder metadata")
    }

    override fun readBytes(relPath: String): ByteArray? {
        val fileId = findFileId(relPath) ?: return null
        val url = "${GoogleDriveProtocol.DRIVE_API_BASE}/files/${SyncUrlHelper.encodePathSegment(fileId)}?alt=media"
        val (code, bytes) = executeDriveRequest("GET", url)
        return when (code) {
            in 200..299 -> bytes
            404 -> {
                fileIdCache.remove(relPath)
                null
            }
            else -> throw IOException(
                "Google Drive download $relPath failed: " +
                    (GoogleDriveProtocol.parseErrorMessage(bytes.toString(Charsets.UTF_8)) ?: "HTTP $code")
            )
        }
    }

    override fun writeBytes(relPath: String, bytes: ByteArray) {
        val (dirRel, fileName) = splitRelPath(relPath)
        val parentId = if (dirRel.isEmpty()) ensureRootFolderId() else ensureSubDir(dirRel)
        val mime = if (fileName.endsWith(".json")) "application/json" else "application/octet-stream"
        val existingId = findFileId(relPath)

        if (existingId != null) {
            val url = "${GoogleDriveProtocol.DRIVE_UPLOAD_BASE}/files/${SyncUrlHelper.encodePathSegment(existingId)}?uploadType=media&fields=id,name,mimeType,size"
            val (code, respBytes) = executeDriveRequest(
                method = "PATCH",
                urlStr = url,
                body = bytes,
                contentType = mime
            )
            if (code in 200..299) return
            if (code != 404) {
                throw IOException(
                    "Google Drive update $relPath failed: " +
                        (GoogleDriveProtocol.parseErrorMessage(respBytes.toString(Charsets.UTF_8)) ?: "HTTP $code")
                )
            }
            // If 404 (remotely removed after cache), fall through to create
            fileIdCache.remove(relPath)
        }

        val boundary = "znotes_${UUID.randomUUID().toString().replace("-", "")}"
        val metaJson = GoogleDriveProtocol.buildCreateFileMetadataJson(fileName, parentId, mime)
        val payload = ByteArrayOutputStream(bytes.size + metaJson.length + 256).apply {
            write("--$boundary\r\n".toByteArray(Charsets.ISO_8859_1))
            write("Content-Type: application/json; charset=UTF-8\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
            write(metaJson.toByteArray(Charsets.UTF_8))
            write("\r\n--$boundary\r\n".toByteArray(Charsets.ISO_8859_1))
            write("Content-Type: $mime\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
            write(bytes)
            write("\r\n--$boundary--\r\n".toByteArray(Charsets.ISO_8859_1))
        }.toByteArray()

        val url = "${GoogleDriveProtocol.DRIVE_UPLOAD_BASE}/files?uploadType=multipart&fields=id,name,mimeType,size"
        val (code, respBytes) = executeDriveRequest(
            method = "POST",
            urlStr = url,
            body = payload,
            contentType = "multipart/related; boundary=$boundary"
        )
        val text = respBytes.toString(Charsets.UTF_8)
        if (code !in 200..299) {
            throw IOException(
                "Google Drive upload $relPath failed: " +
                    (GoogleDriveProtocol.parseErrorMessage(text) ?: "HTTP $code")
            )
        }
        GoogleDriveProtocol.parseFileItem(text)?.let { fileIdCache[relPath] = it.id }
    }

    override fun delete(relPath: String) {
        val fileId = findFileId(relPath) ?: return
        val url = "${GoogleDriveProtocol.DRIVE_API_BASE}/files/${SyncUrlHelper.encodePathSegment(fileId)}"
        val (code, respBytes) = executeDriveRequest("DELETE", url)
        fileIdCache.remove(relPath)
        if (code !in 200..299 && code != 404) {
            throw IOException(
                "Google Drive delete $relPath failed: " +
                    (GoogleDriveProtocol.parseErrorMessage(respBytes.toString(Charsets.UTF_8)) ?: "HTTP $code")
            )
        }
    }

    override fun listFallbackFiles(): List<String> {
        val out = ArrayList<String>()
        for (sub in SyncTransport.SYNC_SUBDIRS) {
            val dirId = dirIdCache[sub] ?: findChildFolder(ensureRootFolderId(), sub)?.id?.also { dirIdCache[sub] = it } ?: continue
            val q = GoogleDriveProtocol.buildChildQuery(parentId = dirId, excludeFolders = true)
            val items = runCatching { listAllFilesMatching(q) }.getOrDefault(emptyList())
            for (item in items) {
                if (item.name.isNotBlank() && !item.name.endsWith(".tmp")) {
                    val rel = "$sub/${item.name}"
                    fileIdCache[rel] = item.id
                    out.add(rel)
                }
            }
        }
        return out.distinct()
    }

    private fun ensureRootFolderId(): String {
        resolvedRootFolderId?.let { existing ->
            // Verify configured folder ID still exists and isn't trashed
            if (existing == "root") return "root"
            val url = "${GoogleDriveProtocol.DRIVE_API_BASE}/files/${SyncUrlHelper.encodePathSegment(existing)}?fields=id,name,trashed"
            val (code, bytes) = executeDriveRequest("GET", url)
            if (code in 200..299 && !bytes.toString(Charsets.UTF_8).contains("\"trashed\": true")) {
                return existing
            }
            resolvedRootFolderId = null
        }

        val targetName = SyncUrlHelper.normalizeRemoteFolder(configuredFolderName).ifBlank { "ZNotes" }
        val segments = targetName.split('/').filter { it.isNotBlank() }
        var curParent = "root"
        for (seg in segments) {
            val found = findChildFolder(curParent, seg)
            curParent = found?.id ?: createSubfolder(seg, curParent).getOrThrow().id
        }
        resolvedRootFolderId = curParent
        onRootFolderResolved(curParent)
        return curParent
    }

    private fun ensureSubDir(subName: String): String {
        dirIdCache[subName]?.let { return it }
        val rootId = ensureRootFolderId()
        val found = findChildFolder(rootId, subName)
        val id = found?.id ?: createSubfolder(subName, rootId).getOrThrow().id
        dirIdCache[subName] = id
        return id
    }

    private fun findChildFolder(parentId: String, name: String): GoogleDriveItem? {
        val q = GoogleDriveProtocol.buildChildQuery(
            parentId = parentId,
            name = name,
            mimeType = GoogleDriveProtocol.FOLDER_MIME_TYPE
        )
        return listAllFilesMatching(q, maxPages = 1).firstOrNull()
    }

    private fun findFileId(relPath: String): String? {
        fileIdCache[relPath]?.let { return it }
        val (dirRel, fileName) = splitRelPath(relPath)
        val parentId = if (dirRel.isEmpty()) {
            ensureRootFolderId()
        } else {
            dirIdCache[dirRel] ?: findChildFolder(ensureRootFolderId(), dirRel)?.id?.also { dirIdCache[dirRel] = it } ?: return null
        }
        val q = GoogleDriveProtocol.buildChildQuery(parentId = parentId, name = fileName, excludeFolders = true)
        val item = listAllFilesMatching(q, maxPages = 1).firstOrNull() ?: return null
        fileIdCache[relPath] = item.id
        return item.id
    }

    private fun listAllFilesMatching(query: String, maxPages: Int = 20): List<GoogleDriveItem> {
        val out = ArrayList<GoogleDriveItem>()
        var pageToken: String? = null
        var page = 0
        do {
            val url = GoogleDriveProtocol.buildListFilesUrl(query, pageToken = pageToken)
            val (code, bytes) = executeDriveRequest("GET", url)
            val text = bytes.toString(Charsets.UTF_8)
            if (code !in 200..299) {
                throw IOException(GoogleDriveProtocol.parseErrorMessage(text) ?: "Google Drive list failed (HTTP $code)")
            }
            val parsed = GoogleDriveProtocol.parseFileListPage(text)
            out.addAll(parsed.files)
            pageToken = parsed.nextPageToken
            page++
        } while (!pageToken.isNullOrBlank() && page < maxPages)
        return out
    }

    private fun executeDriveRequest(
        method: String,
        urlStr: String,
        body: ByteArray? = null,
        contentType: String? = null
    ): Pair<Int, ByteArray> {
        var token = getAccessToken(false)
        val first = runSingleRequest(method, urlStr, token, body, contentType)
        if (first.first == 401) {
            token = getAccessToken(true)
            return runSingleRequest(method, urlStr, token, body, contentType)
        }
        return first
    }

    private fun runSingleRequest(
        method: String,
        urlStr: String,
        accessToken: String,
        body: ByteArray?,
        contentType: String?
    ): Pair<Int, ByteArray> {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
        } catch (_: ProtocolException) {
            // Android API 26-28 fallback for PATCH -> POST + X-HTTP-Method-Override
            conn.requestMethod = "POST"
            conn.setRequestProperty("X-HTTP-Method-Override", method)
        }
        conn.connectTimeout = 15_000
        conn.readTimeout = 45_000
        conn.setRequestProperty("User-Agent", USER_AGENT)
        conn.setRequestProperty("Authorization", "Bearer $accessToken")
        if (body != null) {
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(body.size)
            contentType?.let { conn.setRequestProperty("Content-Type", it) }
        }
        return try {
            if (body != null) {
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val data = stream?.use { it.readBytes() } ?: ByteArray(0)
            code to data
        } finally {
            conn.disconnect()
        }
    }

    private fun splitRelPath(relPath: String): Pair<String, String> {
        val clean = relPath.trim('/')
        val slash = clean.lastIndexOf('/')
        return if (slash < 0) "" to clean else clean.substring(0, slash) to clean.substring(slash + 1)
    }

    companion object {
        private const val USER_AGENT = "ZNotes-Android/0.4"
    }
}
