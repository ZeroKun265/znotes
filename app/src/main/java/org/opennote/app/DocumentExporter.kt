package org.opennote.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import org.opennote.core.NoteCodec
import org.opennote.core.NotebookDoc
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
                PageRenderer.drawPage(pdfPage.canvas, page, bg, strokePaint, patternPaint, bitmapPaint, 1f)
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
}
