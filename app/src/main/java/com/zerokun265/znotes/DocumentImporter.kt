package com.zerokun265.znotes

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.zerokun265.znotes.core.DocumentExtractor
import com.zerokun265.znotes.core.FreenotesImporter
import com.zerokun265.znotes.core.NoteKind
import com.zerokun265.znotes.core.NotebookDoc
import com.zerokun265.znotes.core.OfficeDocumentParser
import com.zerokun265.znotes.core.OutlineEntry
import com.zerokun265.znotes.core.Page
import com.zerokun265.znotes.core.PdfVectorExtractor
import com.zerokun265.znotes.core.SvgImporter
import com.zerokun265.znotes.core.TemplateSpec
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.math.roundToInt

enum class ImportType { PDF, EDITABLE_PDF, PPT, WORD, EPUB, IMAGE, SVG, FREENOTES }

data class ImportedNote(val title: String, val doc: NotebookDoc)

/**
 * Imports PDF, PPT/PPTX, Word DOC/DOCX, EPUB, and images into multi-page
 * annotatable NotebookDoc archives (.onote). Must run off the main thread.
 */
object DocumentImporter {

    fun importUri(context: Context, uri: Uri, type: ImportType): ImportedNote {
        val cr = context.contentResolver
        val rawName = resolveFileName(cr, uri)
        val fallbackTitle = rawName.substringBeforeLast('.').ifBlank { type.name }

        return when (type) {
            ImportType.PDF -> importPdf(context, cr, uri, fallbackTitle, editable = false)
            ImportType.EDITABLE_PDF -> importPdf(context, cr, uri, fallbackTitle, editable = true)
            ImportType.IMAGE -> importImage(cr, uri, fallbackTitle)
            ImportType.PPT -> importPpt(cr, uri, fallbackTitle)
            ImportType.WORD -> importWord(cr, uri, fallbackTitle)
            ImportType.EPUB -> importEpub(cr, uri, fallbackTitle)
            ImportType.SVG -> importSvg(cr, uri, fallbackTitle)
            ImportType.FREENOTES -> importFreenotes(context, cr, uri, fallbackTitle)
        }
    }

    /**
     * Instant vector-backed PDF import: embeds the original PDF binary once under
     * `assets/source.pdf` and reads only page dimensions (< 0.3s for 70+ pages!)
     * so pages render dynamically at crisp vector DPI for any zoom level.
     * When [editable] is true, also extracts editable strokes and text blocks.
     */
    private fun importPdf(context: Context, cr: ContentResolver, uri: Uri, title: String, editable: Boolean): ImportedNote {
        val pdfBytes = cr.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Cannot read PDF file")
        val (pages, assets) = buildVectorPdfPages(context, pdfBytes, editable)
        return ImportedNote(title, NotebookDoc(kind = NoteKind.NOTEBOOK, defaultTemplate = TemplateSpec(), pages = pages, assets = assets))
    }

    private fun buildVectorPdfPages(
        context: Context,
        pdfBytes: ByteArray,
        editable: Boolean
    ): Pair<MutableList<Page>, LinkedHashMap<String, ByteArray>> {
        val tmp = File.createTempFile("pdf_meta_", ".pdf", context.cacheDir)
        val dims = mutableListOf<Pair<Float, Float>>()
        try {
            tmp.writeBytes(pdfBytes)
            ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { renderer ->
                    require(renderer.pageCount > 0) { "PDF has no pages" }
                    for (i in 0 until renderer.pageCount) {
                        renderer.openPage(i).use { pdfPage ->
                            dims.add(pdfPage.width.coerceAtLeast(1).toFloat() to pdfPage.height.coerceAtLeast(1).toFloat())
                        }
                    }
                }
            }
        } finally {
            tmp.delete()
        }

        val assetPath = "assets/source.pdf"
        val extracted = if (editable) PdfVectorExtractor.extractPages(pdfBytes, dims) else null
        val pages = mutableListOf<Page>()
        dims.forEachIndexed { i, (pw, ph) ->
            val pageH = Page.WIDTH * ph / pw
            val ext = extracted?.getOrNull(i)
            val hasEditableContent = ext != null && (ext.strokes.isNotEmpty() || ext.objects.isNotEmpty())
            pages.add(
                Page(
                    width = Page.WIDTH,
                    height = pageH,
                    pdfAssetPath = if (editable && hasEditableContent) null else assetPath,
                    pdfPageIndex = if (editable && hasEditableContent) null else i,
                    strokes = ext?.strokes ?: emptyList(),
                    objects = ext?.objects ?: emptyList()
                )
            )
        }
        val assets = LinkedHashMap<String, ByteArray>()
        if (pages.any { it.pdfAssetPath == assetPath }) {
            assets[assetPath] = pdfBytes
        }
        return pages to assets
    }

    private fun importSvg(cr: ContentResolver, uri: Uri, title: String): ImportedNote {
        val svgText = cr.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: throw IllegalStateException("Cannot read SVG file")
        val doc = SvgImporter.importSvg(svgText)
        return ImportedNote(title, doc)
    }

    private fun importFreenotes(context: Context, cr: ContentResolver, uri: Uri, title: String): ImportedNote {
        val bytes = cr.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Cannot read FreeNotes file")
        val res = FreenotesImporter.importBytes(bytes)
        res.doc?.let { return ImportedNote(title, it) }
        val pdfBytes = res.embeddedPdfBytes
            ?: throw IllegalArgumentException("No supported pages found in FreeNotes file")
        val (pages, assets) = buildVectorPdfPages(context, pdfBytes, editable = false)
        res.overlayPages.forEachIndexed { idx, overlay ->
            if (idx < pages.size) {
                val base = pages[idx]
                pages[idx] = base.copy(
                    strokes = base.strokes + overlay.strokes,
                    objects = base.objects + overlay.objects,
                    layers = if (overlay.layers.isNotEmpty()) overlay.layers else base.layers,
                    extractedText = listOf(base.extractedText, overlay.extractedText)
                        .filter { it.isNotBlank() }.joinToString("\n")
                )
            } else {
                pages.add(overlay)
            }
        }
        return ImportedNote(
            title,
            NotebookDoc(kind = NoteKind.NOTEBOOK, defaultTemplate = TemplateSpec(), pages = pages, assets = assets)
        )
    }

    private fun importImage(cr: ContentResolver, uri: Uri, title: String): ImportedNote {
        val bytes = cr.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Cannot read image")
        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (maxSide / sample > 2048) sample *= 2

        val decoded = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: throw IllegalArgumentException("Unsupported image format")

        val bmp = rotateIfNeeded(decoded, orientation)
        val pageH = Page.WIDTH * bmp.height.toFloat() / bmp.width.toFloat()
        val assetPath = "assets/image_1.png"
        val png = DocumentBitmapRenderer.toPng(bmp)
        return ImportedNote(
            title,
            NotebookDoc(
                kind = NoteKind.NOTEBOOK,
                pages = listOf(Page(width = Page.WIDTH, height = pageH, backgroundAsset = assetPath)),
                assets = mapOf(assetPath to png)
            )
        )
    }

    private fun importPpt(cr: ContentResolver, uri: Uri, fallbackTitle: String): ImportedNote {
        val bytes = cr.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Cannot read PowerPoint file")
        if (isZip(bytes)) {
            val rich = runCatching { OfficeDocumentParser.parsePptx(ByteArrayInputStream(bytes)) }.getOrNull()
            if (rich != null && rich.slides.isNotEmpty()) {
                val rendered = OfficeDocumentRenderer.renderPptxSlides(rich)
                val title = rich.title?.takeIf { it.isNotBlank() } ?: fallbackTitle
                val pages = mutableListOf<Page>()
                val assets = LinkedHashMap<String, ByteArray>()
                val outlines = mutableListOf<OutlineEntry>()
                rendered.forEachIndexed { idx, rp ->
                    val assetPath = "assets/slide_${idx + 1}.png"
                    assets[assetPath] = rp.pngBytes
                    pages.add(Page(width = rp.width, height = rp.height, backgroundAsset = assetPath, extractedText = rp.extractedText))
                    rp.headingTitle?.takeIf { it.isNotBlank() }?.let { outlines.add(OutlineEntry(it, idx, 0)) }
                }
                return ImportedNote(title, NotebookDoc(kind = NoteKind.NOTEBOOK, pages = pages, outlines = outlines, assets = assets))
            }
        }
        val extracted = if (isZip(bytes)) {
            DocumentExtractor.extractPptx(ByteArrayInputStream(bytes))
        } else {
            DocumentExtractor.extractLegacyText(ByteArrayInputStream(bytes), fallbackTitle)
        }
        val title = extracted.title?.takeIf { it.isNotBlank() } ?: fallbackTitle
        val pages = mutableListOf<Page>()
        val assets = LinkedHashMap<String, ByteArray>()
        val outlines = mutableListOf<OutlineEntry>()
        val total = extracted.pages.size
        extracted.pages.forEachIndexed { idx, ep ->
            val assetPath = "assets/slide_${idx + 1}.png"
            assets[assetPath] = DocumentBitmapRenderer.renderSlidePng(ep, idx + 1, total)
            val txt = (listOfNotNull(ep.title) + ep.blocks.map { it.text }).joinToString("\n")
            pages.add(Page(width = 1600f, height = 900f, backgroundAsset = assetPath, extractedText = txt))
            ep.title?.takeIf { it.isNotBlank() }?.let { outlines.add(OutlineEntry(it, idx, 0)) }
        }
        return ImportedNote(title, NotebookDoc(kind = NoteKind.NOTEBOOK, pages = pages, outlines = outlines, assets = assets))
    }

    private fun importWord(cr: ContentResolver, uri: Uri, fallbackTitle: String): ImportedNote {
        val bytes = cr.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Cannot read Word file")
        if (isZip(bytes)) {
            val rich = runCatching { OfficeDocumentParser.parseDocx(ByteArrayInputStream(bytes)) }.getOrNull()
            if (rich != null && rich.blocks.isNotEmpty()) {
                val rendered = OfficeDocumentRenderer.renderDocxPages(rich)
                val title = rich.title?.takeIf { it.isNotBlank() } ?: fallbackTitle
                val pages = mutableListOf<Page>()
                val assets = LinkedHashMap<String, ByteArray>()
                val outlines = mutableListOf<OutlineEntry>()
                rendered.forEachIndexed { idx, rp ->
                    val assetPath = "assets/doc_${idx + 1}.png"
                    assets[assetPath] = rp.pngBytes
                    pages.add(Page(width = rp.width, height = rp.height, backgroundAsset = assetPath, extractedText = rp.extractedText))
                    rp.headingTitle?.takeIf { it.isNotBlank() }?.let { outlines.add(OutlineEntry(it, idx, 0)) }
                }
                return ImportedNote(title, NotebookDoc(kind = NoteKind.NOTEBOOK, pages = pages, outlines = outlines, assets = assets))
            }
        }
        val extracted = if (isZip(bytes)) {
            DocumentExtractor.extractDocx(ByteArrayInputStream(bytes))
        } else {
            DocumentExtractor.extractLegacyText(ByteArrayInputStream(bytes), fallbackTitle)
        }
        val title = extracted.title?.takeIf { it.isNotBlank() } ?: fallbackTitle
        val pages = mutableListOf<Page>()
        val assets = LinkedHashMap<String, ByteArray>()
        val outlines = mutableListOf<OutlineEntry>()
        val total = extracted.pages.size
        extracted.pages.forEachIndexed { idx, ep ->
            val assetPath = "assets/doc_${idx + 1}.png"
            assets[assetPath] = DocumentBitmapRenderer.renderDocumentPagePng(ep, idx + 1, total, serif = false)
            val txt = (listOfNotNull(ep.title) + ep.blocks.map { it.text }).joinToString("\n")
            pages.add(Page(width = Page.WIDTH, height = Page.HEIGHT, backgroundAsset = assetPath, extractedText = txt))
            ep.blocks.firstOrNull { it.isHeading }?.let { outlines.add(OutlineEntry(it.text, idx, 0)) }
        }
        return ImportedNote(title, NotebookDoc(kind = NoteKind.NOTEBOOK, pages = pages, outlines = outlines, assets = assets))
    }

    private fun importEpub(cr: ContentResolver, uri: Uri, fallbackTitle: String): ImportedNote {
        val bytes = cr.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Cannot read EPUB file")
        val extracted = DocumentExtractor.extractEpub(ByteArrayInputStream(bytes))
        val title = extracted.title?.takeIf { it.isNotBlank() } ?: fallbackTitle
        val pages = mutableListOf<Page>()
        val assets = LinkedHashMap<String, ByteArray>()
        val outlines = mutableListOf<OutlineEntry>()
        val total = extracted.pages.size
        extracted.pages.forEachIndexed { idx, ep ->
            val assetPath = "assets/epub_${idx + 1}.png"
            assets[assetPath] = DocumentBitmapRenderer.renderDocumentPagePng(ep, idx + 1, total, serif = true)
            val txt = (listOfNotNull(ep.title) + ep.blocks.map { it.text }).joinToString("\n")
            pages.add(Page(width = Page.WIDTH, height = Page.HEIGHT, backgroundAsset = assetPath, extractedText = txt))
            ep.title?.takeIf { it.isNotBlank() }?.let { outlines.add(OutlineEntry(it, idx, 0)) }
        }
        return ImportedNote(title, NotebookDoc(kind = NoteKind.NOTEBOOK, pages = pages, outlines = outlines, assets = assets))
    }

    private fun isZip(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()

    private fun rotateIfNeeded(bmp: Bitmap, orientation: Int): Bitmap {
        val deg = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return bmp
        }
        val matrix = Matrix().apply { postRotate(deg) }
        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
        if (rotated !== bmp) bmp.recycle()
        return rotated
    }

    private fun resolveFileName(cr: ContentResolver, uri: Uri): String {
        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) c.getString(idx)?.let { if (it.isNotBlank()) return it }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "Imported"
    }
}
