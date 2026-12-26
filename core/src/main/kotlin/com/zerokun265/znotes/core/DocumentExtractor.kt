package com.zerokun265.znotes.core

import com.zerokun265.znotes.core.DocumentTextHelper.childElements
import com.zerokun265.znotes.core.DocumentTextHelper.firstTagText
import com.zerokun265.znotes.core.DocumentTextHelper.htmlToBlocks
import com.zerokun265.znotes.core.DocumentTextHelper.paginate
import com.zerokun265.znotes.core.DocumentTextHelper.parseXml
import com.zerokun265.znotes.core.DocumentTextHelper.readZipEntries
import org.w3c.dom.Element
import java.io.InputStream
import java.net.URLDecoder

/**
 * Pure-Kotlin extractors for standard document formats (PPTX, DOCX, EPUB, plus
 * best-effort legacy binary fallback). Returns paginated text blocks ready to be
 * rendered as notebook pages.
 */
object DocumentExtractor {

    private val slideNameRegex = Regex("^ppt/slides/slide(\\d+)\\.xml$")

    fun extractPptx(input: InputStream): ExtractedDocument {
        val entries = readZipEntries(input)
        val title = entries["docProps/core.xml"]?.let { firstTagText(parseXml(it), "title") }
        val slideKeys = entries.keys.mapNotNull { k ->
            slideNameRegex.matchEntire(k)?.let { m -> m.groupValues[1].toInt() to k }
        }.sortedBy { it.first }
        require(slideKeys.isNotEmpty()) { "No slides found in PPTX file" }

        val pages = slideKeys.mapIndexed { idx, (_, key) ->
            val doc = parseXml(entries.getValue(key))
            var slideTitle: String? = null
            val blocks = mutableListOf<TextBlock>()
            val shapes = doc.getElementsByTagNameNS("*", "sp")
            for (i in 0 until shapes.length) {
                val sp = shapes.item(i) as? Element ?: continue
                val phNodes = sp.getElementsByTagNameNS("*", "ph")
                val phType = (phNodes.item(0) as? Element)?.getAttribute("type").orEmpty()
                val isTitleShape = phType == "title" || phType == "ctrTitle"
                val paras = sp.getElementsByTagNameNS("*", "p")
                for (pIdx in 0 until paras.length) {
                    val p = paras.item(pIdx) as? Element ?: continue
                    val line = collectRuns(p, "t")
                    if (line.isBlank()) continue
                    if (isTitleShape && slideTitle == null) {
                        slideTitle = line
                    } else {
                        blocks.add(TextBlock(line, isHeading = isTitleShape))
                    }
                }
            }
            if (slideTitle == null && blocks.isNotEmpty()) {
                slideTitle = blocks.removeAt(0).text
            }
            ExtractedPage(title = slideTitle ?: "Slide ${idx + 1}", blocks = blocks)
        }
        return ExtractedDocument(title = title, pages = pages)
    }

    fun extractDocx(input: InputStream): ExtractedDocument {
        val entries = readZipEntries(input)
        val docBytes = entries["word/document.xml"]
            ?: throw IllegalArgumentException("word/document.xml missing in DOCX file")
        val title = entries["docProps/core.xml"]?.let { firstTagText(parseXml(it), "title") }
        val doc = parseXml(docBytes)
        val body = doc.getElementsByTagNameNS("*", "body").item(0)
            ?: throw IllegalArgumentException("Invalid DOCX document")

        val blocks = mutableListOf<TextBlock>()
        for (el in childElements(body)) {
            when (el.localName) {
                "p" -> extractWordParagraph(el)?.let { blocks.add(it) }
                "tbl" -> {
                    val rows = el.getElementsByTagNameNS("*", "tr")
                    for (r in 0 until rows.length) {
                        val row = rows.item(r) as? Element ?: continue
                        val cells = childElements(row).filter { it.localName == "tc" }
                            .map { collectRuns(it, "t") }.filter { it.isNotBlank() }
                        if (cells.isNotEmpty()) blocks.add(TextBlock(cells.joinToString("  |  ")))
                    }
                }
            }
        }
        val pages = paginate(blocks, title)
        return ExtractedDocument(
            title = title,
            pages = if (pages.isNotEmpty()) pages else listOf(ExtractedPage(title, listOf(TextBlock("(Empty document)"))))
        )
    }

    fun extractEpub(input: InputStream): ExtractedDocument {
        val entries = readZipEntries(input)
        val opfPath = findOpfPath(entries)
            ?: throw IllegalArgumentException("OPF package missing in EPUB file")
        val opfBytes = entries[opfPath] ?: throw IllegalArgumentException("Missing $opfPath")
        val opfDoc = parseXml(opfBytes)
        val bookTitle = firstTagText(opfDoc, "title")
        val opfDir = opfPath.substringBeforeLast('/', "")

        val manifest = HashMap<String, Pair<String, String>>()
        val itemNodes = opfDoc.getElementsByTagNameNS("*", "item")
        for (i in 0 until itemNodes.length) {
            val el = itemNodes.item(i) as? Element ?: continue
            val id = el.getAttribute("id")
            val href = decodeHref(el.getAttribute("href"))
            val media = el.getAttribute("media-type")
            if (id.isNotEmpty() && href.isNotEmpty()) manifest[id] = href to media
        }

        val spinePaths = mutableListOf<String>()
        val itemrefs = opfDoc.getElementsByTagNameNS("*", "itemref")
        for (i in 0 until itemrefs.length) {
            val idref = (itemrefs.item(i) as? Element)?.getAttribute("idref") ?: continue
            val (href, media) = manifest[idref] ?: continue
            if (media.isEmpty() || media.contains("html") || media.contains("xml")) {
                val resolved = resolveZipPath(opfDir, href)
                if (resolved.isNotEmpty()) spinePaths.add(resolved)
            }
        }
        if (spinePaths.isEmpty()) {
            spinePaths.addAll(entries.keys.filter { it.endsWith(".xhtml", true) || it.endsWith(".html", true) }.sorted())
        }

        val pages = mutableListOf<ExtractedPage>()
        for (path in spinePaths) {
            val bytes = entries[path] ?: continue
            val blocks = htmlToBlocks(bytes.toString(Charsets.UTF_8))
            if (blocks.isNotEmpty()) {
                val chapterTitle = blocks.firstOrNull { it.isHeading }?.text
                pages.addAll(paginate(blocks, title = chapterTitle))
            }
        }
        require(pages.isNotEmpty()) { "No readable chapters found in EPUB file" }
        return ExtractedDocument(title = bookTitle, pages = pages)
    }

    fun extractLegacyText(input: InputStream, defaultTitle: String? = null): ExtractedDocument {
        val raw = input.readBytes()
        val utf16Runs = extractPrintableRuns(raw, utf16 = true)
        val asciiRuns = extractPrintableRuns(raw, utf16 = false)
        val best = if (utf16Runs.sumOf { it.length } >= asciiRuns.sumOf { it.length }) utf16Runs else asciiRuns
        val blocks = best.map { TextBlock(it) }
        val pages = paginate(blocks, title = defaultTitle)
        require(pages.isNotEmpty()) { "Unsupported or encrypted legacy binary file; please convert to DOCX/PPTX/PDF." }
        return ExtractedDocument(title = defaultTitle, pages = pages)
    }

    private fun findOpfPath(entries: Map<String, ByteArray>): String? {
        entries["META-INF/container.xml"]?.let { bytes ->
            val doc = parseXml(bytes)
            val roots = doc.getElementsByTagNameNS("*", "rootfile")
            for (i in 0 until roots.length) {
                val full = (roots.item(i) as? Element)?.getAttribute("full-path")
                if (!full.isNullOrBlank()) return full.removePrefix("/")
            }
        }
        return entries.keys.firstOrNull { it.endsWith(".opf", ignoreCase = true) }
    }

    private fun extractWordParagraph(p: Element): TextBlock? {
        val text = collectRuns(p, "t")
        if (text.isBlank()) return null
        val pStyleNodes = p.getElementsByTagNameNS("*", "pStyle")
        val styleVal = (pStyleNodes.item(0) as? Element)?.getAttribute("w:val")
            ?: (pStyleNodes.item(0) as? Element)?.getAttribute("val").orEmpty()
        val isHeading = styleVal.startsWith("Heading", ignoreCase = true) ||
            styleVal.equals("Title", ignoreCase = true) ||
            styleVal.equals("Subtitle", ignoreCase = true)
        return TextBlock(text, isHeading)
    }

    private fun collectRuns(root: Element, tagLocalName: String): String {
        val nodes = root.getElementsByTagNameNS("*", tagLocalName)
        val sb = StringBuilder()
        for (i in 0 until nodes.length) {
            sb.append(nodes.item(i).textContent.orEmpty())
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    private fun resolveZipPath(baseDir: String, href: String): String {
        val clean = href.substringBefore('#').substringBefore('?').replace('\\', '/')
        val joined = if (baseDir.isEmpty() || clean.startsWith('/')) clean else "$baseDir/$clean"
        val stack = ArrayDeque<String>()
        for (part in joined.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(part)
            }
        }
        return stack.joinToString("/")
    }

    private fun decodeHref(href: String): String =
        runCatching { URLDecoder.decode(href.replace("+", "%2B"), "UTF-8") }.getOrDefault(href)

    private fun extractPrintableRuns(raw: ByteArray, utf16: Boolean): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        fun flush() {
            val s = cur.toString().replace(Regex("\\s+"), " ").trim()
            if (s.length >= 6 && s.any { it.isLetter() }) out.add(s)
            cur.clear()
        }
        if (utf16) {
            var i = 0
            while (i + 1 < raw.size) {
                val ch = ((raw[i + 1].toInt() and 0xFF) shl 8) or (raw[i].toInt() and 0xFF)
                val c = ch.toChar()
                if (ch in 32..126 || ch in 0x00A0..0x024F || c == '\n' || c == '\t') {
                    cur.append(if (c == '\n' || c == '\t') ' ' else c)
                } else flush()
                i += 2
            }
        } else {
            for (b in raw) {
                val v = b.toInt() and 0xFF
                if (v in 32..126) cur.append(v.toChar()) else flush()
            }
        }
        flush()
        return out.distinct()
    }
}
