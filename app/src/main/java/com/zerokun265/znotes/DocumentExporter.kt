package com.zerokun265.znotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import com.zerokun265.znotes.core.ColorHex
import com.zerokun265.znotes.core.HighlighterBlendMode
import com.zerokun265.znotes.core.Note
import com.zerokun265.znotes.core.NoteCodec
import com.zerokun265.znotes.core.NotebookDoc
import com.zerokun265.znotes.core.SvgExporter
import com.zerokun265.znotes.core.TemplateSpec
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

enum class BatchExportFormat { PDF, SVG, ONOTE }

data class ExportRenderOptions(
    val includeAnnotations: Boolean = true,
    val includePattern: Boolean = true,
    val includePdfBackground: Boolean = true
)

/**
 * Exports notebooks and whiteboards to standard file formats:
 * multi-page PDF, PNG image, vector SVG (with unified `<g id="background">`),
 * and portable .onote ZIP archive. All visual exports respect Smart Dark Paper,
 * global canvas Highlighter Blend Mode, optional page ranges, and toggles for
 * annotations, paper pattern, and background PDF.
 */
object DocumentExporter {

    fun exportPdf(
        context: Context,
        uri: Uri,
        doc: NotebookDoc,
        highlighterBlendMode: HighlighterBlendMode = HighlighterBlendMode.NORMAL,
        pageIndices: List<Int>? = null,
        includeAnnotations: Boolean = true,
        includePattern: Boolean = true,
        includePdfBackground: Boolean = true
    ) {
        val pdf = PdfDocument()
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val patternPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val indices = (pageIndices?.filter { it in doc.pages.indices }?.ifEmpty { null })
            ?: doc.pages.indices.toList()

        try {
            indices.forEachIndexed { outPos, idx ->
                val rawPage = doc.pages[idx]
                val page = if (includeAnnotations) rawPage else rawPage.copy(strokes = emptyList(), objects = emptyList())
                val pw = page.width.roundToInt().coerceAtLeast(100)
                val ph = page.height.roundToInt().coerceAtLeast(100)
                val info = PdfDocument.PageInfo.Builder(pw, ph, outPos + 1).create()
                val pdfPage = pdf.startPage(info)
                val decodedAssets = HashMap<String, Bitmap>()
                val pdfBg = if (includePdfBackground && page.pdfAssetPath != null && page.pdfPageIndex != null) {
                    PdfPageRenderCache.renderSync(context, page.pdfAssetPath!!, doc.assets, page.pdfPageIndex!!, (pw * 2).coerceAtMost(2400))
                } else null
                val rawBgAsset = page.backgroundAsset?.takeIf {
                    page.isCover || includePattern || !it.startsWith(CustomMediaKind.TEMPLATE.assetPrefix)
                }
                val bg = pdfBg ?: rawBgAsset?.let { doc.assets[it] }
                    ?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                PageRenderer.drawPage(
                    canvas = pdfPage.canvas,
                    page = page,
                    bgBitmap = bg,
                    assetLookup = { path ->
                        decodedAssets[path] ?: doc.assets[path]?.let { bytes ->
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.also { decodedAssets[path] = it }
                        }
                    },
                    strokePaint = strokePaint,
                    patternPaint = patternPaint,
                    bitmapPaint = bitmapPaint,
                    scaleHint = 1f,
                    smartDarkInversion = doc.smartDarkInversion,
                    allTapeRevealed = doc.allTapeRevealed,
                    highlighterBlendMode = highlighterBlendMode,
                    hideBackgroundPattern = !includePattern
                )
                if (pdfBg == null) bg?.recycle()
                decodedAssets.values.forEach { if (!it.isRecycled) it.recycle() }
                pdf.finishPage(pdfPage)
            }
            context.contentResolver.openOutputStream(uri)?.use { out ->
                pdf.writeTo(out)
            } ?: throw IllegalStateException("Cannot open output stream")
        } finally {
            pdf.close()
        }
    }

    fun exportPng(
        context: Context,
        uri: Uri,
        doc: NotebookDoc,
        pageIndex: Int,
        highlighterBlendMode: HighlighterBlendMode = HighlighterBlendMode.NORMAL,
        includeAnnotations: Boolean = true,
        includePattern: Boolean = true,
        includePdfBackground: Boolean = true
    ) {
        val rawPage = doc.pages.getOrElse(pageIndex) { doc.pages.first() }
        val page = if (includeAnnotations) rawPage else rawPage.copy(strokes = emptyList(), objects = emptyList())
        val scale = 1.5f
        val w = (page.width * scale).roundToInt().coerceAtLeast(100)
        val h = (page.height * scale).roundToInt().coerceAtLeast(100)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(scale, scale)

        val decodedAssets = HashMap<String, Bitmap>()
        val pdfBg = if (includePdfBackground && page.pdfAssetPath != null && page.pdfPageIndex != null) {
            PdfPageRenderCache.renderSync(context, page.pdfAssetPath!!, doc.assets, page.pdfPageIndex!!, w.coerceAtMost(2400))
        } else null
        val rawBgAsset = page.backgroundAsset?.takeIf {
            page.isCover || includePattern || !it.startsWith(CustomMediaKind.TEMPLATE.assetPrefix)
        }
        val bg = pdfBg ?: rawBgAsset?.let { doc.assets[it] }
            ?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        PageRenderer.drawPage(
            canvas = c,
            page = page,
            bgBitmap = bg,
            assetLookup = { path ->
                decodedAssets[path] ?: doc.assets[path]?.let { bytes ->
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.also { decodedAssets[path] = it }
                }
            },
            strokePaint = Paint(Paint.ANTI_ALIAS_FLAG),
            patternPaint = Paint(Paint.ANTI_ALIAS_FLAG),
            bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
            scaleHint = scale,
            smartDarkInversion = doc.smartDarkInversion,
            allTapeRevealed = doc.allTapeRevealed,
            highlighterBlendMode = highlighterBlendMode,
            hideBackgroundPattern = !includePattern
        )
        if (pdfBg == null) bg?.recycle()
        decodedAssets.values.forEach { if (!it.isRecycled) it.recycle() }

        context.contentResolver.openOutputStream(uri)?.use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
        } ?: throw IllegalStateException("Cannot open output stream")
        bmp.recycle()
    }

    fun exportSvg(
        context: Context,
        uri: Uri,
        doc: NotebookDoc,
        pageIndex: Int,
        highlighterBlendMode: HighlighterBlendMode = HighlighterBlendMode.NORMAL,
        includeAnnotations: Boolean = true,
        includePattern: Boolean = true,
        includePdfBackground: Boolean = true
    ) {
        val svgText = SvgExporter.exportPage(
            doc = doc,
            pageIndex = pageIndex,
            highlighterBlendMode = highlighterBlendMode,
            includeAnnotations = includeAnnotations,
            includePattern = includePattern,
            includePdfBackground = includePdfBackground
        ) { idx ->
            renderPdfPagePngForSvg(context, doc, idx)
        }
        context.contentResolver.openOutputStream(uri)?.use { out ->
            out.write(svgText.toByteArray(Charsets.UTF_8))
        } ?: throw IllegalStateException("Cannot open output stream")
    }

    fun exportNotebookSvg(
        context: Context,
        uri: Uri,
        doc: NotebookDoc,
        highlighterBlendMode: HighlighterBlendMode = HighlighterBlendMode.NORMAL,
        pageIndices: List<Int>? = null,
        includeAnnotations: Boolean = true,
        includePattern: Boolean = true,
        includePdfBackground: Boolean = true
    ) {
        val svgText = SvgExporter.exportDocument(
            doc = doc,
            highlighterBlendMode = highlighterBlendMode,
            pageIndices = pageIndices,
            includeAnnotations = includeAnnotations,
            includePattern = includePattern,
            includePdfBackground = includePdfBackground
        ) { idx ->
            renderPdfPagePngForSvg(context, doc, idx)
        }
        context.contentResolver.openOutputStream(uri)?.use { out ->
            out.write(svgText.toByteArray(Charsets.UTF_8))
        } ?: throw IllegalStateException("Cannot open output stream")
    }

    private fun renderPdfPagePngForSvg(context: Context, doc: NotebookDoc, pageIndex: Int): ByteArray? {
        val page = doc.pages.getOrNull(pageIndex) ?: return null
        val path = page.pdfAssetPath ?: return null
        val pIdx = page.pdfPageIndex ?: return null
        val bmp = PdfPageRenderCache.renderSync(context, path, doc.assets, pIdx, 1400) ?: return null
        val buf = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 90, buf)
        return buf.toByteArray()
    }

    fun exportOnote(context: Context, uri: Uri, doc: NotebookDoc) {
        val portableDoc = LibraryStore(context).materializeForExport(doc)
        context.contentResolver.openOutputStream(uri)?.use { out ->
            NoteCodec.writeDoc(portableDoc, out)
        } ?: throw IllegalStateException("Cannot open output stream")
    }

    fun exportBatchZip(
        context: Context,
        uri: Uri,
        store: LibraryStore,
        notes: List<Note>,
        format: BatchExportFormat,
        highlighterBlendMode: HighlighterBlendMode = HighlighterBlendMode.NORMAL,
        options: ExportRenderOptions = ExportRenderOptions()
    ) {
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
                    val ext = when (format) {
                        BatchExportFormat.PDF -> "pdf"
                        BatchExportFormat.SVG -> "svg"
                        BatchExportFormat.ONOTE -> "onote"
                    }
                    var name = "$base.$ext"
                    var n = 2
                    while (!usedNames.add(name)) { name = "${base}_$n.$ext"; n++ }

                    z.putNextEntry(ZipEntry(name))
                    when (format) {
                        BatchExportFormat.PDF -> z.write(renderPdfBytes(context, doc, highlighterBlendMode, options))
                        BatchExportFormat.SVG -> {
                            val svg = SvgExporter.exportDocument(
                                doc = doc,
                                highlighterBlendMode = highlighterBlendMode,
                                includeAnnotations = options.includeAnnotations,
                                includePattern = options.includePattern,
                                includePdfBackground = options.includePdfBackground
                            ) { idx ->
                                renderPdfPagePngForSvg(context, doc, idx)
                            }
                            z.write(svg.toByteArray(Charsets.UTF_8))
                        }
                        BatchExportFormat.ONOTE -> {
                            val buf = ByteArrayOutputStream()
                            NoteCodec.writeDoc(store.materializeForExport(doc), buf)
                            z.write(buf.toByteArray())
                        }
                    }
                    z.closeEntry()
                }
            }
        } ?: throw IllegalStateException("Cannot open output stream")
    }

    private fun renderPdfBytes(
        context: Context,
        doc: NotebookDoc,
        highlighterBlendMode: HighlighterBlendMode,
        options: ExportRenderOptions = ExportRenderOptions()
    ): ByteArray {
        val pdf = PdfDocument()
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val patternPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        return try {
            doc.pages.forEachIndexed { idx, rawPage ->
                val page = if (options.includeAnnotations) rawPage else rawPage.copy(strokes = emptyList(), objects = emptyList())
                val pw = page.width.roundToInt().coerceAtLeast(100)
                val ph = page.height.roundToInt().coerceAtLeast(100)
                val pdfPage = pdf.startPage(PdfDocument.PageInfo.Builder(pw, ph, idx + 1).create())
                val decodedAssets = HashMap<String, Bitmap>()
                val pdfBg = if (options.includePdfBackground && page.pdfAssetPath != null && page.pdfPageIndex != null) {
                    PdfPageRenderCache.renderSync(context, page.pdfAssetPath!!, doc.assets, page.pdfPageIndex!!, (pw * 2).coerceAtMost(2400))
                } else null
                val rawBgAsset = page.backgroundAsset?.takeIf {
                    page.isCover || options.includePattern || !it.startsWith(CustomMediaKind.TEMPLATE.assetPrefix)
                }
                val bg = pdfBg ?: rawBgAsset?.let { doc.assets[it] }
                    ?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                PageRenderer.drawPage(
                    canvas = pdfPage.canvas,
                    page = page,
                    bgBitmap = bg,
                    assetLookup = { path ->
                        decodedAssets[path] ?: doc.assets[path]?.let { bytes ->
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.also { decodedAssets[path] = it }
                        }
                    },
                    strokePaint = strokePaint,
                    patternPaint = patternPaint,
                    bitmapPaint = bitmapPaint,
                    scaleHint = 1f,
                    smartDarkInversion = doc.smartDarkInversion,
                    allTapeRevealed = doc.allTapeRevealed,
                    highlighterBlendMode = highlighterBlendMode,
                    hideBackgroundPattern = !options.includePattern
                )
                if (pdfBg == null) bg?.recycle()
                decodedAssets.values.forEach { if (!it.isRecycled) it.recycle() }
                pdf.finishPage(pdfPage)
            }
            ByteArrayOutputStream().also { pdf.writeTo(it) }.toByteArray()
        } finally {
            pdf.close()
        }
    }
}
