package com.zerokun265.znotes

import android.content.Context
import android.net.Uri
import com.zerokun265.znotes.core.LibraryCodec
import com.zerokun265.znotes.core.SettingsCodec
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Exports and restores full-library ZIP backups containing library.json,
 * settings.json, and all notes/<id>.onote files.
 */
object BackupManager {

    fun exportBackup(context: Context, uri: Uri) {
        val dir = context.filesDir
        val libFile = File(dir, "library.json")
        val settingsFile = File(dir, "settings.json")
        val notesDir = File(dir, "notes")

        context.contentResolver.openOutputStream(uri)?.use { out ->
            ZipOutputStream(out).use { z ->
                if (libFile.exists()) addFileEntry(z, "library.json", libFile)
                if (settingsFile.exists()) addFileEntry(z, "settings.json", settingsFile)
                notesDir.listFiles()?.filter { it.isFile && it.name.endsWith(".onote") }?.forEach { f ->
                    addFileEntry(z, "notes/${f.name}", f)
                }
            }
        } ?: throw IllegalStateException("Cannot write backup file")
    }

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
        entries.forEach { (name, bytes) ->
            if (name.startsWith("notes/") && name.endsWith(".onote") && !name.contains("..")) {
                val fileName = name.removePrefix("notes/")
                if (!fileName.contains('/')) {
                    val target = File(notesDir, fileName)
                    val tmp = File(notesDir, "$fileName.tmp")
                    tmp.writeBytes(bytes)
                    if (!tmp.renameTo(target)) {
                        target.writeBytes(bytes)
                        tmp.delete()
                    }
                    ThumbnailCache.invalidate(context, fileName.removeSuffix(".onote"))
                    restoredNotes++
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
