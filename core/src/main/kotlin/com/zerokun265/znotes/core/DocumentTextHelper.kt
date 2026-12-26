package com.zerokun265.znotes.core

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

data class TextBlock(val text: String, val isHeading: Boolean = false)

data class ExtractedPage(val title: String? = null, val blocks: List<TextBlock>)

data class ExtractedDocument(val title: String?, val pages: List<ExtractedPage>)

internal object DocumentTextHelper {
    private val entityRegex = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);")
    private val scriptStyleRegex = Regex("<(script|style)[^>]*>.*?</\\1>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val blockTagRegex = Regex("<(h[1-6]|p|li|blockquote|tr|br|div)[^>]*>", RegexOption.IGNORE_CASE)
    private val closeHeadingRegex = Regex("</h[1-6]>", RegexOption.IGNORE_CASE)
    private val anyTagRegex = Regex("<[^>]+>")

    fun readZipEntries(input: InputStream): Map<String, ByteArray> {
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(input).use { z ->
            while (true) {
                val entry = z.nextEntry ?: break
                if (!entry.isDirectory) {
                    entries[entry.name.replace('\\', '/').removePrefix("./")] = z.readBytes()
                }
                z.closeEntry()
            }
        }
        return entries
    }

    fun parseXml(bytes: ByteArray): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    }

    fun firstTagText(doc: Document, localName: String): String? {
        val list = doc.getElementsByTagNameNS("*", localName)
        for (i in 0 until list.length) {
            val t = list.item(i).textContent?.trim()
            if (!t.isNullOrEmpty()) return t
        }
        val fallback = doc.getElementsByTagName(localName)
        for (i in 0 until fallback.length) {
            val t = fallback.item(i).textContent?.trim()
            if (!t.isNullOrEmpty()) return t
        }
        return null
    }

    fun childElements(parent: Node): List<Element> {
        val out = mutableListOf<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node is Element) out.add(node)
        }
        return out
    }

    fun htmlToBlocks(html: String): List<TextBlock> {
        val cleaned = scriptStyleRegex.replace(html, "")
            .replace(Regex("<h([1-4])[^>]*>", RegexOption.IGNORE_CASE), "\n@@H@@")
            .replace(closeHeadingRegex, "\n")
            .replace(blockTagRegex, "\n")
            .replace(Regex("</(p|li|blockquote|tr|div)>", RegexOption.IGNORE_CASE), "\n")
        val plain = anyTagRegex.replace(cleaned, "")
        return plain.split('\n').mapNotNull { rawLine ->
            val isHeading = rawLine.startsWith("@@H@@")
            val text = decodeEntities(rawLine.removePrefix("@@H@@"))
                .replace(Regex("\\s+"), " ").trim()
            if (text.isEmpty()) null else TextBlock(text, isHeading)
        }
    }

    fun decodeEntities(text: String): String = entityRegex.replace(text) { m ->
        val token = m.groupValues[1]
        when {
            token.startsWith("#x", ignoreCase = true) ->
                token.substring(2).toIntOrNull(16)?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) } ?: ""
            token.startsWith("#") ->
                token.substring(1).toIntOrNull()?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) } ?: ""
            else -> when (token) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                "nbsp" -> " "
                "mdash" -> "—"
                "ndash" -> "–"
                "hellip" -> "…"
                else -> ""
            }
        }
    }

    fun paginate(blocks: List<TextBlock>, title: String? = null, maxChars: Int = 1600, maxLines: Int = 26): List<ExtractedPage> {
        if (blocks.isEmpty()) return emptyList()
        val pages = mutableListOf<ExtractedPage>()
        var current = mutableListOf<TextBlock>()
        var chars = 0
        var lines = 0
        for (block in blocks) {
            val estLines = (block.text.length / 62) + if (block.isHeading) 2 else 1
            if (current.isNotEmpty() && (chars + block.text.length > maxChars || lines + estLines > maxLines)) {
                pages.add(ExtractedPage(if (pages.isEmpty()) title else null, current))
                current = mutableListOf()
                chars = 0
                lines = 0
            }
            current.add(block)
            chars += block.text.length
            lines += estLines
        }
        if (current.isNotEmpty()) {
            pages.add(ExtractedPage(if (pages.isEmpty()) title else null, current))
        }
        return pages
    }
}
