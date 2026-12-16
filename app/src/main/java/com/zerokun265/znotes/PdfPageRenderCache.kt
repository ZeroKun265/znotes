package com.zerokun265.znotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.LruCache
import java.io.File
import java.util.Collections
import java.util.concurrent.Executors

/**
 * Zoom-aware asynchronous PDF page renderer backed by Android's native vector
 * [PdfRenderer]. Stores the raw PDF once in cacheDir and renders visible pages
 * on-demand at the exact resolution needed for the current screen zoom so PDF
 * text and vector graphics remain razor-sharp at every zoom level (and importing
 * a 70+ page PDF takes milliseconds instead of rasterizing 70 static PNGs).
 */
object PdfPageRenderCache {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val renderExecutor = Executors.newSingleThreadExecutor()
    private val inFlight = Collections.synchronizedSet(HashSet<String>())
    private val fileLock = Any()

    // ~28 MB bitmap cache (keyed by "<pdfHash>:<pageIdx>:<widthBucket>")
    private val bitmapCache = object : LruCache<String, Bitmap>(28 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    private var openFileKey: String? = null
    private var openPfd: ParcelFileDescriptor? = null
    private var openRenderer: PdfRenderer? = null

    /** Quantizes desired render width into crisp zoom tiers so zooming in sharpens seamlessly. */
    private fun bucketWidth(desiredWidthPx: Int): Int = when {
        desiredWidthPx <= 320 -> 280
        desiredWidthPx <= 850 -> 800
        desiredWidthPx <= 1450 -> 1400
        desiredWidthPx <= 2150 -> 2100
        else -> 2800
    }

    fun pdfKey(assetPath: String, bytes: ByteArray): String =
        "${assetPath.hashCode()}_${bytes.size}_${bytes.firstOrNull()?.toInt() ?: 0}_${bytes.lastOrNull()?.toInt() ?: 0}"

    /**
     * Returns the sharpest cached bitmap available for `(pdfBytes, pageIndex)` and
     * asynchronously renders the target zoom tier if not yet cached, invoking [onReady]
     * on the main thread when the crisp bitmap finishes.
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

        bitmapCache.get(exactKey)?.let { if (!it.isRecycled) return it }

        // Check if a higher-res tier is already cached (reuse without re-rendering!)
        for (tier in intArrayOf(2800, 2100, 1400, 800)) {
            if (tier > targetBucket) {
                bitmapCache.get("$keyPrefix:$pageIndex:$tier")?.let { if (!it.isRecycled) return it }
            }
        }

        // Kick off async render for targetBucket
        if (inFlight.add(exactKey)) {
            val appCtx = context.applicationContext
            renderExecutor.execute {
                try {
                    val bmp = renderSyncInternal(appCtx, keyPrefix, pdfBytes, pageIndex, targetBucket)
                    if (bmp != null) {
                        bitmapCache.put(exactKey, bmp)
                        mainHandler.post(onReady)
                    }
                } finally {
                    inFlight.remove(exactKey)
                }
            }
        }

        // Return best available lower-res preview immediately while high-res renders
        for (tier in intArrayOf(1400, 800, 280)) {
            if (tier < targetBucket) {
                bitmapCache.get("$keyPrefix:$pageIndex:$tier")?.let { if (!it.isRecycled) return it }
            }
        }
        return null
    }

    /** Synchronously renders a PDF page at [targetWidthPx] (for thumbnails and PDF/PNG export). */
    fun renderSync(
        context: Context,
        assetPath: String,
        pdfBytes: ByteArray,
        pageIndex: Int,
        targetWidthPx: Int
    ): Bitmap? {
        val keyPrefix = pdfKey(assetPath, pdfBytes)
        val bucket = bucketWidth(targetWidthPx)
        val cacheKey = "$keyPrefix:$pageIndex:$bucket"
        bitmapCache.get(cacheKey)?.let { if (!it.isRecycled) return it }
        return renderSyncInternal(context.applicationContext, keyPrefix, pdfBytes, pageIndex, targetWidthPx)?.also {
            if (bucket <= 1400) bitmapCache.put(cacheKey, it)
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
                val w = targetWidthPx.coerceIn(120, 3000)
                val h = (w.toFloat() * ph / pw).toInt().coerceIn(120, 4200)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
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
