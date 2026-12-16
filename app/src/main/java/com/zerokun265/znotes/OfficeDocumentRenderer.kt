package com.zerokun265.znotes

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import com.zerokun265.znotes.core.DocxBlock
import com.zerokun265.znotes.core.OfficeAlign
import com.zerokun265.znotes.core.PptxElement
import com.zerokun265.znotes.core.PptxParagraph
import com.zerokun265.znotes.core.PptxSlide
import com.zerokun265.znotes.core.RichDocxDocument
import com.zerokun265.znotes.core.RichPptxDocument
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Renders parsed [RichDocxDocument] and [RichPptxDocument] models onto crisp,
 * print-faithful and slide-faithful bitmaps (preserving typography, bold/italic/underline,
 * colors, highlights, alignments, lists, embedded images, positioned shapes,
 * slide backgrounds, and real bordered tables).
 */
object OfficeDocumentRenderer {

    data class VectorPdfResult(
        val pdfBytes: ByteArray,
        val pagesMeta: List<VectorPageMeta>
    )

    data class VectorPageMeta(
        val width: Float,
        val height: Float,
        val extractedText: String,
        val headingTitle: String?
    )

    // ==================== DOCX PRINT VECTOR PDF RENDERER ====================

    /**
     * Renders a [RichDocxDocument] directly into a resolution-independent vector
     * PDF (`PdfDocument`) so text, headings, tables, and graphics stay razor-sharp
     * at any zoom level via [PdfPageRenderCache].
     */
    fun renderDocxToVectorPdf(doc: RichDocxDocument): VectorPdfResult {
        val targetW = doc.pageWidthPt.roundToInt().coerceIn(360, 1200)
        val ptToPx = 1f
        val targetH = doc.pageHeightPt.roundToInt().coerceIn(480, 1800)
        val marL = doc.marginLeftPt
        val marR = doc.marginRightPt
        val marT = doc.marginTopPt
        val marB = doc.marginBottomPt
        val contentW = (targetW - marL - marR).coerceAtLeast(180f)

        val pdf = PdfDocument()
        val meta = mutableListOf<VectorPageMeta>()
        var pageNum = 1
        var pdfPage = pdf.startPage(PdfDocument.PageInfo.Builder(targetW, targetH, pageNum).create())
        var canvas = pdfPage.canvas.apply { drawColor(Color.WHITE) }
        var curY = marT
        val pageText = StringBuilder()
        var pageHeading: String? = null
        var hasDrawnOnPage = false
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        fun finishCurrentPage(startNext: Boolean) {
            pdf.finishPage(pdfPage)
            meta.add(
                VectorPageMeta(
                    width = 1000f,
                    height = 1000f * targetH / targetW.toFloat(),
                    extractedText = pageText.toString().trim(),
                    headingTitle = pageHeading
                )
            )
            pageText.clear()
            pageHeading = null
            hasDrawnOnPage = false
            if (startNext) {
                pageNum++
                pdfPage = pdf.startPage(PdfDocument.PageInfo.Builder(targetW, targetH, pageNum).create())
                canvas = pdfPage.canvas.apply { drawColor(Color.WHITE) }
                curY = marT
            }
        }

        fun ensureSpace(neededH: Float) {
            if (hasDrawnOnPage && curY + neededH > targetH - marB) {
                finishCurrentPage(startNext = true)
            }
        }

        fun drawParagraph(p: DocxBlock.Paragraph) {
            if (p.pageBreakBefore && hasDrawnOnPage) finishCurrentPage(startNext = true)
            curY += p.spaceBeforePt * ptToPx

            val images = p.runs.filter { it.imagePath != null }
            val textRuns = p.runs.filter { it.imagePath == null }

            if (textRuns.isNotEmpty() || p.listMarker != null) {
                val indent = p.indentLeftPt * ptToPx
                val availW = (contentW - indent).toInt().coerceAtLeast(100)
                val ssb = buildDocxSpannable(p, ptToPx)
                val plain = ssb.toString()
                if (plain.isNotBlank()) {
                    if (p.isHeading && pageHeading == null) pageHeading = plain.trim()
                    pageText.append(plain).append('\n')
                    val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                        textSize = 11f
                        color = Color.parseColor("#FF1F2937")
                    }
                    val layout = StaticLayout.Builder.obtain(ssb, 0, ssb.length, tp, availW)
                        .setAlignment(toLayoutAlign(p.align))
                        .setLineSpacing(1.5f, 1.18f)
                        .build()

                    ensureSpace(layout.height.toFloat())
                    p.shadingColor?.let { shade ->
                        paint.style = Paint.Style.FILL
                        paint.color = shade
                        canvas.drawRect(marL + indent - 3f, curY - 2f, targetW - marR + 3f, curY + layout.height + 2f, paint)
                    }
                    canvas.save()
                    canvas.translate(marL + indent, curY)
                    layout.draw(canvas)
                    canvas.restore()
                    curY += layout.height.toFloat()
                    hasDrawnOnPage = true
                }
            }

            for (imgRun in images) {
                val raw = doc.media[imgRun.imagePath] ?: continue
                val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: continue
                val desiredW = imgRun.imageWidthPt.coerceAtLeast(24f)
                val desiredH = imgRun.imageHeightPt.coerceAtLeast(18f)
                val scaleDown = minOf(1f, contentW / desiredW, (targetH - marT - marB - 12f) / desiredH)
                val drawW = desiredW * scaleDown
                val drawH = desiredH * scaleDown
                ensureSpace(drawH + 6f)
                val drawX = when (p.align) {
                    OfficeAlign.CENTER -> marL + (contentW - drawW) * 0.5f
                    OfficeAlign.RIGHT -> targetW - marR - drawW
                    else -> marL + p.indentLeftPt
                }
                canvas.drawBitmap(decoded, null, RectF(drawX, curY, drawX + drawW, curY + drawH), bmpPaint)
                decoded.recycle()
                curY += drawH + 6f
                hasDrawnOnPage = true
            }

            p.bottomBorderColor?.let { bColor ->
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1f
                paint.color = bColor
                canvas.drawLine(marL, curY + 2f, targetW - marR, curY + 2f, paint)
                curY += 5f
                hasDrawnOnPage = true
            }

            curY += p.spaceAfterPt
            if (p.pageBreakAfter && hasDrawnOnPage) finishCurrentPage(startNext = true)
        }

        fun drawTable(tbl: DocxBlock.Table) {
            val colWidths = tbl.colFractions.map { it * contentW }
            val cellPad = 4f
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 0.8f; color = Color.parseColor("#FF94A3B8")
            }
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

            for (row in tbl.rows) {
                val cellLayouts = mutableListOf<Triple<RectF, Int?, List<StaticLayout>>>()
                var colCursor = 0
                var maxRowH = 16f
                var xPos = marL
                for (cell in row.cells) {
                    val span = cell.gridSpan.coerceAtLeast(1)
                    var cw = 0f
                    for (k in 0 until span) {
                        cw += colWidths.getOrElse(colCursor + k) { contentW / colWidths.size.coerceAtLeast(1) }
                    }
                    colCursor += span
                    val innerW = (cw - cellPad * 2).toInt().coerceAtLeast(24)
                    val layouts = mutableListOf<StaticLayout>()
                    var hSum = cellPad * 2
                    for (cp in cell.paragraphs) {
                        val ssb = buildDocxSpannable(cp, 0.92f)
                        if (ssb.isNotBlank()) {
                            pageText.append(ssb).append(' ')
                            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                                textSize = 10f; color = Color.parseColor("#FF1F2937")
                            }
                            val ly = StaticLayout.Builder.obtain(ssb, 0, ssb.length, tp, innerW)
                                .setAlignment(toLayoutAlign(cp.align))
                                .setLineSpacing(1f, 1.12f)
                                .build()
                            layouts.add(ly)
                            hSum += ly.height + 2f
                        }
                    }
                    maxRowH = maxOf(maxRowH, hSum)
                    cellLayouts.add(Triple(RectF(xPos, 0f, xPos + cw, 0f), cell.shadingColor, layouts))
                    xPos += cw
                }
                pageText.append('\n')
                ensureSpace(maxRowH)
                for ((rect, shade, layouts) in cellLayouts) {
                    val r = RectF(rect.left, curY, rect.right, curY + maxRowH)
                    if (shade != null) { fillPaint.color = shade; canvas.drawRect(r, fillPaint) }
                    canvas.drawRect(r, borderPaint)
                    var cy = curY + cellPad
                    for (ly in layouts) {
                        canvas.save(); canvas.translate(rect.left + cellPad, cy); ly.draw(canvas); canvas.restore()
                        cy += ly.height + 2f
                    }
                }
                curY += maxRowH
                hasDrawnOnPage = true
            }
            curY += 6f
        }

        val pdfBytes = try {
            for (block in doc.blocks) {
                when (block) {
                    is DocxBlock.Paragraph -> drawParagraph(block)
                    is DocxBlock.Table -> drawTable(block)
                }
            }
            finishCurrentPage(startNext = false)
            ByteArrayOutputStream().also { pdf.writeTo(it) }.toByteArray()
        } finally {
            pdf.close()
        }
        return VectorPdfResult(pdfBytes, meta)
    }

    /**
     * Renders a [RichPptxDocument] directly into a resolution-independent vector
     * PDF (`PdfDocument`) so every slide's text, shapes, and tables stay razor-sharp
     * at any zoom level (no blurry PNG scaling!).
     */
    fun renderPptxToVectorPdf(doc: RichPptxDocument): VectorPdfResult {
        val w = doc.slideWidthPt.roundToInt().coerceIn(480, 1600)
        val h = doc.slideHeightPt.roundToInt().coerceIn(300, 1200)
        val pdf = PdfDocument()
        val meta = mutableListOf<VectorPageMeta>()
        val pdfBytes = try {
            doc.slides.forEachIndexed { idx, slide ->
                val pdfPage = pdf.startPage(PdfDocument.PageInfo.Builder(w, h, idx + 1).create())
                val extracted = drawSlideOnCanvas(pdfPage.canvas, slide, doc.media, w, h, ptToPx = 1f)
                pdf.finishPage(pdfPage)
                meta.add(
                    VectorPageMeta(
                        width = 1600f,
                        height = 1600f * h / w.toFloat(),
                        extractedText = extracted,
                        headingTitle = slide.title
                    )
                )
            }
            ByteArrayOutputStream().also { pdf.writeTo(it) }.toByteArray()
        } finally {
            pdf.close()
        }
        return VectorPdfResult(pdfBytes, meta)
    }

    data class RenderedPage(
        val pngBytes: ByteArray,
        val width: Float,
        val height: Float,
        val extractedText: String,
        val headingTitle: String?
    )

    // ==================== DOCX PRINT RENDERER ====================

    fun renderDocxPages(doc: RichDocxDocument): List<RenderedPage> {
        val targetW = 1240
        val ptToPx = targetW / doc.pageWidthPt.coerceAtLeast(300f)
        val targetH = (doc.pageHeightPt * ptToPx).roundToInt().coerceIn(1000, 2400)
        val marL = doc.marginLeftPt * ptToPx
        val marR = doc.marginRightPt * ptToPx
        val marT = doc.marginTopPt * ptToPx
        val marB = doc.marginBottomPt * ptToPx
        val contentW = (targetW - marL - marR).coerceAtLeast(300f)

        val pages = mutableListOf<RenderedPage>()
        var bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        var canvas = Canvas(bmp).apply { drawColor(Color.WHITE) }
        var curY = marT
        val pageText = StringBuilder()
        var pageHeading: String? = null
        var hasDrawnOnPage = false
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        fun flushPage() {
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 90, out)
            bmp.recycle()
            pages.add(
                RenderedPage(
                    pngBytes = out.toByteArray(),
                    width = 1000f,
                    height = 1000f * targetH / targetW.toFloat(),
                    extractedText = pageText.toString().trim(),
                    headingTitle = pageHeading
                )
            )
            bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            canvas = Canvas(bmp).apply { drawColor(Color.WHITE) }
            curY = marT
            pageText.clear()
            pageHeading = null
            hasDrawnOnPage = false
        }

        fun ensureSpace(neededH: Float) {
            if (hasDrawnOnPage && curY + neededH > targetH - marB) {
                flushPage()
            }
        }

        fun drawParagraph(p: DocxBlock.Paragraph) {
            if (p.pageBreakBefore && hasDrawnOnPage) flushPage()
            curY += p.spaceBeforePt * ptToPx

            // Draw any embedded images in this paragraph at their proper proportions
            val images = p.runs.filter { it.imagePath != null }
            val textRuns = p.runs.filter { it.imagePath == null }

            if (textRuns.isNotEmpty() || p.listMarker != null) {
                val indent = p.indentLeftPt * ptToPx
                val availW = (contentW - indent).toInt().coerceAtLeast(160)
                val ssb = buildDocxSpannable(p, ptToPx)
                val plain = ssb.toString()
                if (plain.isNotBlank()) {
                    if (p.isHeading && pageHeading == null) pageHeading = plain.trim()
                    pageText.append(plain).append('\n')
                    val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                        textSize = 11f * ptToPx
                        color = Color.parseColor("#FF1F2937")
                    }
                    val layout = StaticLayout.Builder.obtain(ssb, 0, ssb.length, tp, availW)
                        .setAlignment(toLayoutAlign(p.align))
                        .setLineSpacing(2f, 1.18f)
                        .build()

                    ensureSpace(layout.height.toFloat())
                    p.shadingColor?.let { shade ->
                        paint.style = Paint.Style.FILL
                        paint.color = shade
                        canvas.drawRect(marL + indent - 6f, curY - 4f, targetW - marR + 6f, curY + layout.height + 4f, paint)
                    }
                    canvas.save()
                    canvas.translate(marL + indent, curY)
                    layout.draw(canvas)
                    canvas.restore()
                    curY += layout.height.toFloat()
                    hasDrawnOnPage = true
                }
            }

            for (imgRun in images) {
                val raw = doc.media[imgRun.imagePath] ?: continue
                val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: continue
                val desiredW = (imgRun.imageWidthPt * ptToPx).coerceAtLeast(48f)
                val desiredH = (imgRun.imageHeightPt * ptToPx).coerceAtLeast(36f)
                val scaleDown = minOf(1f, contentW / desiredW, (targetH - marT - marB - 20f) / desiredH)
                val drawW = desiredW * scaleDown
                val drawH = desiredH * scaleDown
                ensureSpace(drawH + 8f)
                val drawX = when (p.align) {
                    OfficeAlign.CENTER -> marL + (contentW - drawW) * 0.5f
                    OfficeAlign.RIGHT -> targetW - marR - drawW
                    else -> marL + p.indentLeftPt * ptToPx
                }
                canvas.drawBitmap(decoded, null, RectF(drawX, curY, drawX + drawW, curY + drawH), bmpPaint)
                decoded.recycle()
                curY += drawH + 8f
                hasDrawnOnPage = true
            }

            p.bottomBorderColor?.let { bColor ->
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2f
                paint.color = bColor
                canvas.drawLine(marL, curY + 3f, targetW - marR, curY + 3f, paint)
                curY += 8f
                hasDrawnOnPage = true
            }

            curY += p.spaceAfterPt * ptToPx
            if (p.pageBreakAfter && hasDrawnOnPage) flushPage()
        }

        fun drawTable(tbl: DocxBlock.Table) {
            val colWidths = tbl.colFractions.map { it * contentW }
            val cellPad = 8f
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 1.5f; color = Color.parseColor("#FF94A3B8")
            }
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

            for (row in tbl.rows) {
                // Measure each cell's rich layouts first so we know exact row height
                val cellLayouts = mutableListOf<Triple<RectF, Int?, List<StaticLayout>>>()
                var colCursor = 0
                var maxRowH = 26f
                var xPos = marL
                for (cell in row.cells) {
                    val span = cell.gridSpan.coerceAtLeast(1)
                    var cw = 0f
                    for (k in 0 until span) {
                        cw += colWidths.getOrElse(colCursor + k) { contentW / colWidths.size.coerceAtLeast(1) }
                    }
                    colCursor += span
                    val innerW = (cw - cellPad * 2).toInt().coerceAtLeast(40)
                    val layouts = mutableListOf<StaticLayout>()
                    var hSum = cellPad * 2
                    for (cp in cell.paragraphs) {
                        val ssb = buildDocxSpannable(cp, ptToPx * 0.92f)
                        if (ssb.isNotBlank()) {
                            pageText.append(ssb).append(' ')
                            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                                textSize = 10f * ptToPx
                                color = Color.parseColor("#FF1F2937")
                            }
                            val ly = StaticLayout.Builder.obtain(ssb, 0, ssb.length, tp, innerW)
                                .setAlignment(toLayoutAlign(cp.align))
                                .setLineSpacing(1f, 1.12f)
                                .build()
                            layouts.add(ly)
                            hSum += ly.height + 4f
                        }
                    }
                    maxRowH = maxOf(maxRowH, hSum)
                    cellLayouts.add(Triple(RectF(xPos, 0f, xPos + cw, 0f), cell.shadingColor, layouts))
                    xPos += cw
                }
                pageText.append('\n')

                ensureSpace(maxRowH)
                for ((rect, shade, layouts) in cellLayouts) {
                    val r = RectF(rect.left, curY, rect.right, curY + maxRowH)
                    if (shade != null) {
                        fillPaint.color = shade
                        canvas.drawRect(r, fillPaint)
                    }
                    canvas.drawRect(r, borderPaint)
                    var cy = curY + cellPad
                    for (ly in layouts) {
                        canvas.save()
                        canvas.translate(rect.left + cellPad, cy)
                        ly.draw(canvas)
                        canvas.restore()
                        cy += ly.height + 4f
                    }
                }
                curY += maxRowH
                hasDrawnOnPage = true
            }
            curY += 10f
        }

        for (block in doc.blocks) {
            when (block) {
                is DocxBlock.Paragraph -> drawParagraph(block)
                is DocxBlock.Table -> drawTable(block)
            }
        }
        if (hasDrawnOnPage || pages.isEmpty()) {
            flushPage()
        } else {
            bmp.recycle()
        }
        return pages
    }

    private fun buildDocxSpannable(p: DocxBlock.Paragraph, ptToPx: Float): SpannableStringBuilder {
        val sb = SpannableStringBuilder()
        if (!p.listMarker.isNullOrEmpty()) {
            val firstRun = p.runs.firstOrNull { it.imagePath == null }
            val start = sb.length
            sb.append(p.listMarker)
            val end = sb.length
            val px = ((firstRun?.fontSizePt ?: 11f) * ptToPx).roundToInt().coerceIn(14, 140)
            sb.setSpan(AbsoluteSizeSpan(px, false), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(ForegroundColorSpan(firstRun?.color ?: Color.parseColor("#FF1F2937")), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        for (run in p.runs) {
            if (run.imagePath != null || run.text.isEmpty()) continue
            val start = sb.length
            sb.append(run.text)
            val end = sb.length
            val px = (run.fontSizePt * ptToPx).roundToInt().coerceIn(12, 160)
            sb.setSpan(AbsoluteSizeSpan(px, false), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(ForegroundColorSpan(run.color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val style = when {
                run.bold && run.italic -> Typeface.BOLD_ITALIC
                run.bold -> Typeface.BOLD
                run.italic -> Typeface.ITALIC
                else -> Typeface.NORMAL
            }
            if (style != Typeface.NORMAL) {
                sb.setSpan(StyleSpan(style), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (run.underline) sb.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (run.strikethrough) sb.setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            run.highlightColor?.let { hl ->
                sb.setSpan(BackgroundColorSpan(hl), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return sb
    }

    // ==================== PPTX SLIDE RENDERER ====================

    fun renderPptxSlides(doc: RichPptxDocument): List<RenderedPage> {
        val targetW = 1600
        val aspect = (doc.slideHeightPt / doc.slideWidthPt.coerceAtLeast(100f)).coerceIn(0.4f, 1.5f)
        val targetH = (targetW * aspect).roundToInt().coerceIn(600, 1600)
        val ptToPx = targetW / doc.slideWidthPt.coerceAtLeast(300f)

        return doc.slides.map { slide -> renderOneSlide(slide, doc.media, targetW, targetH, ptToPx) }
    }

    private fun renderOneSlide(
        slide: PptxSlide,
        media: Map<String, ByteArray>,
        w: Int,
        h: Int,
        ptToPx: Float
    ): RenderedPage {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val extracted = drawSlideOnCanvas(Canvas(bmp), slide, media, w, h, ptToPx)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 90, out)
        bmp.recycle()
        return RenderedPage(
            pngBytes = out.toByteArray(),
            width = w.toFloat(),
            height = h.toFloat(),
            extractedText = extracted,
            headingTitle = slide.title
        )
    }

    private fun drawSlideOnCanvas(
        canvas: Canvas,
        slide: PptxSlide,
        media: Map<String, ByteArray>,
        w: Int,
        h: Int,
        ptToPx: Float
    ): String {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val extracted = StringBuilder()

        // 1. Background (solid / gradient / picture)
        val bgGradEnd = slide.backgroundGradEnd
        if (bgGradEnd != null) {
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), slide.backgroundColor, bgGradEnd, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
            paint.shader = null
        } else {
            canvas.drawColor(slide.backgroundColor)
        }
        slide.backgroundImagePath?.let { bgPath ->
            media[bgPath]?.let { bytes ->
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { bgBmp ->
                    canvas.drawBitmap(bgBmp, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), bmpPaint)
                    bgBmp.recycle()
                }
            }
        }

        // 2. Positioned slide elements in z-order
        for (el in slide.elements) {
            when (el) {
                is PptxElement.Image -> {
                    val bytes = media[el.imagePath] ?: continue
                    val img = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
                    val rect = RectF(el.x * w, el.y * h, (el.x + el.w) * w, (el.y + el.h) * h)
                    canvas.save()
                    if (abs(el.rotationDeg) > 0.1f) canvas.rotate(el.rotationDeg, rect.centerX(), rect.centerY())
                    canvas.drawBitmap(img, null, rect, bmpPaint)
                    canvas.restore()
                    img.recycle()
                }

                is PptxElement.Shape -> {
                    val rect = RectF(el.x * w, el.y * h, (el.x + el.w) * w, (el.y + el.h) * h)
                    val path = buildPptxGeomPath(el.presetGeom, rect)
                    canvas.save()
                    if (abs(el.rotationDeg) > 0.1f) canvas.rotate(el.rotationDeg, rect.centerX(), rect.centerY())

                    val fc = el.fillColor
                    val fge = el.fillGradEnd
                    if (fc != null) {
                        paint.style = Paint.Style.FILL
                        if (fge != null) {
                            paint.shader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom, fc, fge, Shader.TileMode.CLAMP)
                            paint.color = Color.WHITE
                        } else {
                            paint.shader = null
                            paint.color = fc
                        }
                        canvas.drawPath(path, paint)
                        paint.shader = null
                    }

                    val bc = el.borderColor
                    if (bc != null && el.borderWidthPt > 0.1f) {
                        paint.style = Paint.Style.STROKE
                        paint.strokeWidth = (el.borderWidthPt * ptToPx).coerceIn(1.5f, 16f)
                        paint.color = bc
                        canvas.drawPath(path, paint)
                    }

                    if (el.paragraphs.isNotEmpty()) {
                        drawPptxTextInRect(canvas, rect, el.paragraphs, ptToPx, el.verticalCenter, extracted)
                    }
                    canvas.restore()
                }

                is PptxElement.Table -> {
                    val rect = RectF(el.x * w, el.y * h, (el.x + el.w) * w, (el.y + el.h) * h)
                    val rowH = rect.height() / el.rows.size.coerceAtLeast(1)
                    val borderP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE; strokeWidth = 1.6f; color = Color.parseColor("#FF94A3B8")
                    }
                    val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
                    el.rows.forEachIndexed { rIdx, row ->
                        var cx = rect.left
                        val ry = rect.top + rIdx * rowH
                        row.cells.forEachIndexed { cIdx, cell ->
                            val cw = rect.width() * el.colFractions.getOrElse(cIdx) { 1f / row.cells.size.coerceAtLeast(1) }
                            val cr = RectF(cx, ry, cx + cw, ry + rowH)
                            cell.fillColor?.let { fillP.color = it; canvas.drawRect(cr, fillP) }
                            canvas.drawRect(cr, borderP)
                            if (cell.paragraphs.isNotEmpty()) {
                                drawPptxTextInRect(canvas, cr, cell.paragraphs, ptToPx, verticalCenter = true, extracted = extracted)
                            }
                            cx += cw
                        }
                    }
                }
            }
        }

        return extracted.toString().trim()
    }

    private fun drawPptxTextInRect(
        canvas: Canvas,
        rect: RectF,
        paragraphs: List<PptxParagraph>,
        ptToPx: Float,
        verticalCenter: Boolean,
        extracted: StringBuilder
    ) {
        val pad = 10f
        val availW = (rect.width() - pad * 2).toInt().coerceAtLeast(36)
        val availH = (rect.height() - pad * 2).coerceAtLeast(24f)

        fun buildLayouts(scale: Float): Pair<List<Pair<StaticLayout, Float>>, Float> {
            val list = mutableListOf<Pair<StaticLayout, Float>>()
            var totalH = 0f
            for (p in paragraphs) {
                val sb = SpannableStringBuilder()
                val indentPx = p.level * 18f * scale
                if (!p.bullet.isNullOrEmpty()) {
                    val first = p.runs.firstOrNull()
                    val s = sb.length
                    sb.append(p.bullet)
                    val px = ((first?.fontSizePt ?: 18f) * ptToPx * scale).roundToInt().coerceIn(11, 140)
                    sb.setSpan(AbsoluteSizeSpan(px, false), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(first?.color ?: Color.BLACK), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                for (run in p.runs) {
                    val s = sb.length
                    sb.append(run.text)
                    val e = sb.length
                    val px = (run.fontSizePt * ptToPx * scale).roundToInt().coerceIn(11, 160)
                    sb.setSpan(AbsoluteSizeSpan(px, false), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(run.color), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    val st = when {
                        run.bold && run.italic -> Typeface.BOLD_ITALIC
                        run.bold -> Typeface.BOLD
                        run.italic -> Typeface.ITALIC
                        else -> Typeface.NORMAL
                    }
                    if (st != Typeface.NORMAL) sb.setSpan(StyleSpan(st), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (run.underline) sb.setSpan(UnderlineSpan(), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                if (sb.isEmpty()) continue
                val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 18f * ptToPx * scale; color = Color.BLACK }
                val ly = StaticLayout.Builder.obtain(sb, 0, sb.length, tp, (availW - indentPx.toInt()).coerceAtLeast(30))
                    .setAlignment(toLayoutAlign(p.align))
                    .setLineSpacing(2f, 1.12f)
                    .build()
                list.add(ly to indentPx)
                totalH += ly.height + 6f * scale
            }
            return list to totalH
        }

        // Auto-shrink text slightly if it overflows its PowerPoint shape box (just like PowerPoint!)
        var (layouts, totalH) = buildLayouts(1f)
        if (totalH > availH * 1.05f && totalH > 1f) {
            val shrink = (availH / totalH).coerceIn(0.55f, 0.95f)
            val pair = buildLayouts(shrink)
            layouts = pair.first
            totalH = pair.second
        }

        for (p in paragraphs) {
            val txt = p.runs.joinToString("") { it.text }.trim()
            if (txt.isNotEmpty()) extracted.append(txt).append('\n')
        }

        canvas.save()
        canvas.clipRect(rect)
        var y = if (verticalCenter) rect.top + pad + ((availH - totalH) * 0.5f).coerceAtLeast(0f) else rect.top + pad
        for ((ly, indent) in layouts) {
            canvas.save()
            canvas.translate(rect.left + pad + indent, y)
            ly.draw(canvas)
            canvas.restore()
            y += ly.height + 6f
        }
        canvas.restore()
    }

    private fun buildPptxGeomPath(geom: String, rect: RectF): Path = Path().apply {
        when (geom.lowercase()) {
            "roundrect", "round1rect", "round2samereact" -> {
                val r = (minOf(rect.width(), rect.height()) * 0.14f).coerceIn(6f, 32f)
                addRoundRect(rect, r, r, Path.Direction.CW)
            }
            "ellipse" -> addOval(rect, Path.Direction.CW)
            "triangle" -> {
                moveTo(rect.centerX(), rect.top)
                lineTo(rect.right, rect.bottom)
                lineTo(rect.left, rect.bottom)
                close()
            }
            "diamond" -> {
                moveTo(rect.centerX(), rect.top)
                lineTo(rect.right, rect.centerY())
                lineTo(rect.centerX(), rect.bottom)
                lineTo(rect.left, rect.centerY())
                close()
            }
            "rightarrow" -> {
                val cy = rect.centerY(); val ry = rect.height() * 0.5f
                val headX = rect.left + rect.width() * 0.65f
                moveTo(rect.left, cy - ry * 0.4f); lineTo(headX, cy - ry * 0.4f); lineTo(headX, rect.top)
                lineTo(rect.right, cy); lineTo(headX, rect.bottom); lineTo(headX, cy + ry * 0.4f)
                lineTo(rect.left, cy + ry * 0.4f); close()
            }
            else -> addRect(rect, Path.Direction.CW)
        }
    }

    private fun toLayoutAlign(align: OfficeAlign): Layout.Alignment = when (align) {
        OfficeAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
        OfficeAlign.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
        else -> Layout.Alignment.ALIGN_NORMAL
    }
}
