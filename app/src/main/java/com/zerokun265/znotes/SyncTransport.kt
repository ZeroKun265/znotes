package com.zerokun265.znotes

import java.security.MessageDigest

/**
 * Abstraction over a remote or local-folder sync storage backend.
 * Paths are relative POSIX paths such as `library.json`, `sync_manifest.json`,
 * `notes/<id>.onote`, `custom_templates/<file>`, `custom_covers/<file>`, `stickers/<file>`.
 */
interface SyncTransport {
    fun testConnection(): Result<String>
    fun ensureStructure()
    fun readBytes(relPath: String): ByteArray?
    fun writeBytes(relPath: String, bytes: ByteArray)
    fun delete(relPath: String)
    /** Lists relative paths under `notes/`, `custom_templates/`, `custom_covers/`, `stickers/`. */
    fun listFallbackFiles(): List<String>

    companion object {
        val SYNC_SUBDIRS = listOf("notes", "custom_templates", "custom_covers", "stickers")

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            val hex = CharArray(digest.size * 2)
            val chars = "0123456789abcdef"
            for (i in digest.indices) {
                val v = digest[i].toInt() and 0xFF
                hex[i * 2] = chars[v ushr 4]
                hex[i * 2 + 1] = chars[v and 0x0F]
            }
            return String(hex)
        }
    }
}
