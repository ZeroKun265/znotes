package com.zerokun265.znotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.LruCache
import java.io.File
import java.io.FileOutputStream
import java.util.Collections
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

/** High-DPI viewport tile rendered from vector PDF paths for razor-sharp zoomed text. */
data class PdfDetailTile(
    val bitmap: Bitmap,
    val pageRect: RectF,
    val zoomBucket: Int
)

/**
 * Zero-flicker, razor-sharp PDF renderer backed by Android's native vector
 * [PdfRenderer] (`ARGB_8888`, required by `PdfRenderer.Page.render`).
 *
 * 3-tier isolated cache architecture:
 * 1. **Base page cache** (`baseCache`, 48–96 MB): renders each visible page once
 *    at crisp `1150px` width (~7 MB/page). Never evicted by zooming, so pages
 *    NEVER blink or flash blank.
 * 2. **Zoom viewport detail tile** (`detailCache`, 24 MB): when zoomed in
 *    (`pageScreenWidth > 1300px`), renders ONLY the visible sub-rectangle of the
 *    page at 1:1 native screen pixels (capped at 1360px/side, ~6 MB) using
 *    `PdfRenderer.Page.render(bmp, null, transformMatrix, ...)`. Keeps text
 *    crystal-clear even at 500–600% zoom with minimal memory.
 * 3. **Thumbnail cache** (`thumbCache`, 12 MB + disk JPEG cache): completely
 *    isolated from canvas zoom so page browser thumbnails appear instantaneously
 *    and never regenerate when zooming.
 */
object PdfPageRenderCache {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pageExecutor = Executors.newSingleThreadExecutor()
    private val tileExecutor = Executors.newSingleThreadExecutor()
    private val thumbExecutor = Executors.newSingleThreadExecutor()
    private val inFlight = Collections.synchronizedSet(HashSet<String>())
    private val fileLock = Any()

    private val baseCacheKb: Int = (Runtime.getRuntime().maxMemory() / 1024L / 3L)
        .toInt()
        .coerceIn(48 * 1024, 96 * 1024)

    private val baseCache = object : LruCache<String, Bitmap>(baseCacheKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    private val detailCache = object : LruCache<String, PdfDetailTile>(24 * 1024) {
        override fun sizeOf(key: String, value: PdfDetailTile): Int = (value.bitmap.byteCount / 1024).coerceAtLeast(1)
    }

    private val thumbCache = object : LruCache<String, Bitmap>(12 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    private var openFileKey: String? = null
    private var openPfd: ParcelFileDescriptor? = null
    private var openRenderer: PdfRenderer? = null

    private const val BASE_WIDTH = 1150
    private const val THUMB_WIDTH = 220
    private const val MAX_TILE_SIDE = 1360

    fun pdfKey(assetPath: String, bytes: ByteArray): String =
        "${assetPath.hashCode()}_${bytes.size}_${bytes.firstOrNull()?.toInt() ?: 0}_${bytes.lastOrNull()?.toInt() ?: 0}"

    /**
     * Returns the crisp base page bitmap (`1150px ARGB_8888`) for `(pdfBytes, pageIndex)`.
     * Never evicts or downgrades on zoom; falls back to cached thumbnail while the base
     * page renders asynchronously so pages NEVER blink white.
     */
    fun getOrRequestBasePage(
        context: Context,
        assetPath: String,
        pdfBytes: ByteArray,
        pageIndex: Int,
        onReady: () -> Unit
    ): Bitmap? {
        val keyPrefix = pdfKey(assetPath, pdfBytes)
        val baseKey = "$keyPrefix:$pageIndex"

        baseCache.get(baseKey)?.let { if (!it.isRecycled) return it }

        val flightKey = "base:$baseKey"
        if (inFlight.add(flightKey)) {
            val appCtx = context.applicationContext
            pageExecutor.execute {
                try {
                    val bmp = renderFullPageInternal(appCtx, keyPrefix, pdfBytes, pageIndex, BASE_WIDTH)
                    if (bmp != null) {
                        baseCache.put(baseKey, bmp)
                        mainHandler.post(onReady)
                    }
                } finally {
                    inFlight.remove(flightKey)
                }
            }
        }
        return thumbCache.get(baseKey)?.takeUnless { it.isRecycled }
    }

    /**
     * When zoomed in past base resolution (`pageScreenW > 1300px`), returns a sharp
     * 1:1 screen-DPI viewport tile for the visible sub-rectangle of the page, rendering
     * asynchronously if the viewport moved or zoom changed.
     */
    fun getOrRequestDetailTile(
        context: Context,
        assetPath: String,
        pdfBytes: ByteArray,
        pageIndex: Int,
        pageW: Float,
        pageH: Float,
        visiblePageRect: RectF,
        zoom: Float,
        onReady: () -> Unit
    ): PdfDetailTile? {
        if (pageW * zoom <= 1300f) return null
        if (visiblePageRect.width() < 20f || visiblePageRect.height() < 20f) return null

        val keyPrefix = pdfKey(assetPath, pdfBytes)
        val pageKey = "$keyPrefix:$pageIndex"
        val zoomBucket = (zoom * 4f).roundToInt().coerceIn(5, 28)

        val existing = detailCache.get(pageKey)
        val coversVisible = existing != null && !existing.bitmap.isRecycled &&
            existing.pageRect.left <= visiblePageRect.left + 2f &&
            existing.pageRect.top <= visiblePageRect.top + 2f &&
            existing.pageRect.right >= visiblePageRect.right - 2f &&
            existing.pageRect.bottom >= visiblePageRect.bottom - 2f &&
            abs(existing.zoomBucket - zoomBucket) <= 1

        if (coversVisible) return existing

        // Pad visible rect by 18% on each side so small pans stay inside the rendered tile
        val padX = visiblePageRect.width() * 0.18f
        val padY = visiblePageRect.height() * 0.18f
        val reqRect = RectF(
            (visiblePageRect.left - padX).coerceIn(0f, pageW),
            (visiblePageRect.top - padY).coerceIn(0f, pageH),
            (visiblePageRect.right + padX).coerceIn(0f, pageW),
            (visiblePageRect.bottom + padY).coerceIn(0f, pageH)
        )
        if (reqRect.width() < 24f || reqRect.height() < 24f) return existing

        val flightKey = "tile:$pageKey:$zoomBucket:${(reqRect.left / 40f).toInt()}_${(reqRect.top / 40f).toInt()}"
        if (inFlight.add(flightKey)) {
            val appCtx = context.applicationContext
            tileExecutor.execute {
                try {
                    val bmp = renderTileInternal(appCtx, keyPrefix, pdfBytes, pageIndex, pageW, pageH, reqRect, zoom)
                    if (bmp != null) {
                        detailCache.put(pageKey, PdfDetailTile(bmp, reqRect, zoomBucket))
                        mainHandler.post(onReady)
                    }
                } finally {
                    inFlight.remove(flightKey)
                }
            }
        }
        return existing?.takeUnless { it.bitmap.isRecycled }
    }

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
                    BitmapFactory.decodeFile(diskFile.absolutePath)
                } else null
                if (bmp == null) {
                    bmp = renderFullPageInternal(appCtx, keyPrefix, pdfBytes, pageIndex, THUMB_WIDTH)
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
        val key = "$keyPrefix:$pageIndex"
        if (targetWidthPx <= 320) {
            thumbCache.get(key)?.let { if (!it.isRecycled) return it }
            return renderFullPageInternal(context.applicationContext, keyPrefix, pdfBytes, pageIndex, THUMB_WIDTH)?.also {
                thumbCache.put(key, it)
            }
        }
        if (targetWidthPx <= BASE_WIDTH + 100) {
            baseCache.get(key)?.let { if (!it.isRecycled) return it }
        }
        return renderFullPageInternal(context.applicationContext, keyPrefix, pdfBytes, pageIndex, targetWidthPx)
    }

    private fun renderFullPageInternal(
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
                val w = targetWidthPx.coerceIn(120, 2400)
                val h = (w.toFloat() * ph / pw).roundToInt().coerceIn(120, 3400)
                // Android PdfRenderer.Page.render STRICTLY requires ARGB_8888!
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                Canvas(bmp).drawColor(Color.WHITE)
                pdfPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bmp
            }
        }.getOrNull()
    }

    private fun renderTileInternal(
        appContext: Context,
        fileKey: String,
        pdfBytes: ByteArray,
        pageIndex: Int,
        pageW: Float,
        pageH: Float,
        tilePageRect: RectF,
        zoom: Float
    ): Bitmap? = synchronized(fileLock) {
        runCatching {
            val renderer = ensureRenderer(appContext, fileKey, pdfBytes) ?: return@runCatching null
            if (pageIndex !in 0 until renderer.pageCount) return@runCatching null
            renderer.openPage(pageIndex).use { pdfPage ->
                val pdfW = pdfPage.width.coerceAtLeast(1).toFloat()
                val pdfH = pdfPage.height.coerceAtLeast(1).toFloat()
                val pdfLeft = tilePageRect.left * (pdfW / pageW)
                val pdfTop = tilePageRect.top * (pdfH / pageH)
                val pdfSpanX = (tilePageRect.width() * (pdfW / pageW)).coerceAtLeast(1f)
                val pdfSpanY = (tilePageRect.height() * (pdfH / pageH)).coerceAtLeast(1f)

                var bmpW = (tilePageRect.width() * zoom).roundToInt().coerceAtLeast(64)
                var bmpH = (tilePageRect.height() * zoom).roundToInt().coerceAtLeast(64)
                val maxSide = maxOf(bmpW, bmpH)
                if (maxSide > MAX_TILE_SIDE) {
                    val f = MAX_TILE_SIDE.toFloat() / maxSide
                    bmpW = (bmpW * f).roundToInt().coerceAtLeast(64)
                    bmpH = (bmpH * f).roundToInt().coerceAtLeast(64)
                }

                val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                Canvas(bmp).drawColor(Color.WHITE)
                val matrix = Matrix().apply {
                    postTranslate(-pdfLeft, -pdfTop)
                    postScale(bmpW / pdfSpanX, bmpH / pdfSpanY)
                }
                pdfPage.render(bmp, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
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
