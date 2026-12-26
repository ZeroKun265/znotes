package com.zerokun265.znotes

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import com.zerokun265.znotes.core.ColorHex
import com.zerokun265.znotes.core.CoverStyle
import com.zerokun265.znotes.core.NotebookDoc
import com.zerokun265.znotes.core.OutlineEditor
import com.zerokun265.znotes.core.Page
import com.zerokun265.znotes.core.TemplateSpec
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

enum class CustomMediaKind(val dirName: String, val assetPrefix: String) {
    TEMPLATE("custom_templates", "assets/tpl_"),
    COVER("custom_covers", "assets/cov_")
}

data class CustomMediaItem(
    val id: String,
    val name: String,
    val fileName: String,
    val created: Long = System.currentTimeMillis()
)

/**
 * Persistent store for user-imported Custom Page Templates and Custom Notebook Covers
 * (`filesDir/custom_templates/` and `filesDir/custom_covers/`).
 *
 * Accepts both images and single-page PDFs (rendering page 0), rasterizing them into
 * crisp PNGs (capped at 2048 px) that embed seamlessly into `.onote` archives via
 * `Page.backgroundAsset` so exported notes remain 100% portable.
 */
object CustomMediaStore {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val thumbCache = object : LruCache<String, Bitmap>(48) {}

    private fun dirFor(context: Context, kind: CustomMediaKind): File =
        File(context.filesDir, kind.dirName).apply { if (!exists()) mkdirs() }

    private fun manifestFile(context: Context, kind: CustomMediaKind): File =
        File(dirFor(context, kind), "manifest.json")

    @Synchronized
    fun list(context: Context, kind: CustomMediaKind): List<CustomMediaItem> {
        val mf = manifestFile(context, kind)
        if (!mf.exists()) return emptyList()
        val d = dirFor(context, kind)
        return runCatching {
            val root = JSONObject(mf.readText(Charsets.UTF_8))
            val arr = root.optJSONArray("items") ?: JSONArray()
            val out = ArrayList<CustomMediaItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                val fileName = o.optString("fileName", "")
                if (id.isNotBlank() && fileName.isNotBlank() && File(d, fileName).exists()) {
                    out.add(
                        CustomMediaItem(
                            id = id,
                            name = o.optString("name", "Custom"),
                            fileName = fileName,
                            created = o.optLong("created", 0L)
                        )
                    )
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    @Synchronized
    private fun saveList(context: Context, kind: CustomMediaKind, items: List<CustomMediaItem>) {
        val mf = manifestFile(context, kind)
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("name", item.name)
                    .put("fileName", item.fileName)
                    .put("created", item.created)
            )
        }
        val text = JSONObject().put("items", arr).toString()
        val tmp = File(mf.parentFile, "manifest.json.tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(mf)) {
            mf.writeText(text, Charsets.UTF_8)
            tmp.delete()
        }
    }

    fun readBytes(context: Context, kind: CustomMediaKind, id: String?): ByteArray? {
        if (id.isNullOrBlank()) return null
        val item = list(context, kind).firstOrNull { it.id == id } ?: return null
        val f = File(dirFor(context, kind), item.fileName)
        return if (f.exists()) runCatching { f.readBytes() }.getOrNull() else null
    }

    fun loadThumbnail(context: Context, kind: CustomMediaKind, id: String?, maxPx: Int = 280): Bitmap? {
        if (id.isNullOrBlank()) return null
        val key = "${kind.name}:$id:$maxPx"
        thumbCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }
        val item = list(context, kind).firstOrNull { it.id == id } ?: return null
        val f = File(dirFor(context, kind), item.fileName)
        if (!f.exists()) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, opts)
        var sample = 1
        while (opts.outWidth / sample > maxPx || opts.outHeight / sample > maxPx) sample *= 2
        val bmp = BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        thumbCache.put(key, bmp)
        return bmp
    }

    @Synchronized
    fun delete(context: Context, kind: CustomMediaKind, id: String) {
        val cur = list(context, kind)
        val victim = cur.firstOrNull { it.id == id } ?: return
        File(dirFor(context, kind), victim.fileName).delete()
        saveList(context, kind, cur.filterNot { it.id == id })
        thumbCache.evictAll()
    }

    /** Opens Android's document picker directly from any [ComponentActivity]-backed dialog context. */
    fun launchImportPicker(
        context: Context,
        kind: CustomMediaKind,
        onImported: (CustomMediaItem?) -> Unit
    ): Boolean {
        val activity = findComponentActivity(context) ?: return false
        val key = "znotes_custom_${kind.name}_${UUID.randomUUID().toString().take(8)}"
        var launcher: ActivityResultLauncher<Array<String>>? = null
        launcher = activity.activityResultRegistry.register(
            key,
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            launcher?.unregister()
            if (uri == null) return@register
            importFromUri(activity, kind, uri, onImported)
        }
        launcher.launch(arrayOf("image/*", "application/pdf"))
        return true
    }

    fun importFromUri(
        context: Context,
        kind: CustomMediaKind,
        uri: Uri,
        onDone: (CustomMediaItem?) -> Unit
    ) {
        Thread {
            val item = runCatching { importBlocking(context, kind, uri) }.getOrNull()
            mainHandler.post { onDone(item) }
        }.start()
    }

    private fun importBlocking(context: Context, kind: CustomMediaKind, uri: Uri): CustomMediaItem? {
        val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
        val displayName = resolveDisplayName(context, uri)
        val isPdf = mime.contains("pdf") || displayName.lowercase().endsWith(".pdf")

        val bmp = (if (isPdf) renderFirstPdfPage(context, uri) else decodeScaledImage(context, uri))
            ?: return null

        val pngBytes = ByteArrayOutputStream().use { bos ->
            bmp.compress(Bitmap.CompressFormat.PNG, 92, bos)
            bmp.recycle()
            bos.toByteArray()
        }

        val id = UUID.randomUUID().toString().take(10)
        val fileName = "${kind.dirName.removePrefix("custom_")}_$id.png"
        val target = File(dirFor(context, kind), fileName)
        val tmp = File(dirFor(context, kind), "$fileName.tmp")
        tmp.writeBytes(pngBytes)
        if (!tmp.renameTo(target)) {
            target.writeBytes(pngBytes)
            tmp.delete()
        }

        val cleanName = displayName
            .substringBeforeLast('.')
            .trim()
            .ifBlank { if (kind == CustomMediaKind.COVER) "Cover" else "Template" }
            .take(32)
        val item = CustomMediaItem(id = id, name = cleanName, fileName = fileName)
        synchronized(this) {
            val next = list(context, kind) + item
            saveList(context, kind, next)
        }
        return item
    }

    private fun decodeScaledImage(context: Context, uri: Uri): Bitmap? {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val maxDim = 2048
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        if (raw.width <= maxDim && raw.height <= maxDim) return raw
        val scale = maxDim.toFloat() / maxOf(raw.width, raw.height)
        val scaled = Bitmap.createScaledBitmap(
            raw,
            (raw.width * scale).toInt().coerceAtLeast(1),
            (raw.height * scale).toInt().coerceAtLeast(1),
            true
        )
        if (scaled !== raw) raw.recycle()
        return scaled
    }

    private fun renderFirstPdfPage(context: Context, uri: Uri): Bitmap? {
        val tempPdf = File.createTempFile("znotes_custom_tpl_", ".pdf", context.cacheDir)
        return try {
            context.contentResolver.openInputStream(uri)?.use { inp ->
                tempPdf.outputStream().use { out -> inp.copyTo(out) }
            } ?: return null
            ParcelFileDescriptor.open(tempPdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount <= 0) return null
                    renderer.openPage(0).use { page ->
                        val maxDim = 1800
                        val scale = maxDim.toFloat() / maxOf(page.width, page.height).coerceAtLeast(1)
                        val w = (page.width * scale).toInt().coerceIn(200, maxDim)
                        val h = (page.height * scale).toInt().coerceIn(200, maxDim)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        Canvas(bmp).drawColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        bmp
                    }
                }
            }
        } finally {
            tempPdf.delete()
        }
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx).orEmpty()
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "Custom"
    }

    private fun findComponentActivity(context: Context): ComponentActivity? {
        var ctx: Context? = context
        while (ctx is ContextWrapper) {
            if (ctx is ComponentActivity) return ctx
            ctx = ctx.baseContext
        }
        return ctx as? ComponentActivity
    }

    /**
     * Embeds the PNG bytes for [spec.customTemplateId] (if set) into [assets] and
     * returns the asset path (or `null` for built-in pattern templates).
     */
    fun embedTemplateAsset(context: Context, spec: TemplateSpec, assets: MutableMap<String, ByteArray>): String? {
        val cid = spec.customTemplateId ?: return null
        val bytes = readBytes(context, CustomMediaKind.TEMPLATE, cid) ?: return null
        val path = "${CustomMediaKind.TEMPLATE.assetPrefix}$cid.png"
        assets[path] = bytes
        return path
    }

    /**
     * Applies a built-in [coverStyle] OR a custom [customCoverId] (or removes the cover when both
     * are none/null) to [doc], preserving any cover drawings and keeping [NotebookDoc.outlines] in sync.
     */
    fun applyCoverToDoc(
        context: Context,
        doc: NotebookDoc,
        coverStyle: CoverStyle,
        customCoverId: String?
    ): NotebookDoc {
        val hasCover = doc.pages.firstOrNull()?.isCover == true
        val wantCustom = !customCoverId.isNullOrBlank()
        val wantBuiltIn = !wantCustom && coverStyle != CoverStyle.NONE
        val assets = doc.assets.toMutableMap()

        if (!wantCustom && !wantBuiltIn) {
            if (!hasCover) return doc.copy(cover = CoverStyle.NONE, customCoverId = null)
            val remaining = if (doc.pages.size > 1) doc.pages.drop(1) else listOf(Page.fromTemplate(doc.defaultTemplate))
            val shifted = if (doc.pages.size > 1) OutlineEditor.onPageDeleted(doc.outlines, 0, remaining.size) else doc.outlines
            return doc.copy(cover = CoverStyle.NONE, customCoverId = null, pages = remaining, outlines = shifted)
        }

        val customAssetPath = if (wantCustom) {
            val bytes = readBytes(context, CustomMediaKind.COVER, customCoverId)
            if (bytes != null) {
                val p = "${CustomMediaKind.COVER.assetPrefix}$customCoverId.png"
                assets[p] = bytes
                p
            } else null
        } else null

        val effectiveStyle = if (customAssetPath != null) CoverStyle.NONE else coverStyle
        val coverColor = if (customAssetPath != null) Color.WHITE
        else runCatching { ColorHex.parse(effectiveStyle.colorHex) }.getOrDefault(0xFF1E3A8A.toInt())

        return if (hasCover) {
            val p0 = doc.pages.first().copy(
                isCover = true,
                coverStyle = effectiveStyle,
                paperColor = coverColor,
                backgroundAsset = customAssetPath
            )
            doc.copy(
                cover = effectiveStyle,
                customCoverId = if (customAssetPath != null) customCoverId else null,
                pages = listOf(p0) + doc.pages.drop(1),
                assets = assets
            )
        } else {
            val coverPage = Page.coverPage(doc.defaultTemplate, effectiveStyle, backgroundAsset = customAssetPath)
                .copy(paperColor = coverColor)
            val shifted = OutlineEditor.onPageInserted(doc.outlines, 0)
            doc.copy(
                cover = effectiveStyle,
                customCoverId = if (customAssetPath != null) customCoverId else null,
                pages = listOf(coverPage) + doc.pages,
                outlines = shifted,
                assets = assets
            )
        }
    }
}
