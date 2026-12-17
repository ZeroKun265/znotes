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
import com.zerokun265.znotes.core.SvgImporter
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

data class CustomSticker(
    val id: String,
    val label: String,
    val file: File
)

/**
 * Local persistent library (`filesDir/stickers/`) for user-imported custom stickers
 * (PNG, JPG, WebP, and SVG). Imported stickers are normalized to crisp transparent
 * PNGs (up to 512px) for fast canvas rendering and embedded into note `assets/` when
 * placed on a page so `.onote`, PDF, PNG, and SVG exports stay 100% self-contained.
 */
object CustomStickerStore {

    private val thumbCache = object : LruCache<String, Bitmap>(64) {}

    private fun dir(context: Context): File = File(context.filesDir, "stickers").apply { mkdirs() }

    fun list(context: Context): List<CustomSticker> {
        val files = dir(context).listFiles { f -> f.isFile && f.name.endsWith(".png", ignoreCase = true) }
            ?: return emptyList()
        return files.sortedByDescending { it.lastModified() }.map { f ->
            val base = f.nameWithoutExtension
            val label = base.substringAfter("__", base).replace('_', ' ').ifBlank { "Sticker" }
            CustomSticker(id = base, label = label, file = f)
        }
    }

    fun loadBitmap(sticker: CustomSticker): Bitmap? {
        thumbCache.get(sticker.id)?.takeIf { !it.isRecycled }?.let { return it }
        val bmp = BitmapFactory.decodeFile(sticker.file.absolutePath) ?: return null
        thumbCache.put(sticker.id, bmp)
        return bmp
    }

    fun readPngBytes(sticker: CustomSticker): ByteArray? =
        runCatching { sticker.file.readBytes() }.getOrNull()

    fun delete(sticker: CustomSticker): Boolean {
        thumbCache.remove(sticker.id)
        return sticker.file.delete()
    }

    /**
     * Imports a user-chosen PNG/JPG/WebP or SVG from [uri] into `filesDir/stickers/`.
     * Invokes [onDone] on the main thread with the newly created [CustomSticker], or `null` on failure.
     */
    fun importFromUri(context: Context, uri: Uri, onDone: (CustomSticker?) -> Unit) {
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

            if (isSvg) {
                val svgText = String(bytes, Charsets.UTF_8)
                main.post {
                    renderSvgToBitmap(context, svgText, maxDim = 512) { rendered ->
                        Thread {
                            val bmp = rendered ?: fallbackRenderSvg(svgText, 512)
                            val saved = bmp?.let { saveStickerBitmap(appCtx, safeLabel, it) }
                            main.post { onDone(saved) }
                        }.start()
                    }
                }
            } else {
                val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                val scaled = decoded?.let { scaleDown(it, 512) }
                if (decoded != null && scaled !== decoded) decoded.recycle()
                val saved = scaled?.let { saveStickerBitmap(appCtx, safeLabel, it) }
                main.post { onDone(saved) }
            }
        }.start()
    }

    private fun saveStickerBitmap(context: Context, label: String, bmp: Bitmap): CustomSticker? {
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
            CustomSticker(id = id, label = label, file = outFile)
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

    /**
     * Renders any W3C SVG cleanly onto a transparent bitmap via an offscreen software-layered
     * [WebView] (handles curves, fills, gradients, transforms, and clip paths natively).
     */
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

    /** Pure-Kotlin fallback SVG rasterizer if WebView capture is unavailable. */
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
            highlighterBlendMode = com.zerokun265.znotes.core.HighlighterBlendMode.NORMAL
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
