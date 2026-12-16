package com.zerokun265.znotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.util.LruCache
import com.zerokun265.znotes.core.NotebookDoc
import java.io.File
import java.io.FileOutputStream

/**
 * Generates, caches in memory + disk (filesDir/thumbs/<id>.png), and loads
 * miniature first-page previews for Home library cards off the main thread.
 */
object ThumbnailCache {

    private val memCache = object : LruCache<String, Bitmap>(64) {}

    fun thumbFile(context: Context, noteId: String): File =
        File(File(context.filesDir, "thumbs"), "$noteId.png")

    fun getCached(context: Context, noteId: String): Bitmap? = memCache.get(noteId)

    fun loadOrGenerate(context: Context, store: LibraryStore, noteId: String): Bitmap? {
        memCache.get(noteId)?.let { if (!it.isRecycled) return it }
        val file = thumbFile(context, noteId)
        if (file.exists() && file.length() > 0) {
            BitmapFactory.decodeFile(file.absolutePath)?.let {
                memCache.put(noteId, it)
                return it
            }
        }
        val noteFile = store.noteFile(noteId)
        if (!noteFile.exists() || noteFile.length() == 0L) return null
        return runCatching {
            val doc = store.loadDoc(noteId)
            renderAndSave(context, noteId, doc)
        }.getOrNull()
    }

    fun renderAndSave(context: Context, noteId: String, doc: NotebookDoc): Bitmap? {
        val page = doc.pages.firstOrNull() ?: return null
        val targetW = 280
        val scale = targetW / page.width
        val targetH = (page.height * scale).toInt().coerceIn(160, 420)
        val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(scale, scale)

        val decodedAssets = HashMap<String, Bitmap>()
        val pdfBg = if (page.pdfAssetPath != null && page.pdfPageIndex != null) {
            doc.assets[page.pdfAssetPath]?.let { pdfBytes ->
                PdfPageRenderCache.renderSync(context, page.pdfAssetPath!!, pdfBytes, page.pdfPageIndex!!, targetW)
            }
        } else null
        val bg = pdfBg ?: page.backgroundAsset?.let { doc.assets[it] }
            ?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        PageRenderer.drawPage(
            c,
            page,
            bg,
            { path ->
                decodedAssets[path] ?: doc.assets[path]?.let { bytes ->
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.also { decodedAssets[path] = it }
                }
            },
            Paint(Paint.ANTI_ALIAS_FLAG),
            Paint(Paint.ANTI_ALIAS_FLAG),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
            scale
        )
        if (pdfBg == null) bg?.recycle()
        decodedAssets.values.forEach { if (!it.isRecycled) it.recycle() }

        val file = thumbFile(context, noteId)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        runCatching {
            FileOutputStream(tmp).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 85, out) }
            if (!tmp.renameTo(file)) tmp.delete()
        }
        memCache.put(noteId, bmp)
        return bmp
    }

    fun invalidate(context: Context, noteId: String) {
        memCache.remove(noteId)
        val f = thumbFile(context, noteId)
        if (f.exists()) f.delete()
    }
}
