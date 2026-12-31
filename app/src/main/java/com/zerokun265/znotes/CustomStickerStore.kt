package com.zerokun265.znotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Base64
import android.util.LruCache
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import com.zerokun265.znotes.core.HighlighterBlendMode
import com.zerokun265.znotes.core.LassoSelector
import com.zerokun265.znotes.core.NoteCodec
import com.zerokun265.znotes.core.NoteKind
import com.zerokun265.znotes.core.NotebookDoc
import com.zerokun265.znotes.core.Page
import com.zerokun265.znotes.core.PageObject
import com.zerokun265.znotes.core.StickerLibraryManifest
import com.zerokun265.znotes.core.StickerManifestCodec
import com.zerokun265.znotes.core.StickerSection
import com.zerokun265.znotes.core.Stroke
import com.zerokun265.znotes.core.SvgImporter
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

enum class CustomStickerKind { IMAGE, VECTOR_SNIPPET }

data class CustomSticker(
    val id: String,
    val label: String,
    val file: File,
    val kind: CustomStickerKind = CustomStickerKind.IMAGE,
    val sectionId: String = "",
    val snippetFile: File? = null
)

/**
 * Local persistent library (`filesDir/stickers/`) supporting:
 * - User-created sticker sections/tabs (`sections.json`)
 * - Imported SVG / PNG / JPG / WebP stickers (normalized transparent PNGs)
 * - True copy-paste **Vector Snippet** stickers (`.zstk` `.onote`-format archives storing
 *   lossless strokes, objects, and assets alongside a preview PNG thumbnail for the grid)
 */
object CustomStickerStore {

    private const val MANIFEST_FILE = "sections.json"
    private const val DEFAULT_SECTION_ID = "default_custom"
    private val thumbCache = object : LruCache<String, Bitmap>(96) {}

    private fun dir(context: Context): File = File(context.filesDir, "stickers").apply { mkdirs() }
    private fun manifestFile(context: Context): File = File(dir(context), MANIFEST_FILE)

    @Synchronized
    fun loadManifest(context: Context): StickerLibraryManifest {
        val f = manifestFile(context)
        val raw = if (f.isFile) runCatching { StickerManifestCodec.decode(f.readText(Charsets.UTF_8)) }.getOrDefault(StickerLibraryManifest()) else StickerLibraryManifest()
        // If legacy sticker files exist on disk without any section defined, create a default section automatically
        val hasFiles = dir(context).listFiles { file ->
            file.isFile && (file.name.endsWith(".png", ignoreCase = true) || file.name.endsWith(".zstk", ignoreCase = true))
        }?.isNotEmpty() == true
        if (hasFiles && raw.sections.isEmpty()) {
            val migrated = raw.copy(
                sections = listOf(StickerSection(DEFAULT_SECTION_ID, context.getString(R.string.stickers_default_section)))
            )
            saveManifest(context, migrated)
            return migrated
        }
        return raw
    }

    @Synchronized
    private fun saveManifest(context: Context, manifest: StickerLibraryManifest) {
        val f = manifestFile(context)
        val tmp = File(f.parentFile, "$MANIFEST_FILE.tmp")
        tmp.writeText(StickerManifestCodec.encode(manifest), Charsets.UTF_8)
        if (!tmp.renameTo(f)) {
            f.writeText(StickerManifestCodec.encode(manifest), Charsets.UTF_8)
            tmp.delete()
        }
    }

    fun listSections(context: Context): List<StickerSection> = loadManifest(context).sections

    @Synchronized
    fun ensureDefaultSection(context: Context): StickerSection {
        val m = loadManifest(context)
        m.sections.firstOrNull()?.let { return it }
        return createSection(context, context.getString(R.string.stickers_default_section))
    }

    @Synchronized
    fun createSection(context: Context, name: String): StickerSection {
        val clean = name.trim().take(28).ifEmpty { context.getString(R.string.stickers_default_section) }
        val m = loadManifest(context)
        val sec = StickerSection(id = "sec_${UUID.randomUUID().toString().take(8)}", name = clean)
        saveManifest(context, m.copy(sections = m.sections + sec))
        return sec
    }

    @Synchronized
    fun renameSection(context: Context, sectionId: String, newName: String) {
        val clean = newName.trim().take(28)
        if (clean.isEmpty()) return
        val m = loadManifest(context)
        saveManifest(context, m.copy(sections = m.sections.map { if (it.id == sectionId) it.copy(name = clean) else it }))
    }

    @Synchronized
    fun deleteSection(context: Context, sectionId: String) {
        val m = loadManifest(context)
        val remaining = m.sections.filterNot { it.id == sectionId }
        val fallbackId = remaining.firstOrNull()?.id
        val nextMap = LinkedHashMap<String, String>()
        for ((itemId, secId) in m.itemSections) {
            if (secId == sectionId) {
                if (fallbackId != null) nextMap[itemId] = fallbackId
            } else {
                nextMap[itemId] = secId
            }
        }
        if (fallbackId == null) {
            // Delete orphaned stickers if this was the very last section
            list(context).filter { it.sectionId == sectionId }.forEach { delete(context, it) }
        }
        saveManifest(context, m.copy(sections = remaining, itemSections = nextMap))
    }

    @Synchronized
    private fun assignItemSection(context: Context, itemId: String, sectionId: String) {
        val m = loadManifest(context)
        val nextMap = m.itemSections.toMutableMap()
        nextMap[itemId] = sectionId
        saveManifest(context, m.copy(itemSections = nextMap))
    }

    fun list(context: Context): List<CustomSticker> {
        val root = dir(context)
        val manifest = loadManifest(context)
        val fallbackSecId = manifest.sections.firstOrNull()?.id.orEmpty()
        val files = root.listFiles { f -> f.isFile && f.name.endsWith(".png", ignoreCase = true) }
            ?: return emptyList()
        return files.sortedByDescending { it.lastModified() }.map { pngFile ->
            val base = pngFile.nameWithoutExtension
            val label = base.substringAfter("__", base).replace('_', ' ').ifBlank { "Sticker" }
            val snippet = File(root, "$base.zstk").takeIf { it.isFile }
            val kind = if (snippet != null) CustomStickerKind.VECTOR_SNIPPET else CustomStickerKind.IMAGE
            val secId = manifest.itemSections[base]?.takeIf { sid -> manifest.sections.any { it.id == sid } } ?: fallbackSecId
            CustomSticker(
                id = base,
                label = label,
                file = pngFile,
                kind = kind,
                sectionId = secId,
                snippetFile = snippet
            )
        }
    }

    fun listInSection(context: Context, sectionId: String): List<CustomSticker> =
        list(context).filter { it.sectionId == sectionId }

    fun loadBitmap(sticker: CustomSticker): Bitmap? {
        thumbCache.get(sticker.id)?.takeIf { !it.isRecycled }?.let { return it }
        val bmp = BitmapFactory.decodeFile(sticker.file.absolutePath) ?: return null
        thumbCache.put(sticker.id, bmp)
        return bmp
    }

    fun readPngBytes(sticker: CustomSticker): ByteArray? =
        runCatching { sticker.file.readBytes() }.getOrNull()

    fun loadVectorSnippet(sticker: CustomSticker): NotebookDoc? {
        val f = sticker.snippetFile ?: return null
        if (!f.isFile) return null
        return runCatching { f.inputStream().use { NoteCodec.readDoc(it) } }.getOrNull()
    }

    fun delete(context: Context, sticker: CustomSticker): Boolean {
        thumbCache.remove(sticker.id)
        sticker.snippetFile?.delete()
        val ok = sticker.file.delete()
        synchronized(this) {
            val m = loadManifest(context)
            if (sticker.id in m.itemSections) {
                saveManifest(context, m.copy(itemSections = m.itemSections - sticker.id))
            }
        }
        return ok
    }

    /**
     * Saves a lasso or object selection as a lossless copy-paste **Vector Snippet** sticker
     * (`.zstk` + preview `.png`) inside [sectionId]. Never rasterizes strokes or objects!
     */
    fun saveSelectionSnippet(
        context: Context,
        label: String,
        sectionId: String,
        strokes: List<Stroke>,
        objects: List<PageObject>,
        sourceAssets: Map<String, ByteArray>
    ): CustomSticker? {
        if (strokes.isEmpty() && objects.isEmpty()) return null
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        strokes.forEach { s ->
            val pad = s.width * 0.6f + 4f
            s.points.forEach { p ->
                minX = minOf(minX, p.x - pad); minY = minOf(minY, p.y - pad)
                maxX = maxOf(maxX, p.x + pad); maxY = maxOf(maxY, p.y + pad)
            }
        }
        objects.forEach { o ->
            minX = minOf(minX, o.x); minY = minOf(minY, o.y)
            maxX = maxOf(maxX, o.x + o.effectiveWidth()); maxY = maxOf(maxY, o.y + o.effectiveHeight())
        }
        if (minX == Float.MAX_VALUE) return null

        val pad = 12f
        val dx = pad - minX
        val dy = pad - minY
        val w = (maxX - minX + pad * 2f).coerceAtLeast(32f)
        val h = (maxY - minY + pad * 2f).coerceAtLeast(32f)

        val normStrokes = strokes.map { LassoSelector.translateStroke(it, dx, dy).copy(layerId = com.zerokun265.znotes.core.DEFAULT_LAYER_ID) }
        val normObjects = objects.map { LassoSelector.translateObject(it, dx, dy).copy(layerId = com.zerokun265.znotes.core.DEFAULT_LAYER_ID) }
        val usedAssets = LinkedHashMap<String, ByteArray>()
        normObjects.forEach { o ->
            val ap = o.assetPath
            if (ap != null && ap in sourceAssets) usedAssets[ap] = sourceAssets[ap]!!
        }

        val snippetPage = Page(
            strokes = normStrokes,
            objects = normObjects,
            width = w,
            height = h,
            paperColor = Color.TRANSPARENT
        )
        val snippetDoc = NotebookDoc(
            kind = NoteKind.NOTEBOOK,
            pages = listOf(snippetPage),
            assets = usedAssets
        )

        val safeLabel = label.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().take(28).ifEmpty { "Sticker" }
        val id = "vec_${UUID.randomUUID().toString().take(8)}__${safeLabel.replace(' ', '_')}"
        val root = dir(context)
        val zstkFile = File(root, "$id.zstk")
        val tmpZstk = File(root, "$id.zstk.tmp")
        return try {
            val zBuf = ByteArrayOutputStream()
            NoteCodec.writeDoc(snippetDoc, zBuf)
            tmpZstk.writeBytes(zBuf.toByteArray())
            if (!tmpZstk.renameTo(zstkFile)) {
                zstkFile.writeBytes(zBuf.toByteArray())
                tmpZstk.delete()
            }

            // Render crisp transparent preview thumbnail ONLY for the picker grid
            val previewBmp = renderSnippetPreview(snippetPage, usedAssets, maxDim = 256)
            val pngFile = File(root, "$id.png")
            val tmpPng = File(root, "$id.png.tmp")
            val pBuf = ByteArrayOutputStream()
            previewBmp.compress(Bitmap.CompressFormat.PNG, 100, pBuf)
            tmpPng.writeBytes(pBuf.toByteArray())
            if (!tmpPng.renameTo(pngFile)) {
                pngFile.writeBytes(pBuf.toByteArray())
                tmpPng.delete()
            }
            thumbCache.put(id, previewBmp)
            val targetSec = sectionId.ifBlank { ensureDefaultSection(context).id }
            assignItemSection(context, id, targetSec)
            CustomSticker(
                id = id,
                label = safeLabel,
                file = pngFile,
                kind = CustomStickerKind.VECTOR_SNIPPET,
                sectionId = targetSec,
                snippetFile = zstkFile
            )
        } catch (_: Exception) {
            tmpZstk.delete()
            null
        }
    }

    private fun renderSnippetPreview(page: Page, assets: Map<String, ByteArray>, maxDim: Int): Bitmap {
        val scale = maxDim.toFloat() / maxOf(page.width, page.height).coerceAtLeast(1f)
        val outW = (page.width * scale).toInt().coerceIn(48, maxDim)
        val outH = (page.height * scale).toInt().coerceIn(48, maxDim)
        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(scale, scale)
        val decoded = assets.mapValues { (_, bytes) -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
        PageRenderer.drawPage(
            canvas = c,
            page = page,
            bgBitmap = null,
            assetLookup = { decoded[it] },
            strokePaint = Paint(Paint.ANTI_ALIAS_FLAG),
            patternPaint = Paint(Paint.ANTI_ALIAS_FLAG),
            bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
            scaleHint = scale,
            smartDarkInversion = false,
            allTapeRevealed = false,
            highlighterBlendMode = HighlighterBlendMode.NORMAL,
            hideBackgroundPattern = true
        )
        decoded.values.forEach { it?.recycle() }
        return bmp
    }

    /**
     * Imports a user-chosen PNG/JPG/WebP or SVG from [uri] into `filesDir/stickers/`
     * inside [sectionId] (or default section if blank).
     */
    fun importFromUri(
        context: Context,
        uri: Uri,
        sectionId: String? = null,
        onDone: (CustomSticker?) -> Unit
    ) {
        val main = Handler(Looper.getMainLooper())
        val appCtx = context.applicationContext
        val rawName = queryDisplayName(appCtx, uri)
        val mime = appCtx.contentResolver.getType(uri).orEmpty().lowercase()

        Thread {
            val bytes = runCatching {
                appCtx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
            if (bytes == null || bytes.isEmpty()) {
                main.post { onDone(null) }
                return@Thread
            }

            val head = String(bytes, 0, minOf(bytes.size, 512), Charsets.UTF_8).trimStart()
            val isSvg = mime.contains("svg") ||
                rawName.endsWith(".svg", ignoreCase = true) ||
                head.contains("<svg", ignoreCase = true)

            val safeLabel = rawName
                .substringBeforeLast('.')
                .replace(Regex("[^A-Za-z0-9 _-]"), "")
                .trim()
                .take(28)
                .ifEmpty { "Sticker" }

            val resolvedSecId = sectionId?.takeIf { it.isNotBlank() } ?: ensureDefaultSection(appCtx).id

            if (isSvg) {
                val svgText = String(bytes, Charsets.UTF_8)
                main.post {
                    renderSvgToBitmap(context, svgText, maxDim = 512) { rendered ->
                        Thread {
                            val bmp = rendered ?: fallbackRenderSvg(svgText, 512)
                            val saved = bmp?.let { saveStickerBitmap(appCtx, safeLabel, resolvedSecId, it) }
                            main.post { onDone(saved) }
                        }.start()
                    }
                }
            } else {
                val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                val scaled = decoded?.let { scaleDown(it, 512) }
                if (decoded != null && scaled !== decoded) decoded.recycle()
                val saved = scaled?.let { saveStickerBitmap(appCtx, safeLabel, resolvedSecId, it) }
                main.post { onDone(saved) }
            }
        }.start()
    }

    private fun saveStickerBitmap(context: Context, label: String, sectionId: String, bmp: Bitmap): CustomSticker? {
        val id = "stk_${UUID.randomUUID().toString().take(8)}__${label.replace(' ', '_')}"
        val outFile = File(dir(context), "$id.png")
        val tmp = File(dir(context), "$id.tmp")
        return try {
            val baos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
            tmp.writeBytes(baos.toByteArray())
            if (outFile.exists()) outFile.delete()
            if (!tmp.renameTo(outFile)) tmp.copyTo(outFile, overwrite = true).also { tmp.delete() }
            thumbCache.put(id, bmp)
            assignItemSection(context, id, sectionId)
            CustomSticker(id = id, label = label, file = outFile, kind = CustomStickerKind.IMAGE, sectionId = sectionId)
        } catch (_: Exception) {
            tmp.delete()
            null
        }
    }

    private fun scaleDown(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width.coerceAtLeast(1)
        val h = src.height.coerceAtLeast(1)
        if (w <= maxDim && h <= maxDim) return src
        val ratio = maxDim.toFloat() / maxOf(w, h)
        return Bitmap.createScaledBitmap(
            src,
            (w * ratio).toInt().coerceAtLeast(1),
            (h * ratio).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun renderSvgToBitmap(
        context: Context,
        svgText: String,
        maxDim: Int,
        onComplete: (Bitmap?) -> Unit
    ) {
        val main = Handler(Looper.getMainLooper())
        var finished = false
        fun finish(bmp: Bitmap?, wv: WebView?) {
            if (finished) return
            finished = true
            runCatching { wv?.destroy() }
            onComplete(bmp)
        }

        val wv = try {
            WebView(context)
        } catch (_: Throwable) {
            onComplete(null)
            return
        }

        try {
            val (svgW, svgH) = parseSvgAspect(svgText)
            val scale = maxDim.toFloat() / maxOf(svgW, svgH).coerceAtLeast(1f)
            val outW = (svgW * scale).toInt().coerceIn(64, maxDim)
            val outH = (svgH * scale).toInt().coerceIn(64, maxDim)

            wv.setBackgroundColor(Color.TRANSPARENT)
            wv.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            wv.settings.apply {
                javaScriptEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                loadWithOverviewMode = true
                useWideViewPort = true
            }
            wv.measure(
                View.MeasureSpec.makeMeasureSpec(outW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(outH, View.MeasureSpec.EXACTLY)
            )
            wv.layout(0, 0, outW, outH)

            val b64 = Base64.encodeToString(svgText.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val html = """<!doctype html><html><head><style>
                html,body{margin:0;padding:0;width:100%;height:100%;background:transparent;overflow:hidden;display:flex;align-items:center;justify-content:center;}
                img{max-width:100%;max-height:100%;width:100%;height:100%;object-fit:contain;display:block;}
                </style></head><body><img src="data:image/svg+xml;base64,$b64"/></body></html>"""

            fun capture() {
                if (finished) return
                val bmp = runCatching {
                    val b = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                    val c = Canvas(b)
                    wv.draw(c)
                    if (hasVisiblePixels(b)) b else { b.recycle(); null }
                }.getOrNull()
                finish(bmp, wv)
            }

            wv.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    main.postDelayed({ capture() }, 180L)
                }
            }
            main.postDelayed({ capture() }, 1400L)
            wv.loadDataWithBaseURL("about:blank", html, "text/html", "UTF-8", null)
        } catch (_: Throwable) {
            finish(null, wv)
        }
    }

    private fun fallbackRenderSvg(svgText: String, maxDim: Int): Bitmap? = runCatching {
        val (page, assets) = SvgImporter.parsePage(svgText)
        val pw = page.width.coerceAtLeast(1f)
        val ph = page.height.coerceAtLeast(1f)
        val s = maxDim.toFloat() / maxOf(pw, ph)
        val outW = (pw * s).toInt().coerceIn(64, maxDim)
        val outH = (ph * s).toInt().coerceIn(64, maxDim)
        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(outW / pw, outH / ph)
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val assetBmps = assets.mapValues { (_, bytes) -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
        PageRenderer.drawLayerStrokes(
            canvas = c,
            strokes = page.strokes,
            liveMask = null,
            strokePaint = strokePaint,
            smartDarkInversion = false,
            allTapeRevealed = false,
            highlighterBlendMode = HighlighterBlendMode.NORMAL
        )
        page.objects.forEach { obj ->
            PageRenderer.drawObject(c, obj, { assetBmps[it] }, strokePaint, bitmapPaint)
        }
        assetBmps.values.forEach { it?.recycle() }
        bmp
    }.getOrNull()

    private fun hasVisiblePixels(bmp: Bitmap): Boolean {
        val stepX = (bmp.width / 16).coerceAtLeast(1)
        val stepY = (bmp.height / 16).coerceAtLeast(1)
        var y = 0
        while (y < bmp.height) {
            var x = 0
            while (x < bmp.width) {
                if (Color.alpha(bmp.getPixel(x, y)) > 8) return true
                x += stepX
            }
            y += stepY
        }
        return false
    }

    private fun parseSvgAspect(svgText: String): Pair<Float, Float> {
        val vb = Regex("""viewBox\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(svgText)
        if (vb != null) {
            val parts = vb.groupValues[1].trim().split(Regex("""[\s,]+""")).mapNotNull { it.toFloatOrNull() }
            if (parts.size == 4 && parts[2] > 0f && parts[3] > 0f) return parts[2] to parts[3]
        }
        val wMatch = Regex("""\bwidth\s*=\s*["']([0-9.]+)""", RegexOption.IGNORE_CASE).find(svgText)?.groupValues?.get(1)?.toFloatOrNull()
        val hMatch = Regex("""\bheight\s*=\s*["']([0-9.]+)""", RegexOption.IGNORE_CASE).find(svgText)?.groupValues?.get(1)?.toFloatOrNull()
        if (wMatch != null && hMatch != null && wMatch > 0f && hMatch > 0f) return wMatch to hMatch
        return 512f to 512f
    }

    private fun queryDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) return c.getString(0).orEmpty()
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "sticker"
    }
}
