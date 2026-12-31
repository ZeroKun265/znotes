package com.zerokun265.znotes

import android.content.Context
import android.util.Log
import com.zerokun265.znotes.core.ColorHex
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

    fun exists(): Boolean = file.exists() && file.length() > 0

    /** Loads existing library.json if present, or returns an empty Library without seeding starter notes. */
    fun loadExistingOrEmpty(): Library = synchronized(ioLock) {
        if (!exists()) return Library()
        return runCatching { file.inputStream().use { LibraryCodec.read(it) } }.getOrDefault(Library())
    }

    fun noteFile(id: String): File = File(notesDir, "$id.onote")

    fun pdfSidecarFile(fileName: String): File = File(notesDir, fileName)

    /** Resolves any local sidecar PDFs (`file:<name>`) into embedded `assets/` for portable `.onote` export. */
    fun materializeForExport(doc: NotebookDoc): NotebookDoc {
        val sidecars = doc.pages.mapNotNull { it.pdfAssetPath }.filter { it.startsWith(PDF_SIDECAR_PREFIX) }.distinct()
        if (sidecars.isEmpty()) return doc
        val extraAssets = LinkedHashMap<String, ByteArray>(doc.assets)
        val remap = HashMap<String, String>()
        sidecars.forEachIndexed { idx, path ->
            val fname = path.removePrefix(PDF_SIDECAR_PREFIX)
            val f = pdfSidecarFile(fname)
            if (f.exists() && f.length() > 0) {
                val embedded = if (idx == 0) "assets/source.pdf" else "assets/source_${idx + 1}.pdf"
                extraAssets[embedded] = f.readBytes()
                remap[path] = embedded
            }
        }
        if (remap.isEmpty()) return doc
        val updatedPages = doc.pages.map { p ->
            val mapped = p.pdfAssetPath?.let { remap[it] }
            if (mapped != null) p.copy(pdfAssetPath = mapped) else p
        }
        return doc.copy(pages = updatedPages, assets = extraAssets)
    }

    fun load(): Library = synchronized(ioLock) {
        return try {
            if (file.exists() && file.length() > 0) {
                file.inputStream().use { LibraryCodec.read(it) }
            } else {
                val lib = Library()
                val folder = lib.createFolder("Welcome", color = "#FF3B82F6")
                seedGettingStartedNote(lib, folder.id)
                save(lib)
                lib
            }
        } catch (e: Exception) {
            Log.w(TAG, "library load failed, starting fresh", e)
            backupIfCorrupt(file)
            Library()
        }
    }

    private fun seedGettingStartedNote(lib: Library, folderId: String) {
        val assetBytes = runCatching {
            context.assets.open(GETTING_STARTED_ASSET).use { it.readBytes() }
        }.getOrNull()
        val parsed = assetBytes?.let { bytes ->
            runCatching { bytes.inputStream().use { NoteCodec.readDoc(it) } }.getOrNull()
        }
        val note = if (parsed != null) {
            val tpl = parsed.defaultTemplate
            lib.createNote(
                title = "Getting started",
                folderId = folderId,
                kind = parsed.kind,
                template = tpl.template,
                patternSpacing = tpl.spacing,
                patternColor = ColorHex.format(tpl.patternColor),
                paperColor = ColorHex.format(tpl.paperColor),
                pageCount = parsed.pages.size.coerceAtLeast(1),
                cover = parsed.cover
            )
        } else {
            lib.createNote("Getting started", folderId = folderId)
        }
        if (assetBytes != null) {
            if (!notesDir.exists()) notesDir.mkdirs()
            atomicWrite(noteFile(note.id)) { out -> out.write(assetBytes) }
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
        if (f.exists()) {
            // Also clean up any local sidecar PDF referenced by this note
            runCatching {
                val doc = f.inputStream().use { NoteCodec.readDoc(it) }
                doc.pages.mapNotNull { it.pdfAssetPath }
                    .filter { it.startsWith(PDF_SIDECAR_PREFIX) }
                    .distinct()
                    .forEach { p ->
                        val sidecar = pdfSidecarFile(p.removePrefix(PDF_SIDECAR_PREFIX))
                        if (sidecar.exists()) sidecar.delete()
                    }
            }
            f.delete()
        }
        val legacyPdf = File(notesDir, "$id.pdf")
        if (legacyPdf.exists()) legacyPdf.delete()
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
        const val PDF_SIDECAR_PREFIX = "file:"
        private const val GETTING_STARTED_ASSET = "getting_started.onote"
        private const val TAG = "LibraryStore"
        private val ioLock = Any()
        @Volatile private var pendingOpenId: String? = null
        @Volatile private var pendingOpenDoc: NotebookDoc? = null

        fun putPendingOpenDoc(id: String, doc: NotebookDoc) {
            pendingOpenId = id
            pendingOpenDoc = doc
        }

        fun takePendingOpenDoc(id: String): NotebookDoc? {
            if (pendingOpenId != id) return null
            val d = pendingOpenDoc
            pendingOpenId = null
            pendingOpenDoc = null
            return d
        }
    }
}
