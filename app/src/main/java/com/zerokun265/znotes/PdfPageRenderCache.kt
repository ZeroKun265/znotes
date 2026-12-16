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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.roundToInt

/** High-DPI viewport tile rendered from vector PDF paths for razor-sharp zoomed text. */
data class PdfDetailTile(
    val bitmap: Bitmap,
    val pageRect: RectF,
    val zoomBucket: Int
)

/**
 * Instant, zero-flicker PDF renderer backed by Android's native vector
 * [PdfRenderer] (`ARGB_8888`).
 *
 * Key optimizations for seamless zooming:
 * 1. `baseCache` renders pages at a high-DPI `1440px` base width (~8 MB/page),
 *    so reading and moderate zoom (up to ~1.55x) are instantaneously crisp with
 *    zero tile delay.
 * 2. `detailCache` uses an **atomic latest-only slot** (never a FIFO backlog!)
 *    with a 45ms pinch-coalesce window: rapid zooming in/out skips all stale
 *    intermediate zoom levels and renders ONE single sharp 1:1 native-DPI tile
 *    directly at the final zoom (~25ms).
 * 3. `thumbCache` (8 MB + disk JPEG cache) is isolated from canvas zoom.
 */
object PdfPageRenderCache {

    private data class TileRequest(
        val appContext: Context,
        val keyPrefix: String,
        val pageKey: String,
        val assetPath: String,
        val pdfBytes: ByteArray?,
        val pageIndex: Int,
        val pageW: Float,
        val pageH: Float,
        val reqRect: RectF,
        val zoom: Float,
        val zoomBucket: Int,
        val onReady: () -> Unit
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pageExecutor = Executors.newSingleThreadExecutor()
    private val tileExecutor = Executors.newSingleThreadExecutor()
    private val thumbExecutor = Executors.newSingleThreadExecutor()
    private val inFlight = Collections.synchronizedSet(HashSet<String>())
    private val fileLock = Any()

    // Atomic latest-only tile slot so pinching never builds up a slow FIFO queue of stale zoom levels!
    private val pendingTileRef = AtomicReference<TileRequest?>(null)
    private val tileWorkerRunning = AtomicBoolean(false)
    private val tileDispatchRunnable = Runnable { drainLatestTile() }

    private val baseCacheKb: Int = (Runtime.getRuntime().maxMemory() / 1024L / 4L)
        .toInt()
        .coerceIn(32 * 1024, 64 * 1024)

    private val baseCache = object : LruCache<String, Bitmap>(baseCacheKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    private val detailCache = object : LruCache<String, PdfDetailTile>(20 * 1024) {
        override fun sizeOf(key: String, value: PdfDetailTile): Int = (value.bitmap.byteCount / 1024).coerceAtLeast(1)
    }

    private val thumbCache = object : LruCache<String, Bitmap>(8 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    private var openFileKey: String? = null
    private var openPfd: ParcelFileDescriptor? = null
    private var openRenderer: PdfRenderer? = null

    private const val BASE_WIDTH = 1440
    private const val DETAIL_TRIGGER_WIDTH = 1580f
    private const val THUMB_WIDTH = 220
    private const val MAX_TILE_SIDE = 1360
    private const val TILE_COALESCE_MS = 95L

    /** Resolves either a zero-copy sidecar `file:<name>` or an embedded asset key. */
    fun resolveKey(context: Context, assetPath: String, assets: Map<String, ByteArray>): String? {
        if (assetPath.startsWith(LibraryStore.PDF_SIDECAR_PREFIX)) {
            val f = File(File(context.filesDir, "notes"), assetPath.removePrefix(LibraryStore.PDF_SIDECAR_PREFIX))
            if (!f.exists() || f.length() == 0L) return null
            return "f_${f.name.hashCode()}_${f.length()}_${f.lastModified()}"
        }
        val bytes = assets[assetPath] ?: return null
        return "a_${assetPath.hashCode()}_${bytes.size}_${bytes.firstOrNull()?.toInt() ?: 0}_${bytes.lastOrNull()?.toInt() ?: 0}"
    }

    fun getOrRequestBasePage(
        context: Context,
        assetPath: String,
        assets: Map<String, ByteArray>,
        pageIndex: Int,
        onReady: () -> Unit
    ): Bitmap? {
        val keyPrefix = resolveKey(context, assetPath, assets) ?: return null
        val baseKey = "$keyPrefix:$pageIndex"

        baseCache.get(baseKey)?.let { if (!it.isRecycled) return it }

        val flightKey = "base:$baseKey"
        if (inFlight.add(flightKey)) {
            val appCtx = context.applicationContext
            val pdfBytes = if (assetPath.startsWith(LibraryStore.PDF_SIDECAR_PREFIX)) null else assets[assetPath]
            pageExecutor.execute {
                try {
                    val bmp = renderFullPageInternal(appCtx, keyPrefix, assetPath, pdfBytes, pageIndex, BASE_WIDTH)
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

    fun getOrRequestDetailTile(
        context: Context,
        assetPath: String,
        assets: Map<String, ByteArray>,
        pageIndex: Int,
        pageW: Float,
        pageH: Float,
        visiblePageRect: RectF,
        zoom: Float,
        onReady: () -> Unit
    ): PdfDetailTile? {
        if (pageW * zoom <= DETAIL_TRIGGER_WIDTH) return null
        if (visiblePageRect.width() < 20f || visiblePageRect.height() < 20f) return null

        val keyPrefix = resolveKey(context, assetPath, assets) ?: return null
        val pageKey = "$keyPrefix:$pageIndex"
        // Coarse 0.5x zoom buckets prevent unnecessary re-renders during minor pinch adjustments (supports up to 900% zoom!)
        val zoomBucket = (zoom * 2f).roundToInt().coerceIn(3, 20)

        val existing = detailCache.get(pageKey)
        val coversVisible = existing != null && !existing.bitmap.isRecycled &&
            existing.pageRect.left <= visiblePageRect.left + 2f &&
            existing.pageRect.top <= visiblePageRect.top + 2f &&
            existing.pageRect.right >= visiblePageRect.right - 2f &&
            existing.pageRect.bottom >= visiblePageRect.bottom - 2f &&
            abs(existing.zoomBucket - zoomBucket) == 0

        if (coversVisible) return existing

        // Generous 24% overscan padding so small pans stay inside the sharp tile without re-rendering
        val padX = visiblePageRect.width() * 0.24f
        val padY = visiblePageRect.height() * 0.24f
        val reqRect = RectF(
            (visiblePageRect.left - padX).coerceIn(0f, pageW),
            (visiblePageRect.top - padY).coerceIn(0f, pageH),
            (visiblePageRect.right + padX).coerceIn(0f, pageW),
            (visiblePageRect.bottom + padY).coerceIn(0f, pageH)
        )
        if (reqRect.width() < 24f || reqRect.height() < 24f) return existing

        val pdfBytes = if (assetPath.startsWith(LibraryStore.PDF_SIDECAR_PREFIX)) null else assets[assetPath]
        pendingTileRef.set(
            TileRequest(
                appContext = context.applicationContext,
                keyPrefix = keyPrefix,
                pageKey = pageKey,
                assetPath = assetPath,
                pdfBytes = pdfBytes,
                pageIndex = pageIndex,
                pageW = pageW,
                pageH = pageH,
                reqRect = reqRect,
                zoom = zoom,
                zoomBucket = zoomBucket,
                onReady = onReady
            )
        )
        // Coalesce rapid pinch frames so only the FINAL zoom level renders!
        mainHandler.removeCallbacks(tileDispatchRunnable)
        mainHandler.postDelayed(tileDispatchRunnable, TILE_COALESCE_MS)

        return existing?.takeUnless { it.bitmap.isRecycled }
    }

    private fun drainLatestTile() {
        if (!tileWorkerRunning.compareAndSet(false, true)) return
        tileExecutor.execute {
            try {
                while (true) {
                    val req = pendingTileRef.getAndSet(null) ?: break
                    val bmp = renderTileInternal(
                        req.appContext, req.keyPrefix, req.assetPath, req.pdfBytes,
                        req.pageIndex, req.pageW, req.pageH, req.reqRect, req.zoom
                    )
                    if (bmp != null) {
                        detailCache.put(req.pageKey, PdfDetailTile(bmp, req.reqRect, req.zoomBucket))
                        mainHandler.post(req.onReady)
                    }
                }
            } finally {
                tileWorkerRunning.set(false)
                if (pendingTileRef.get() != null) {
                    mainHandler.post(tileDispatchRunnable)
                }
            }
        }
    }

    fun getCachedThumbnail(context: Context, assetPath: String, assets: Map<String, ByteArray>, pageIndex: Int): Bitmap? {
        val keyPrefix = resolveKey(context, assetPath, assets) ?: return null
        return thumbCache.get("$keyPrefix:$pageIndex")?.takeUnless { it.isRecycled }
    }

    fun requestThumbnail(
        context: Context,
        assetPath: String,
        assets: Map<String, ByteArray>,
        pageIndex: Int,
        onReady: (Bitmap) -> Unit
    ) {
        val keyPrefix = resolveKey(context, assetPath, assets) ?: return
        val thumbKey = "$keyPrefix:$pageIndex"
        thumbCache.get(thumbKey)?.let {
            if (!it.isRecycled) {
                onReady(it)
                return
            }
        }
        val appCtx = context.applicationContext
        val pdfBytes = if (assetPath.startsWith(LibraryStore.PDF_SIDECAR_PREFIX)) null else assets[assetPath]
        val flightKey = "thumb:$thumbKey"
        if (!inFlight.add(flightKey)) return
        thumbExecutor.execute {
            try {
                val diskFile = File(File(appCtx.cacheDir, "pdf_thumbs").apply { mkdirs() }, "${keyPrefix}_p$pageIndex.jpg")
                var bmp: Bitmap? = if (diskFile.exists() && diskFile.length() > 0) {
                    BitmapFactory.decodeFile(diskFile.absolutePath)
                } else null
                if (bmp == null) {
                    bmp = renderFullPageInternal(appCtx, keyPrefix, assetPath, pdfBytes, pageIndex, THUMB_WIDTH)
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
        assets: Map<String, ByteArray>,
        pageIndex: Int,
        targetWidthPx: Int
    ): Bitmap? {
        val keyPrefix = resolveKey(context, assetPath, assets) ?: return null
        val key = "$keyPrefix:$pageIndex"
        if (targetWidthPx <= 320) {
            thumbCache.get(key)?.let { if (!it.isRecycled) return it }
            val pdfBytes = if (assetPath.startsWith(LibraryStore.PDF_SIDECAR_PREFIX)) null else assets[assetPath]
            return renderFullPageInternal(context.applicationContext, keyPrefix, assetPath, pdfBytes, pageIndex, THUMB_WIDTH)?.also {
                thumbCache.put(key, it)
            }
        }
        if (targetWidthPx <= BASE_WIDTH + 100) {
            baseCache.get(key)?.let { if (!it.isRecycled) return it }
        }
        val pdfBytes = if (assetPath.startsWith(LibraryStore.PDF_SIDECAR_PREFIX)) null else assets[assetPath]
        return renderFullPageInternal(context.applicationContext, keyPrefix, assetPath, pdfBytes, pageIndex, targetWidthPx)
    }

    private fun renderFullPageInternal(
        appContext: Context,
        fileKey: String,
        assetPath: String,
        pdfBytes: ByteArray?,
        pageIndex: Int,
        targetWidthPx: Int
    ): Bitmap? = synchronized(fileLock) {
        runCatching {
            val renderer = ensureRenderer(appContext, fileKey, assetPath, pdfBytes) ?: return@runCatching null
            if (pageIndex !in 0 until renderer.pageCount) return@runCatching null
            renderer.openPage(pageIndex).use { pdfPage ->
                val pw = pdfPage.width.coerceAtLeast(1)
                val ph = pdfPage.height.coerceAtLeast(1)
                val w = targetWidthPx.coerceIn(120, 2400)
                val h = (w.toFloat() * ph / pw).roundToInt().coerceIn(120, 3400)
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
        assetPath: String,
        pdfBytes: ByteArray?,
        pageIndex: Int,
        pageW: Float,
        pageH: Float,
        tilePageRect: RectF,
        zoom: Float
    ): Bitmap? = synchronized(fileLock) {
        runCatching {
            val renderer = ensureRenderer(appContext, fileKey, assetPath, pdfBytes) ?: return@runCatching null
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

    private fun ensureRenderer(appContext: Context, fileKey: String, assetPath: String, pdfBytes: ByteArray?): PdfRenderer? {
        if (openFileKey == fileKey && openRenderer != null) return openRenderer
        runCatching { openRenderer?.close() }
        runCatching { openPfd?.close() }
        openRenderer = null
        openPfd = null
        openFileKey = null

        val file = if (assetPath.startsWith(LibraryStore.PDF_SIDECAR_PREFIX)) {
            File(File(appContext.filesDir, "notes"), assetPath.removePrefix(LibraryStore.PDF_SIDECAR_PREFIX))
        } else {
            val bytes = pdfBytes ?: return null
            val dir = File(appContext.cacheDir, "pdf_render").apply { mkdirs() }
            File(dir, "$fileKey.pdf").also { f ->
                if (!f.exists() || f.length() != bytes.size.toLong()) f.writeBytes(bytes)
            }
        }
        if (!file.exists() || file.length() == 0L) return null
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(pfd)
        openFileKey = fileKey
        openPfd = pfd
        openRenderer = renderer
        return renderer
    }

    /** Releases native PdfRenderer & file descriptor when the editor closes to save RAM & battery. */
    fun releaseIdleRenderer() {
        pendingTileRef.set(null)
        mainHandler.removeCallbacks(tileDispatchRunnable)
        pageExecutor.execute {
            synchronized(fileLock) {
                runCatching { openRenderer?.close() }
                runCatching { openPfd?.close() }
                openRenderer = null
                openPfd = null
                openFileKey = null
            }
        }
    }
}
