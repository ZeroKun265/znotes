package com.zerokun265.znotes

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.zerokun265.znotes.core.SpeechModelCatalog
import com.zerokun265.znotes.core.SpeechModelSpec
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages local on-device downloads, verification, and deletion of offline
 * Telegram TinyASR ONNX INT4 speech-to-text models under `filesDir/speech_models/<modelId>/`.
 */
object SpeechModelManager {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val downloadExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "znotes-speech-dl").apply { isDaemon = true }
    }

    fun modelsRoot(context: Context): File = File(context.applicationContext.filesDir, "speech_models")

    fun modelDir(context: Context, modelId: String): File = File(modelsRoot(context), modelId)

    fun modelFile(context: Context, modelId: String, fileName: String): File = File(modelDir(context, modelId), fileName)

    fun isInstalled(context: Context, modelId: String): Boolean {
        val spec = SpeechModelCatalog.byId(modelId) ?: return false
        return spec.files.all { f ->
            val target = modelFile(context, modelId, f.fileName)
            target.isFile && target.length() > 100L
        }
    }

    fun installedModels(context: Context): List<SpeechModelSpec> =
        SpeechModelCatalog.ALL.filter { isInstalled(context, it.id) }

    fun installedSizeBytes(context: Context, modelId: String): Long {
        val dir = modelDir(context, modelId)
        if (!dir.isDirectory) return 0L
        return dir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
    }

    fun deleteModel(context: Context, modelId: String): Boolean {
        SpeechAsrEngine.releaseIfModel(modelId)
        return modelDir(context, modelId).deleteRecursively()
    }

    fun downloadModelAsync(
        context: Context,
        spec: SpeechModelSpec,
        cancelled: AtomicBoolean,
        onProgress: (downloadedBytes: Long, totalBytes: Long, fileName: String) -> Unit,
        onComplete: (Result<Unit>) -> Unit
    ) {
        val appCtx = context.applicationContext
        downloadExecutor.execute {
            val res = runCatching {
                val dir = modelDir(appCtx, spec.id).apply { mkdirs() }
                val totalExpected = spec.files.sumOf { it.approxBytes }.coerceAtLeast(1L)
                var completedBefore = 0L

                for (fileSpec in spec.files) {
                    if (cancelled.get()) throw IOException("Download cancelled")
                    val target = File(dir, fileSpec.fileName)
                    if (target.isFile && target.length() > 100L) {
                        completedBefore += target.length()
                        mainHandler.post { onProgress(completedBefore, totalExpected, fileSpec.fileName) }
                        continue
                    }
                    val tmp = File(dir, "${fileSpec.fileName}.tmp")
                    try {
                        downloadFileStreaming(fileSpec.url, tmp, cancelled) { written ->
                            mainHandler.post { onProgress(completedBefore + written, totalExpected, fileSpec.fileName) }
                        }
                        if (target.exists()) target.delete()
                        if (!tmp.renameTo(target)) {
                            tmp.copyTo(target, overwrite = true)
                            tmp.delete()
                        }
                        completedBefore += target.length()
                    } catch (t: Throwable) {
                        runCatching { tmp.delete() }
                        throw t
                    }
                }
            }
            mainHandler.post { onComplete(res) }
        }
    }

    private fun downloadFileStreaming(
        urlStr: String,
        dest: File,
        cancelled: AtomicBoolean,
        onBytes: (Long) -> Unit
    ) {
        var currentUrl = urlStr
        var conn: HttpURLConnection? = null
        for (hop in 0..5) {
            val u = URL(currentUrl)
            val c = (u.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "ZNotes-Android/0.4")
            }
            val code = c.responseCode
            if (code in setOf(301, 302, 303, 307, 308) && hop < 5) {
                val loc = c.getHeaderField("Location")
                c.disconnect()
                if (!loc.isNullOrBlank()) {
                    currentUrl = URL(u, loc).toString()
                    continue
                }
            }
            if (code !in 200..299) {
                c.disconnect()
                throw IOException("Download failed (HTTP $code) for $urlStr")
            }
            conn = c
            break
        }
        val activeConn = conn ?: throw IOException("Too many redirects downloading $urlStr")
        try {
            activeConn.inputStream.use { inp ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(16_384)
                    var total = 0L
                    var lastReport = 0L
                    while (true) {
                        if (cancelled.get()) throw IOException("Download cancelled")
                        val n = inp.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        total += n
                        if (total - lastReport >= 65_536L) {
                            lastReport = total
                            onBytes(total)
                        }
                    }
                    onBytes(total)
                }
            }
        } finally {
            activeConn.disconnect()
        }
    }
}
