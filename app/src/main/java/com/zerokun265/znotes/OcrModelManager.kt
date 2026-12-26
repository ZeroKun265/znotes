package com.zerokun265.znotes

import android.content.Context
import com.zerokun265.znotes.core.OcrModelCatalog
import com.zerokun265.znotes.core.OcrModelSpec
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Downloads, stores, verifies, and deletes offline ONNX OCR / Math-to-LaTeX models
 * inside `filesDir/ocr_models/<modelId>/`. Uses atomic `.part` + rename writes so
 * interrupted downloads never leave corrupted model files behind.
 */
object OcrModelManager {

    private fun rootDir(context: Context): File =
        File(context.applicationContext.filesDir, "ocr_models").apply { mkdirs() }

    fun modelDir(context: Context, modelId: String): File =
        File(rootDir(context), modelId)

    fun modelFile(context: Context, modelId: String, fileName: String): File =
        File(modelDir(context, modelId), fileName)

    fun isInstalled(context: Context, modelId: String): Boolean {
        val spec = OcrModelCatalog.byId(modelId) ?: return false
        val dir = modelDir(context, modelId)
        if (!dir.isDirectory) return false
        return spec.files.all { f ->
            val target = File(dir, f.fileName)
            target.isFile && target.length() > 64L
        }
    }

    fun installedBytes(context: Context, modelId: String): Long {
        val dir = modelDir(context, modelId)
        if (!dir.isDirectory) return 0L
        return dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") }?.sumOf { it.length() } ?: 0L
    }

    fun deleteModel(context: Context, modelId: String): Boolean {
        OcrTextEngine.releaseIfModel(modelId)
        OcrMathEngine.releaseIfModel(modelId)
        val dir = modelDir(context, modelId)
        return if (dir.exists()) dir.deleteRecursively() else true
    }

    /**
     * Downloads all files for [spec] synchronously (call from a background thread).
     * Reports `(downloadedBytes, totalApproxBytes, currentFileName)` via [onProgress].
     * Throws on network/IO failure or if [cancelled] becomes true.
     */
    fun downloadModel(
        context: Context,
        spec: OcrModelSpec,
        cancelled: AtomicBoolean = AtomicBoolean(false),
        onProgress: (downloadedBytes: Long, totalBytes: Long, fileName: String) -> Unit = { _, _, _ -> }
    ) {
        val dir = modelDir(context, spec.id).apply { mkdirs() }
        val totalApprox = spec.files.sumOf { it.approxBytes }.coerceAtLeast(1L)
        var completedSoFar = 0L

        for (fileSpec in spec.files) {
            if (cancelled.get()) throw InterruptedException("Download cancelled")
            val dest = File(dir, fileSpec.fileName)
            if (dest.isFile && dest.length() > 64L) {
                completedSoFar += dest.length()
                onProgress(completedSoFar, maxOf(totalApprox, completedSoFar), fileSpec.fileName)
                continue
            }
            val part = File(dir, "${fileSpec.fileName}.part")
            part.delete()

            val conn = openFollowingRedirects(fileSpec.url)
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("HTTP $code downloading ${fileSpec.fileName}")
                }
                val contentLen = conn.contentLengthLong.takeIf { it > 0L } ?: fileSpec.approxBytes
                val estTotal = maxOf(totalApprox, completedSoFar + contentLen)
                var fileBytes = 0L
                val buf = ByteArray(32 * 1024)
                conn.inputStream.use { input ->
                    FileOutputStream(part).use { out ->
                        while (true) {
                            if (cancelled.get()) {
                                part.delete()
                                throw InterruptedException("Download cancelled")
                            }
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            fileBytes += n
                            onProgress(completedSoFar + fileBytes, estTotal, fileSpec.fileName)
                        }
                    }
                }
                if (fileBytes <= 64L) {
                    part.delete()
                    throw IllegalStateException("Downloaded file ${fileSpec.fileName} is empty")
                }
                if (!part.renameTo(dest)) {
                    part.copyTo(dest, overwrite = true)
                    part.delete()
                }
                completedSoFar += fileBytes
                onProgress(completedSoFar, maxOf(totalApprox, completedSoFar), fileSpec.fileName)
            } catch (t: Throwable) {
                part.delete()
                throw t
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun openFollowingRedirects(startUrl: String, maxHops: Int = 6): HttpURLConnection {
        var current = startUrl
        repeat(maxHops) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 45_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "ZNotes-Android-FOSS")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw IllegalStateException("Redirect without Location header")
                current = if (loc.startsWith("http://") || loc.startsWith("https://")) {
                    loc
                } else {
                    URL(URL(current), loc).toString()
                }
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many HTTP redirects")
    }
}
