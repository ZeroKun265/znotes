package com.zerokun265.znotes

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException

/**
 * Android Storage Access Framework (SAF) Local Folder sync transport.
 *
 * Syncs individual `.onote` files, `library.json`, `sync_manifest.json`, and custom media
 * directly into any user-picked folder (e.g. a Syncthing, FolderSync, Nextcloud Android,
 * or SD/USB folder) using built-in [DocumentsContract] with zero third-party dependencies.
 */
class LocalFolderSyncTransport(
    private val context: Context,
    private val treeUri: Uri
) : SyncTransport {

    private val cr = context.contentResolver
    private val rootDocId: String = DocumentsContract.getTreeDocumentId(treeUri)
    private val dirIdCache = HashMap<String, String>()

    override fun testConnection(): Result<String> = runCatching {
        val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
        cr.query(rootDocUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            if (!c.moveToFirst()) throw IOException("Selected folder is no longer accessible")
            val name = c.getString(0) ?: "Folder"
            "Accessible: $name"
        } ?: throw IOException("Cannot query selected folder (permission revoked?)")
    }

    override fun ensureStructure() {
        dirIdCache.clear()
        dirIdCache[""] = rootDocId
        for (sub in SyncTransport.SYNC_SUBDIRS) {
            ensureSubDir(sub)
        }
    }

    override fun readBytes(relPath: String): ByteArray? {
        val docUri = findFileUri(relPath) ?: return null
        return cr.openInputStream(docUri)?.use { it.readBytes() }
    }

    override fun writeBytes(relPath: String, bytes: ByteArray) {
        val (dirRel, fileName) = splitRelPath(relPath)
        val parentDocId = if (dirRel.isEmpty()) rootDocId else ensureSubDir(dirRel)
        val existingUri = findChild(parentDocId, fileName)?.first
        val targetUri = existingUri ?: run {
            val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
            val mime = if (fileName.endsWith(".json")) "application/json" else "application/octet-stream"
            DocumentsContract.createDocument(cr, parentUri, mime, fileName)
                ?: throw IOException("Could not create $relPath in sync folder")
        }
        cr.openOutputStream(targetUri, "wt")?.use { out ->
            out.write(bytes)
        } ?: throw IOException("Could not write $relPath in sync folder")
    }

    override fun delete(relPath: String) {
        val docUri = findFileUri(relPath) ?: return
        runCatching { DocumentsContract.deleteDocument(cr, docUri) }
    }

    override fun listFallbackFiles(): List<String> {
        val out = ArrayList<String>()
        for (sub in SyncTransport.SYNC_SUBDIRS) {
            val dirId = findChild(rootDocId, sub)?.second ?: continue
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirId)
            cr.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                ),
                null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(0).orEmpty()
                    val mime = c.getString(1).orEmpty()
                    if (name.isNotBlank() && mime != DocumentsContract.Document.MIME_TYPE_DIR && !name.endsWith(".tmp")) {
                        out.add("$sub/$name")
                    }
                }
            }
        }
        return out
    }

    private fun ensureSubDir(subName: String): String {
        dirIdCache[subName]?.let { return it }
        val existing = findChild(rootDocId, subName)
        if (existing != null) {
            dirIdCache[subName] = existing.second
            return existing.second
        }
        val rootUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
        val created = DocumentsContract.createDocument(
            cr, rootUri, DocumentsContract.Document.MIME_TYPE_DIR, subName
        ) ?: throw IOException("Could not create folder '$subName'")
        val docId = DocumentsContract.getDocumentId(created)
        dirIdCache[subName] = docId
        return docId
    }

    private fun findFileUri(relPath: String): Uri? {
        val (dirRel, fileName) = splitRelPath(relPath)
        val parentDocId = if (dirRel.isEmpty()) rootDocId else {
            dirIdCache[dirRel] ?: findChild(rootDocId, dirRel)?.second?.also { dirIdCache[dirRel] = it } ?: return null
        }
        return findChild(parentDocId, fileName)?.first
    }

    private fun findChild(parentDocId: String, targetName: String): Pair<Uri, String>? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        cr.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            ),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                if (name == targetName) {
                    val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                    return uri to id
                }
            }
        }
        return null
    }

    private fun splitRelPath(relPath: String): Pair<String, String> {
        val clean = relPath.trim('/')
        val slash = clean.lastIndexOf('/')
        return if (slash < 0) "" to clean else clean.substring(0, slash) to clean.substring(slash + 1)
    }
}
