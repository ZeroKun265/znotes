package com.zerokun265.znotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.LruCache
import java.io.File
import java.io.FileOutputStream
import java.util.Collections
import java.util.concurrent.Executors

/**
 * Zero-flicker zoom-aware PDF page & thumbnail renderer backed by Android's
 * native vector [PdfRenderer].
 *
 * Key properties:
 * - Uses `RGB_565` bitmaps (half the RAM & 2x faster GPU upload than `ARGB_8888`).
 * - Keeps canvas pages (`pageCache`, 40–96 MB) completely isolated from thumbnails
 *   (`thumbCache`, 12 MB + disk cache) so zooming never evicts thumbnails and
 *   browsing thumbnails never causes canvas pages to blink.
 * - Never downgrades from a sharper cached tier when zooming out, and always
 *   returns the sharpest existing lower tier / thumbnail while upgrading so pages
 *   NEVER blink white during zoom or scroll.
 */
object PdfPageRenderCache {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pageExecutor = Executors.newSingleThreadExecutor()
    private val thumbExecutor = Executors.newSingleThreadExecutor()
    private val inFlight = Collections.synchronizedSet(HashSet<String>())
    private val fileLock = Any()

    private val pageCacheKb: Int = (Runtime.getRuntime().maxMemory() / 1024L / 4L)
        .toInt()
        .coerceIn(40 * 1024, 96 * 1024)

    private val pageCache = object : LruCache<String, Bitmap>(pageCacheKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    private val thumbCache = object : LruCache<String, Bitmap>(12 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    private var openFileKey: String? = null
    private var openPfd: ParcelFileDescriptor? = null
    private var openRenderer: PdfRenderer? = null

    private val TIERS = intArrayOf(900, 1440, 2048)
    private const val THUMB_WIDTH = 240

    private fun bucketWidth(desiredWidthPx: Int): Int = when {
        desiredWidthPx <= 960 -> 900
        desiredWidthPx <= 1560 -> 1440
        else -> 2048
    }

    fun pdfKey(assetPath: String, bytes: ByteArray): String =
        "${assetPath.hashCode()}_${bytes.size}_${bytes.firstOrNull()?.toInt() ?: 0}_${bytes.lastOrNull()?.toInt() ?: 0}"

    /**
     * Returns the sharpest cached bitmap available for `(pdfBytes, pageIndex)`.
     * If a sharper tier is needed, renders it asynchronously and calls [onReady]
     * on the main thread while immediately returning the best available cached
     * preview (so the page NEVER blinks or flickers).
     */
    fun getOrRequestPage(
        context: Context,
        assetPath: String,
        pdfBytes: ByteArray,
        pageIndex: Int,
        desiredWidthPx: Int,
        onReady: () -> Unit
    ): Bitmap? {
        val keyPrefix = pdfKey(assetPath, pdfBytes)
        val targetBucket = bucketWidth(desiredWidthPx)
        val exactKey = "$keyPrefix:$pageIndex:$targetBucket"

        // 1. Exact tier hit
        pageCache.get(exactKey)?.let { if (!it.isRecycled) return it }

        // 2. Higher-res tier already cached -> reuse directly, NO re-render!
        for (i in TIERS.indices.reversed()) {
            val tier = TIERS[i]
            if (tier > targetBucket) {
                pageCache.get("$keyPrefix:$pageIndex:$tier")?.let { if (!it.isRecycled) return it }
            }
        }

        // 3. Find best lower-res fallback (or cached thumbnail) so the page never blinks blank
        var fallback: Bitmap? = null
        for (i in TIERS.indices.reversed()) {
            val tier = TIERS[i]
            if (tier < targetBucket) {
                pageCache.get("$keyPrefix:$pageIndex:$tier")?.let {
                    if (!it.isRecycled) {
                        fallback = it
                        return@let
                    }
                }
                if (fallback != null) break
            }
        }
        if (fallback == null) {
            thumbCache.get("$keyPrefix:$pageIndex")?.let { if (!it.isRecycled) fallback = it }
        }

        // 4. Kick off async render for targetBucket (deduplicated via inFlight)
        if (inFlight.add(exactKey)) {
            val appCtx = context.applicationContext
            pageExecutor.execute {
                try {
                    val bmp = renderSyncInternal(appCtx, keyPrefix, pdfBytes, pageIndex, targetBucket)
                    if (bmp != null) {
                        pageCache.put(exactKey, bmp)
                        mainHandler.post(onReady)
                    }
                } finally {
                    inFlight.remove(exactKey)
                }
            }
        }
        return fallback
    }

    /**
     * Fast, disk-cached thumbnail lookup for [PageManagerSheet]. Never evicts or
     * regenerates when the canvas zoom level changes.
     */
    fun getCachedThumbnail(assetPath: String, pdfBytes: ByteArray, pageIndex: Int): Bitmap? {
        val key = "${pdfKey(assetPath, pdfBytes)}:$pageIndex"
        return thumbCache.get(key)?.takeUnless { it.isRecycled }
    }

    fun requestThumbnail(
        context: Context,
        assetPath: String,
        pdfBytes: ByteArray,
        pageIndex: Int,
        onReady: (Bitmap) -> Unit
    ) {
        val keyPrefix = pdfKey(assetPath, pdfBytes)
        val thumbKey = "$keyPrefix:$pageIndex"
        thumbCache.get(thumbKey)?.let {
            if (!it.isRecycled) {
                onReady(it)
                return
            }
        }
        val appCtx = context.applicationContext
        val flightKey = "thumb:$thumbKey"
        if (!inFlight.add(flightKey)) return
        thumbExecutor.execute {
            try {
                val diskFile = File(File(appCtx.cacheDir, "pdf_thumbs").apply { mkdirs() }, "${keyPrefix}_p$pageIndex.jpg")
                var bmp: Bitmap? = if (diskFile.exists() && diskFile.length() > 0) {
                    BitmapFactory.decodeFile(
                        diskFile.absolutePath,
                        BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                    )
                } else null
                if (bmp == null) {
                    bmp = renderSyncInternal(appCtx, keyPrefix, pdfBytes, pageIndex, THUMB_WIDTH)
                    if (bmp != null) {
                        runCatching {
                            FileOutputStream(diskFile).use { fos ->
                                bmp.compress(Bitmap.CompressFormat.JPEG, 82, fos)
                            }
                        }
                    }
                }
                if (bmp != null) {
                    thumbCache.put(thumbKey, bmp)
                    mainHandler.post { onReady(bmp) }
                }
            } finally {
                inFlight.remove(flightKey)
            }
        }
    }

    /** Synchronously renders a PDF page at [targetWidthPx] (for export and home thumbnails). */
    fun renderSync(
        context: Context,
        assetPath: String,
        pdfBytes: ByteArray,
        pageIndex: Int,
        targetWidthPx: Int
    ): Bitmap? {
        val keyPrefix = pdfKey(assetPath, pdfBytes)
        if (targetWidthPx <= 320) {
            val thumbKey = "$keyPrefix:$pageIndex"
            thumbCache.get(thumbKey)?.let { if (!it.isRecycled) return it }
            return renderSyncInternal(context.applicationContext, keyPrefix, pdfBytes, pageIndex, THUMB_WIDTH)?.also {
                thumbCache.put(thumbKey, it)
            }
        }
        val bucket = bucketWidth(targetWidthPx)
        val cacheKey = "$keyPrefix:$pageIndex:$bucket"
        pageCache.get(cacheKey)?.let { if (!it.isRecycled) return it }
        return renderSyncInternal(context.applicationContext, keyPrefix, pdfBytes, pageIndex, targetWidthPx)?.also {
            if (targetWidthPx <= 2048) pageCache.put(cacheKey, it)
        }
    }

    private fun renderSyncInternal(
        appContext: Context,
        fileKey: String,
        pdfBytes: ByteArray,
        pageIndex: Int,
        targetWidthPx: Int
    ): Bitmap? = synchronized(fileLock) {
        runCatching {
            val renderer = ensureRenderer(appContext, fileKey, pdfBytes) ?: return@runCatching null
            if (pageIndex !in 0 until renderer.pageCount) return@runCatching null
            renderer.openPage(pageIndex).use { pdfPage ->
                val pw = pdfPage.width.coerceAtLeast(1)
                val ph = pdfPage.height.coerceAtLeast(1)
                val w = targetWidthPx.coerceIn(120, 2048)
                val h = (w.toFloat() * ph / pw).toInt().coerceIn(120, 3200)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
                Canvas(bmp).drawColor(Color.WHITE)
                pdfPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bmp
            }
        }.getOrNull()
    }

    private fun ensureRenderer(appContext: Context, fileKey: String, pdfBytes: ByteArray): PdfRenderer? {
        if (openFileKey == fileKey && openRenderer != null) return openRenderer
        runCatching { openRenderer?.close() }
        runCatching { openPfd?.close() }
        openRenderer = null
        openPfd = null
        openFileKey = null

        val dir = File(appContext.cacheDir, "pdf_render").apply { mkdirs() }
        val file = File(dir, "$fileKey.pdf")
        if (!file.exists() || file.length() != pdfBytes.size.toLong()) {
            file.writeBytes(pdfBytes)
        }
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(pfd)
        openFileKey = fileKey
        openPfd = pfd
        openRenderer = renderer
        return renderer
    }
}
