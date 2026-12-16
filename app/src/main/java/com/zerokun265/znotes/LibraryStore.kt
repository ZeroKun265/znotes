package com.zerokun265.znotes

import android.content.Context
import android.util.Log
import com.zerokun265.znotes.core.Library
import com.zerokun265.znotes.core.LibraryCodec
import com.zerokun265.znotes.core.NoteCodec
import com.zerokun265.znotes.core.NoteKind
import com.zerokun265.znotes.core.NotebookDoc
import com.zerokun265.znotes.core.Page
import com.zerokun265.znotes.core.TemplateSpec
import java.io.File

/**
 * Owns library.json and notes/<id>.onote under filesDir. All disk IO runs off the
 * main thread; writes go through a temp file + rename so crashes never corrupt data.
 */
class LibraryStore(private val context: Context) {
    private val file = File(context.filesDir, "library.json")
    val notesDir = File(context.filesDir, "notes")

    fun noteFile(id: String): File = File(notesDir, "$id.onote")

    fun load(): Library = synchronized(ioLock) {
        return try {
            if (file.exists() && file.length() > 0) {
                file.inputStream().use { LibraryCodec.read(it) }
            } else {
                val lib = Library()
                val folder = lib.createFolder("Welcome", color = "#FF3B82F6")
                lib.createNote("Getting started", folderId = folder.id)
                save(lib)
                lib
            }
        } catch (e: Exception) {
            Log.w(TAG, "library load failed, starting fresh", e)
            backupIfCorrupt(file)
            Library()
        }
    }

    fun save(library: Library) = synchronized(ioLock) {
        atomicWrite(file) { out -> LibraryCodec.write(library, out) }
    }

    fun loadDoc(id: String, kind: NoteKind = NoteKind.NOTEBOOK, template: TemplateSpec = TemplateSpec()): NotebookDoc = synchronized(ioLock) {
        val f = noteFile(id)
        if (!notesDir.exists()) notesDir.mkdirs()
        return@synchronized try {
            if (f.exists() && f.length() > 0) {
                val loaded = f.inputStream().use { NoteCodec.readDoc(it) }
                if (loaded.pages.isEmpty()) loaded.copy(pages = listOf(Page.fromTemplate(template))) else loaded
            } else {
                NotebookDoc(
                    kind = kind,
                    defaultTemplate = template,
                    pages = listOf(Page.fromTemplate(template))
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "note load failed, starting fresh", e)
            backupIfCorrupt(f)
            NotebookDoc(
                kind = kind,
                defaultTemplate = template,
                pages = listOf(Page.fromTemplate(template))
            )
        }
    }

    fun saveDoc(id: String, doc: NotebookDoc) = synchronized(ioLock) {
        if (!notesDir.exists()) notesDir.mkdirs()
        atomicWrite(noteFile(id)) { out -> NoteCodec.writeDoc(doc, out) }
    }

    fun deleteNoteFile(id: String) = synchronized(ioLock) {
        val f = noteFile(id)
        if (f.exists()) f.delete()
    }

    private fun atomicWrite(target: File, writeFn: (java.io.OutputStream) -> Unit) {
        val parent = target.parentFile ?: context.filesDir
        if (!parent.exists()) parent.mkdirs()
        val tmp = File(parent, "${target.name}.tmp")
        try {
            tmp.outputStream().use(writeFn)
            if (!tmp.renameTo(target)) {
                target.outputStream().use(writeFn)
                tmp.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "write failed for ${target.name}", e)
            tmp.delete()
        }
    }

    private fun backupIfCorrupt(target: File) {
        if (target.exists()) {
            target.renameTo(File(target.parentFile, "${target.name}.corrupt.bak"))
        }
    }

    companion object {
        private const val TAG = "LibraryStore"
        private val ioLock = Any()
    }
}
