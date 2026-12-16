package com.zerokun265.znotes.core

import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.Inflater
import kotlin.math.abs

/**
 * Pure-Kotlin best-effort extractor for "Import Editable PDF": decompresses
 * FlateDecode PDF content streams and parses vector stroke operators (`m`, `l`,
 * `c`, `re`, `S`, `RG`, `rg`, `w`) and text runs (`BT`..`ET`, `Tm`, `Td`, `Tf`,
 * `Tj`, `TJ`) into editable [Stroke]s and [PageObject] text blocks scaled to
 * page coordinates. Pages with complex/encrypted streams gracefully retain the
 * crisp vector PDF background.
 */
object PdfVectorExtractor {

    data class ExtractedPdfPage(
        val strokes: List<Stroke>,
        val objects: List<PageObject>
    )

    fun extractPages(pdfBytes: ByteArray, pageDimensions: List<Pair<Float, Float>>): List<ExtractedPdfPage> {
        val raw = String(pdfBytes, Charsets.ISO_8859_1)
        val streams = extractContentStreams(pdfBytes, raw)
        if (streams.isEmpty()) {
            return pageDimensions.map { ExtractedPdfPage(emptyList(), emptyList()) }
        }
        return pageDimensions.mapIndexed { idx, (pw, ph) ->
            val stream = streams.getOrNull(idx)
            if (stream != null) parseContentStream(stream, pw, ph)
            else ExtractedPdfPage(emptyList(), emptyList())
        }
    }

    private fun extractContentStreams(pdfBytes: ByteArray, raw: String): List<String> {
        val results = mutableListOf<String>()
        var pos = 0
        while (pos < raw.length) {
            val streamIdx = raw.indexOf("stream", pos)
            if (streamIdx < 0) break
            // Inspect dictionary right before "stream"
            val dictStart = raw.lastIndexOf("<<", streamIdx).coerceAtLeast(0)
            val dict = raw.substring(dictStart, streamIdx)
            var dataStart = streamIdx + 6
            if (dataStart < raw.length && raw[dataStart] == '\r') dataStart++
            if (dataStart < raw.length && raw[dataStart] == '\n') dataStart++
            val endIdx = raw.indexOf("endstream", dataStart)
            if (endIdx < 0) break
            pos = endIdx + 9

            // Skip embedded image XObjects and font streams; keep page drawing/text content streams
            if (dict.contains("/Subtype /Image") || dict.contains("/Subtype/Image") ||
                dict.contains("/Length1") || dict.contains("/FontFile")
            ) {
                continue
            }
            val rawSlice = pdfBytes.copyOfRange(dataStart, endIdx)
            val decoded = if (dict.contains("/FlateDecode")) {
                inflateOrNull(rawSlice)
            } else {
                rawSlice
            } ?: continue
            val text = String(decoded, Charsets.ISO_8859_1)
            if (text.contains(" m") || text.contains(" l") || text.contains("BT")) {
                results.add(text)
            }
        }
        return results
    }

    private fun inflateOrNull(data: ByteArray): ByteArray? = runCatching {
        val inflater = Inflater()
        inflater.setInput(data)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!inflater.finished()) {
            val n = inflater.inflate(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        inflater.end()
        out.toByteArray()
    }.getOrNull()

    private fun parseContentStream(content: String, pdfW: Float, pdfH: Float): ExtractedPdfPage {
        val scaleX = Page.WIDTH / pdfW.coerceAtLeast(1f)
        val pageH = Page.WIDTH * (pdfH / pdfW.coerceAtLeast(1f))
        val scaleY = pageH / pdfH.coerceAtLeast(1f)
        fun tx(x: Float) = x * scaleX
        fun ty(y: Float) = (pdfH - y) * scaleY

        val strokes = mutableListOf<Stroke>()
        val objects = mutableListOf<PageObject>()

        var curColor = 0xFF111827.toInt()
        var curWidth = 3f
        var curPath = mutableListOf<Point>()
        var inText = false
        var textX = 0f
        var textY = 0f
        var fontSize = 18f

        val tokens = tokenize(content)
        val nums = mutableListOf<Float>()
        var lastLiteral: String? = null

        for (tok in tokens) {
            when {
                tok.startsWith("(") && tok.endsWith(")") -> {
                    lastLiteral = unescapePdfString(tok.substring(1, tok.length - 1))
                }
                tok.startsWith("[") && tok.endsWith("]") -> {
                    // TJ array: collect all (...) pieces inside
                    val sb = StringBuilder()
                    var i = 0
                    while (i < tok.length) {
                        val s = tok.indexOf('(', i)
                        if (s < 0) break
                        var e = s + 1
                        while (e < tok.length && !(tok[e] == ')' && tok[e - 1] != '\\')) e++
                        if (e < tok.length) sb.append(unescapePdfString(tok.substring(s + 1, e)))
                        i = e + 1
                    }
                    lastLiteral = sb.toString()
                }
                tok.toFloatOrNull() != null -> nums.add(tok.toFloat())
                else -> {
                    when (tok) {
                        "w" -> if (nums.isNotEmpty()) curWidth = (nums.last() * scaleX).coerceIn(1f, 64f)
                        "RG", "rg" -> if (nums.size >= 3) {
                            val r = (nums[nums.size - 3].coerceIn(0f, 1f) * 255).toInt()
                            val g = (nums[nums.size - 2].coerceIn(0f, 1f) * 255).toInt()
                            val b = (nums[nums.size - 1].coerceIn(0f, 1f) * 255).toInt()
                            curColor = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                        }
                        "G", "g" -> if (nums.isNotEmpty()) {
                            val v = (nums.last().coerceIn(0f, 1f) * 255).toInt()
                            curColor = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                        }
                        "m" -> if (nums.size >= 2) {
                            if (curPath.size >= 2) strokes.add(Stroke(curPath.toList(), curColor, curWidth, Tool.PEN))
                            curPath = mutableListOf(Point(tx(nums[nums.size - 2]), ty(nums[nums.size - 1])))
                        }
                        "l" -> if (nums.size >= 2) {
                            curPath.add(Point(tx(nums[nums.size - 2]), ty(nums[nums.size - 1])))
                        }
                        "c" -> if (nums.size >= 6) {
                            val n = nums.size
                            curPath.add(Point(tx(nums[n - 2]), ty(nums[n - 1])))
                        }
                        "re" -> if (nums.size >= 4) {
                            val n = nums.size
                            val rx = nums[n - 4]; val ry = nums[n - 3]; val rw = nums[n - 2]; val rh = nums[n - 1]
                            if (abs(rw) < pdfW * 0.92f && abs(rh) < pdfH * 0.92f) {
                                curPath = mutableListOf(
                                    Point(tx(rx), ty(ry)),
                                    Point(tx(rx + rw), ty(ry)),
                                    Point(tx(rx + rw), ty(ry + rh)),
                                    Point(tx(rx), ty(ry + rh)),
                                    Point(tx(rx), ty(ry))
                                )
                            }
                        }
                        "S", "s", "B", "b" -> {
                            if (tok == "s" || tok == "b") {
                                if (curPath.size >= 2) curPath.add(curPath.first())
                            }
                            if (curPath.size >= 2) {
                                strokes.add(Stroke(curPath.toList(), curColor, curWidth, Tool.PEN))
                            }
                            curPath = mutableListOf()
                        }
                        "n", "f", "F", "f*" -> curPath = mutableListOf()
                        "BT" -> { inText = true; textX = 40f; textY = pdfH - 60f }
                        "ET" -> { inText = false }
                        "Tf" -> if (nums.isNotEmpty()) fontSize = (nums.last() * scaleX).coerceIn(10f, 72f)
                        "Tm" -> if (nums.size >= 6) {
                            textX = nums[nums.size - 2]
                            textY = nums[nums.size - 1]
                        }
                        "Td", "TD" -> if (nums.size >= 2) {
                            textX += nums[nums.size - 2]
                            textY += nums[nums.size - 1]
                        }
                        "Tj", "TJ" -> if (inText) {
                            val txt = lastLiteral?.trim().orEmpty()
                            if (txt.isNotEmpty()) {
                                val px = tx(textX).coerceIn(0f, Page.WIDTH - 40f)
                                val py = (ty(textY) - fontSize).coerceIn(0f, pageH - 20f)
                                objects.add(
                                    PageObject(
                                        id = UUID.randomUUID().toString(),
                                        kind = PageItemKind.TEXT,
                                        x = px, y = py,
                                        width = maxOf(140f, txt.length * fontSize * 0.6f).coerceAtMost(Page.WIDTH - px),
                                        height = fontSize * 1.5f,
                                        text = txt, color = curColor, fontSize = fontSize
                                    )
                                )
                            }
                            lastLiteral = null
                        }
                    }
                    nums.clear()
                }
            }
        }
        return ExtractedPdfPage(strokes, objects)
    }

    private fun tokenize(src: String): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        val n = src.length
        while (i < n) {
            val c = src[i]
            if (c.isWhitespace()) { i++; continue }
            if (c == '%') {
                while (i < n && src[i] != '\n' && src[i] != '\r') i++
                continue
            }
            if (c == '(') {
                val start = i++; var depth = 1
                while (i < n && depth > 0) {
                    if (src[i] == '\\') { i += 2; continue }
                    if (src[i] == '(') depth++ else if (src[i] == ')') depth--
                    i++
                }
                out.add(src.substring(start, i))
                continue
            }
            if (c == '[') {
                val start = i++
                while (i < n && src[i] != ']') {
                    if (src[i] == '(') {
                        i++
                        while (i < n && !(src[i] == ')' && src[i - 1] != '\\')) i++
                    }
                    i++
                }
                if (i < n) i++
                out.add(src.substring(start, i))
                continue
            }
            val start = i
            while (i < n && !src[i].isWhitespace() && src[i] != '(' && src[i] != '[' && src[i] != '%') i++
            out.add(src.substring(start, i))
        }
        return out
    }

    private fun unescapePdfString(s: String): String =
        s.replace("\\(", "(").replace("\\)", ")").replace("\\\\", "\\").replace("\\n", "\n")
}
