package com.zerokun265.znotes

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import com.zerokun265.znotes.core.OcrModelCatalog
import com.zerokun265.znotes.core.OcrTokenizers
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.roundToInt

data class MathOcrResult(
    val latex: String,
    val elapsedMs: Long,
    val modelId: String,
    val tokenCount: Int
)

/**
 * Offline ONNX Runtime Math-to-LaTeX recognition engine supporting:
 * - **Pix2Text MFR 1.5** (`encoder_model.onnx` + `decoder_model.onnx` + ByteLevel BPE)
 * - **TeXlet INT8** (`encoder.onnx` + KV-cached `decoder.onnx` + Atom vocab)
 *
 * Runs 100% locally on CPU with autoregressive greedy decoding and loop detection.
 */
object OcrMathEngine {

    private var cachedModelId: String? = null
    private var encSession: OrtSession? = null
    private var decSession: OrtSession? = null
    private var decPastSession: OrtSession? = null
    private var hfVocab: Map<Int, String> = emptyMap()
    private var texletVocab: List<String> = emptyList()

    @Synchronized
    fun releaseIfModel(modelId: String) {
        if (cachedModelId == modelId) release()
    }

    @Synchronized
    fun release() {
        runCatching { encSession?.close() }
        runCatching { decSession?.close() }
        runCatching { decPastSession?.close() }
        encSession = null
        decSession = null
        decPastSession = null
        cachedModelId = null
        hfVocab = emptyMap()
        texletVocab = emptyList()
    }

    @Synchronized
    private fun ensureLoaded(context: Context, modelId: String): Pair<OrtSession, OrtSession> {
        if (cachedModelId == modelId && encSession != null && decSession != null) {
            return encSession!! to decSession!!
        }
        release()
        val env = OrtEnvironment.getEnvironment()
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        try {
            OrtSession.SessionOptions().use { opts ->
                opts.setIntraOpNumThreads(threads)
                opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)

                if (modelId == OcrModelCatalog.ID_TEXLET_INT8) {
                    val encF = OcrModelManager.modelFile(context, modelId, "encoder.onnx")
                    val decF = OcrModelManager.modelFile(context, modelId, "decoder.onnx")
                    val tokF = OcrModelManager.modelFile(context, modelId, "tokenizer_meta.json")
                    if (!encF.isFile || !decF.isFile || !tokF.isFile) {
                        throw IllegalStateException("Math OCR model '$modelId' is not downloaded")
                    }
                    encSession = env.createSession(encF.absolutePath, opts)
                    decSession = env.createSession(decF.absolutePath, opts)
                    texletVocab = OcrTokenizers.parseTexletVocab(tokF.readText(Charsets.UTF_8))
                    hfVocab = emptyMap()
                } else if (modelId == OcrModelCatalog.ID_UNIMERNET_SMALL) {
                    val encF = OcrModelManager.modelFile(context, modelId, "encoder_model.onnx")
                    val decF = OcrModelManager.modelFile(context, modelId, "decoder_model.onnx")
                    val decPastF = OcrModelManager.modelFile(context, modelId, "decoder_with_past_model.onnx")
                    val tokF = OcrModelManager.modelFile(context, modelId, "tokenizer.json")
                    if (!encF.isFile || !decF.isFile || !decPastF.isFile || !tokF.isFile) {
                        throw IllegalStateException("Math OCR model '$modelId' is not downloaded")
                    }
                    encSession = env.createSession(encF.absolutePath, opts)
                    decSession = env.createSession(decF.absolutePath, opts)
                    decPastSession = env.createSession(decPastF.absolutePath, opts)
                    hfVocab = OcrTokenizers.parseHfTokenizerVocab(tokF.readText(Charsets.UTF_8))
                    texletVocab = emptyList()
                } else {
                    val encF = OcrModelManager.modelFile(context, modelId, "encoder_model.onnx")
                    val decF = OcrModelManager.modelFile(context, modelId, "decoder_model.onnx")
                    val tokF = OcrModelManager.modelFile(context, modelId, "tokenizer.json")
                    if (!encF.isFile || !decF.isFile || !tokF.isFile) {
                        throw IllegalStateException("Math OCR model '$modelId' is not downloaded")
                    }
                    encSession = env.createSession(encF.absolutePath, opts)
                    decSession = env.createSession(decF.absolutePath, opts)
                    hfVocab = OcrTokenizers.parseHfTokenizerVocab(tokF.readText(Charsets.UTF_8))
                    texletVocab = emptyList()
                }
            }
        } catch (t: Throwable) {
            release()
            throw t
        }
        cachedModelId = modelId
        return encSession!! to decSession!!
    }

    /**
     * Converts a formula bitmap into LaTeX using the selected local ONNX model.
     * Must be called from a background thread. Synchronized with [release] / [releaseIfModel]
     * so deleting or switching models never closes an active native OrtSession mid-run.
     */
    @Synchronized
    fun recognize(
        context: Context,
        sourceBitmap: Bitmap,
        modelId: String = OcrModelCatalog.ID_PIX2TEXT_MFR,
        maxTokens: Int = 256
    ): MathOcrResult {
        val t0 = SystemClock.elapsedRealtime()
        val (enc, dec) = ensureLoaded(context, modelId)
        val (latex, count) = when (modelId) {
            OcrModelCatalog.ID_TEXLET_INT8 -> runTexlet(enc, dec, sourceBitmap, maxTokens)
            OcrModelCatalog.ID_UNIMERNET_SMALL -> {
                val past = decPastSession ?: throw IllegalStateException("UniMERNet decoder_with_past_model not loaded")
                runUniMerNet(enc, dec, past, sourceBitmap, maxTokens)
            }
            else -> runPix2Text(enc, dec, sourceBitmap, maxTokens)
        }
        val elapsed = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
        return MathOcrResult(
            latex = latex,
            elapsedMs = elapsed,
            modelId = modelId,
            tokenCount = count
        )
    }

    /** Pix2Text MFR 1.5 (DeiT 384×384 RGB encoder + TrOCR decoder, use_cache=false). */
    private fun runPix2Text(
        enc: OrtSession,
        dec: OrtSession,
        src: Bitmap,
        maxTokens: Int
    ): Pair<String, Int> {
        val env = OrtEnvironment.getEnvironment()
        val size = 384
        val resized = Bitmap.createScaledBitmap(src, size, size, true)
        val pixels = IntArray(size * size)
        resized.getPixels(pixels, 0, size, 0, 0, size, size)
        if (resized !== src) resized.recycle()

        val plane = size * size
        val inputData = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val px = pixels[i]
            val r = ((px ushr 16) and 0xFF) / 255f
            val g = ((px ushr 8) and 0xFF) / 255f
            val b = (px and 0xFF) / 255f
            inputData[i] = (r - 0.5f) / 0.5f
            inputData[plane + i] = (g - 0.5f) / 0.5f
            inputData[2 * plane + i] = (b - 0.5f) / 0.5f
        }

        val encInName = enc.inputNames.first()
        val encHiddenData: FloatArray
        val encHiddenShape: LongArray
        OnnxTensor.createTensor(env, FloatBuffer.wrap(inputData), longArrayOf(1, 3, size.toLong(), size.toLong())).use { pixTensor ->
            enc.run(mapOf(encInName to pixTensor)).use { encOut ->
                val hiddenTensor = encOut[0] as OnnxTensor
                encHiddenShape = hiddenTensor.info.shape
                val fb = hiddenTensor.floatBuffer
                encHiddenData = FloatArray(fb.remaining())
                fb.get(encHiddenData)
            }
        }

        val decInNames = dec.inputNames
        val idsKey = decInNames.firstOrNull { it.contains("input_ids", ignoreCase = true) } ?: decInNames.first()
        val encKey = decInNames.firstOrNull { it.contains("encoder", ignoreCase = true) }
            ?: decInNames.first { it != idsKey }

        val generated = ArrayList<Int>(64)
        generated.add(1) // decoder_start_token_id = 1 (<s>)
        val eosId = 2

        OnnxTensor.createTensor(env, FloatBuffer.wrap(encHiddenData), encHiddenShape).use { encHiddenTensor ->
            for (step in 0 until maxTokens) {
                val idArr = LongArray(generated.size) { generated[it].toLong() }
                val nextToken: Int = OnnxTensor.createTensor(
                    env, LongBuffer.wrap(idArr), longArrayOf(1, idArr.size.toLong())
                ).use { idsTensor ->
                    dec.run(mapOf(idsKey to idsTensor, encKey to encHiddenTensor)).use { decOut ->
                        val logitsTensor = decOut[0] as OnnxTensor
                        val shape = logitsTensor.info.shape
                        val seqLen = shape[1].toInt()
                        val vocabSize = shape[2].toInt()
                        val fb = logitsTensor.floatBuffer
                        val lastOffset = (seqLen - 1) * vocabSize
                        var bestId = eosId
                        var bestScore = -Float.MAX_VALUE
                        for (v in 0 until vocabSize) {
                            val s = fb.get(lastOffset + v)
                            if (s > bestScore) {
                                bestScore = s
                                bestId = v
                            }
                        }
                        bestId
                    }
                }
                if (nextToken == eosId) break
                generated.add(nextToken)
                if (OcrTokenizers.isRepetitionLoop(generated)) break
            }
        }

        val latex = OcrTokenizers.decodeByteLevelBpe(generated, hfVocab)
        return latex to (generated.size - 1).coerceAtLeast(0)
    }

    /**
     * UniMERNet Small INT8 (192×672 wide-aspect Donut/Swin encoder + split Optimum KV-cached
     * MBart ByteLevel-BPE decoder: `decoder_model` for step 0 and `decoder_with_past_model`
     * for O(1) autoregressive steps 1..N).
     */
    private fun runUniMerNet(
        enc: OrtSession,
        decInit: OrtSession,
        decPast: OrtSession,
        src: Bitmap,
        maxTokens: Int
    ): Pair<String, Int> {
        val env = OrtEnvironment.getEnvironment()
        val targetH = 192
        val targetW = 672

        // Aspect-preserving fit inside 672×192 centered with official black padding
        val scale = minOf(targetW.toFloat() / src.width.coerceAtLeast(1), targetH.toFloat() / src.height.coerceAtLeast(1))
        val drawW = (src.width * scale).roundToInt().coerceIn(1, targetW)
        val drawH = (src.height * scale).roundToInt().coerceIn(1, targetH)
        val canvasBmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val c = Canvas(canvasBmp)
        c.drawColor(Color.BLACK)
        val scaled = Bitmap.createScaledBitmap(src, drawW, drawH, true)
        c.drawBitmap(scaled, (targetW - drawW) * 0.5f, (targetH - drawH) * 0.5f, null)
        if (scaled !== src) scaled.recycle()

        val pixels = IntArray(targetW * targetH)
        canvasBmp.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
        canvasBmp.recycle()

        // Official UniMERNet preprocessing: grayscale + (gray - 0.7931) / 0.1738 replicated across 3 channels
        val uniMean = 0.7931f
        val uniStd = 0.1738f
        val plane = targetW * targetH
        val inputData = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val px = pixels[i]
            val r = ((px ushr 16) and 0xFF)
            val g = ((px ushr 8) and 0xFF)
            val b = (px and 0xFF)
            val gray = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
            val norm = (gray - uniMean) / uniStd
            inputData[i] = norm
            inputData[plane + i] = norm
            inputData[2 * plane + i] = norm
        }

        val encInName = enc.inputNames.first()
        val encHiddenData: FloatArray
        val encHiddenShape: LongArray
        OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(inputData),
            longArrayOf(1, 3, targetH.toLong(), targetW.toLong())
        ).use { pixTensor ->
            enc.run(mapOf(encInName to pixTensor)).use { encOut ->
                val hiddenTensor = encOut[0] as OnnxTensor
                encHiddenShape = hiddenTensor.info.shape
                val fb = hiddenTensor.floatBuffer
                encHiddenData = FloatArray(fb.remaining())
                fb.get(encHiddenData)
            }
        }

        fun argmaxLastLogit(logitsTensor: OnnxTensor, fallback: Int): Int {
            val fb = logitsTensor.floatBuffer
            val vocabSize = logitsTensor.info.shape.last().toInt()
            val offset = (fb.remaining() - vocabSize).coerceAtLeast(0)
            var bestId = fallback
            var bestScore = -Float.MAX_VALUE
            for (v in 0 until vocabSize) {
                val s = fb.get(offset + v)
                if (s > bestScore) {
                    bestScore = s
                    bestId = v
                }
            }
            return bestId
        }

        fun copyTensor(t: OnnxTensor): OnnxTensor {
            val fb = t.floatBuffer
            val arr = FloatArray(fb.remaining())
            fb.get(arr)
            return OnnxTensor.createTensor(env, FloatBuffer.wrap(arr), t.info.shape)
        }

        val eosId = 2
        val generated = ArrayList<Int>(64)
        val crossKv = LinkedHashMap<String, OnnxTensor>()
        var selfKv = LinkedHashMap<String, OnnxTensor>()

        try {
            // Step 0: run `decoder_model` with static input_ids=[1, 1] (BOS=0) + encoder_hidden_states
            val initOutNames = decInit.outputNames.toList()
            val initIdsKey = decInit.inputNames.firstOrNull { it.contains("input_ids", ignoreCase = true) } ?: "input_ids"
            val initEncKey = decInit.inputNames.firstOrNull { it.contains("encoder_hidden", ignoreCase = true) } ?: "encoder_hidden_states"

            var nextToken = eosId
            OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(0L)), longArrayOf(1, 1)).use { bosTensor ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(encHiddenData), encHiddenShape).use { encHiddenTensor ->
                    decInit.run(mapOf(initIdsKey to bosTensor, initEncKey to encHiddenTensor)).use { initOut ->
                        val logits = initOut.get("logits").orElse(initOut[0]) as OnnxTensor
                        nextToken = argmaxLastLogit(logits, eosId)
                        for (outName in initOutNames) {
                            if (outName == "logits") continue
                            val pastName = outName.replaceFirst("present.", "past_key_values.")
                            val t = initOut.get(outName).orElse(null) as? OnnxTensor ?: continue
                            val copied = copyTensor(t)
                            if (pastName.contains(".encoder.")) {
                                crossKv[pastName] = copied
                            } else {
                                selfKv[pastName] = copied
                            }
                        }
                    }
                }
            }

            // Steps 1..N: fast O(1) KV-cached decoding via `decoder_with_past_model`
            val pastOutNames = decPast.outputNames.toList()
            val pastIdsKey = decPast.inputNames.firstOrNull { it.contains("input_ids", ignoreCase = true) } ?: "input_ids"
            var step = 0
            while (nextToken != eosId && step < maxTokens) {
                generated.add(nextToken)
                if (OcrTokenizers.isRepetitionLoop(generated)) break
                step++
                if (step >= maxTokens) break

                val feeds = HashMap<String, OnnxTensor>(crossKv.size + selfKv.size + 1)
                feeds.putAll(crossKv)
                feeds.putAll(selfKv)
                val nextSelfKv = LinkedHashMap<String, OnnxTensor>(selfKv.size)
                try {
                    OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(nextToken.toLong())), longArrayOf(1, 1)).use { idTensor ->
                        feeds[pastIdsKey] = idTensor
                        decPast.run(feeds).use { pastOut ->
                            val logits = pastOut.get("logits").orElse(pastOut[0]) as OnnxTensor
                            nextToken = argmaxLastLogit(logits, eosId)
                            for (outName in pastOutNames) {
                                if (outName == "logits") continue
                                val pastName = outName.replaceFirst("present.", "past_key_values.")
                                val t = pastOut.get(outName).orElse(null) as? OnnxTensor ?: continue
                                nextSelfKv[pastName] = copyTensor(t)
                            }
                        }
                    }
                } catch (t: Throwable) {
                    nextSelfKv.values.forEach { runCatching { it.close() } }
                    throw t
                }
                selfKv.values.forEach { runCatching { it.close() } }
                selfKv = nextSelfKv
            }
        } finally {
            crossKv.values.forEach { runCatching { it.close() } }
            selfKv.values.forEach { runCatching { it.close() } }
        }

        val latex = OcrTokenizers.decodeByteLevelBpe(generated, hfVocab, skipSpecialIds = (0..22).toSet())
        return latex to generated.size
    }

    /** TeXlet INT8 (384×384 encoder -> cross_k/v + 2-layer KV-cached autoregressive decoder). */
    private fun runTexlet(
        enc: OrtSession,
        dec: OrtSession,
        src: Bitmap,
        maxTokens: Int
    ): Pair<String, Int> {
        val env = OrtEnvironment.getEnvironment()
        val encInName = enc.inputNames.first()
        val encInShape = (enc.inputInfo[encInName]?.info as? TensorInfo)?.shape
        val channels = encInShape?.getOrNull(1)?.toInt()?.takeIf { it == 1 || it == 3 } ?: 1
        val size = encInShape?.getOrNull(2)?.toInt()?.takeIf { it in 128..768 } ?: 384

        val resized = Bitmap.createScaledBitmap(src, size, size, true)
        val pixels = IntArray(size * size)
        resized.getPixels(pixels, 0, size, 0, 0, size, size)
        if (resized !== src) resized.recycle()

        val mean = 0.7931f
        val std = 0.1738f
        val plane = size * size
        val inputData = FloatArray(channels * plane)
        for (i in 0 until plane) {
            val px = pixels[i]
            val r = ((px ushr 16) and 0xFF) / 255f
            val g = ((px ushr 8) and 0xFF) / 255f
            val b = (px and 0xFF) / 255f
            val gray = (0.299f * r + 0.587f * g + 0.114f * b - mean) / std
            if (channels == 1) {
                inputData[i] = gray
            } else {
                inputData[i] = gray
                inputData[plane + i] = gray
                inputData[2 * plane + i] = gray
            }
        }

        val crossTensors = LinkedHashMap<String, OnnxTensor>()
        try {
            OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(inputData),
                longArrayOf(1, channels.toLong(), size.toLong(), size.toLong())
            ).use { pixTensor ->
                enc.run(mapOf(encInName to pixTensor)).use { encOut ->
                    val outNames = enc.outputNames.toList()
                    for (i in outNames.indices) {
                        val t = encOut[i] as OnnxTensor
                        val fb = t.floatBuffer
                        val copy = FloatArray(fb.remaining())
                        fb.get(copy)
                        crossTensors[outNames[i]] = OnnxTensor.createTensor(env, FloatBuffer.wrap(copy), t.info.shape)
                    }
                }
            }

            // Initialize empty past KV tensors matching decoder's expected past_k_i / past_v_i inputs
            var pastTensors = LinkedHashMap<String, OnnxTensor>()
            for (name in dec.inputNames) {
                if (name.startsWith("past_")) {
                    val tShape = (dec.inputInfo[name]?.info as? TensorInfo)?.shape
                    val heads = tShape?.getOrNull(1)?.takeIf { it > 0 } ?: 16L
                    val headDim = tShape?.getOrNull(3)?.takeIf { it > 0 } ?: 24L
                    pastTensors[name] = OnnxTensor.createTensor(
                        env,
                        FloatBuffer.wrap(FloatArray(0)),
                        longArrayOf(1, heads, 0, headDim)
                    )
                }
            }

            val generated = ArrayList<Int>(64)
            var curToken = 0 // TeXlet bos = 0
            val eosId = 2
            val decOutNames = dec.outputNames.toList()

            try {
                for (step in 0 until maxTokens) {
                    val inputs = HashMap<String, OnnxTensor>(crossTensors.size + pastTensors.size + 1)
                    inputs.putAll(crossTensors)
                    inputs.putAll(pastTensors)
                    var nextToken = eosId
                    val nextPast = LinkedHashMap<String, OnnxTensor>()
                    try {
                        OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(curToken.toLong())), longArrayOf(1, 1)).use { idTensor ->
                            inputs["input_ids"] = idTensor
                            dec.run(inputs).use { decOut ->
                                val logitsTensor = decOut[0] as OnnxTensor
                                val fb = logitsTensor.floatBuffer
                                val vocabSize = logitsTensor.info.shape.last().toInt()
                                val offset = fb.remaining() - vocabSize
                                var bestScore = -Float.MAX_VALUE
                                for (v in 0 until vocabSize) {
                                    val s = fb.get(offset + v)
                                    if (s > bestScore) {
                                        bestScore = s
                                        nextToken = v
                                    }
                                }
                                for (idx in 1 until decOutNames.size) {
                                    val outName = decOutNames[idx]
                                    val pastName = outName.replaceFirst("present_", "past_")
                                    val pt = decOut[idx] as OnnxTensor
                                    val pfb = pt.floatBuffer
                                    val arr = FloatArray(pfb.remaining())
                                    pfb.get(arr)
                                    nextPast[pastName] = OnnxTensor.createTensor(env, FloatBuffer.wrap(arr), pt.info.shape)
                                }
                            }
                        }
                    } catch (t: Throwable) {
                        nextPast.values.forEach { runCatching { it.close() } }
                        throw t
                    }

                    pastTensors.values.forEach { runCatching { it.close() } }
                    pastTensors = nextPast

                    if (nextToken == eosId) break
                    generated.add(nextToken)
                    curToken = nextToken
                    if (OcrTokenizers.isRepetitionLoop(generated)) break
                }
            } finally {
                pastTensors.values.forEach { runCatching { it.close() } }
            }

            val latex = OcrTokenizers.decodeTexletAtoms(generated, texletVocab)
            return latex to generated.size
        } finally {
            crossTensors.values.forEach { runCatching { it.close() } }
        }
    }
}
