package org.opennote.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import org.opennote.core.ColorHex
import org.opennote.core.Note
import org.opennote.core.NoteCodec
import org.opennote.core.NotebookDoc
import org.opennote.core.TemplateSpec
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

/**
 * Exports notebooks and whiteboards to standard file formats:
 * multi-page PDF, PNG image, and portable .onote ZIP archive.
 */
object DocumentExporter {

    fun exportPdf(context: Context, uri: Uri, doc: NotebookDoc) {
        val pdf = PdfDocument()
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val patternPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        try {
            doc.pages.forEachIndexed { idx, page ->
                val pw = page.width.roundToInt().coerceAtLeast(100)
                val ph = page.height.roundToInt().coerceAtLeast(100)
                val info = PdfDocument.PageInfo.Builder(pw, ph, idx + 1).create()
                val pdfPage = pdf.startPage(info)
                val bg = page.backgroundAsset?.let { doc.assets[it] }
                    ?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                PageRenderer.drawPage(pdfPage.canvas, page, bg, { null }, strokePaint, patternPaint, bitmapPaint, 1f)
                bg?.recycle()
                pdf.finishPage(pdfPage)
            }
            context.contentResolver.openOutputStream(uri)?.use { out ->
                pdf.writeTo(out)
            } ?: throw IllegalStateException("Cannot open output stream")
        } finally {
            pdf.close()
        }
    }

    fun exportPng(context: Context, uri: Uri, doc: NotebookDoc, pageIndex: Int) {
        val page = doc.pages.getOrElse(pageIndex) { doc.pages.first() }
        val scale = 1.5f
        val w = (page.width * scale).roundToInt().coerceAtLeast(100)
        val h = (page.height * scale).roundToInt().coerceAtLeast(100)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(scale, scale)

        val bg = page.backgroundAsset?.let { doc.assets[it] }
            ?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        PageRenderer.drawPage(
            c,
            page,
            bg,
            { path ->
                doc.assets[path]?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            },
            Paint(Paint.ANTI_ALIAS_FLAG),
            Paint(Paint.ANTI_ALIAS_FLAG),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
            scale
        )
        bg?.recycle()

        context.contentResolver.openOutputStream(uri)?.use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
        } ?: throw IllegalStateException("Cannot open output stream")
        bmp.recycle()
    }

    fun exportOnote(context: Context, uri: Uri, doc: NotebookDoc) {
        context.contentResolver.openOutputStream(uri)?.use { out ->
            NoteCodec.writeDoc(doc, out)
        } ?: throw IllegalStateException("Cannot open output stream")
    }

    fun exportBatchZip(context: Context, uri: Uri, store: LibraryStore, notes: List<Note>, asPdf: Boolean) {
        val usedNames = HashSet<String>()
        context.contentResolver.openOutputStream(uri)?.use { out ->
            ZipOutputStream(out).use { z ->
                notes.forEach { note ->
                    val spec = TemplateSpec(
                        template = note.template,
                        spacing = note.patternSpacing,
                        patternColor = runCatching { ColorHex.parse(note.patternColor) }.getOrDefault(TemplateSpec.DEFAULT_PATTERN_COLOR),
                        paperColor = runCatching { ColorHex.parse(note.paperColor) }.getOrDefault(TemplateSpec.DEFAULT_PAPER_COLOR)
                    )
                    val doc = store.loadDoc(note.id, note.kind, spec)
                    val base = note.title.replace(Regex("[^a-zA-Z0-9._ -]"), "_").ifBlank { note.id }
                    val ext = if (asPdf) "pdf" else "onote"
                    var name = "$base.$ext"
                    var n = 2
                    while (!usedNames.add(name)) { name = "${base}_$n.$ext"; n++ }

                    z.putNextEntry(ZipEntry(name))
                    if (asPdf) {
                        z.write(renderPdfBytes(doc))
                    } else {
                        val buf = ByteArrayOutputStream()
                        NoteCodec.writeDoc(doc, buf)
                        z.write(buf.toByteArray())
                    }
                    z.closeEntry()
                }
            }
        } ?: throw IllegalStateException("Cannot open output stream")
    }

    private fun renderPdfBytes(doc: NotebookDoc): ByteArray {
        val pdf = PdfDocument()
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val patternPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        return try {
            doc.pages.forEachIndexed { idx, page ->
                val pw = page.width.roundToInt().coerceAtLeast(100)
                val ph = page.height.roundToInt().coerceAtLeast(100)
                val pdfPage = pdf.startPage(PdfDocument.PageInfo.Builder(pw, ph, idx + 1).create())
                val bg = page.backgroundAsset?.let { doc.assets[it] }
                    ?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                PageRenderer.drawPage(pdfPage.canvas, page, bg, { null }, strokePaint, patternPaint, bitmapPaint, 1f)
                bg?.recycle()
                pdf.finishPage(pdfPage)
            }
            ByteArrayOutputStream().also { pdf.writeTo(it) }.toByteArray()
        } finally {
            pdf.close()
        }
    }
}
