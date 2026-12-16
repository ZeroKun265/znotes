package com.zerokun265.znotes.core

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.Inflater

/**
 * Pure-Kotlin PDF Table-of-Contents / Outline extractor supporting both classic
 * indirect objects (`N G obj ... endobj`) and PDF 1.5+ compressed Object Streams
 * (`/Type /ObjStm` with `/FlateDecode`). Maps outline destinations (`/Dest`,
 * `/A << /S /GoTo /D ... >>`, and named `/Dests`) directly to 0-based page indices.
 */
object PdfOutlineExtractor {

    private val latin1 = Charset.forName("ISO-8859-1")
    private val objHeaderRegex = Regex("""(?<![0-9])(\d+)\s+\d+\s+obj\b""")
    private val refRegex = Regex("""(\d+)\s+\d+\s+R""")

    fun extractOutlines(pdfBytes: ByteArray): List<OutlineEntry> {
        if (pdfBytes.size < 32) return emptyList()
        return runCatching { extractInternal(pdfBytes) }.getOrDefault(emptyList())
    }

    private fun extractInternal(pdfBytes: ByteArray): List<OutlineEntry> {
        val raw = String(pdfBytes, latin1)
        val objects = HashMap<Int, String>(256)

        // 1. Collect all top-level indirect objects (and unpack compressed /ObjStm streams!)
        val matches = objHeaderRegex.findAll(raw).toList()
        for (m in matches) {
            val objNum = m.groupValues[1].toIntOrNull() ?: continue
            val bodyStart = m.range.last + 1
            val endIdx = raw.indexOf("endobj", bodyStart)
            if (endIdx < 0) continue
            val body = raw.substring(bodyStart, endIdx)
            objects[objNum] = body

            if (body.contains("/ObjStm")) {
                unpackObjectStream(pdfBytes, bodyStart, endIdx, body, objects)
            }
        }
        if (objects.isEmpty()) return emptyList()

        // 2. Find /Root catalog (from trailer / cross-ref stream, or direct /Type /Catalog scan)
        val rootObjNum = findRootCatalogObjNum(raw, objects) ?: return emptyList()
        val catalog = objects[rootObjNum] ?: return emptyList()

        val outlinesRef = findRefAfterKey(catalog, "/Outlines") ?: return emptyList()
        val outlinesDict = objects[outlinesRef] ?: return emptyList()
        val firstRef = findRefAfterKey(outlinesDict, "/First") ?: return emptyList()

        // 3. Build pageObjNum -> 0-based pageIndex map by traversing /Pages tree in order
        val pageObjToIndex = HashMap<Int, Int>(128)
        val pagesRef = findRefAfterKey(catalog, "/Pages")
        if (pagesRef != null) {
            val orderedPages = mutableListOf<Int>()
            collectLeafPages(pagesRef, objects, orderedPages, HashSet())
            orderedPages.forEachIndexed { idx, objNum -> pageObjToIndex[objNum] = idx }
        }
        if (pageObjToIndex.isEmpty()) return emptyList()

        // 4. Optional named destinations map (name -> pageIndex)
        val namedDests = HashMap<String, Int>()
        collectNamedDests(catalog, objects, pageObjToIndex, namedDests)

        // 5. Walk /Outlines linked list recursively (guarding against cycles)
        val result = mutableListOf<OutlineEntry>()
        val visited = HashSet<Int>()
        walkOutline(firstRef, 0, objects, pageObjToIndex, namedDests, visited, result)
        return result
    }

    private fun unpackObjectStream(
        pdfBytes: ByteArray,
        bodyStart: Int,
        endIdx: Int,
        body: String,
        out: MutableMap<Int, String>
    ) {
        val firstOffset = Regex("""/First\s+(\d+)""").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: return
        val count = Regex("""/N\s+(\d+)""").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: return
        val streamRel = body.indexOf("stream")
        if (streamRel < 0) return
        var dataStart = bodyStart + streamRel + 6
        if (dataStart < endIdx && pdfBytes[dataStart] == '\r'.code.toByte()) dataStart++
        if (dataStart < endIdx && pdfBytes[dataStart] == '\n'.code.toByte()) dataStart++
        val endStreamRel = body.indexOf("endstream", streamRel + 6)
        if (endStreamRel < 0) return
        val dataEnd = (bodyStart + endStreamRel).coerceAtMost(pdfBytes.size)
        if (dataEnd <= dataStart) return

        val rawStream = pdfBytes.copyOfRange(dataStart, dataEnd)
        val decompressed = if (body.contains("/FlateDecode")) inflateBytes(rawStream) ?: return else rawStream
        val text = String(decompressed, latin1)
        if (firstOffset > text.length) return

        val headerNums = Regex("""\d+""").findAll(text.substring(0, firstOffset)).mapNotNull { it.value.toIntOrNull() }.toList()
        val pairs = mutableListOf<Pair<Int, Int>>()
        var i = 0
        while (i + 1 < headerNums.size && pairs.size < count) {
            pairs.add(headerNums[i] to headerNums[i + 1])
            i += 2
        }
        for (pIdx in pairs.indices) {
            val (oNum, relOff) = pairs[pIdx]
            val start = (firstOffset + relOff).coerceIn(0, text.length)
            val end = if (pIdx + 1 < pairs.size) (firstOffset + pairs[pIdx + 1].second).coerceIn(start, text.length) else text.length
            if (!out.containsKey(oNum) && end > start) {
                out[oNum] = text.substring(start, end)
            }
        }
    }

    private fun findRootCatalogObjNum(raw: String, objects: Map<Int, String>): Int? {
        val rootMatches = Regex("""/Root\s+(\d+)\s+\d+\s+R""").findAll(raw).toList()
        rootMatches.lastOrNull()?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        return objects.entries.firstOrNull { (_, body) ->
            Regex("""/Type\s*/Catalog\b""").containsMatchIn(body)
        }?.key
    }

    private fun collectLeafPages(
        nodeObjNum: Int,
        objects: Map<Int, String>,
        out: MutableList<Int>,
        visited: MutableSet<Int>
    ) {
        if (!visited.add(nodeObjNum)) return
        val body = objects[nodeObjNum] ?: return
        val kidsMatch = Regex("""/Kids\s*\[([^\]]*)\]""").find(body)
        if (kidsMatch != null) {
            for (r in refRegex.findAll(kidsMatch.groupValues[1])) {
                val childNum = r.groupValues[1].toIntOrNull() ?: continue
                collectLeafPages(childNum, objects, out, visited)
            }
        } else if (Regex("""/Type\s*/Page\b""").containsMatchIn(body)) {
            out.add(nodeObjNum)
        }
    }

    private fun collectNamedDests(
        catalog: String,
        objects: Map<Int, String>,
        pageObjToIndex: Map<Int, Int>,
        out: MutableMap<String, Int>
    ) {
        // /Names -> /Dests name tree
        val namesRef = findRefAfterKey(catalog, "/Names")
        val namesDict = namesRef?.let { objects[it] } ?: catalog
        val destsRef = findRefAfterKey(namesDict, "/Dests") ?: findRefAfterKey(catalog, "/Dests") ?: return
        collectNameTree(destsRef, objects, pageObjToIndex, out, HashSet())
    }

    private fun collectNameTree(
        objNum: Int,
        objects: Map<Int, String>,
        pageObjToIndex: Map<Int, Int>,
        out: MutableMap<String, Int>,
        visited: MutableSet<Int>
    ) {
        if (!visited.add(objNum)) return
        val body = objects[objNum] ?: return
        Regex("""/Kids\s*\[([^\]]*)\]""").find(body)?.let { km ->
            for (r in refRegex.findAll(km.groupValues[1])) {
                r.groupValues[1].toIntOrNull()?.let { collectNameTree(it, objects, pageObjToIndex, out, visited) }
            }
        }
        val namesIdx = body.indexOf("/Names")
        if (namesIdx >= 0) {
            val arrStart = body.indexOf('[', namesIdx)
            val arrEnd = if (arrStart >= 0) findMatchingBracket(body, arrStart) else -1
            if (arrStart >= 0 && arrEnd > arrStart) {
                val arr = body.substring(arrStart + 1, arrEnd)
                val pairRegex = Regex("""\(([^)]*)\)\s*(?:(\d+)\s+\d+\s+R|\[([^\]]*)\])""")
                for (m in pairRegex.findAll(arr)) {
                    val key = decodePdfStringLiteral(m.groupValues[1])
                    val refNum = m.groupValues[2].toIntOrNull()
                    val inlineArr = m.groupValues[3]
                    val pageIdx = when {
                        inlineArr.isNotEmpty() -> firstPageIndexInArray(inlineArr, pageObjToIndex)
                        refNum != null -> resolveDestObject(refNum, objects, pageObjToIndex)
                        else -> null
                    }
                    if (pageIdx != null) out[key] = pageIdx
                }
            }
        }
    }

    private fun walkOutline(
        firstObjNum: Int,
        level: Int,
        objects: Map<Int, String>,
        pageObjToIndex: Map<Int, Int>,
        namedDests: Map<String, Int>,
        visited: MutableSet<Int>,
        out: MutableList<OutlineEntry>
    ) {
        var cur: Int? = firstObjNum
        while (cur != null && visited.add(cur) && out.size < 2000) {
            val body = objects[cur] ?: break
            val title = extractPdfTitle(body)?.trim().orEmpty()
            val pageIdx = resolveOutlinePageIndex(body, objects, pageObjToIndex, namedDests)
            if (title.isNotEmpty() && pageIdx != null) {
                out.add(OutlineEntry(title = title, pageIndex = pageIdx, level = level.coerceAtMost(4)))
            }
            val childRef = findRefAfterKey(body, "/First")
            if (childRef != null) {
                walkOutline(childRef, level + 1, objects, pageObjToIndex, namedDests, visited, out)
            }
            cur = findRefAfterKey(body, "/Next")
        }
    }

    private fun resolveOutlinePageIndex(
        body: String,
        objects: Map<Int, String>,
        pageObjToIndex: Map<Int, Int>,
        namedDests: Map<String, Int>
    ): Int? {
        // Direct /Dest [...] or /Dest (name) or /Dest N 0 R
        val destIdx = body.indexOf("/Dest")
        if (destIdx >= 0) {
            resolveDestValue(body, destIdx + 5, objects, pageObjToIndex, namedDests)?.let { return it }
        }
        // Action /A << /S /GoTo /D ... >> or /A N 0 R
        val actionRef = findRefAfterKey(body, "/A")
        val actionDict = actionRef?.let { objects[it] } ?: run {
            val aIdx = body.indexOf("/A")
            if (aIdx >= 0) body.substring(aIdx) else null
        }
        if (actionDict != null) {
            val dMatch = Regex("""/D\b""").find(actionDict)
            if (dMatch != null) {
                resolveDestValue(actionDict, dMatch.range.last + 1, objects, pageObjToIndex, namedDests)?.let { return it }
            }
        }
        return null
    }

    private fun resolveDestValue(
        src: String,
        startPos: Int,
        objects: Map<Int, String>,
        pageObjToIndex: Map<Int, Int>,
        namedDests: Map<String, Int>
    ): Int? {
        var p = startPos
        while (p < src.length && src[p].isWhitespace()) p++
        if (p >= src.length) return null
        return when (src[p]) {
            '[' -> {
                val end = findMatchingBracket(src, p)
                if (end > p) firstPageIndexInArray(src.substring(p + 1, end), pageObjToIndex) else null
            }
            '(' -> {
                val (lit, _) = readLiteralString(src, p)
                namedDests[lit]
            }
            '/' -> {
                val name = src.substring(p + 1).takeWhile { !it.isWhitespace() && it != '/' && it != '>' && it != ']' }
                namedDests[name]
            }
            else -> {
                val m = refRegex.find(src, p)
                if (m != null && m.range.first == p) {
                    val objNum = m.groupValues[1].toIntOrNull() ?: return null
                    resolveDestObject(objNum, objects, pageObjToIndex)
                } else null
            }
        }
    }

    private fun resolveDestObject(objNum: Int, objects: Map<Int, String>, pageObjToIndex: Map<Int, Int>): Int? {
        pageObjToIndex[objNum]?.let { return it }
        val body = objects[objNum] ?: return null
        val arrStart = body.indexOf('[')
        if (arrStart >= 0) {
            val arrEnd = findMatchingBracket(body, arrStart)
            if (arrEnd > arrStart) {
                firstPageIndexInArray(body.substring(arrStart + 1, arrEnd), pageObjToIndex)?.let { return it }
            }
        }
        return null
    }

    private fun firstPageIndexInArray(arrContent: String, pageObjToIndex: Map<Int, Int>): Int? {
        val m = refRegex.find(arrContent) ?: return null
        val objNum = m.groupValues[1].toIntOrNull() ?: return null
        return pageObjToIndex[objNum]
    }

    private fun findRefAfterKey(src: String, key: String): Int? =
        Regex("""${Regex.escape(key)}\s+(\d+)\s+\d+\s+R""").find(src)?.groupValues?.get(1)?.toIntOrNull()

    private fun extractPdfTitle(body: String): String? {
        val idx = body.indexOf("/Title")
        if (idx < 0) return null
        var p = idx + 6
        while (p < body.length && body[p].isWhitespace()) p++
        if (p >= body.length) return null
        return when (body[p]) {
            '(' -> readLiteralString(body, p).first
            '<' -> {
                val end = body.indexOf('>', p + 1)
                if (end > p) decodeHexPdfString(body.substring(p + 1, end)) else null
            }
            else -> null
        }
    }

    private fun readLiteralString(src: String, openParenIdx: Int): Pair<String, Int> {
        val bytes = ByteArrayOutputStream()
        var depth = 0
        var i = openParenIdx
        while (i < src.length) {
            val c = src[i]
            if (c == '\\' && i + 1 < src.length) {
                i++
                val esc = src[i]
                when (esc) {
                    'n' -> bytes.write('\n'.code)
                    'r' -> bytes.write('\r'.code)
                    't' -> bytes.write('\t'.code)
                    'b' -> bytes.write('\b'.code)
                    '(', ')', '\\' -> bytes.write(esc.code)
                    in '0'..'7' -> {
                        var oct = esc - '0'
                        var k = 0
                        while (k < 2 && i + 1 < src.length && src[i + 1] in '0'..'7') {
                            i++; oct = oct * 8 + (src[i] - '0'); k++
                        }
                        bytes.write(oct and 0xFF)
                    }
                    else -> bytes.write(esc.code)
                }
            } else if (c == '(') {
                if (depth > 0) bytes.write('('.code)
                depth++
            } else if (c == ')') {
                depth--
                if (depth <= 0) break
                bytes.write(')'.code)
            } else {
                bytes.write(c.code and 0xFF)
            }
            i++
        }
        return decodePdfBytes(bytes.toByteArray()) to i
    }

    private fun decodePdfStringLiteral(raw: String): String =
        decodePdfBytes(raw.toByteArray(latin1))

    private fun decodeHexPdfString(hex: String): String {
        val clean = hex.filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        val padded = if (clean.length % 2 == 1) "${clean}0" else clean
        val out = ByteArray(padded.length / 2)
        for (i in out.indices) {
            out[i] = padded.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return decodePdfBytes(out)
    }

    private fun decodePdfBytes(b: ByteArray): String {
        if (b.size >= 2 && (b[0].toInt() and 0xFF) == 0xFE && (b[1].toInt() and 0xFF) == 0xFF) {
            return String(b, 2, b.size - 2, Charsets.UTF_16BE)
        }
        if (b.size >= 3 && (b[0].toInt() and 0xFF) == 0xEF && (b[1].toInt() and 0xFF) == 0xBB && (b[2].toInt() and 0xFF) == 0xBF) {
            return String(b, 3, b.size - 3, Charsets.UTF_8)
        }
        return String(b, Charsets.UTF_8)
    }

    private fun findMatchingBracket(s: String, openIdx: Int): Int {
        var depth = 0
        var i = openIdx
        while (i < s.length) {
            if (s[i] == '[') depth++
            else if (s[i] == ']') { depth--; if (depth == 0) return i }
            i++
        }
        return -1
    }

    private fun inflateBytes(data: ByteArray): ByteArray? = runCatching {
        val inflater = Inflater()
        inflater.setInput(data)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!inflater.finished()) {
            val n = inflater.inflate(buf)
            if (n == 0) break
            out.write(buf, 0, n)
        }
        inflater.end()
        out.toByteArray()
    }.getOrNull()
}
