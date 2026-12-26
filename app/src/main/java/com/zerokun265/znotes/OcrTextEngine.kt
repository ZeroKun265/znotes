package com.zerokun265.znotes

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import com.zerokun265.znotes.core.OcrFuzzyCleaner
import com.zerokun265.znotes.core.OcrModelCatalog
import com.zerokun265.znotes.core.OcrTokenizers
import com.zerokun265.znotes.core.OcrWordSpan
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.roundToInt

data class TextOcrResult(
    val rawText: String,
    val cleanedText: String,
    val avgConfidence: Float,
    val elapsedMs: Long,
    val modelId: String,
    val lineCount: Int
)

/**
 * Offline ONNX Runtime handwriting & image text OCR engine (PP-OCRv5 Mobile).
 * Runs 100% locally on CPU with pure-Kotlin DBNet text-line detection (zero OpenCV),
 * CTC greedy recognition, per-word confidence scoring, and configurable [OcrFuzzyCleaner].
 */
object OcrTextEngine {

    private var cachedModelId: String? = null
    private var detSession: OrtSession? = null
    private var recSession: OrtSession? = null
    private var cachedDict: List<String> = emptyList()

    @Synchronized
    fun releaseIfModel(modelId: String) {
        if (cachedModelId == modelId) release()
    }

    @Synchronized
    fun release() {
        runCatching { detSession?.close() }
        runCatching { recSession?.close() }
        detSession = null
        recSession = null
        cachedModelId = null
        cachedDict = emptyList()
    }

    @Synchronized
    private fun ensureLoaded(context: Context, modelId: String): Triple<OrtSession, OrtSession, List<String>> {
        if (cachedModelId == modelId && detSession != null && recSession != null) {
            return Triple(detSession!!, recSession!!, cachedDict)
        }
        release()
        val detFile = OcrModelManager.modelFile(context, modelId, "det.onnx")
        val recFile = OcrModelManager.modelFile(context, modelId, "rec.onnx")
        val dictFile = OcrModelManager.modelFile(context, modelId, "dict.txt")
        if (!detFile.isFile || !recFile.isFile || !dictFile.isFile) {
            throw IllegalStateException("OCR text model '$modelId' is not downloaded")
        }
        val env = OrtEnvironment.getEnvironment()
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        var det: OrtSession? = null
        var rec: OrtSession? = null
        try {
            OrtSession.SessionOptions().use { opts ->
                opts.setIntraOpNumThreads(threads)
                opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                det = env.createSession(detFile.absolutePath, opts)
                rec = env.createSession(recFile.absolutePath, opts)
            }
        } catch (t: Throwable) {
            runCatching { det?.close() }
            runCatching { rec?.close() }
            throw t
        }
        val dict = dictFile.readLines(Charsets.UTF_8)
        detSession = det
        recSession = rec
        cachedDict = dict
        cachedModelId = modelId
        return Triple(det!!, rec!!, dict)
    }

    /**
     * Recognizes text inside [sourceBitmap] (expected white-background RGB bitmap).
     * Must be called from a background thread. Synchronized with [release] / [releaseIfModel]
     * so deleting or switching models can never close an active native OrtSession mid-run.
     */
    @Synchronized
    fun recognize(
        context: Context,
        sourceBitmap: Bitmap,
        modelId: String = OcrModelCatalog.ID_PPOCR_LATIN,
        fuzzyLevel: Int = 2,
        language: String = "auto",
        customShorthands: Map<String, String> = OcrFuzzyCleaner.DEFAULT_SHORTHANDS
    ): TextOcrResult {
        val t0 = SystemClock.elapsedRealtime()
        val (det, rec, dict) = ensureLoaded(context, modelId)

        val boxes = detectTextBoxes(det, sourceBitmap).ifEmpty {
            // Fallback: treat entire crop as a single text line (great for single-word crops!)
            listOf(Rect(0, 0, sourceBitmap.width, sourceBitmap.height))
        }

        val ordered = sortBoxesReadingOrder(boxes)
        val rawLines = ArrayList<String>(ordered.size)
        val wordLines = ArrayList<List<OcrWordSpan>>(ordered.size)
        var confSum = 0f
        var confCount = 0

        for (box in ordered) {
            val crop = safeCrop(sourceBitmap, box) ?: continue
            try {
                val res = recognizeLine(rec, dict, crop)
                if (res.text.isNotBlank()) {
                    rawLines.add(res.text)
                    wordLines.add(res.words)
                    confSum += res.confidence
                    confCount++
                }
            } finally {
                if (crop !== sourceBitmap) crop.recycle()
            }
        }

        val rawJoined = rawLines.joinToString("\n")
        val cleanedJoined = OcrFuzzyCleaner.cleanLines(
            lines = wordLines,
            level = fuzzyLevel,
            language = language,
            customShorthands = customShorthands
        )
        val elapsed = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
        return TextOcrResult(
            rawText = rawJoined,
            cleanedText = cleanedJoined,
            avgConfidence = if (confCount > 0) confSum / confCount else 0f,
            elapsedMs = elapsed,
            modelId = modelId,
            lineCount = rawLines.size
        )
    }

    /** Runs PP-OCRv5 DBNet detection and extracts unclipped bounding boxes via connected components. */
    private fun detectTextBoxes(det: OrtSession, src: Bitmap): List<Rect> {
        val maxSide = 960
        val scale = if (maxOf(src.width, src.height) > maxSide) {
            maxSide.toFloat() / maxOf(src.width, src.height)
        } else 1f
        val detW = (((src.width * scale) / 32f).roundToInt().coerceAtLeast(1) * 32).coerceAtMost(maxSide)
        val detH = (((src.height * scale) / 32f).roundToInt().coerceAtLeast(1) * 32).coerceAtMost(maxSide)

        val resized = Bitmap.createScaledBitmap(src, detW, detH, true)
        val pixels = IntArray(detW * detH)
        resized.getPixels(pixels, 0, detW, 0, 0, detW, detH)
        if (resized !== src) resized.recycle()

        // PaddleOCR DBNet normalization: BGR order, ImageNet mean/std
        val meanB = 0.485f; val meanG = 0.456f; val meanR = 0.406f
        val stdB = 0.229f; val stdG = 0.224f; val stdR = 0.225f
        val plane = detW * detH
        val inputData = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val px = pixels[i]
            val r = ((px ushr 16) and 0xFF) / 255f
            val g = ((px ushr 8) and 0xFF) / 255f
            val b = (px and 0xFF) / 255f
            inputData[i] = (b - meanB) / stdB
            inputData[plane + i] = (g - meanG) / stdG
            inputData[2 * plane + i] = (r - meanR) / stdR
        }

        val env = OrtEnvironment.getEnvironment()
        val inputName = det.inputNames.first()
        val probMap: FloatArray
        val outH: Int
        val outW: Int
        OnnxTensor.createTensor(env, FloatBuffer.wrap(inputData), longArrayOf(1, 3, detH.toLong(), detW.toLong())).use { tensor ->
            det.run(mapOf(inputName to tensor)).use { results ->
                val outTensor = results[0] as OnnxTensor
                val shape = outTensor.info.shape
                outH = shape[shape.size - 2].toInt()
                outW = shape[shape.size - 1].toInt()
                val fb = outTensor.floatBuffer
                probMap = FloatArray(fb.remaining())
                fb.get(probMap)
            }
        }

        return extractBoxesFromProbMap(probMap, outW, outH, src.width, src.height)
    }

    /** Pure-Kotlin BFS connected components on the DBNet probability map with DB-style box unclipping. */
    private fun extractBoxesFromProbMap(
        prob: FloatArray,
        mapW: Int,
        mapH: Int,
        origW: Int,
        origH: Int,
        binThresh: Float = 0.28f,
        boxThresh: Float = 0.45f
    ): List<Rect> {
        val total = mapW * mapH
        if (total <= 0 || prob.size < total) return emptyList()
        val visited = BooleanArray(total)
        val queue = IntArray(total)
        val sx = origW.toFloat() / mapW.toFloat()
        val sy = origH.toFloat() / mapH.toFloat()
        val boxes = ArrayList<Rect>()

        for (idx in 0 until total) {
            if (visited[idx] || prob[idx] < binThresh) continue
            var head = 0
            var tail = 0
            queue[tail++] = idx
            visited[idx] = true

            var minX = idx % mapW
            var maxX = minX
            var minY = idx / mapW
            var maxY = minY
            var sumProb = 0f
            var count = 0

            while (head < tail) {
                val cur = queue[head++]
                val cx = cur % mapW
                val cy = cur / mapW
                sumProb += prob[cur]
                count++
                if (cx < minX) minX = cx
                if (cx > maxX) maxX = cx
                if (cy < minY) minY = cy
                if (cy > maxY) maxY = cy

                if (cx > 0) {
                    val n = cur - 1
                    if (!visited[n] && prob[n] >= binThresh) { visited[n] = true; queue[tail++] = n }
                }
                if (cx + 1 < mapW) {
                    val n = cur + 1
                    if (!visited[n] && prob[n] >= binThresh) { visited[n] = true; queue[tail++] = n }
                }
                if (cy > 0) {
                    val n = cur - mapW
                    if (!visited[n] && prob[n] >= binThresh) { visited[n] = true; queue[tail++] = n }
                }
                if (cy + 1 < mapH) {
                    val n = cur + mapW
                    if (!visited[n] && prob[n] >= binThresh) { visited[n] = true; queue[tail++] = n }
                }
            }

            val bw = maxX - minX + 1
            val bh = maxY - minY + 1
            if (count < 8 || bw < 3 || bh < 3) continue
            if (sumProb / count < boxThresh) continue

            // DBNet shrinks ground-truth boxes inward; unclip outward proportionally to box height
            val unclipY = (bh * 0.34f).coerceAtLeast(2f)
            val unclipX = (bh * 0.42f).coerceAtLeast(3f)
            val l = ((minX - unclipX) * sx).toInt().coerceIn(0, origW - 1)
            val t = ((minY - unclipY) * sy).toInt().coerceIn(0, origH - 1)
            val r = ((maxX + 1 + unclipX) * sx).toInt().coerceIn(l + 1, origW)
            val b = ((maxY + 1 + unclipY) * sy).toInt().coerceIn(t + 1, origH)
            if (r - l >= 6 && b - t >= 6) {
                boxes.add(Rect(l, t, r, b))
            }
        }
        return boxes
    }

    /** Sorts detected text boxes top-to-bottom, grouping boxes on the same visual line left-to-right. */
    private fun sortBoxesReadingOrder(boxes: List<Rect>): List<Rect> {
        if (boxes.size <= 1) return boxes
        val sortedByY = boxes.sortedBy { it.centerY() }
        val lines = ArrayList<MutableList<Rect>>()
        for (box in sortedByY) {
            val h = box.height().coerceAtLeast(8)
            val targetLine = lines.firstOrNull { line ->
                val ref = line.first()
                kotlin.math.abs(box.centerY() - ref.centerY()) < maxOf(h, ref.height()) * 0.55f
            }
            if (targetLine != null) targetLine.add(box)
            else lines.add(mutableListOf(box))
        }
        val out = ArrayList<Rect>(boxes.size)
        for (line in lines) {
            line.sortBy { it.left }
            // Merge boxes on the exact same line that are horizontally close into a cleaner single line crop
            var cur = Rect(line[0])
            for (i in 1 until line.size) {
                val nxt = line[i]
                val gap = nxt.left - cur.right
                val lineH = maxOf(cur.height(), nxt.height())
                if (gap <= lineH * 1.15f) {
                    cur.union(nxt)
                } else {
                    out.add(cur)
                    cur = Rect(nxt)
                }
            }
            out.add(cur)
        }
        return out
    }

    private fun safeCrop(src: Bitmap, rect: Rect): Bitmap? {
        val l = rect.left.coerceIn(0, src.width - 1)
        val t = rect.top.coerceIn(0, src.height - 1)
        val w = (rect.right - l).coerceIn(1, src.width - l)
        val h = (rect.bottom - t).coerceIn(1, src.height - t)
        if (w < 4 || h < 4) return null
        return Bitmap.createBitmap(src, l, t, w, h)
    }

    /** Runs PP-OCRv5 Mobile text recognition on a single cropped line image. */
    private fun recognizeLine(
        rec: OrtSession,
        dict: List<String>,
        crop: Bitmap
    ): com.zerokun265.znotes.core.CtcDecodeResult {
        val inputName = rec.inputNames.first()
        val infoShape = (rec.inputInfo[inputName]?.info as? TensorInfo)?.shape
        // Auto-detect exact expected recognition height (48 for PP-OCRv5, 32 for v3/v4)
        val recH = infoShape?.getOrNull(2)?.toInt()?.takeIf { it in 24..64 } ?: 48
        val ratio = crop.width.toFloat() / crop.height.coerceAtLeast(1).toFloat()
        val targetW = ceil(recH * ratio).toInt().coerceIn(32, 1600)
        // Slight right white padding avoids clipping the final character in CTC
        val padW = (targetW + 8).coerceAtMost(1600)

        val canvasBmp = Bitmap.createBitmap(padW, recH, Bitmap.Config.ARGB_8888)
        val c = Canvas(canvasBmp)
        c.drawColor(Color.WHITE)
        val scaled = Bitmap.createScaledBitmap(crop, targetW, recH, true)
        c.drawBitmap(scaled, 0f, 0f, null)
        if (scaled !== crop) scaled.recycle()

        val pixels = IntArray(padW * recH)
        canvasBmp.getPixels(pixels, 0, padW, 0, 0, padW, recH)
        canvasBmp.recycle()

        val plane = padW * recH
        val inputData = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val px = pixels[i]
            val r = ((px ushr 16) and 0xFF) / 255f
            val g = ((px ushr 8) and 0xFF) / 255f
            val b = (px and 0xFF) / 255f
            inputData[i] = (b - 0.5f) / 0.5f
            inputData[plane + i] = (g - 0.5f) / 0.5f
            inputData[2 * plane + i] = (r - 0.5f) / 0.5f
        }

        val env = OrtEnvironment.getEnvironment()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(inputData), longArrayOf(1, 3, recH.toLong(), padW.toLong())).use { tensor ->
            rec.run(mapOf(inputName to tensor)).use { results ->
                val outTensor = results[0] as OnnxTensor
                val shape = outTensor.info.shape
                val timeSteps = shape[shape.size - 2].toInt()
                val numClasses = shape[shape.size - 1].toInt()
                val fb = outTensor.floatBuffer
                val flat = FloatArray(fb.remaining())
                fb.get(flat)
                return OcrTokenizers.decodeCtcGreedy(flat, timeSteps, numClasses, dict)
            }
        }
    }
}
