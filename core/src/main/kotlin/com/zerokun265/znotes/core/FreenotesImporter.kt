package com.zerokun265.znotes.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import java.io.ByteArrayInputStream
import java.util.UUID
import java.util.zip.ZipInputStream

/** Result of inspecting a FreeNotes export/backup file (`.freenotes`, `.fnb`, `.fn`, `.zip`, `.svg`, `.json`, `.pdf`). */
data class FreenotesImportResult(
    val doc: NotebookDoc? = null,
    val embeddedPdfBytes: ByteArray? = null,
    val overlayPages: List<Page> = emptyList()
)

/**
 * Pure-Kotlin importer for FreeNotes exports & archives (`.freenotes`, `.fn`,
 * `.fnb`, multi-page SVG zips, JSON stroke bundles, embedded PDFs, or page images).
 */
object FreenotesImporter {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun importBytes(bytes: ByteArray): FreenotesImportResult {
        if (bytes.isEmpty()) throw IllegalArgumentException("Empty file")

        // 1. Standalone PDF
        if (bytes.size >= 4 && bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte() && bytes[2] == 'D'.code.toByte() && bytes[3] == 'F'.code.toByte()) {
            return FreenotesImportResult(embeddedPdfBytes = bytes)
        }

        // 2. Standalone SVG
        val headText = String(bytes, 0, minOf(bytes.size, 256), Charsets.UTF_8).trimStart()
        if (headText.startsWith("<svg", ignoreCase = true) || headText.startsWith("<?xml", ignoreCase = true)) {
            return FreenotesImportResult(doc = SvgImporter.importSvg(bytes.toString(Charsets.UTF_8)))
        }

        // 3. Standalone JSON note
        if (headText.startsWith("{") || headText.startsWith("[")) {
            val pages = parseFlexibleJsonPages(bytes.toString(Charsets.UTF_8))
            if (pages.isNotEmpty()) {
                return FreenotesImportResult(doc = NotebookDoc(kind = NoteKind.NOTEBOOK, pages = pages))
            }
        }

        // 4. ZIP-based FreeNotes archive (.freenotes / .fn / .fnb / .zip / .onote)
        if (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            return importZipArchive(bytes)
        }

        throw IllegalArgumentException("Unsupported FreeNotes file format. Export from FreeNotes as .freenotes, SVG, PDF, or ZIP.")
    }

    private fun importZipArchive(bytes: ByteArray): FreenotesImportResult {
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (!e.isDirectory) {
                    entries[e.name.replace('\\', '/')] = z.readBytes()
                }
                z.closeEntry()
            }
        }

        // Native .onote archive check
        entries["manifest.json"]?.toString(Charsets.UTF_8)?.let { m ->
            if (m.contains("\"format\":\"onote\"") || m.contains("\"format\": \"onote\"")) {
                return FreenotesImportResult(doc = NoteCodec.readDoc(ByteArrayInputStream(bytes)))
            }
        }

        // Priority A: Embedded SVG pages (multi-page FreeNotes SVG export zip)
        val svgKeys = entries.keys.filter { it.lowercase().endsWith(".svg") }.sortedWith(::naturalCompare)
        if (svgKeys.isNotEmpty()) {
            val pages = mutableListOf<Page>()
            val assets = LinkedHashMap<String, ByteArray>()
            svgKeys.forEachIndexed { idx, key ->
                val svgStr = entries[key]!!.toString(Charsets.UTF_8)
                val (p, pAssets) = SvgImporter.parsePage(svgStr, "assets/fn_p${idx + 1}")
                pages.add(p)
                assets.putAll(pAssets)
            }
            return FreenotesImportResult(
                doc = NotebookDoc(kind = NoteKind.NOTEBOOK, defaultTemplate = pages.first().templateSpec(), pages = pages, assets = assets)
            )
        }

        // Priority B: Parse any JSON vector pages + optional embedded PDF background
        val jsonKeys = entries.keys.filter { it.lowercase().endsWith(".json") }.sortedWith(::naturalCompare)
        val parsedPages = mutableListOf<Page>()
        for (k in jsonKeys) {
            val text = entries[k]!!.toString(Charsets.UTF_8)
            parsedPages.addAll(parseFlexibleJsonPages(text))
        }

        val pdfKey = entries.keys.firstOrNull { it.lowercase().endsWith(".pdf") }
        if (pdfKey != null) {
            return FreenotesImportResult(
                embeddedPdfBytes = entries[pdfKey],
                overlayPages = parsedPages
            )
        }

        if (parsedPages.isNotEmpty()) {
            val assets = LinkedHashMap<String, ByteArray>()
            entries.forEach { (k, v) ->
                val low = k.lowercase()
                if (low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg")) {
                    assets["assets/${k.substringAfterLast('/')}"] = v
                }
            }
            return FreenotesImportResult(
                doc = NotebookDoc(kind = NoteKind.NOTEBOOK, pages = parsedPages, assets = assets)
            )
        }

        // Priority C: Ordered page images inside archive (PNG/JPG/WEBP)
        val imgKeys = entries.keys.filter {
            val low = it.lowercase()
            (low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".webp")) &&
                !low.contains("thumb") && !low.contains("preview")
        }.sortedWith(::naturalCompare)
        if (imgKeys.isNotEmpty()) {
            val pages = mutableListOf<Page>()
            val assets = LinkedHashMap<String, ByteArray>()
            imgKeys.forEachIndexed { idx, key ->
                val assetPath = "assets/fn_img_${idx + 1}.png"
                assets[assetPath] = entries[key]!!
                pages.add(Page(backgroundAsset = assetPath))
            }
            return FreenotesImportResult(doc = NotebookDoc(kind = NoteKind.NOTEBOOK, pages = pages, assets = assets))
        }

        throw IllegalArgumentException("No readable FreeNotes pages, SVGs, PDFs, or strokes found in archive.")
    }

    /** Flexibly parses JSON page/stroke structures from FreeNotes-style note payloads. */
    private fun parseFlexibleJsonPages(raw: String): List<Page> {
        val root = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return emptyList()
        val pages = mutableListOf<Page>()

        fun extractPage(obj: JsonObject): Page? {
            val strokeArr = (obj["strokes"] ?: obj["paths"] ?: obj["lines"] ?: obj["ink"]) as? JsonArray
            val objArr = (obj["objects"] ?: obj["texts"] ?: obj["items"]) as? JsonArray
            if (strokeArr == null && objArr == null) return null

            val w = (obj["width"] as? JsonPrimitive)?.floatOrNull ?: Page.WIDTH
            val h = (obj["height"] as? JsonPrimitive)?.floatOrNull ?: Page.HEIGHT
            val strokes = strokeArr?.mapNotNull { parseJsonStroke(it as? JsonObject) }.orEmpty()
            val objects = objArr?.mapNotNull { parseJsonObject(it as? JsonObject) }.orEmpty()
            if (strokes.isEmpty() && objects.isEmpty()) return null
            return Page(strokes = strokes, width = w.coerceAtLeast(100f), height = h.coerceAtLeast(100f), objects = objects)
        }

        when (root) {
            is JsonObject -> {
                val pagesArr = (root["pages"] ?: root["pageList"] ?: root["sheets"]) as? JsonArray
                if (pagesArr != null) {
                    pagesArr.forEach { el -> (el as? JsonObject)?.let(::extractPage)?.let(pages::add) }
                } else {
                    extractPage(root)?.let(pages::add)
                }
            }
            is JsonArray -> {
                root.forEach { el -> (el as? JsonObject)?.let(::extractPage)?.let(pages::add) }
            }
            else -> Unit
        }
        return pages
    }

    private fun parseJsonStroke(obj: JsonObject?): Stroke? {
        if (obj == null) return null
        val ptsArr = (obj["points"] ?: obj["pts"] ?: obj["vertices"]) as? JsonArray ?: return null
        val pts = ptsArr.mapNotNull { el ->
            when (el) {
                is JsonArray -> {
                    val x = (el.getOrNull(0) as? JsonPrimitive)?.floatOrNull ?: return@mapNotNull null
                    val y = (el.getOrNull(1) as? JsonPrimitive)?.floatOrNull ?: return@mapNotNull null
                    val p = (el.getOrNull(2) as? JsonPrimitive)?.floatOrNull ?: 1f
                    Point(x, y, p.coerceIn(0.1f, 1f))
                }
                is JsonObject -> {
                    val x = (el["x"] as? JsonPrimitive)?.floatOrNull ?: return@mapNotNull null
                    val y = (el["y"] as? JsonPrimitive)?.floatOrNull ?: return@mapNotNull null
                    val p = ((el["p"] ?: el["pressure"]) as? JsonPrimitive)?.floatOrNull ?: 1f
                    Point(x, y, p.coerceIn(0.1f, 1f))
                }
                else -> null
            }
        }
        if (pts.isEmpty()) return null
        val width = ((obj["width"] ?: obj["strokeWidth"] ?: obj["lineWidth"]) as? JsonPrimitive)?.floatOrNull ?: 4f
        val color = parseJsonColor(obj["color"] ?: obj["strokeColor"]) ?: 0xFF111827.toInt()
        val rawTool = ((obj["tool"] ?: obj["penType"] ?: obj["brushType"] ?: obj["type"]) as? JsonPrimitive)?.contentOrNull?.lowercase().orEmpty()
        val tool = when {
            rawTool.contains("high") || rawTool.contains("marker") -> Tool.HIGHLIGHTER
            rawTool.contains("pencil") -> Tool.PENCIL
            rawTool.contains("ball") -> Tool.BALLPOINT
            rawTool.contains("tape") -> Tool.TAPE
            rawTool.contains("eras") || rawTool.contains("mask") -> Tool.ERASER
            else -> Tool.PEN
        }
        val opacity = ((obj["opacity"] ?: obj["alpha"]) as? JsonPrimitive)?.floatOrNull ?: if (tool == Tool.HIGHLIGHTER) 0.45f else 1f
        return Stroke(pts, color, width.coerceIn(1f, 96f), tool, opacity = opacity.coerceIn(0.08f, 1f))
    }

    private fun parseJsonObject(obj: JsonObject?): PageObject? {
        if (obj == null) return null
        val text = (obj["text"] ?: obj["content"])?.let { (it as? JsonPrimitive)?.contentOrNull } ?: return null
        if (text.isBlank()) return null
        val x = (obj["x"] as? JsonPrimitive)?.floatOrNull ?: 80f
        val y = (obj["y"] as? JsonPrimitive)?.floatOrNull ?: 80f
        val w = (obj["width"] as? JsonPrimitive)?.floatOrNull ?: 320f
        val h = (obj["height"] as? JsonPrimitive)?.floatOrNull ?: 100f
        val color = parseJsonColor(obj["color"]) ?: 0xFF111827.toInt()
        val size = (obj["fontSize"] as? JsonPrimitive)?.floatOrNull ?: 28f
        return PageObject(UUID.randomUUID().toString(), PageItemKind.TEXT, x, y, w, h, text = text, color = color, fontSize = size)
    }

    private fun parseJsonColor(el: JsonElement?): Int? {
        val prim = el as? JsonPrimitive ?: return null
        prim.intOrNull?.let { return it }
        val s = prim.contentOrNull?.trim().orEmpty()
        if (s.startsWith("#")) return runCatching { ColorHex.parse(s) }.getOrNull()
        return null
    }

    /** Transitive chunk-by-chunk alphanumeric natural sort (satisfies TimSort strict weak ordering). */
    private fun naturalCompare(a: String, b: String): Int {
        var i = 0; var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]; val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                val startA = i; while (i < a.length && a[i].isDigit()) i++
                val startB = j; while (j < b.length && b[j].isDigit()) j++
                val sa = a.substring(startA, i).trimStart('0')
                val sb = b.substring(startB, j).trimStart('0')
                val cmp = if (sa.length != sb.length) sa.length.compareTo(sb.length) else sa.compareTo(sb)
                if (cmp != 0) return cmp
            } else {
                val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (cmp != 0) return cmp
                i++; j++
            }
        }
        return a.length.compareTo(b.length)
    }
}
