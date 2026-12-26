package com.zerokun265.znotes.core

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.Inflater

/**
 * Pure-Kotlin, zero-dependency, memory-safe PDF per-page text extractor.
 *
 * Designed for real-world digital PDFs (textbooks, manuals, lecture slides, LaTeX/Word/InDesign exports):
 * - Scans raw PDF bytes without ever converting the whole file to a String
 * - Supports PDF 1.5+ compressed `/Type /ObjStm` object streams
 * - Inflates `/FlateDecode` page content streams & Form XObjects with strict memory/time caps
 * - Parses per-font `/ToUnicode` CMaps (`beginbfchar` & `beginbfrange`, 1-byte and 2-byte CID codes)
 * - Extracts `Tj`, `TJ` (with kerning-gap spacing), `'`, `"`, `Td`, `TD`, `Tm`, `T*` operators
 * - Returns an empty string cleanly for scanned image-only pages without hanging
 */
object PdfTextExtractor {

    private val latin1 = Charset.forName("ISO-8859-1")
    private val refRegex = Regex("""(\d+)\s+\d+\s+R""")
    private val STREAM_BYTES = "stream".toByteArray(latin1)
    private val ENDSTREAM_BYTES = "endstream".toByteArray(latin1)
    private val ENDOBJ_BYTES = "endobj".toByteArray(latin1)

    private const val MAX_DICT_BYTES = 4096
    private const val MAX_OBJSTM_TOTAL_BYTES = 8 * 1024 * 1024
    private const val MAX_PAGE_STREAM_BYTES = 2 * 1024 * 1024
    private const val MAX_CMAP_BYTES = 512 * 1024
    private const val MAX_PAGE_CHARS = 32_000
    private const val MAX_TIME_NS = 12_000_000_000L // 12s safety cap for 500+ page books

    private data class StreamRef(val dict: String, val dataStart: Int, val dataEnd: Int)

    private class CMapTable(
        val codeBytes: Int,
        val map: Map<Int, String>
    ) {
        fun decode(raw: ByteArray): String {
            if (raw.isEmpty()) return ""
            val sb = StringBuilder(raw.size)
            if (codeBytes == 2 && raw.size >= 2) {
                var i = 0
                while (i + 1 < raw.size) {
                    val code = ((raw[i].toInt() and 0xFF) shl 8) or (raw[i + 1].toInt() and 0xFF)
                    val mapped = map[code]
                    if (mapped != null) sb.append(mapped)
                    else if (code in 0x20..0x7E) sb.append(code.toChar())
                    i += 2
                }
            } else {
                for (b in raw) {
                    val code = b.toInt() and 0xFF
                    val mapped = map[code]
                    if (mapped != null) sb.append(mapped)
                    else if (code in 0x20..0x7E || code in 0xA0..0xFF) sb.append(code.toChar())
                }
            }
            return sb.toString()
        }
    }

    /**
     * Extracts text for every page of [pdfBytes], indexed by 0-based page number.
     * Never throws; returns empty list on malformed/encrypted PDFs.
     */
    fun extractPageTexts(pdfBytes: ByteArray): List<String> {
        if (pdfBytes.size < 32) return emptyList()
        return runCatching { extractInternal(pdfBytes) }.getOrDefault(emptyList())
    }

    private fun extractInternal(pdfBytes: ByteArray): List<String> {
        val deadline = System.nanoTime() + MAX_TIME_NS
        val objects = HashMap<Int, String>(512)
        val streams = HashMap<Int, StreamRef>(512)
        val objStreams = mutableListOf<StreamRef>()

        scanTopLevelObjects(pdfBytes, deadline, objects, streams, objStreams)
        if (System.nanoTime() > deadline) return emptyList()

        // Encrypted PDFs cannot be text-extracted without key decryption
        if (hasEncryptEntry(pdfBytes)) return emptyList()

        if (objStreams.isNotEmpty()) {
            var totalInflated = 0
            for (stm in objStreams) {
                if (System.nanoTime() > deadline || totalInflated >= MAX_OBJSTM_TOTAL_BYTES) break
                totalInflated += unpackObjectStream(pdfBytes, stm, objects)
            }
        }

        val rootObjNum = findRootInTail(pdfBytes) ?: findCatalogInMap(objects) ?: return emptyList()
        val catalog = objects[rootObjNum] ?: return emptyList()
        val pagesRef = findRefAfterKey(catalog, "/Pages") ?: return emptyList()

        val pageEntries = mutableListOf<Pair<Int, String?>>() // (pageObjNum, inheritedResourcesDict)
        collectLeafPages(pagesRef, null, objects, pageEntries, HashSet())
        if (pageEntries.isEmpty()) return emptyList()

        val cmapCache = HashMap<Int, CMapTable?>()
        val results = ArrayList<String>(pageEntries.size)

        for ((pageObjNum, inheritedRes) in pageEntries) {
            if (System.nanoTime() > deadline) {
                results.add("")
                continue
            }
            val pageDict = objects[pageObjNum].orEmpty()
            val pageText = extractSinglePageText(
                pdfBytes = pdfBytes,
                pageDict = pageDict,
                inheritedRes = inheritedRes,
                objects = objects,
                streams = streams,
                cmapCache = cmapCache
            )
            results.add(pageText)
        }
        return results
    }

    private fun extractSinglePageText(
        pdfBytes: ByteArray,
        pageDict: String,
        inheritedRes: String?,
        objects: Map<Int, String>,
        streams: Map<Int, StreamRef>,
        cmapCache: MutableMap<Int, CMapTable?>
    ): String {
        val contentIds = resolveContentStreamIds(pageDict, objects)
        if (contentIds.isEmpty()) return ""

        val resDict = resolveDictForKey(pageDict, "/Resources", objects) ?: inheritedRes.orEmpty()
        val fontMaps = resolvePageFonts(pdfBytes, resDict, objects, streams, cmapCache)
        val xObjMap = resolveXObjects(resDict, objects)

        val sb = StringBuilder(512)
        for (cid in contentIds) {
            val stm = streams[cid] ?: continue
            val bytes = decodeStream(pdfBytes, stm, MAX_PAGE_STREAM_BYTES) ?: continue
            parseContentStream(
                contentBytes = bytes,
                fontMaps = fontMaps,
                xObjMap = xObjMap,
                pdfBytes = pdfBytes,
                objects = objects,
                streams = streams,
                cmapCache = cmapCache,
                out = sb,
                depth = 0
            )
            if (sb.length >= MAX_PAGE_CHARS) break
            if (sb.isNotEmpty() && sb.last() != '\n') sb.append('\n')
        }
        return normalizeExtractedText(sb.toString())
    }

    private fun resolveContentStreamIds(pageDict: String, objects: Map<Int, String>): List<Int> {
        val keyIdx = pageDict.indexOf("/Contents")
        if (keyIdx < 0) return emptyList()
        val tail = pageDict.substring(keyIdx + 9).trimStart()
        if (tail.startsWith("[")) {
            val close = tail.indexOf(']')
            if (close < 0) return emptyList()
            return refRegex.findAll(tail.substring(1, close)).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
        }
        val singleRef = Regex("""^(\d+)\s+\d+\s+R""").find(tail)?.groupValues?.get(1)?.toIntOrNull()
            ?: return emptyList()
        val targetBody = objects[singleRef]?.trimStart()
        if (targetBody != null && targetBody.startsWith("[")) {
            val close = targetBody.indexOf(']')
            if (close > 0) {
                return refRegex.findAll(targetBody.substring(1, close)).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
            }
        }
        return listOf(singleRef)
    }

    private fun resolveDictForKey(dict: String, key: String, objects: Map<Int, String>): String? {
        val idx = dict.indexOf(key)
        if (idx < 0) return null
        val tail = dict.substring(idx + key.length).trimStart()
        if (tail.startsWith("<<")) {
            return extractBalancedDict(tail)
        }
        val ref = Regex("""^(\d+)\s+\d+\s+R""").find(tail)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return objects[ref]
    }

    private fun resolvePageFonts(
        pdfBytes: ByteArray,
        resDict: String,
        objects: Map<Int, String>,
        streams: Map<Int, StreamRef>,
        cmapCache: MutableMap<Int, CMapTable?>
    ): Map<String, CMapTable?> {
        val fontDict = resolveDictForKey(resDict, "/Font", objects) ?: return emptyMap()
        val out = HashMap<String, CMapTable?>()
        val entryRegex = Regex("""/([A-Za-z0-9_+.\-]+)\s+(\d+)\s+\d+\s+R""")
        for (m in entryRegex.findAll(fontDict)) {
            val fontAlias = m.groupValues[1]
            val fontObjNum = m.groupValues[2].toIntOrNull() ?: continue
            val cmap = cmapCache.getOrPut(fontObjNum) {
                loadFontCMap(pdfBytes, fontObjNum, objects, streams)
            }
            out[fontAlias] = cmap
        }
        return out
    }

    private fun resolveXObjects(resDict: String, objects: Map<Int, String>): Map<String, Int> {
        val xDict = resolveDictForKey(resDict, "/XObject", objects) ?: return emptyMap()
        val out = HashMap<String, Int>()
        val entryRegex = Regex("""/([A-Za-z0-9_+.\-]+)\s+(\d+)\s+\d+\s+R""")
        for (m in entryRegex.findAll(xDict)) {
            val name = m.groupValues[1]
            val objNum = m.groupValues[2].toIntOrNull() ?: continue
            out[name] = objNum
        }
        return out
    }

    private fun loadFontCMap(
        pdfBytes: ByteArray,
        fontObjNum: Int,
        objects: Map<Int, String>,
        streams: Map<Int, StreamRef>
    ): CMapTable? {
        val fontDict = objects[fontObjNum] ?: return null
        val toUniRef = findRefAfterKey(fontDict, "/ToUnicode") ?: return null
        val stm = streams[toUniRef] ?: return null
        val bytes = decodeStream(pdfBytes, stm, MAX_CMAP_BYTES) ?: return null
        return parseCMap(String(bytes, latin1))
    }

    private fun parseCMap(cmapText: String): CMapTable? {
        val map = HashMap<Int, String>(256)
        var codeBytes = 1

        val bfCharBlock = Regex("""beginbfchar(.*?)endbfchar""", RegexOption.DOT_MATCHES_ALL)
        val pairRegex = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>""")
        for (block in bfCharBlock.findAll(cmapText)) {
            for (m in pairRegex.findAll(block.groupValues[1])) {
                val srcHex = m.groupValues[1]
                val dstHex = m.groupValues[2]
                if (srcHex.length >= 4) codeBytes = 2
                val srcCode = srcHex.toIntOrNull(16) ?: continue
                val dstStr = decodeUtf16BeHex(dstHex)
                if (dstStr.isNotEmpty()) map[srcCode] = dstStr
            }
        }

        val bfRangeBlock = Regex("""beginbfrange(.*?)endbfrange""", RegexOption.DOT_MATCHES_ALL)
        val rangeSimple = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>""")
        val rangeArray = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>\s*\[([^\]]*)\]""")
        val hexTok = Regex("""<([0-9A-Fa-f]+)>""")
        for (block in bfRangeBlock.findAll(cmapText)) {
            val content = block.groupValues[1]
            for (m in rangeSimple.findAll(content)) {
                val sHex = m.groupValues[1]
                val eHex = m.groupValues[2]
                val dHex = m.groupValues[3]
                if (sHex.length >= 4) codeBytes = 2
                val start = sHex.toIntOrNull(16) ?: continue
                val end = eHex.toIntOrNull(16) ?: continue
                val count = (end - start).coerceIn(0, 512)
                if (dHex.length <= 4) {
                    val baseDst = dHex.toIntOrNull(16) ?: continue
                    for (k in 0..count) {
                        val cp = baseDst + k
                        if (cp in 1..0xFFFF) map[start + k] = cp.toChar().toString()
                    }
                } else {
                    val prefix = dHex.substring(0, dHex.length - 4)
                    val lastUnit = dHex.substring(dHex.length - 4).toIntOrNull(16) ?: continue
                    val prefixStr = decodeUtf16BeHex(prefix)
                    for (k in 0..count) {
                        val cp = lastUnit + k
                        if (cp in 1..0xFFFF) map[start + k] = prefixStr + cp.toChar()
                    }
                }
            }
            for (m in rangeArray.findAll(content)) {
                val sHex = m.groupValues[1]
                val eHex = m.groupValues[2]
                if (sHex.length >= 4) codeBytes = 2
                val start = sHex.toIntOrNull(16) ?: continue
                val end = eHex.toIntOrNull(16) ?: continue
                var code = start
                for (ht in hexTok.findAll(m.groupValues[3])) {
                    if (code > end || code - start > 512) break
                    val str = decodeUtf16BeHex(ht.groupValues[1])
                    if (str.isNotEmpty()) map[code] = str
                    code++
                }
            }
        }

        return if (map.isEmpty()) null else CMapTable(codeBytes, map)
    }

    private fun decodeUtf16BeHex(hex: String): String {
        val clean = if (hex.length % 2 == 1) "0$hex" else hex
        if (clean.length == 2) {
            val v = clean.toIntOrNull(16) ?: return ""
            return if (v > 0) v.toChar().toString() else ""
        }
        val sb = StringBuilder(clean.length / 4)
        var i = 0
        while (i + 3 < clean.length) {
            val u = clean.substring(i, i + 4).toIntOrNull(16) ?: break
            if (u != 0) sb.append(u.toChar())
            i += 4
        }
        return sb.toString()
    }

    private sealed class PdfTok {
        data class Str(val bytes: ByteArray) : PdfTok()
        data class Num(val value: Float) : PdfTok()
        data class Name(val name: String) : PdfTok()
        data class Arr(val items: List<PdfTok>) : PdfTok()
        data class Op(val op: String) : PdfTok()
    }

    private fun parseContentStream(
        contentBytes: ByteArray,
        fontMaps: Map<String, CMapTable?>,
        xObjMap: Map<String, Int>,
        pdfBytes: ByteArray,
        objects: Map<Int, String>,
        streams: Map<Int, StreamRef>,
        cmapCache: MutableMap<Int, CMapTable?>,
        out: StringBuilder,
        depth: Int
    ) {
        var activeFont: CMapTable? = null
        var inText = false
        val operands = ArrayList<PdfTok>(8)
        var lastTmY = Float.NaN
        var lastTmX = Float.NaN

        fun decodeRaw(raw: ByteArray): String {
            val cmap = activeFont
            if (cmap != null) return cmap.decode(raw)
            // Standard Latin/WinAnsi fallback
            val sb = StringBuilder(raw.size)
            for (b in raw) {
                val v = b.toInt() and 0xFF
                when {
                    v in 0x20..0x7E || v in 0xA0..0xFF -> sb.append(v.toChar())
                    v == 0x91 || v == 0x92 -> sb.append('\'')
                    v == 0x93 || v == 0x94 -> sb.append('"')
                    v == 0x96 || v == 0x97 -> sb.append('-')
                    v == 0x85 -> sb.append("...")
                    v == 0x09 || v == 0x0A || v == 0x0D -> sb.append(' ')
                }
            }
            return sb.toString()
        }

        fun ensureSpace() {
            if (out.isNotEmpty() && !out.last().isWhitespace()) out.append(' ')
        }

        fun ensureNewline() {
            if (out.isNotEmpty() && out.last() != '\n') out.append('\n')
        }

        val n = contentBytes.size
        var i = 0

        fun readLiteralString(): ByteArray {
            i++ // skip '('
            val bos = ByteArrayOutputStream(32)
            var parenDepth = 1
            while (i < n && parenDepth > 0) {
                val c = contentBytes[i].toInt() and 0xFF
                if (c == '\\'.code && i + 1 < n) {
                    i++
                    val esc = contentBytes[i].toInt() and 0xFF
                    when (esc) {
                        'n'.code -> bos.write('\n'.code)
                        'r'.code -> bos.write('\r'.code)
                        't'.code -> bos.write('\t'.code)
                        'b'.code -> bos.write('\b'.code)
                        'f'.code -> bos.write('\u000C'.code)
                        '('.code, ')'.code, '\\'.code -> bos.write(esc)
                        '\r'.code -> { if (i + 1 < n && contentBytes[i + 1] == '\n'.code.toByte()) i++ }
                        '\n'.code -> Unit
                        in '0'.code..'7'.code -> {
                            var oct = esc - '0'.code
                            if (i + 1 < n && (contentBytes[i + 1].toInt() and 0xFF) in '0'.code..'7'.code) {
                                i++; oct = oct * 8 + ((contentBytes[i].toInt() and 0xFF) - '0'.code)
                                if (i + 1 < n && (contentBytes[i + 1].toInt() and 0xFF) in '0'.code..'7'.code) {
                                    i++; oct = oct * 8 + ((contentBytes[i].toInt() and 0xFF) - '0'.code)
                                }
                            }
                            bos.write(oct and 0xFF)
                        }
                        else -> bos.write(esc)
                    }
                } else if (c == '('.code) {
                    parenDepth++
                    bos.write(c)
                } else if (c == ')'.code) {
                    parenDepth--
                    if (parenDepth > 0) bos.write(c)
                } else {
                    bos.write(c)
                }
                i++
            }
            return bos.toByteArray()
        }

        fun readHexString(): ByteArray {
            i++ // skip '<'
            val bos = ByteArrayOutputStream(32)
            var hi = -1
            while (i < n) {
                val c = contentBytes[i].toInt() and 0xFF
                i++
                if (c == '>'.code) break
                val nib = when (c) {
                    in '0'.code..'9'.code -> c - '0'.code
                    in 'a'.code..'f'.code -> c - 'a'.code + 10
                    in 'A'.code..'F'.code -> c - 'A'.code + 10
                    else -> -1
                }
                if (nib >= 0) {
                    if (hi < 0) hi = nib
                    else {
                        bos.write((hi shl 4) or nib)
                        hi = -1
                    }
                }
            }
            if (hi >= 0) bos.write(hi shl 4)
            return bos.toByteArray()
        }

        fun readToken(): PdfTok? {
            while (i < n) {
                val b = contentBytes[i]
                if (isWs(b)) { i++; continue }
                if (b == '%'.code.toByte()) {
                    while (i < n && contentBytes[i] != '\n'.code.toByte() && contentBytes[i] != '\r'.code.toByte()) i++
                    continue
                }
                break
            }
            if (i >= n) return null
            val b = contentBytes[i].toInt() and 0xFF
            return when {
                b == '('.code -> PdfTok.Str(readLiteralString())
                b == '<'.code && i + 1 < n && contentBytes[i + 1] == '<'.code.toByte() -> {
                    // Skip inline dictionary << ... >>
                    i += 2
                    var d = 1
                    while (i < n - 1 && d > 0) {
                        if (contentBytes[i] == '<'.code.toByte() && contentBytes[i + 1] == '<'.code.toByte()) { d++; i += 2 }
                        else if (contentBytes[i] == '>'.code.toByte() && contentBytes[i + 1] == '>'.code.toByte()) { d--; i += 2 }
                        else i++
                    }
                    readToken()
                }
                b == '<'.code -> PdfTok.Str(readHexString())
                b == '['.code -> {
                    i++
                    val items = ArrayList<PdfTok>()
                    while (i < n) {
                        while (i < n && isWs(contentBytes[i])) i++
                        if (i >= n) break
                        if (contentBytes[i] == ']'.code.toByte()) { i++; break }
                        val t = readToken() ?: break
                        items.add(t)
                    }
                    PdfTok.Arr(items)
                }
                b == '/'.code -> {
                    i++
                    val start = i
                    while (i < n && !isDelimOrWs(contentBytes[i])) i++
                    PdfTok.Name(String(contentBytes, start, i - start, latin1))
                }
                b == ']'.code || b == '>'.code -> { i++; readToken() }
                else -> {
                    val start = i
                    while (i < n && !isDelimOrWs(contentBytes[i])) i++
                    val raw = String(contentBytes, start, i - start, latin1)
                    val num = raw.toFloatOrNull()
                    if (num != null) PdfTok.Num(num) else PdfTok.Op(raw)
                }
            }
        }

        while (i < n && out.length < MAX_PAGE_CHARS) {
            val tok = readToken() ?: break
            if (tok !is PdfTok.Op) {
                if (operands.size < 16) operands.add(tok)
                continue
            }

            when (tok.op) {
                "BT" -> {
                    inText = true
                    lastTmX = Float.NaN; lastTmY = Float.NaN
                }
                "ET" -> {
                    inText = false
                    ensureNewline()
                }
                "Tf" -> {
                    val nameTok = operands.firstOrNull { it is PdfTok.Name } as? PdfTok.Name
                    if (nameTok != null) {
                        activeFont = fontMaps[nameTok.name]
                    }
                }
                "T*" -> if (inText) ensureNewline()
                "Td", "TD" -> if (inText && operands.size >= 2) {
                    val tx = (operands[operands.size - 2] as? PdfTok.Num)?.value ?: 0f
                    val ty = (operands[operands.size - 1] as? PdfTok.Num)?.value ?: 0f
                    if (kotlin.math.abs(ty) > 2f) ensureNewline()
                    else if (kotlin.math.abs(tx) > 2f) ensureSpace()
                }
                "Tm" -> if (inText && operands.size >= 6) {
                    val x = (operands[operands.size - 2] as? PdfTok.Num)?.value ?: 0f
                    val y = (operands[operands.size - 1] as? PdfTok.Num)?.value ?: 0f
                    if (!lastTmY.isNaN()) {
                        if (kotlin.math.abs(y - lastTmY) > 3f) ensureNewline()
                        else if (!lastTmX.isNaN() && kotlin.math.abs(x - lastTmX) > 3f) ensureSpace()
                    }
                    lastTmX = x; lastTmY = y
                }
                "Tj" -> if (inText) {
                    val s = operands.lastOrNull() as? PdfTok.Str
                    if (s != null) out.append(decodeRaw(s.bytes))
                }
                "'", "\"" -> if (inText) {
                    ensureNewline()
                    val s = operands.lastOrNull() as? PdfTok.Str
                    if (s != null) out.append(decodeRaw(s.bytes))
                }
                "TJ" -> if (inText) {
                    val arr = operands.lastOrNull() as? PdfTok.Arr
                    if (arr != null) {
                        for (item in arr.items) {
                            when (item) {
                                is PdfTok.Str -> out.append(decodeRaw(item.bytes))
                                is PdfTok.Num -> if (item.value < -130f) ensureSpace()
                                else -> Unit
                            }
                        }
                    }
                }
                "Do" -> if (depth < 2) {
                    val nameTok = operands.lastOrNull() as? PdfTok.Name
                    val xObjNum = nameTok?.let { xObjMap[it.name] }
                    val xStm = xObjNum?.let { streams[it] }
                    if (xStm != null && xStm.dict.contains("/Form")) {
                        val xBytes = decodeStream(pdfBytes, xStm, MAX_PAGE_STREAM_BYTES)
                        if (xBytes != null) {
                            val subRes = resolveDictForKey(xStm.dict, "/Resources", objects)
                            val subFonts = if (subRes != null) {
                                fontMaps + resolvePageFonts(pdfBytes, subRes, objects, streams, cmapCache)
                            } else fontMaps
                            val subXObjs = if (subRes != null) xObjMap + resolveXObjects(subRes, objects) else xObjMap
                            parseContentStream(xBytes, subFonts, subXObjs, pdfBytes, objects, streams, cmapCache, out, depth + 1)
                        }
                    }
                }
            }
            operands.clear()
        }
    }

    private fun normalizeExtractedText(raw: String): String {
        if (raw.isBlank()) return ""
        val lines = raw.replace('\r', '\n')
            .split('\n')
            .map { it.replace(Regex("[ \\t\\u00A0]+"), " ").trim() }
            .filter { it.isNotEmpty() }
        return lines.joinToString("\n").take(MAX_PAGE_CHARS)
    }

    private fun decodeStream(pdfBytes: ByteArray, stm: StreamRef, capBytes: Int): ByteArray? {
        if (stm.dataEnd <= stm.dataStart) return null
        val len = stm.dataEnd - stm.dataStart
        if (len > capBytes * 2) return null
        val raw = pdfBytes.copyOfRange(stm.dataStart, stm.dataEnd)
        return when {
            stm.dict.contains("/FlateDecode") -> inflateBytesCapped(raw, capBytes)
            stm.dict.contains("/DCTDecode") || stm.dict.contains("/JPXDecode") || stm.dict.contains("/JBIG2Decode") -> null
            else -> if (raw.size <= capBytes) raw else raw.copyOf(capBytes)
        }
    }

    private fun scanTopLevelObjects(
        data: ByteArray,
        deadline: Long,
        objects: MutableMap<Int, String>,
        streams: MutableMap<Int, StreamRef>,
        objStreams: MutableList<StreamRef>
    ) {
        val n = data.size
        var i = 0
        var checkCounter = 0

        while (i < n - 6) {
            if ((++checkCounter and 0x3FFF) == 0 && System.nanoTime() > deadline) return

            if (data[i] == 'o'.code.toByte() &&
                data[i + 1] == 'b'.code.toByte() &&
                data[i + 2] == 'j'.code.toByte() &&
                i > 0 && isWs(data[i - 1]) &&
                (i + 3 >= n || isDelimOrWs(data[i + 3]))
            ) {
                val objNum = parsePrecedingObjNumber(data, i - 1)
                if (objNum != null) {
                    val bodyStart = i + 3
                    val limit = (bodyStart + MAX_DICT_BYTES).coerceAtMost(n)
                    val streamIdx = indexOfBytes(data, STREAM_BYTES, bodyStart, limit)
                    val endObjIdx = indexOfBytes(data, ENDOBJ_BYTES, bodyStart, limit)

                    if (streamIdx >= 0 && (endObjIdx < 0 || streamIdx < endObjIdx)) {
                        val dict = String(data, bodyStart, streamIdx - bodyStart, latin1)
                        objects[objNum] = dict
                        var dataStart = streamIdx + STREAM_BYTES.size
                        if (dataStart < n && data[dataStart] == '\r'.code.toByte()) dataStart++
                        if (dataStart < n && data[dataStart] == '\n'.code.toByte()) dataStart++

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
                            val ref = StreamRef(dict, dataStart, endStreamIdx)
                            streams[objNum] = ref
                            if (dict.contains("/ObjStm")) objStreams.add(ref)
                            i = endStreamIdx + ENDSTREAM_BYTES.size
                            continue
                        }
                    } else if (endObjIdx >= 0) {
                        objects[objNum] = String(data, bodyStart, endObjIdx - bodyStart, latin1)
                        i = endObjIdx + ENDOBJ_BYTES.size
                        continue
                    } else {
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

    private fun unpackObjectStream(
        pdfBytes: ByteArray,
        stm: StreamRef,
        out: MutableMap<Int, String>
    ): Int {
        val firstOffset = Regex("""/First\s+(\d+)""").find(stm.dict)?.groupValues?.get(1)?.toIntOrNull() ?: return 0
        val count = Regex("""/N\s+(\d+)""").find(stm.dict)?.groupValues?.get(1)?.toIntOrNull() ?: return 0
        if (stm.dataEnd <= stm.dataStart || stm.dataEnd - stm.dataStart > MAX_OBJSTM_TOTAL_BYTES) return 0
        val raw = pdfBytes.copyOfRange(stm.dataStart, stm.dataEnd)
        val decompressed = if (stm.dict.contains("/FlateDecode")) {
            inflateBytesCapped(raw, 1024 * 1024) ?: return 0
        } else raw
        val text = String(decompressed, latin1)
        if (firstOffset > text.length) return decompressed.size

        val headerNums = Regex("""\d+""").findAll(text.substring(0, firstOffset))
            .mapNotNull { it.value.toIntOrNull() }.toList()
        val pairs = mutableListOf<Pair<Int, Int>>()
        var k = 0
        while (k + 1 < headerNums.size && pairs.size < count) {
            pairs.add(headerNums[k] to headerNums[k + 1])
            k += 2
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
        inheritedRes: String?,
        objects: Map<Int, String>,
        out: MutableList<Pair<Int, String?>>,
        visited: MutableSet<Int>
    ) {
        if (!visited.add(nodeObjNum)) return
        val body = objects[nodeObjNum] ?: return
        val localRes = resolveDictForKey(body, "/Resources", objects) ?: inheritedRes
        val kidsMatch = Regex("""/Kids\s*\[([^\]]*)\]""").find(body)
        if (kidsMatch != null) {
            for (r in refRegex.findAll(kidsMatch.groupValues[1])) {
                val childNum = r.groupValues[1].toIntOrNull() ?: continue
                collectLeafPages(childNum, localRes, objects, out, visited)
            }
        } else if (Regex("""/Type\s*/Page\b""").containsMatchIn(body)) {
            out.add(nodeObjNum to localRes)
        }
    }

    private fun hasEncryptEntry(pdfBytes: ByteArray): Boolean {
        val tailStart = (pdfBytes.size - 8192).coerceAtLeast(0)
        val tail = String(pdfBytes, tailStart, pdfBytes.size - tailStart, latin1)
        return Regex("""/Encrypt\s+\d+\s+\d+\s+R""").containsMatchIn(tail)
    }

    private fun findRootInTail(pdfBytes: ByteArray): Int? {
        val tailStart = (pdfBytes.size - 8192).coerceAtLeast(0)
        val tail = String(pdfBytes, tailStart, pdfBytes.size - tailStart, latin1)
        val matches = Regex("""/Root\s+(\d+)\s+\d+\s+R""").findAll(tail).toList()
        return matches.lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun findCatalogInMap(objects: Map<Int, String>): Int? =
        objects.entries.firstOrNull { (_, body) -> Regex("""/Type\s*/Catalog\b""").containsMatchIn(body) }?.key

    private fun findRefAfterKey(dict: String, key: String): Int? {
        val idx = dict.indexOf(key)
        if (idx < 0) return null
        val tail = dict.substring(idx + key.length).trimStart()
        return Regex("""^(\d+)\s+\d+\s+R""").find(tail)?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun extractBalancedDict(s: String): String {
        if (!s.startsWith("<<")) return ""
        var depth = 0
        var i = 0
        while (i < s.length - 1) {
            if (s[i] == '<' && s[i + 1] == '<') { depth++; i += 2 }
            else if (s[i] == '>' && s[i + 1] == '>') {
                depth--; i += 2
                if (depth == 0) return s.substring(0, i)
            } else i++
        }
        return s
    }

    private fun parseDirectLength(dict: String): Int? {
        val m = Regex("""/Length\s+(\d+)(?!\s+\d+\s+R)""").find(dict) ?: return null
        return m.groupValues[1].toIntOrNull()
    }

    private fun parsePrecedingObjNumber(data: ByteArray, wsEnd: Int): Int? {
        var p = wsEnd
        while (p >= 0 && isWs(data[p])) p--
        if (p < 0 || !isDigit(data[p])) return null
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

    private fun inflateBytesCapped(input: ByteArray, maxOutBytes: Int): ByteArray? {
        val trimmed = trimLeadingWs(input)
        return inflateAttempt(trimmed, nowrap = false, maxOutBytes)
            ?: inflateAttempt(trimmed, nowrap = true, maxOutBytes)
    }

    private fun inflateAttempt(input: ByteArray, nowrap: Boolean, maxOutBytes: Int): ByteArray? {
        val inflater = Inflater(nowrap)
        return try {
            inflater.setInput(input)
            val bos = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (!inflater.finished() && bos.size() < maxOutBytes) {
                val n = inflater.inflate(buf)
                if (n > 0) bos.write(buf, 0, n)
                else if (inflater.needsInput() || inflater.needsDictionary()) break
            }
            if (bos.size() > 0) bos.toByteArray() else null
        } catch (_: Throwable) {
            null
        } finally {
            inflater.end()
        }
    }

    private fun trimLeadingWs(bytes: ByteArray): ByteArray {
        var s = 0
        while (s < bytes.size && (bytes[s] == '\r'.code.toByte() || bytes[s] == '\n'.code.toByte())) s++
        return if (s == 0) bytes else bytes.copyOfRange(s, bytes.size)
    }

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray, start: Int, end: Int): Int {
        val limit = (end - needle.size).coerceAtMost(haystack.size - needle.size)
        if (start > limit) return -1
        val first = needle[0]
        var i = start
        while (i <= limit) {
            if (haystack[i] == first) {
                var ok = true
                for (j in 1 until needle.size) {
                    if (haystack[i + j] != needle[j]) { ok = false; break }
                }
                if (ok) return i
            }
            i++
        }
        return -1
    }

    private fun isWs(b: Byte): Boolean =
        b == ' '.code.toByte() || b == '\n'.code.toByte() || b == '\r'.code.toByte() ||
            b == '\t'.code.toByte() || b == 0.toByte() || b == 12.toByte()

    private fun isDigit(b: Byte): Boolean = b in '0'.code.toByte()..'9'.code.toByte()

    private fun isDelimOrWs(b: Byte): Boolean {
        if (isWs(b)) return true
        return when (b.toInt().toChar()) {
            '(', ')', '<', '>', '[', ']', '{', '}', '/', '%' -> true
            else -> false
        }
    }
}
