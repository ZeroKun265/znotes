package com.zerokun265.znotes.core

import com.zerokun265.znotes.core.DocumentTextHelper.childElements
import com.zerokun265.znotes.core.DocumentTextHelper.firstTagText
import com.zerokun265.znotes.core.DocumentTextHelper.parseXml
import com.zerokun265.znotes.core.DocumentTextHelper.readZipEntries
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.InputStream
import kotlin.math.roundToInt

// ---- Rich DOCX Print-Fidelity Models ----

enum class OfficeAlign { LEFT, CENTER, RIGHT, JUSTIFY }

data class DocxRun(
    val text: String = "",
    val fontSizePt: Float = 11f,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikethrough: Boolean = false,
    val color: Int = 0xFF111827.toInt(),
    val highlightColor: Int? = null,
    val imagePath: String? = null,
    val imageWidthPt: Float = 0f,
    val imageHeightPt: Float = 0f
)

sealed class DocxBlock {
    data class Paragraph(
        val runs: List<DocxRun>,
        val align: OfficeAlign = OfficeAlign.LEFT,
        val spaceBeforePt: Float = 0f,
        val spaceAfterPt: Float = 6f,
        val indentLeftPt: Float = 0f,
        val listMarker: String? = null,
        val isHeading: Boolean = false,
        val headingLevel: Int = 0,
        val shadingColor: Int? = null,
        val bottomBorderColor: Int? = null,
        val pageBreakBefore: Boolean = false,
        val pageBreakAfter: Boolean = false
    ) : DocxBlock()

    data class Table(
        val colFractions: List<Float>,
        val rows: List<DocxTableRow>
    ) : DocxBlock()
}

data class DocxTableRow(val cells: List<DocxTableCell>)

data class DocxTableCell(
    val paragraphs: List<DocxBlock.Paragraph>,
    val shadingColor: Int? = null,
    val gridSpan: Int = 1
)

data class RichDocxDocument(
    val title: String?,
    val pageWidthPt: Float = 595f,
    val pageHeightPt: Float = 842f,
    val marginLeftPt: Float = 56f,
    val marginRightPt: Float = 56f,
    val marginTopPt: Float = 56f,
    val marginBottomPt: Float = 56f,
    val blocks: List<DocxBlock>,
    val media: Map<String, ByteArray>
)

// ---- Rich PPTX Slide-Fidelity Models ----

data class PptxRun(
    val text: String,
    val fontSizePt: Float = 18f,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val color: Int = 0xFF111827.toInt()
)

data class PptxParagraph(
    val runs: List<PptxRun>,
    val align: OfficeAlign = OfficeAlign.LEFT,
    val bullet: String? = null,
    val level: Int = 0,
    val spaceBeforePt: Float = 2f,
    val spaceAfterPt: Float = 4f
)

sealed class PptxElement {
    data class Image(
        val x: Float, val y: Float, val w: Float, val h: Float,
        val rotationDeg: Float = 0f,
        val imagePath: String
    ) : PptxElement()

    data class Shape(
        val x: Float, val y: Float, val w: Float, val h: Float,
        val rotationDeg: Float = 0f,
        val presetGeom: String = "rect",
        val fillColor: Int? = null,
        val fillGradEnd: Int? = null,
        val borderColor: Int? = null,
        val borderWidthPt: Float = 0f,
        val paragraphs: List<PptxParagraph> = emptyList(),
        val verticalCenter: Boolean = false,
        val isTitlePlaceholder: Boolean = false
    ) : PptxElement()

    data class Table(
        val x: Float, val y: Float, val w: Float, val h: Float,
        val colFractions: List<Float>,
        val rows: List<PptxTableRow>
    ) : PptxElement()
}

data class PptxTableRow(val cells: List<PptxTableCell>)

data class PptxTableCell(
    val paragraphs: List<PptxParagraph>,
    val fillColor: Int? = null
)

data class PptxSlide(
    val title: String?,
    val backgroundColor: Int = 0xFFFFFFFF.toInt(),
    val backgroundGradEnd: Int? = null,
    val backgroundImagePath: String? = null,
    val elements: List<PptxElement>
)

data class RichPptxDocument(
    val title: String?,
    val slideWidthPt: Float = 960f,
    val slideHeightPt: Float = 540f,
    val slides: List<PptxSlide>,
    val media: Map<String, ByteArray>
)

/**
 * Pure-Kotlin print-fidelity DOCX and slide-fidelity PPTX XML parser.
 * Extracts real page/slide dimensions, theme colors, inline formatting runs,
 * embedded images, positioned shapes, groups, and tables without external libraries.
 */
object OfficeDocumentParser {

    private data class StyleDef(
        val fontSizePt: Float? = null,
        val bold: Boolean? = null,
        val italic: Boolean? = null,
        val color: Int? = null,
        val align: OfficeAlign? = null,
        val spaceBeforePt: Float? = null,
        val spaceAfterPt: Float? = null,
        val basedOn: String? = null
    )

    private data class RectNorm(val x: Float, val y: Float, val w: Float, val h: Float)

    // ==================== DOCX PARSER ====================

    fun parseDocx(input: InputStream): RichDocxDocument {
        val entries = readZipEntries(input)
        val docBytes = entries["word/document.xml"]
            ?: throw IllegalArgumentException("word/document.xml missing in DOCX file")
        val title = entries["docProps/core.xml"]?.let { runCatching { firstTagText(parseXml(it), "title") }.getOrNull() }
        val rels = parseRels(entries["word/_rels/document.xml.rels"], "word/")
        val styles = entries["word/styles.xml"]?.let { runCatching { parseWordStyles(parseXml(it)) }.getOrNull() }.orEmpty()
        val numberingIsBullet = entries["word/numbering.xml"]?.let { runCatching { parseWordNumbering(parseXml(it)) }.getOrNull() }.orEmpty()

        val doc = parseXml(docBytes)
        val body = doc.getElementsByTagNameNS("*", "body").item(0) as? Element
            ?: throw IllegalArgumentException("Invalid DOCX document body")

        // Page dimensions & margins from <w:sectPr>
        var pageW = 595f; var pageH = 842f
        var marL = 56f; var marR = 56f; var marT = 56f; var marB = 56f
        val sectPr = firstDirectOrNested(body, "sectPr")
        if (sectPr != null) {
            firstDirectOrNested(sectPr, "pgSz")?.let { sz ->
                attr(sz, "w")?.toFloatOrNull()?.let { pageW = (it / 20f).coerceIn(280f, 1200f) }
                attr(sz, "h")?.toFloatOrNull()?.let { pageH = (it / 20f).coerceIn(360f, 1800f) }
            }
            firstDirectOrNested(sectPr, "pgMar")?.let { m ->
                attr(m, "left")?.toFloatOrNull()?.let { marL = (it / 20f).coerceIn(20f, 140f) }
                attr(m, "right")?.toFloatOrNull()?.let { marR = (it / 20f).coerceIn(20f, 140f) }
                attr(m, "top")?.toFloatOrNull()?.let { marT = (it / 20f).coerceIn(20f, 140f) }
                attr(m, "bottom")?.toFloatOrNull()?.let { marB = (it / 20f).coerceIn(20f, 140f) }
            }
        }

        val numCounters = HashMap<String, Int>()
        val blocks = mutableListOf<DocxBlock>()
        for (el in childElements(body)) {
            when (el.localName) {
                "p" -> parseDocxParagraph(el, styles, rels, numberingIsBullet, numCounters)?.let { blocks.add(it) }
                "tbl" -> parseDocxTable(el, styles, rels, numberingIsBullet, numCounters)?.let { blocks.add(it) }
                "sdt" -> {
                    // Unwrap structured document tags (e.g. TOC / cover blocks)
                    val content = firstDirectOrNested(el, "sdtContent")
                    if (content != null) {
                        for (sub in childElements(content)) {
                            if (sub.localName == "p") parseDocxParagraph(sub, styles, rels, numberingIsBullet, numCounters)?.let { blocks.add(it) }
                            else if (sub.localName == "tbl") parseDocxTable(sub, styles, rels, numberingIsBullet, numCounters)?.let { blocks.add(it) }
                        }
                    }
                }
            }
        }

        val media = entries.filterKeys { it.startsWith("word/media/") }
        return RichDocxDocument(
            title = title,
            pageWidthPt = pageW,
            pageHeightPt = pageH,
            marginLeftPt = marL,
            marginRightPt = marR,
            marginTopPt = marT,
            marginBottomPt = marB,
            blocks = blocks,
            media = media
        )
    }

    private fun parseDocxParagraph(
        p: Element,
        styles: Map<String, StyleDef>,
        rels: Map<String, String>,
        numberingIsBullet: Map<String, Boolean>,
        numCounters: MutableMap<String, Int>
    ): DocxBlock.Paragraph? {
        val pPr = childElements(p).firstOrNull { it.localName == "pPr" }
        val styleId = pPr?.let { firstDirectOrNested(it, "pStyle") }?.let { attr(it, "val") }.orEmpty()
        val resolvedStyle = resolveStyleChain(styleId, styles)

        val headingLevel = when {
            styleId.equals("Title", true) -> 1
            styleId.equals("Subtitle", true) -> 2
            styleId.startsWith("Heading", true) -> styleId.removePrefix("Heading").removePrefix("heading").trim().toIntOrNull() ?: 1
            else -> 0
        }
        val isHeading = headingLevel > 0

        val defaultSize = resolvedStyle.fontSizePt ?: when (headingLevel) {
            1 -> 20f; 2 -> 16f; 3 -> 13.5f; 4 -> 12f; else -> 11f
        }
        val defaultBold = resolvedStyle.bold ?: (headingLevel in 1..4)
        val defaultItalic = resolvedStyle.italic ?: false
        val defaultColor = resolvedStyle.color ?: if (headingLevel == 1) 0xFF0F172A.toInt() else 0xFF1F2937.toInt()

        var align = resolvedStyle.align ?: OfficeAlign.LEFT
        var spaceBefore = resolvedStyle.spaceBeforePt ?: if (isHeading) 10f else 0f
        var spaceAfter = resolvedStyle.spaceAfterPt ?: if (isHeading) 6f else 5f
        var indentLeft = 0f
        var shadingColor: Int? = null
        var bottomBorderColor: Int? = null
        var pageBreakBefore = false
        var listMarker: String? = null

        if (pPr != null) {
            firstDirectOrNested(pPr, "jc")?.let { attr(it, "val") }?.let { jc ->
                align = when (jc.lowercase()) {
                    "center" -> OfficeAlign.CENTER
                    "right", "end" -> OfficeAlign.RIGHT
                    "both", "distribute" -> OfficeAlign.JUSTIFY
                    else -> OfficeAlign.LEFT
                }
            }
            firstDirectOrNested(pPr, "spacing")?.let { sp ->
                attr(sp, "before")?.toFloatOrNull()?.let { spaceBefore = (it / 20f).coerceIn(0f, 60f) }
                attr(sp, "after")?.toFloatOrNull()?.let { spaceAfter = (it / 20f).coerceIn(0f, 48f) }
            }
            firstDirectOrNested(pPr, "ind")?.let { ind ->
                attr(ind, "left")?.toFloatOrNull()?.let { indentLeft = (it / 20f).coerceIn(0f, 180f) }
            }
            firstDirectOrNested(pPr, "shd")?.let { shd ->
                parseHexRgb(attr(shd, "fill"))?.let { shadingColor = it }
            }
            firstDirectOrNested(pPr, "pBdr")?.let { pBdr ->
                firstDirectOrNested(pBdr, "bottom")?.let { b ->
                    val bVal = attr(b, "val").orEmpty()
                    if (bVal.isNotEmpty() && !bVal.equals("none", true) && !bVal.equals("nil", true)) {
                        bottomBorderColor = parseHexRgb(attr(b, "color")) ?: 0xFFCBD5E1.toInt()
                    }
                }
            }
            if (firstDirectOrNested(pPr, "pageBreakBefore") != null) pageBreakBefore = true
            firstDirectOrNested(pPr, "numPr")?.let { numPr ->
                val ilvl = firstDirectOrNested(numPr, "ilvl")?.let { attr(it, "val")?.toIntOrNull() } ?: 0
                val numId = firstDirectOrNested(numPr, "numId")?.let { attr(it, "val") }.orEmpty()
                if (numId.isNotEmpty() && numId != "0") {
                    indentLeft = maxOf(indentLeft, 18f + ilvl * 16f)
                    val isBullet = numberingIsBullet[numId] ?: true
                    listMarker = if (isBullet) {
                        when (ilvl % 3) { 0 -> "• "; 1 -> "◦ "; else -> "▪ " }
                    } else {
                        val key = "${numId}_$ilvl"
                        val next = (numCounters[key] ?: 0) + 1
                        numCounters[key] = next
                        "$next. "
                    }
                }
            }
        }

        val runs = mutableListOf<DocxRun>()
        var pageBreakAfter = false

        fun processRunElement(r: Element) {
            val rPr = childElements(r).firstOrNull { it.localName == "rPr" }
            var sz = defaultSize
            var bold = defaultBold
            var italic = defaultItalic
            var underline = false
            var strike = false
            var color = defaultColor
            var highlight: Int? = null
            if (rPr != null) {
                firstDirectOrNested(rPr, "sz")?.let { attr(it, "val")?.toFloatOrNull() }?.let { sz = (it / 2f).coerceIn(6f, 72f) }
                firstDirectOrNested(rPr, "b")?.let { b -> bold = attr(b, "val") != "0" && attr(b, "val") != "false" }
                firstDirectOrNested(rPr, "i")?.let { i -> italic = attr(i, "val") != "0" && attr(i, "val") != "false" }
                firstDirectOrNested(rPr, "u")?.let { u ->
                    val v = attr(u, "val")
                    underline = v == null || (!v.equals("none", true) && v != "0")
                }
                firstDirectOrNested(rPr, "strike")?.let { st -> strike = attr(st, "val") != "0" && attr(st, "val") != "false" }
                firstDirectOrNested(rPr, "color")?.let { parseHexRgb(attr(it, "val")) }?.let { color = it }
                firstDirectOrNested(rPr, "highlight")?.let { parseWordHighlight(attr(it, "val")) }?.let { highlight = it }
                if (highlight == null) {
                    firstDirectOrNested(rPr, "shd")?.let { parseHexRgb(attr(it, "fill")) }?.let { highlight = it }
                }
            }

            for (child in childElements(r)) {
                when (child.localName) {
                    "t" -> {
                        val txt = child.textContent.orEmpty()
                        if (txt.isNotEmpty()) {
                            runs.add(DocxRun(txt, sz, bold, italic, underline, strike, color, highlight))
                        }
                    }
                    "tab" -> runs.add(DocxRun("    ", sz, bold, italic, underline, strike, color, highlight))
                    "br" -> {
                        if (attr(child, "type").equals("page", true)) {
                            if (runs.isEmpty()) pageBreakBefore = true else pageBreakAfter = true
                        } else {
                            runs.add(DocxRun("\n", sz, bold, italic, underline, strike, color, highlight))
                        }
                    }
                    "lastRenderedPageBreak" -> {
                        if (runs.isEmpty()) pageBreakBefore = true else pageBreakAfter = true
                    }
                    "drawing", "pict" -> {
                        extractDocxDrawing(child, rels)?.let { runs.add(it) }
                    }
                }
            }
        }

        for (child in childElements(p)) {
            when (child.localName) {
                "r" -> processRunElement(child)
                "hyperlink", "ins", "smartTag" -> {
                    for (sub in childElements(child)) {
                        if (sub.localName == "r") processRunElement(sub)
                    }
                }
            }
        }

        if (runs.isEmpty() && !pageBreakBefore && !pageBreakAfter && bottomBorderColor == null && shadingColor == null) {
            return DocxBlock.Paragraph(emptyList(), spaceAfterPt = 6f)
        }
        return DocxBlock.Paragraph(
            runs = runs,
            align = align,
            spaceBeforePt = spaceBefore,
            spaceAfterPt = spaceAfter,
            indentLeftPt = indentLeft,
            listMarker = listMarker,
            isHeading = isHeading,
            headingLevel = headingLevel,
            shadingColor = shadingColor,
            bottomBorderColor = bottomBorderColor,
            pageBreakBefore = pageBreakBefore,
            pageBreakAfter = pageBreakAfter
        )
    }

    private fun extractDocxDrawing(node: Element, rels: Map<String, String>): DocxRun? {
        val blip = firstDirectOrNested(node, "blip")
        val rId = blip?.let { attr(it, "embed") ?: attr(it, "link") }
            ?: firstDirectOrNested(node, "imagedata")?.let { attr(it, "id") }
            ?: return null
        val path = rels[rId] ?: return null
        val extent = firstDirectOrNested(node, "extent")
        val wPt = extent?.let { attr(it, "cx")?.toDoubleOrNull()?.div(12700.0)?.toFloat() }?.coerceIn(24f, 600f) ?: 260f
        val hPt = extent?.let { attr(it, "cy")?.toDoubleOrNull()?.div(12700.0)?.toFloat() }?.coerceIn(24f, 700f) ?: 180f
        return DocxRun(imagePath = path, imageWidthPt = wPt, imageHeightPt = hPt)
    }

    private fun parseDocxTable(
        tbl: Element,
        styles: Map<String, StyleDef>,
        rels: Map<String, String>,
        numberingIsBullet: Map<String, Boolean>,
        numCounters: MutableMap<String, Int>
    ): DocxBlock.Table? {
        val gridCols = mutableListOf<Float>()
        firstDirectOrNested(tbl, "tblGrid")?.let { grid ->
            for (c in childElements(grid)) {
                if (c.localName == "gridCol") {
                    gridCols.add((attr(c, "w")?.toFloatOrNull() ?: 2000f).coerceAtLeast(300f))
                }
            }
        }
        val rows = mutableListOf<DocxTableRow>()
        for (tr in childElements(tbl)) {
            if (tr.localName != "tr") continue
            val cells = mutableListOf<DocxTableCell>()
            for (tc in childElements(tr)) {
                if (tc.localName != "tc") continue
                val tcPr = childElements(tc).firstOrNull { it.localName == "tcPr" }
                val shade = tcPr?.let { firstDirectOrNested(it, "shd") }?.let { parseHexRgb(attr(it, "fill")) }
                val span = tcPr?.let { firstDirectOrNested(it, "gridSpan") }?.let { attr(it, "val")?.toIntOrNull() }?.coerceAtLeast(1) ?: 1
                val cellParas = mutableListOf<DocxBlock.Paragraph>()
                for (sub in childElements(tc)) {
                    if (sub.localName == "p") {
                        parseDocxParagraph(sub, styles, rels, numberingIsBullet, numCounters)?.let { cellParas.add(it) }
                    }
                }
                cells.add(DocxTableCell(cellParas, shade, span))
            }
            if (cells.isNotEmpty()) rows.add(DocxTableRow(cells))
        }
        if (rows.isEmpty()) return null
        val colCount = maxOf(gridCols.size, rows.maxOf { it.cells.sumOf { c -> c.gridSpan } }).coerceAtLeast(1)
        val rawCols = if (gridCols.size == colCount) gridCols else List(colCount) { 1f }
        val total = rawCols.sum().coerceAtLeast(1f)
        return DocxBlock.Table(rawCols.map { it / total }, rows)
    }

    private fun parseWordStyles(doc: Document): Map<String, StyleDef> {
        val out = HashMap<String, StyleDef>()
        val nodes = doc.getElementsByTagNameNS("*", "style")
        for (i in 0 until nodes.length) {
            val st = nodes.item(i) as? Element ?: continue
            val id = attr(st, "styleId") ?: continue
            val basedOn = firstDirectOrNested(st, "basedOn")?.let { attr(it, "val") }
            val rPr = childElements(st).firstOrNull { it.localName == "rPr" }
            val pPr = childElements(st).firstOrNull { it.localName == "pPr" }
            val sz = rPr?.let { firstDirectOrNested(it, "sz") }?.let { attr(it, "val")?.toFloatOrNull()?.div(2f) }
            val bold = rPr?.let { firstDirectOrNested(it, "b") }?.let { attr(it, "val") != "0" }
            val italic = rPr?.let { firstDirectOrNested(it, "i") }?.let { attr(it, "val") != "0" }
            val color = rPr?.let { firstDirectOrNested(it, "color") }?.let { parseHexRgb(attr(it, "val")) }
            val align = pPr?.let { firstDirectOrNested(it, "jc") }?.let { attr(it, "val") }?.let { jc ->
                when (jc.lowercase()) {
                    "center" -> OfficeAlign.CENTER
                    "right", "end" -> OfficeAlign.RIGHT
                    "both" -> OfficeAlign.JUSTIFY
                    else -> OfficeAlign.LEFT
                }
            }
            val sp = pPr?.let { firstDirectOrNested(it, "spacing") }
            val sb = sp?.let { attr(it, "before")?.toFloatOrNull()?.div(20f) }
            val sa = sp?.let { attr(it, "after")?.toFloatOrNull()?.div(20f) }
            out[id] = StyleDef(sz, bold, italic, color, align, sb, sa, basedOn)
        }
        return out
    }

    private fun resolveStyleChain(styleId: String, styles: Map<String, StyleDef>): StyleDef {
        if (styleId.isBlank()) return StyleDef()
        val chain = mutableListOf<StyleDef>()
        var cur: String? = styleId
        var depth = 0
        while (cur != null && depth < 6) {
            val s = styles[cur] ?: break
            chain.add(s)
            cur = s.basedOn
            depth++
        }
        var acc = StyleDef()
        for (s in chain.reversed()) {
            acc = StyleDef(
                fontSizePt = s.fontSizePt ?: acc.fontSizePt,
                bold = s.bold ?: acc.bold,
                italic = s.italic ?: acc.italic,
                color = s.color ?: acc.color,
                align = s.align ?: acc.align,
                spaceBeforePt = s.spaceBeforePt ?: acc.spaceBeforePt,
                spaceAfterPt = s.spaceAfterPt ?: acc.spaceAfterPt
            )
        }
        return acc
    }

    private fun parseWordNumbering(doc: Document): Map<String, Boolean> {
        val abstractIsBullet = HashMap<String, Boolean>()
        val absNodes = doc.getElementsByTagNameNS("*", "abstractNum")
        for (i in 0 until absNodes.length) {
            val el = absNodes.item(i) as? Element ?: continue
            val aid = attr(el, "abstractNumId") ?: continue
            val fmt = firstDirectOrNested(el, "numFmt")?.let { attr(it, "val") }.orEmpty()
            abstractIsBullet[aid] = fmt.equals("bullet", true) || fmt.isEmpty()
        }
        val out = HashMap<String, Boolean>()
        val numNodes = doc.getElementsByTagNameNS("*", "num")
        for (i in 0 until numNodes.length) {
            val el = numNodes.item(i) as? Element ?: continue
            val nid = attr(el, "numId") ?: continue
            val aid = firstDirectOrNested(el, "abstractNumId")?.let { attr(it, "val") } ?: continue
            out[nid] = abstractIsBullet[aid] ?: true
        }
        return out
    }

    // ==================== PPTX PARSER ====================

    private val slideNameRegex = Regex("^ppt/slides/slide(\\d+)\\.xml$")

    fun parsePptx(input: InputStream): RichPptxDocument {
        val entries = readZipEntries(input)
        val title = entries["docProps/core.xml"]?.let { runCatching { firstTagText(parseXml(it), "title") }.getOrNull() }
        val themeColors = parsePptxThemeColors(entries)

        // Slide dimensions & ordered slide list from ppt/presentation.xml
        var slideW = 9_144_000f // 10 inches (default)
        var slideH = 6_858_000f // 7.5 inches
        val orderedSlidePaths = mutableListOf<String>()

        entries["ppt/presentation.xml"]?.let { presBytes ->
            val presDoc = parseXml(presBytes)
            val sldSz = presDoc.getElementsByTagNameNS("*", "sldSz").item(0) as? Element
            if (sldSz != null) {
                attr(sldSz, "cx")?.toFloatOrNull()?.let { if (it > 100000f) slideW = it }
                attr(sldSz, "cy")?.toFloatOrNull()?.let { if (it > 100000f) slideH = it }
            }
            val presRels = parseRels(entries["ppt/_rels/presentation.xml.rels"], "ppt/")
            val sldIds = presDoc.getElementsByTagNameNS("*", "sldId")
            for (i in 0 until sldIds.length) {
                val el = sldIds.item(i) as? Element ?: continue
                val rId = attr(el, "id") ?: continue
                val target = presRels[rId]
                if (target != null && entries.containsKey(target)) {
                    orderedSlidePaths.add(target)
                }
            }
        }
        if (orderedSlidePaths.isEmpty()) {
            orderedSlidePaths.addAll(
                entries.keys.mapNotNull { k ->
                    slideNameRegex.matchEntire(k)?.let { m -> m.groupValues[1].toInt() to k }
                }.sortedBy { it.first }.map { it.second }
            )
        }
        require(orderedSlidePaths.isNotEmpty()) { "No slides found in PPTX file" }

        val slides = orderedSlidePaths.mapIndexed { idx, slidePath ->
            parsePptxSlide(slidePath, idx, entries, themeColors, slideW, slideH)
        }
        val media = entries.filterKeys { it.startsWith("ppt/media/") }
        val widthPt = (slideW / 12700f).coerceIn(400f, 1920f)
        val heightPt = (slideH / 12700f).coerceIn(240f, 1440f)
        return RichPptxDocument(title, widthPt, heightPt, slides, media)
    }

    private fun parsePptxSlide(
        slidePath: String,
        slideIndex: Int,
        entries: Map<String, ByteArray>,
        themeColors: Map<String, Int>,
        slideW: Float,
        slideH: Float
    ): PptxSlide {
        val slideDoc = parseXml(entries.getValue(slidePath))
        val slideFile = slidePath.substringAfterLast('/')
        val slideDir = slidePath.substringBeforeLast('/', "ppt/slides") + "/"
        val slideRels = parseRels(entries["${slideDir}_rels/$slideFile.rels"], slideDir)

        // Resolve slideLayout & slideMaster for background and placeholder geometry fallbacks!
        val layoutPath = slideRels.values.firstOrNull { it.contains("slideLayouts/") && entries.containsKey(it) }
        val layoutDoc = layoutPath?.let { runCatching { parseXml(entries.getValue(it)) }.getOrNull() }
        val layoutRels = layoutPath?.let { lp ->
            val lf = lp.substringAfterLast('/'); val ld = lp.substringBeforeLast('/', "ppt/slideLayouts") + "/"
            parseRels(entries["${ld}_rels/$lf.rels"], ld)
        }.orEmpty()
        val masterPath = layoutRels.values.firstOrNull { it.contains("slideMasters/") && entries.containsKey(it) }
        val masterDoc = masterPath?.let { runCatching { parseXml(entries.getValue(it)) }.getOrNull() }
        val masterRels = masterPath?.let { mp ->
            val mf = mp.substringAfterLast('/'); val md = mp.substringBeforeLast('/', "ppt/slideMasters") + "/"
            parseRels(entries["${md}_rels/$mf.rels"], md)
        }.orEmpty()

        val placeholders = HashMap<String, RectNorm>()
        masterDoc?.let { collectPlaceholderRects(it, slideW, slideH, placeholders) }
        layoutDoc?.let { collectPlaceholderRects(it, slideW, slideH, placeholders) }

        // Resolve background (slide -> layout -> master -> white)
        val bg = extractSlideBackground(slideDoc, slideRels, themeColors)
            ?: layoutDoc?.let { extractSlideBackground(it, layoutRels, themeColors) }
            ?: masterDoc?.let { extractSlideBackground(it, masterRels, themeColors) }
            ?: Triple(0xFFFFFFFF.toInt(), null, null)

        val elements = mutableListOf<PptxElement>()
        val spTree = slideDoc.getElementsByTagNameNS("*", "spTree").item(0) as? Element
        if (spTree != null) {
            parseSpTreeChildren(
                parent = spTree,
                rels = slideRels,
                themeColors = themeColors,
                placeholders = placeholders,
                slideW = slideW,
                slideH = slideH,
                grpOffX = 0f, grpOffY = 0f, grpScaleX = 1f, grpScaleY = 1f,
                isDarkBg = isDarkColor(bg.first),
                out = elements
            )
        }

        val slideTitle = elements.filterIsInstance<PptxElement.Shape>()
            .firstOrNull { it.isTitlePlaceholder }
            ?.paragraphs?.firstOrNull()?.runs?.joinToString("") { it.text }?.trim()?.takeIf { it.isNotEmpty() }
            ?: elements.filterIsInstance<PptxElement.Shape>()
                .firstNotNullOfOrNull { s -> s.paragraphs.firstOrNull()?.runs?.joinToString("") { it.text }?.trim()?.takeIf { it.isNotEmpty() } }
            ?: "Slide ${slideIndex + 1}"

        return PptxSlide(
            title = slideTitle,
            backgroundColor = bg.first,
            backgroundGradEnd = bg.second,
            backgroundImagePath = bg.third,
            elements = elements
        )
    }

    private fun parseSpTreeChildren(
        parent: Element,
        rels: Map<String, String>,
        themeColors: Map<String, Int>,
        placeholders: Map<String, RectNorm>,
        slideW: Float,
        slideH: Float,
        grpOffX: Float,
        grpOffY: Float,
        grpScaleX: Float,
        grpScaleY: Float,
        isDarkBg: Boolean,
        out: MutableList<PptxElement>
    ) {
        for (el in childElements(parent)) {
            when (el.localName) {
                "pic" -> parsePptxPic(el, rels, slideW, slideH, grpOffX, grpOffY, grpScaleX, grpScaleY)?.let { out.add(it) }
                "sp" -> parsePptxShape(el, themeColors, placeholders, slideW, slideH, grpOffX, grpOffY, grpScaleX, grpScaleY, isDarkBg)?.let { out.add(it) }
                "graphicFrame" -> parsePptxGraphicFrame(el, themeColors, slideW, slideH, grpOffX, grpOffY, grpScaleX, grpScaleY)?.let { out.add(it) }
                "grpSp" -> {
                    val grpSpPr = childElements(el).firstOrNull { it.localName == "grpSpPr" }
                    val xfrm = grpSpPr?.let { firstDirectOrNested(it, "xfrm") }
                    val off = xfrm?.let { firstDirectOrNested(it, "off") }
                    val ext = xfrm?.let { firstDirectOrNested(it, "ext") }
                    val chOff = xfrm?.let { firstDirectOrNested(it, "chOff") }
                    val chExt = xfrm?.let { firstDirectOrNested(it, "chExt") }
                    val ox = attr(off, "x")?.toFloatOrNull() ?: 0f
                    val oy = attr(off, "y")?.toFloatOrNull() ?: 0f
                    val ex = attr(ext, "cx")?.toFloatOrNull() ?: slideW
                    val ey = attr(ext, "cy")?.toFloatOrNull() ?: slideH
                    val cox = attr(chOff, "x")?.toFloatOrNull() ?: ox
                    val coy = attr(chOff, "y")?.toFloatOrNull() ?: oy
                    val cex = attr(chExt, "cx")?.toFloatOrNull()?.takeIf { it > 0f } ?: ex
                    val cey = attr(chExt, "cy")?.toFloatOrNull()?.takeIf { it > 0f } ?: ey
                    val sx = grpScaleX * (ex / cex)
                    val sy = grpScaleY * (ey / cey)
                    val nx = grpOffX + (ox - cox * (ex / cex)) * grpScaleX
                    val ny = grpOffY + (oy - coy * (ey / cey)) * grpScaleY
                    parseSpTreeChildren(el, rels, themeColors, placeholders, slideW, slideH, nx, ny, sx, sy, isDarkBg, out)
                }
            }
        }
    }

    private fun parsePptxPic(
        pic: Element,
        rels: Map<String, String>,
        slideW: Float,
        slideH: Float,
        grpOffX: Float,
        grpOffY: Float,
        grpScaleX: Float,
        grpScaleY: Float
    ): PptxElement.Image? {
        val blip = firstDirectOrNested(pic, "blip") ?: return null
        val rId = attr(blip, "embed") ?: attr(blip, "link") ?: return null
        val path = rels[rId] ?: return null
        val spPr = childElements(pic).firstOrNull { it.localName == "spPr" } ?: return null
        val (rect, rot) = parseXfrm(spPr, slideW, slideH, grpOffX, grpOffY, grpScaleX, grpScaleY) ?: return null
        return PptxElement.Image(rect.x, rect.y, rect.w, rect.h, rot, path)
    }

    private fun parsePptxShape(
        sp: Element,
        themeColors: Map<String, Int>,
        placeholders: Map<String, RectNorm>,
        slideW: Float,
        slideH: Float,
        grpOffX: Float,
        grpOffY: Float,
        grpScaleX: Float,
        grpScaleY: Float,
        isDarkBg: Boolean
    ): PptxElement.Shape? {
        val ph = firstDirectOrNested(sp, "ph")
        val phType = attr(ph, "type").orEmpty()
        val phIdx = attr(ph, "idx").orEmpty()
        val isTitle = phType == "title" || phType == "ctrTitle"
        val isSubTitle = phType == "subTitle"

        val spPr = childElements(sp).firstOrNull { it.localName == "spPr" }
        val parsedXfrm = spPr?.let { parseXfrm(it, slideW, slideH, grpOffX, grpOffY, grpScaleX, grpScaleY) }
        val rect: RectNorm
        val rot: Float
        if (parsedXfrm != null) {
            rect = parsedXfrm.first
            rot = parsedXfrm.second
        } else {
            rot = 0f
            rect = placeholders["$phType:$phIdx"]
                ?: placeholders[phType]
                ?: placeholders[":$phIdx"]
                ?: when {
                    isTitle -> RectNorm(0.06f, 0.06f, 0.88f, 0.16f)
                    isSubTitle -> RectNorm(0.10f, 0.28f, 0.80f, 0.16f)
                    phType == "sldNum" || phType == "dt" || phType == "ftr" -> return null
                    else -> RectNorm(0.06f, 0.24f, 0.88f, 0.66f)
                }
        }

        val geom = spPr?.let { firstDirectOrNested(it, "prstGeom") }?.let { attr(it, "prst") } ?: "rect"
        var fillColor: Int? = null
        var fillGradEnd: Int? = null
        var borderColor: Int? = null
        var borderWidthPt = 0f

        if (spPr != null) {
            for (c in childElements(spPr)) {
                when (c.localName) {
                    "solidFill" -> fillColor = extractPptxColor(c, themeColors)
                    "gradFill" -> {
                        val stops = extractGradStops(c, themeColors)
                        if (stops.isNotEmpty()) {
                            fillColor = stops.first()
                            fillGradEnd = stops.last()
                        }
                    }
                    "ln" -> {
                        if (firstDirectOrNested(c, "noFill") == null) {
                            borderColor = firstDirectOrNested(c, "solidFill")?.let { extractPptxColor(it, themeColors) }
                            val wEmu = attr(c, "w")?.toFloatOrNull() ?: 12700f
                            borderWidthPt = (wEmu / 12700f).coerceIn(0.5f, 12f)
                        }
                    }
                }
            }
        }

        val txBody = childElements(sp).firstOrNull { it.localName == "txBody" }
        val bodyPr = txBody?.let { childElements(it).firstOrNull { c -> c.localName == "bodyPr" } }
        val vCenter = attr(bodyPr, "anchor") == "ctr" || isTitle

        val defaultTextColor = when {
            fillColor != null -> if (isDarkColor(fillColor)) 0xFFFFFFFF.toInt() else 0xFF111827.toInt()
            isDarkBg -> 0xFFF8FAFC.toInt()
            else -> 0xFF111827.toInt()
        }
        val defaultFontSize = when {
            isTitle -> 32f
            isSubTitle -> 22f
            else -> 18f
        }
        val paragraphs = if (txBody != null) {
            parsePptxParagraphs(txBody, themeColors, defaultFontSize, isTitle, defaultTextColor)
        } else emptyList()

        if (paragraphs.isEmpty() && fillColor == null && borderColor == null) return null
        return PptxElement.Shape(
            x = rect.x, y = rect.y, w = rect.w, h = rect.h,
            rotationDeg = rot,
            presetGeom = geom,
            fillColor = fillColor,
            fillGradEnd = fillGradEnd,
            borderColor = borderColor,
            borderWidthPt = borderWidthPt,
            paragraphs = paragraphs,
            verticalCenter = vCenter,
            isTitlePlaceholder = isTitle
        )
    }

    private fun parsePptxGraphicFrame(
        gf: Element,
        themeColors: Map<String, Int>,
        slideW: Float,
        slideH: Float,
        grpOffX: Float,
        grpOffY: Float,
        grpScaleX: Float,
        grpScaleY: Float
    ): PptxElement.Table? {
        val tbl = firstDirectOrNested(gf, "tbl") ?: return null
        val (rect, _) = parseXfrm(gf, slideW, slideH, grpOffX, grpOffY, grpScaleX, grpScaleY) ?: return null

        val gridCols = mutableListOf<Float>()
        firstDirectOrNested(tbl, "tblGrid")?.let { g ->
            for (c in childElements(g)) {
                if (c.localName == "gridCol") gridCols.add((attr(c, "w")?.toFloatOrNull() ?: 100000f).coerceAtLeast(10000f))
            }
        }
        val rows = mutableListOf<PptxTableRow>()
        for (tr in childElements(tbl)) {
            if (tr.localName != "tr") continue
            val cells = mutableListOf<PptxTableCell>()
            for (tc in childElements(tr)) {
                if (tc.localName != "tc") continue
                val tcPr = childElements(tc).firstOrNull { it.localName == "tcPr" }
                val fill = tcPr?.let { firstDirectOrNested(it, "solidFill") }?.let { extractPptxColor(it, themeColors) }
                val txBody = childElements(tc).firstOrNull { it.localName == "txBody" }
                val defColor = if (fill != null && isDarkColor(fill)) 0xFFFFFFFF.toInt() else 0xFF111827.toInt()
                val paras = if (txBody != null) parsePptxParagraphs(txBody, themeColors, 14f, false, defColor) else emptyList()
                cells.add(PptxTableCell(paras, fill))
            }
            if (cells.isNotEmpty()) rows.add(PptxTableRow(cells))
        }
        if (rows.isEmpty()) return null
        val colCount = maxOf(gridCols.size, rows.maxOf { it.cells.size }).coerceAtLeast(1)
        val rawCols = if (gridCols.size == colCount) gridCols else List(colCount) { 1f }
        val total = rawCols.sum().coerceAtLeast(1f)
        return PptxElement.Table(rect.x, rect.y, rect.w, rect.h, rawCols.map { it / total }, rows)
    }

    private fun parsePptxParagraphs(
        txBody: Element,
        themeColors: Map<String, Int>,
        defaultSizePt: Float,
        defaultBold: Boolean,
        defaultColor: Int
    ): List<PptxParagraph> {
        val out = mutableListOf<PptxParagraph>()
        for (p in childElements(txBody)) {
            if (p.localName != "p") continue
            val pPr = childElements(p).firstOrNull { it.localName == "pPr" }
            val align = when (attr(pPr, "algn")?.lowercase()) {
                "ctr" -> OfficeAlign.CENTER
                "r" -> OfficeAlign.RIGHT
                "just" -> OfficeAlign.JUSTIFY
                else -> OfficeAlign.LEFT
            }
            val lvl = attr(pPr, "lvl")?.toIntOrNull()?.coerceIn(0, 5) ?: 0
            val buNone = pPr?.let { firstDirectOrNested(it, "buNone") } != null
            val buChar = pPr?.let { firstDirectOrNested(it, "buChar") }?.let { attr(it, "char") }
            val buAuto = pPr?.let { firstDirectOrNested(it, "buAutoNum") } != null
            val bullet = when {
                buNone -> null
                !buChar.isNullOrEmpty() -> "$buChar "
                buAuto -> "• "
                lvl > 0 -> "• "
                else -> null
            }

            val runs = mutableListOf<PptxRun>()
            for (c in childElements(p)) {
                when (c.localName) {
                    "r", "fld" -> {
                        val rPr = childElements(c).firstOrNull { it.localName == "rPr" }
                        val sz = attr(rPr, "sz")?.toFloatOrNull()?.div(100f)?.coerceIn(7f, 96f) ?: defaultSizePt
                        val bold = attr(rPr, "b")?.let { it == "1" || it == "true" } ?: defaultBold
                        val italic = attr(rPr, "i")?.let { it == "1" || it == "true" } ?: false
                        val under = attr(rPr, "u")?.let { it != "none" && it != "0" } ?: false
                        val col = rPr?.let { firstDirectOrNested(it, "solidFill") }?.let { extractPptxColor(it, themeColors) } ?: defaultColor
                        val txt = childElements(c).firstOrNull { it.localName == "t" }?.textContent.orEmpty()
                        if (txt.isNotEmpty()) runs.add(PptxRun(txt, sz, bold, italic, under, col))
                    }
                    "br" -> runs.add(PptxRun("\n", defaultSizePt, defaultBold, false, false, defaultColor))
                }
            }
            if (runs.isNotEmpty()) {
                out.add(PptxParagraph(runs, align, bullet, lvl))
            }
        }
        return out
    }

    private fun extractSlideBackground(
        doc: Document,
        rels: Map<String, String>,
        themeColors: Map<String, Int>
    ): Triple<Int, Int?, String?>? {
        val bg = doc.getElementsByTagNameNS("*", "bg").item(0) as? Element ?: return null
        val bgPr = firstDirectOrNested(bg, "bgPr")
        if (bgPr != null) {
            firstDirectOrNested(bgPr, "blipFill")?.let { bf ->
                val rId = firstDirectOrNested(bf, "blip")?.let { attr(it, "embed") }
                val path = rId?.let { rels[it] }
                if (path != null) return Triple(0xFFFFFFFF.toInt(), null, path)
            }
            firstDirectOrNested(bgPr, "gradFill")?.let { gf ->
                val stops = extractGradStops(gf, themeColors)
                if (stops.isNotEmpty()) return Triple(stops.first(), stops.last(), null)
            }
            firstDirectOrNested(bgPr, "solidFill")?.let { sf ->
                extractPptxColor(sf, themeColors)?.let { return Triple(it, null, null) }
            }
        }
        firstDirectOrNested(bg, "bgRef")?.let { bgRef ->
            extractPptxColor(bgRef, themeColors)?.let { return Triple(it, null, null) }
        }
        return null
    }

    private fun collectPlaceholderRects(doc: Document, slideW: Float, slideH: Float, out: MutableMap<String, RectNorm>) {
        val shapes = doc.getElementsByTagNameNS("*", "sp")
        for (i in 0 until shapes.length) {
            val sp = shapes.item(i) as? Element ?: continue
            val ph = firstDirectOrNested(sp, "ph") ?: continue
            val type = attr(ph, "type").orEmpty()
            val idx = attr(ph, "idx").orEmpty()
            val spPr = childElements(sp).firstOrNull { it.localName == "spPr" } ?: continue
            val (rect, _) = parseXfrm(spPr, slideW, slideH, 0f, 0f, 1f, 1f) ?: continue
            if (type.isNotEmpty() && idx.isNotEmpty()) out["$type:$idx"] = rect
            if (type.isNotEmpty()) out[type] = rect
            if (idx.isNotEmpty()) out[":$idx"] = rect
        }
    }

    private fun parseXfrm(
        container: Element,
        slideW: Float,
        slideH: Float,
        grpOffX: Float,
        grpOffY: Float,
        grpScaleX: Float,
        grpScaleY: Float
    ): Pair<RectNorm, Float>? {
        val xfrm = childElements(container).firstOrNull { it.localName == "xfrm" } ?: return null
        val off = childElements(xfrm).firstOrNull { it.localName == "off" } ?: return null
        val ext = childElements(xfrm).firstOrNull { it.localName == "ext" } ?: return null
        val x = (grpOffX + (attr(off, "x")?.toFloatOrNull() ?: return null) * grpScaleX) / slideW
        val y = (grpOffY + (attr(off, "y")?.toFloatOrNull() ?: return null) * grpScaleY) / slideH
        val w = ((attr(ext, "cx")?.toFloatOrNull() ?: return null) * grpScaleX) / slideW
        val h = ((attr(ext, "cy")?.toFloatOrNull() ?: return null) * grpScaleY) / slideH
        if (w <= 0.001f || h <= 0.001f) return null
        val rot = (attr(xfrm, "rot")?.toFloatOrNull() ?: 0f) / 60000f
        return RectNorm(x, y, w, h) to rot
    }

    private fun parsePptxThemeColors(entries: Map<String, ByteArray>): Map<String, Int> {
        val defaults = linkedMapOf(
            "dk1" to 0xFF000000.toInt(), "tx1" to 0xFF000000.toInt(),
            "lt1" to 0xFFFFFFFF.toInt(), "bg1" to 0xFFFFFFFF.toInt(),
            "dk2" to 0xFF1F2937.toInt(), "tx2" to 0xFF1F2937.toInt(),
            "lt2" to 0xFFF1F5F9.toInt(), "bg2" to 0xFFF1F5F9.toInt(),
            "accent1" to 0xFF2563EB.toInt(), "accent2" to 0xFFDC2626.toInt(),
            "accent3" to 0xFF059669.toInt(), "accent4" to 0xFF7C3AED.toInt(),
            "accent5" to 0xFF0891B2.toInt(), "accent6" to 0xFFD97706.toInt(),
            "hlink" to 0xFF2563EB.toInt(), "folHlink" to 0xFF7C3AED.toInt()
        )
        val themeKey = entries.keys.firstOrNull { it.startsWith("ppt/theme/theme") && it.endsWith(".xml") } ?: return defaults
        runCatching {
            val doc = parseXml(entries.getValue(themeKey))
            val clrScheme = doc.getElementsByTagNameNS("*", "clrScheme").item(0) as? Element ?: return defaults
            for (c in childElements(clrScheme)) {
                val name = c.localName ?: continue
                val hex = firstDirectOrNested(c, "srgbClr")?.let { attr(it, "val") }
                    ?: firstDirectOrNested(c, "sysClr")?.let { attr(it, "lastClr") }
                parseHexRgb(hex)?.let { defaults[name] = it }
            }
            defaults["tx1"] = defaults["dk1"]!!
            defaults["bg1"] = defaults["lt1"]!!
            defaults["tx2"] = defaults["dk2"]!!
            defaults["bg2"] = defaults["lt2"]!!
        }
        return defaults
    }

    private fun extractGradStops(gradFill: Element, themeColors: Map<String, Int>): List<Int> {
        val gsList = gradFill.getElementsByTagNameNS("*", "gs")
        val out = mutableListOf<Int>()
        for (i in 0 until gsList.length) {
            val gs = gsList.item(i) as? Element ?: continue
            extractPptxColor(gs, themeColors)?.let { out.add(it) }
        }
        return out
    }

    private fun extractPptxColor(container: Element, themeColors: Map<String, Int>): Int? {
        val srgb = firstDirectOrNested(container, "srgbClr")
        val scheme = firstDirectOrNested(container, "schemeClr")
        val node = srgb ?: scheme ?: return null
        var base = if (srgb != null) {
            parseHexRgb(attr(srgb, "val"))
        } else {
            themeColors[attr(scheme, "val").orEmpty()]
        } ?: return null

        // Apply optional lumMod / lumOff / alpha adjustments
        val lumMod = firstDirectOrNested(node, "lumMod")?.let { attr(it, "val")?.toFloatOrNull()?.div(100000f) }
        val lumOff = firstDirectOrNested(node, "lumOff")?.let { attr(it, "val")?.toFloatOrNull()?.div(100000f) }
        if (lumMod != null || lumOff != null) {
            val m = lumMod ?: 1f
            val o = (lumOff ?: 0f) * 255f
            val r = (((base ushr 16) and 0xFF) * m + o).roundToInt().coerceIn(0, 255)
            val g = (((base ushr 8) and 0xFF) * m + o).roundToInt().coerceIn(0, 255)
            val b = ((base and 0xFF) * m + o).roundToInt().coerceIn(0, 255)
            base = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val alpha = firstDirectOrNested(node, "alpha")?.let { attr(it, "val")?.toFloatOrNull()?.div(100000f) }
        if (alpha != null) {
            val a = (alpha * 255f).roundToInt().coerceIn(0, 255)
            base = (a shl 24) or (base and 0x00FFFFFF)
        }
        return base
    }

    // ==================== SHARED HELPERS ====================

    private fun parseRels(bytes: ByteArray?, baseDir: String): Map<String, String> {
        if (bytes == null) return emptyMap()
        val out = HashMap<String, String>()
        runCatching {
            val doc = parseXml(bytes)
            val rels = doc.getElementsByTagNameNS("*", "Relationship")
            for (i in 0 until rels.length) {
                val el = rels.item(i) as? Element ?: continue
                val id = el.getAttribute("Id")
                val target = el.getAttribute("Target")
                if (id.isNotEmpty() && target.isNotEmpty()) {
                    out[id] = resolveRelPath(baseDir, target)
                }
            }
        }
        return out
    }

    private fun resolveRelPath(baseDir: String, target: String): String {
        val clean = target.replace('\\', '/')
        if (clean.startsWith("/")) return clean.removePrefix("/")
        val parts = (baseDir + clean).split('/').filter { it.isNotEmpty() }
        val stack = ArrayDeque<String>()
        for (p in parts) {
            if (p == "..") { if (stack.isNotEmpty()) stack.removeLast() }
            else if (p != ".") stack.addLast(p)
        }
        return stack.joinToString("/")
    }

    private fun firstDirectOrNested(el: Element, localName: String): Element? {
        val direct = childElements(el).firstOrNull { it.localName == localName }
        if (direct != null) return direct
        val list = el.getElementsByTagNameNS("*", localName)
        return if (list.length > 0) list.item(0) as? Element else null
    }

    private fun attr(el: Element?, localName: String): String? {
        if (el == null) return null
        val attrs = el.attributes
        for (i in 0 until attrs.length) {
            val a = attrs.item(i)
            if (a.localName == localName || a.nodeName == localName || a.nodeName.endsWith(":$localName")) {
                return a.nodeValue
            }
        }
        return null
    }

    private fun parseHexRgb(raw: String?): Int? {
        val s = raw?.trim()?.removePrefix("#").orEmpty()
        if (s.length != 6 || s.equals("auto", true)) return null
        val rgb = s.toIntOrNull(16) ?: return null
        return (0xFF shl 24) or rgb
    }

    private fun parseWordHighlight(raw: String?): Int? = when (raw?.lowercase()) {
        "yellow" -> 0xFFFEF08A.toInt()
        "green" -> 0xFFBBF7D0.toInt()
        "cyan" -> 0xFFA5F3FC.toInt()
        "magenta" -> 0xFFF5D0FE.toInt()
        "blue" -> 0xFFBFDBFE.toInt()
        "red" -> 0xFFFECACA.toInt()
        "lightgray", "light_gray" -> 0xFFE5E7EB.toInt()
        else -> null
    }

    private fun isDarkColor(argb: Int): Boolean {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000 < 128
    }
}
