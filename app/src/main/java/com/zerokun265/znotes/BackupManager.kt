package com.zerokun265.znotes

import android.content.Context
import android.net.Uri
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.LibraryCodec
import com.zerokun265.znotes.core.SettingsCodec
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Exports and restores:
 * 1. Full device-migration ZIP backups containing complete app state (`settings.json`
 *    with templates, palettes, tool presets, theme & stylus config), `library.json`,
 *    and every `notes/<id>.onote` notebook/whiteboard archive.
 * 2. Standalone portable settings profiles (`.zsettings` / `.json`) containing app
 *    settings, default templates, palettes, and tool presets.
 */
object BackupManager {

    /** Exports app settings, default templates, palettes, and tool presets as a single portable JSON file. */
    fun exportSettingsProfile(context: Context, uri: Uri) {
        val settings = SettingsStore(context).load()
        context.contentResolver.openOutputStream(uri)?.use { out ->
            SettingsCodec.write(settings, out)
        } ?: throw IllegalStateException("Cannot write settings profile")
    }

    /** Imports app settings, default templates, palettes, and tool presets from a profile JSON (or backup ZIP). */
    fun importSettingsProfile(context: Context, uri: Uri): AppSettings {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Cannot read settings file")
        val settingsBytes = if (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            // Also accept extracting settings.json from a full backup ZIP
            var found: ByteArray? = null
            ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (e.name.removePrefix("./") == "settings.json") {
                        found = z.readBytes()
                        z.closeEntry()
                        break
                    }
                    z.closeEntry()
                }
            }
            found ?: throw IllegalArgumentException("No settings.json found in selected ZIP")
        } else {
            bytes
        }
        val imported = SettingsCodec.read(ByteArrayInputStream(settingsBytes))
        SettingsStore(context).save(imported)
        return imported
    }

    /** Exports BOTH complete app state (`settings.json`) AND all notebooks/folders/tags (`library.json` + all `.onote` files) in one ZIP. */
    fun exportBackup(context: Context, uri: Uri) {
        val dir = context.filesDir
        val libFile = File(dir, "library.json")
        val notesDir = File(dir, "notes")
        val currentSettings = SettingsStore(context).load()
        val settingsBytes = ByteArrayOutputStream().also { SettingsCodec.write(currentSettings, it) }.toByteArray()

        context.contentResolver.openOutputStream(uri)?.use { out ->
            ZipOutputStream(out).use { z ->
                if (libFile.exists()) {
                    addFileEntry(z, "library.json", libFile)
                } else {
                    val emptyLib = ByteArrayOutputStream().also { LibraryCodec.write(LibraryStore(context).load(), it) }.toByteArray()
                    z.putNextEntry(ZipEntry("library.json")); z.write(emptyLib); z.closeEntry()
                }
                z.putNextEntry(ZipEntry("settings.json"))
                z.write(settingsBytes)
                z.closeEntry()
                notesDir.listFiles()?.filter { it.isFile && (it.name.endsWith(".onote") || it.name.endsWith(".pdf")) }?.forEach { f ->
                    addFileEntry(z, "notes/${f.name}", f)
                }
                listOf("custom_templates", "custom_covers", "stickers").forEach { sub ->
                    val subDir = File(dir, sub)
                    subDir.listFiles()?.filter { it.isFile }?.forEach { f ->
                        addFileEntry(z, "$sub/${f.name}", f)
                    }
                }
            }
        } ?: throw IllegalStateException("Cannot write backup file")
    }

    /** Restores complete app state (`settings.json`) AND library + all notebooks from a single backup ZIP. */
    fun restoreBackup(context: Context, uri: Uri): Int {
        val entries = LinkedHashMap<String, ByteArray>()
        context.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input).use { z ->
                while (true) {
                    val entry = z.nextEntry ?: break
                    if (!entry.isDirectory) {
                        entries[entry.name.replace('\\', '/').removePrefix("./")] = z.readBytes()
                    }
                    z.closeEntry()
                }
            }
        } ?: throw IllegalStateException("Cannot open backup file")

        val libBytes = entries["library.json"]
            ?: throw IllegalArgumentException("Invalid backup: library.json missing")
        val lib = LibraryCodec.read(ByteArrayInputStream(libBytes))
        LibraryStore(context).save(lib)

        entries["settings.json"]?.let { sBytes ->
            val settings = SettingsCodec.read(ByteArrayInputStream(sBytes))
            SettingsStore(context).save(settings)
        }

        val notesDir = File(context.filesDir, "notes")
        if (!notesDir.exists()) notesDir.mkdirs()
        var restoredNotes = 0
        val extraDirs = setOf("custom_templates", "custom_covers", "stickers")
        entries.forEach { (name, bytes) ->
            if (name.contains("..")) return@forEach
            if (name.startsWith("notes/") && (name.endsWith(".onote") || name.endsWith(".pdf"))) {
                val fileName = name.removePrefix("notes/")
                if (!fileName.contains('/')) {
                    val target = File(notesDir, fileName)
                    val tmp = File(notesDir, "$fileName.tmp")
                    tmp.writeBytes(bytes)
                    if (!tmp.renameTo(target)) {
                        target.writeBytes(bytes)
                        tmp.delete()
                    }
                    if (fileName.endsWith(".onote")) {
                        ThumbnailCache.invalidate(context, fileName.removeSuffix(".onote"))
                        restoredNotes++
                    }
                }
            } else {
                val slash = name.indexOf('/')
                if (slash > 0) {
                    val folder = name.substring(0, slash)
                    val fileName = name.substring(slash + 1)
                    if (folder in extraDirs && fileName.isNotEmpty() && !fileName.contains('/')) {
                        val dstDir = File(context.filesDir, folder).apply { if (!exists()) mkdirs() }
                        val target = File(dstDir, fileName)
                        val tmp = File(dstDir, "$fileName.tmp")
                        tmp.writeBytes(bytes)
                        if (!tmp.renameTo(target)) {
                            target.writeBytes(bytes)
                            tmp.delete()
                        }
                    }
                }
            }
        }
        return restoredNotes
    }

    private fun addFileEntry(z: ZipOutputStream, entryName: String, file: File) {
        z.putNextEntry(ZipEntry(entryName))
        file.inputStream().use { it.copyTo(z) }
        z.closeEntry()
    }
}
