package com.zerokun265.znotes.core

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.Inflater

/**
 * Memory-safe, raw-byte PDF Table-of-Contents / Outline extractor.
 *
 * Never converts the full PDF into a [String] and never copies binary stream
 * payloads into memory — only reads object dictionary headers (<= 2 KB each) and
 * skips directly over `stream ... endstream` payloads at raw byte speed. Also
 * supports compressed PDF 1.5+ `/Type /ObjStm` streams with a strict 2 MB
 * decompression cap and 800 ms safety deadline.
 */
object PdfOutlineExtractor {

    private val latin1 = Charset.forName("ISO-8859-1")
    private val refRegex = Regex("""(\d+)\s+\d+\s+R""")
    private val STREAM_BYTES = "stream".toByteArray(latin1)
    private val ENDSTREAM_BYTES = "endstream".toByteArray(latin1)
    private val ENDOBJ_BYTES = "endobj".toByteArray(latin1)

    private const val MAX_DICT_BYTES = 2048
    private const val MAX_OBJSTM_TOTAL_BYTES = 2 * 1024 * 1024
    private const val MAX_TIME_NS = 800_000_000L // 800 ms hard safety cap

    private data class ObjStmRef(val dict: String, val dataStart: Int, val dataEnd: Int)

    fun extractOutlines(pdfBytes: ByteArray): List<OutlineEntry> {
        if (pdfBytes.size < 32) return emptyList()
        return runCatching { extractInternal(pdfBytes) }.getOrDefault(emptyList())
    }

    private fun extractInternal(pdfBytes: ByteArray): List<OutlineEntry> {
        val deadline = System.nanoTime() + MAX_TIME_NS
        val objects = HashMap<Int, String>(256)
        val objStreams = mutableListOf<ObjStmRef>()

        // 1. Single fast raw-byte pass over pdfBytes: read ONLY dictionary headers, skip all binary streams!
        scanTopLevelDictionaries(pdfBytes, deadline, objects, objStreams)
        if (System.nanoTime() > deadline) return emptyList()

        // 2. Check if /Root catalog is already visible AND has no /Outlines -> instant exit!
        var rootObjNum = findRootInTail(pdfBytes) ?: findCatalogInMap(objects)
        val earlyCatalog = rootObjNum?.let { objects[it] }
        if (earlyCatalog != null && !earlyCatalog.contains("/Outlines")) {
            return emptyList()
        }

        // 3. Unpack /ObjStm streams (capped at 2 MB total) only if needed (outlines or missing catalog)
        if (objStreams.isNotEmpty()) {
            var totalInflated = 0
            for (stm in objStreams) {
                if (System.nanoTime() > deadline || totalInflated >= MAX_OBJSTM_TOTAL_BYTES) break
                totalInflated += unpackObjectStream(pdfBytes, stm, objects)
            }
        }

        if (rootObjNum == null) rootObjNum = findCatalogInMap(objects)
        val catalog = rootObjNum?.let { objects[it] } ?: return emptyList()
        val outlinesRef = findRefAfterKey(catalog, "/Outlines") ?: return emptyList()
        val outlinesDict = objects[outlinesRef] ?: return emptyList()
        val firstRef = findRefAfterKey(outlinesDict, "/First") ?: return emptyList()

        // 4. Build pageObjNum -> 0-based pageIndex map via /Pages tree
        val pageObjToIndex = HashMap<Int, Int>(128)
        val pagesRef = findRefAfterKey(catalog, "/Pages")
        if (pagesRef != null) {
            val orderedPages = mutableListOf<Int>()
            collectLeafPages(pagesRef, objects, orderedPages, HashSet())
            orderedPages.forEachIndexed { idx, objNum -> pageObjToIndex[objNum] = idx }
        }
        if (pageObjToIndex.isEmpty()) return emptyList()

        // 5. Optional named destinations map
        val namedDests = HashMap<String, Int>()
        collectNamedDests(catalog, objects, pageObjToIndex, namedDests)

        // 6. Walk /Outlines linked list recursively
        val result = mutableListOf<OutlineEntry>()
        val visited = HashSet<Int>()
        walkOutline(firstRef, 0, objects, pageObjToIndex, namedDests, visited, result)
        return result
    }

    private fun scanTopLevelDictionaries(
        data: ByteArray,
        deadline: Long,
        objects: MutableMap<Int, String>,
        objStreams: MutableList<ObjStmRef>
    ) {
        val n = data.size
        var i = 0
        var checkCounter = 0

        while (i < n - 6) {
            if ((++checkCounter and 0x3FFF) == 0 && System.nanoTime() > deadline) return

            // Look for "obj" preceded by whitespace and followed by delimiter/whitespace
            if (data[i] == 'o'.code.toByte() &&
                data[i + 1] == 'b'.code.toByte() &&
                data[i + 2] == 'j'.code.toByte() &&
                i > 0 && isWs(data[i - 1]) &&
                (i + 3 >= n || isDelimOrWs(data[i + 3]))
            ) {
                val objNum = parsePrecedingObjNumber(data, i - 1)
                if (objNum != null) {
                    val bodyStart = i + 3
                    // Scan forward at most MAX_DICT_BYTES for "stream" or "endobj"
                    val limit = (bodyStart + MAX_DICT_BYTES).coerceAtMost(n)
                    val streamIdx = indexOfBytes(data, STREAM_BYTES, bodyStart, limit)
                    val endObjIdx = indexOfBytes(data, ENDOBJ_BYTES, bodyStart, limit)

                    if (streamIdx >= 0 && (endObjIdx < 0 || streamIdx < endObjIdx)) {
                        val dict = String(data, bodyStart, streamIdx - bodyStart, latin1)
                        objects[objNum] = dict
                        var dataStart = streamIdx + STREAM_BYTES.size
                        if (dataStart < n && data[dataStart] == '\r'.code.toByte()) dataStart++
                        if (dataStart < n && data[dataStart] == '\n'.code.toByte()) dataStart++

                        // Fast-skip binary stream using explicit /Length if present, else byte scan for "endstream"
                        val explicitLen = parseDirectLength(dict)
                        val endStreamIdx = if (explicitLen != null && explicitLen >= 0 && dataStart + explicitLen < n) {
                            val probeStart = (dataStart + explicitLen).coerceAtMost(n)
                            val probeEnd = (probeStart + 32).coerceAtMost(n)
                            val found = indexOfBytes(data, ENDSTREAM_BYTES, probeStart, probeEnd)
                            if (found >= 0) found else indexOfBytes(data, ENDSTREAM_BYTES, dataStart, n)
                        } else {
                            indexOfBytes(data, ENDSTREAM_BYTES, dataStart, n)
                        }

                        if (endStreamIdx > dataStart) {
                            if (dict.contains("/ObjStm")) {
                                objStreams.add(ObjStmRef(dict, dataStart, endStreamIdx))
                            }
                            i = endStreamIdx + ENDSTREAM_BYTES.size
                            continue
                        }
                    } else if (endObjIdx >= 0) {
                        objects[objNum] = String(data, bodyStart, endObjIdx - bodyStart, latin1)
                        i = endObjIdx + ENDOBJ_BYTES.size
                        continue
                    } else {
                        // Long dictionary without stream (e.g. huge /Kids array): read up to 64 KB
                        val wideLimit = (bodyStart + 65536).coerceAtMost(n)
                        val wideEnd = indexOfBytes(data, ENDOBJ_BYTES, bodyStart, wideLimit)
                        if (wideEnd > bodyStart) {
                            objects[objNum] = String(data, bodyStart, wideEnd - bodyStart, latin1)
                            i = wideEnd + ENDOBJ_BYTES.size
                            continue
                        }
                    }
                }
            }
            i++
        }
    }

    /** Parses `<objNum> <genNum>` immediately before index [wsEnd] (inclusive). */
    private fun parsePrecedingObjNumber(data: ByteArray, wsEnd: Int): Int? {
        var p = wsEnd
        while (p >= 0 && isWs(data[p])) p--
        if (p < 0 || !isDigit(data[p])) return null
        // Skip generation number digits
        while (p >= 0 && isDigit(data[p])) p--
        if (p < 0 || !isWs(data[p])) return null
        while (p >= 0 && isWs(data[p])) p--
        if (p < 0 || !isDigit(data[p])) return null
        val numEnd = p
        while (p >= 0 && isDigit(data[p])) p--
        val numStart = p + 1
        if (numStart > 0 && !isDelimOrWs(data[numStart - 1])) return null
        var value = 0
        for (k in numStart..numEnd) {
            value = value * 10 + (data[k].toInt() - '0'.code)
            if (value > 10_000_000) return null
        }
        return value
    }

    private fun parseDirectLength(dict: String): Int? {
        val m = Regex("""/Length\s+(\d+)(?!\s+\d+\s+R)""").find(dict) ?: return null
        return m.groupValues[1].toIntOrNull()
    }

    private fun findRootInTail(pdfBytes: ByteArray): Int? {
        val tailStart = (pdfBytes.size - 8192).coerceAtLeast(0)
        val tail = String(pdfBytes, tailStart, pdfBytes.size - tailStart, latin1)
        val matches = Regex("""/Root\s+(\d+)\s+\d+\s+R""").findAll(tail).toList()
        return matches.lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun findCatalogInMap(objects: Map<Int, String>): Int? =
        objects.entries.firstOrNull { (_, body) ->
            Regex("""/Type\s*/Catalog\b""").containsMatchIn(body)
        }?.key

    private fun unpackObjectStream(
        pdfBytes: ByteArray,
        stm: ObjStmRef,
        out: MutableMap<Int, String>
    ): Int {
        val firstOffset = Regex("""/First\s+(\d+)""").find(stm.dict)?.groupValues?.get(1)?.toIntOrNull() ?: return 0
        val count = Regex("""/N\s+(\d+)""").find(stm.dict)?.groupValues?.get(1)?.toIntOrNull() ?: return 0
        if (stm.dataEnd <= stm.dataStart || stm.dataEnd - stm.dataStart > MAX_OBJSTM_TOTAL_BYTES) return 0

        val rawStream = pdfBytes.copyOfRange(stm.dataStart, stm.dataEnd)
        val decompressed = if (stm.dict.contains("/FlateDecode")) {
            inflateBytesCapped(rawStream, 512 * 1024) ?: return 0
        } else {
            rawStream
        }
        val text = String(decompressed, latin1)
        if (firstOffset > text.length) return decompressed.size

        val headerNums = Regex("""\d+""").findAll(text.substring(0, firstOffset))
            .mapNotNull { it.value.toIntOrNull() }.toList()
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
        return decompressed.size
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
                    val key = decodePdfBytes(m.groupValues[1].toByteArray(latin1))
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
        val destIdx = body.indexOf("/Dest")
        if (destIdx >= 0) {
            resolveDestValue(body, destIdx + 5, objects, pageObjToIndex, namedDests)?.let { return it }
        }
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
            '(' -> namedDests[readLiteralString(src, p).first]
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

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray, from: Int, to: Int): Int {
        val max = to - needle.size
        if (from < 0 || from > max) return -1
        val first = needle[0]
        var i = from
        while (i <= max) {
            if (haystack[i] == first) {
                var j = 1
                while (j < needle.size && haystack[i + j] == needle[j]) j++
                if (j == needle.size) return i
            }
            i++
        }
        return -1
    }

    private fun isWs(b: Byte): Boolean {
        val c = b.toInt() and 0xFF
        return c == 32 || c == 10 || c == 13 || c == 9 || c == 12 || c == 0
    }

    private fun isDigit(b: Byte): Boolean = b >= '0'.code.toByte() && b <= '9'.code.toByte()

    private fun isDelimOrWs(b: Byte): Boolean {
        if (isWs(b)) return true
        val c = b.toInt().toChar()
        return c == '<' || c == '>' || c == '[' || c == ']' || c == '(' || c == ')' || c == '/' || c == '%'
    }

    private fun inflateBytesCapped(data: ByteArray, maxOutBytes: Int): ByteArray? = runCatching {
        val inflater = Inflater()
        inflater.setInput(data)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!inflater.finished() && out.size() < maxOutBytes) {
            val n = inflater.inflate(buf)
            if (n == 0) break
            out.write(buf, 0, n)
        }
        inflater.end()
        out.toByteArray()
    }.getOrNull()
}
