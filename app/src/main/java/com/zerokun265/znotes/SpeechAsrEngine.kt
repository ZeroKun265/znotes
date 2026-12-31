package com.zerokun265.znotes

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import com.zerokun265.znotes.core.TinyAsrConfig
import com.zerokun265.znotes.core.TinyAsrCore
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer

data class SpeechTranscriptResult(
    val text: String,
    val language: String,
    val elapsedMs: Long
)

/**
 * Offline on-device Speech-to-Text engine powered by Telegram TinyASR ONNX INT4 models
 * via ONNX Runtime (`encoder.int4.onnx`, `decoder.int4.onnx`, `joiner.int4.onnx`) and
 * Android's built-in [MediaExtractor]/[MediaCodec] AAC-to-PCM decoder.
 *
 * Supports both Stateless RNN-T (`en-es-it-pt`) and LSTM TDT (`fr-de`, `en-ru-uk`) variants,
 * with automatic silence-aware chunking for long lecture recordings.
 */
object SpeechAsrEngine {

    private var cachedModelId: String? = null
    private var encSession: OrtSession? = null
    private var decSession: OrtSession? = null
    private var joinSession: OrtSession? = null
    private var cachedConfig: TinyAsrConfig = TinyAsrConfig()
    private var cachedTokens: List<String> = emptyList()

    @Synchronized
    fun releaseIfModel(modelId: String) {
        if (cachedModelId == modelId) release()
    }

    @Synchronized
    fun release() {
        runCatching { encSession?.close() }
        runCatching { decSession?.close() }
        runCatching { joinSession?.close() }
        encSession = null
        decSession = null
        joinSession = null
        cachedModelId = null
        cachedTokens = emptyList()
    }

    @Synchronized
    private fun ensureLoaded(context: Context, modelId: String) {
        if (cachedModelId == modelId && encSession != null && decSession != null && joinSession != null) return
        release()
        val encF = SpeechModelManager.modelFile(context, modelId, "encoder.int4.onnx")
        val decF = SpeechModelManager.modelFile(context, modelId, "decoder.int4.onnx")
        val joinF = SpeechModelManager.modelFile(context, modelId, "joiner.int4.onnx")
        val cfgF = SpeechModelManager.modelFile(context, modelId, "config.json")
        val tokF = SpeechModelManager.modelFile(context, modelId, "tokens.json")
        if (!encF.isFile || !decF.isFile || !joinF.isFile || !cfgF.isFile || !tokF.isFile) {
            throw IllegalStateException("Speech model '$modelId' is not downloaded")
        }
        val env = OrtEnvironment.getEnvironment()
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        try {
            OrtSession.SessionOptions().use { opts ->
                opts.setIntraOpNumThreads(threads)
                opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                encSession = env.createSession(encF.absolutePath, opts)
                decSession = env.createSession(decF.absolutePath, opts)
                joinSession = env.createSession(joinF.absolutePath, opts)
            }
            cachedConfig = TinyAsrCore.parseConfig(cfgF.readText(Charsets.UTF_8))
            cachedTokens = TinyAsrCore.parseTokens(tokF.readText(Charsets.UTF_8))
            cachedModelId = modelId
        } catch (t: Throwable) {
            release()
            throw t
        }
    }

    /**
     * Transcribes compressed audio bytes (`.m4a`/AAC/WAV/MP3) offline on a background thread.
     */
    @Synchronized
    fun transcribe(
        context: Context,
        audioBytes: ByteArray,
        modelId: String,
        languageCode: String,
        onChunkProgress: (chunkIndex: Int, totalChunks: Int) -> Unit = { _, _ -> }
    ): SpeechTranscriptResult {
        val t0 = SystemClock.elapsedRealtime()
        ensureLoaded(context, modelId)
        val enc = encSession!!
        val dec = decSession!!
        val join = joinSession!!
        val cfg = cachedConfig
        val tokens = cachedTokens

        val pcm16k = decodeAudioToMono16k(context, audioBytes)
        if (pcm16k.size < TinyAsrCore.SAMPLE_RATE / 10) {
            return SpeechTranscriptResult("", languageCode, SystemClock.elapsedRealtime() - t0)
        }

        val langId = cfg.languageSlots[languageCode.lowercase()] ?: 0
        val langMask = TinyAsrCore.buildLanguageMask(tokens, cfg, languageCode)
        val maxSamples = (cfg.maxAudioSamples - TinyAsrCore.SAMPLE_RATE * 5).coerceIn(160_000, 560_000)
        val chunks = TinyAsrCore.splitAudioIntoChunks(pcm16k, maxChunkSamples = maxSamples)
        val parts = ArrayList<String>(chunks.size)

        chunks.forEachIndexed { idx, (_, chunkPcm) ->
            onChunkProgress(idx + 1, chunks.size)
            val text = transcribeChunk(enc, dec, join, cfg, tokens, langId, langMask, chunkPcm)
            if (text.isNotBlank()) parts.add(text)
        }

        val fullText = parts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
        return SpeechTranscriptResult(
            text = fullText,
            language = languageCode,
            elapsedMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
        )
    }

    private fun transcribeChunk(
        enc: OrtSession,
        dec: OrtSession,
        join: OrtSession,
        cfg: TinyAsrConfig,
        tokens: List<String>,
        langId: Int,
        langMask: BooleanArray,
        pcm16k: FloatArray
    ): String {
        val env = OrtEnvironment.getEnvironment()
        val (flatFeats, numFrames) = TinyAsrCore.extractKaldiVoskFeatures(pcm16k)
        if (numFrames < 4) return ""

        // 1. Run Encoder
        var encOutData = FloatArray(0)
        var encOutLen = 0
        var encDim = 0
        OnnxTensor.createTensor(
            env, FloatBuffer.wrap(flatFeats), longArrayOf(1L, numFrames.toLong(), TinyAsrCore.NUM_MEL_BINS.toLong())
        ).use { featT ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(numFrames.toLong())), longArrayOf(1L)).use { lenT ->
                OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(langId.toLong())), longArrayOf(1L)).use { langT ->
                    val inputs = mapOf(
                        "features" to featT,
                        "features_lens" to lenT,
                        "language_id" to langT
                    )
                    enc.run(inputs).use { encRes ->
                        val outTensor = encRes[0] as OnnxTensor
                        val shape = outTensor.info.shape // [1, T', D]
                        val maxOutFrames = shape[1].toInt()
                        encDim = shape[2].toInt()
                        val fb = outTensor.floatBuffer
                        encOutData = FloatArray(fb.remaining())
                        fb.get(encOutData)

                        val lenTensor = encRes[1] as OnnxTensor
                        val rawLen = lenTensor.longBuffer.get(0).toInt()
                        encOutLen = rawLen.coerceIn(0, maxOutFrames)
                    }
                }
            }
        }
        if (encOutLen <= 0) return ""

        // 2. Greedy Transducer Decoding (Stateless RNN-T or LSTM TDT)
        val hasLstm = cfg.decoderHiddenSize > 0
        var hState = if (hasLstm) FloatArray(cfg.decoderHiddenSize) else null
        var cState = if (hasLstm) FloatArray(cfg.decoderHiddenSize) else null
        val emitted = ArrayList<Int>(128)

        var cachedDecOut: FloatArray? = null
        var cachedNextH: FloatArray? = null
        var cachedNextC: FloatArray? = null

        fun runDecoder(): FloatArray {
            cachedDecOut?.let { return it }
            val ctxArr = TinyAsrCore.tokenContext(emitted, cfg.contextSize, cfg.blankIdx)
            OnnxTensor.createTensor(env, LongBuffer.wrap(ctxArr), longArrayOf(1L, cfg.contextSize.toLong())).use { tokT ->
                if (!hasLstm) {
                    dec.run(mapOf("tokens" to tokT)).use { decRes ->
                        val pred = decRes[0] as OnnxTensor
                        val fb = pred.floatBuffer
                        val arr = FloatArray(fb.remaining())
                        fb.get(arr)
                        cachedDecOut = arr
                        return arr
                    }
                } else {
                    val hShape = longArrayOf(1L, 1L, cfg.decoderHiddenSize.toLong())
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(hState!!), hShape).use { hT ->
                        OnnxTensor.createTensor(env, FloatBuffer.wrap(cState!!), hShape).use { cT ->
                            dec.run(mapOf("tokens" to tokT, "h" to hT, "c" to cT)).use { decRes ->
                                val pred = decRes[0] as OnnxTensor
                                val hOut = decRes[1] as OnnxTensor
                                val cOut = decRes[2] as OnnxTensor
                                val pArr = FloatArray(pred.floatBuffer.remaining()).also { pred.floatBuffer.get(it) }
                                val hArr = FloatArray(hOut.floatBuffer.remaining()).also { hOut.floatBuffer.get(it) }
                                val cArr = FloatArray(cOut.floatBuffer.remaining()).also { cOut.floatBuffer.get(it) }
                                cachedDecOut = pArr
                                cachedNextH = hArr
                                cachedNextC = cArr
                                return pArr
                            }
                        }
                    }
                }
            }
        }

        val frameBuf = FloatArray(encDim)
        var t = 0
        var emittedAtFrame = 0
        val maxSteps = encOutLen * (cfg.maxTokensPerStep + 1) + 64
        var guard = 0

        while (t < encOutLen && guard < maxSteps) {
            guard++
            System.arraycopy(encOutData, t * encDim, frameBuf, 0, encDim)
            val decOut = runDecoder()

            var bestTok = cfg.blankIdx
            var durationStep = 0

            OnnxTensor.createTensor(env, FloatBuffer.wrap(frameBuf), longArrayOf(1L, encDim.toLong())).use { encFrameT ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(decOut), longArrayOf(1L, decOut.size.toLong())).use { decOutT ->
                    join.run(mapOf("encoder_out" to encFrameT, "decoder_out" to decOutT)).use { joinRes ->
                        val logitsTensor = joinRes[0] as OnnxTensor
                        val fb = logitsTensor.floatBuffer
                        val vocabLen = fb.remaining().coerceAtMost(langMask.size)
                        var bestScore = Float.NEGATIVE_INFINITY
                        for (v in 0 until vocabLen) {
                            if (langMask[v]) continue
                            val s = fb.get(v)
                            if (s > bestScore) {
                                bestScore = s
                                bestTok = v
                            }
                        }
                        if (joinRes.size() > 1) {
                            // TDT duration output
                            val durTensor = joinRes[1] as OnnxTensor
                            val dfb = durTensor.floatBuffer
                            val dCount = dfb.remaining()
                            var bestDur = if (bestTok == cfg.blankIdx) 1 else 0
                            var bestDurScore = Float.NEGATIVE_INFINITY
                            for (d in 0 until dCount) {
                                if (bestTok == cfg.blankIdx && d == 0) continue
                                val ds = dfb.get(d)
                                if (ds > bestDurScore) {
                                    bestDurScore = ds
                                    bestDur = d
                                }
                            }
                            durationStep = bestDur
                        }
                    }
                }
            }

            if (bestTok != cfg.blankIdx) {
                emitted.add(bestTok)
                if (hasLstm) {
                    hState = cachedNextH
                    cState = cachedNextC
                }
                cachedDecOut = null
                emittedAtFrame++
            }

            if (durationStep > 0 || bestTok == cfg.blankIdx || emittedAtFrame >= cfg.maxTokensPerStep) {
                t += if (durationStep > 0) durationStep else 1
                emittedAtFrame = 0
            }
        }

        return TinyAsrCore.detokenize(emitted, tokens, cfg.eouIdx)
    }

    /**
     * Decodes any Android-supported audio container (`.m4a` AAC, `.mp3`, `.wav`, `.ogg`)
     * into 16 kHz mono normalized float PCM (`[-1f, 1f]`) using zero third-party libraries.
     */
    fun decodeAudioToMono16k(context: Context, audioBytes: ByteArray): FloatArray {
        val tmp = File(context.cacheDir, "asr_decode_${System.nanoTime()}.m4a")
        tmp.writeBytes(audioBytes)
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(tmp.absolutePath)
            var audioTrack = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    format = f
                    break
                }
            }
            if (audioTrack < 0 || format == null) throw IOException("No audio track found in recording")
            extractor.selectTrack(audioTrack)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }

            val pcmChunks = ArrayList<ShortArray>()
            var totalMonoSamples = 0
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val read = extractor.readSampleData(inBuf, 0)
                        if (read < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, read, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                when {
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val shortBuf = outBuf.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val rawCount = shortBuf.remaining()
                            val frames = rawCount / channelCount.coerceAtLeast(1)
                            if (frames > 0) {
                                val mono = ShortArray(frames)
                                if (channelCount <= 1) {
                                    shortBuf.get(mono, 0, frames)
                                } else {
                                    val ch = channelCount
                                    for (f in 0 until frames) {
                                        var sum = 0
                                        for (c in 0 until ch) sum += shortBuf.get().toInt()
                                        mono[f] = (sum / ch).toShort()
                                    }
                                }
                                pcmChunks.add(mono)
                                totalMonoSamples += frames
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    }
                }
            }

            if (totalMonoSamples == 0) return FloatArray(0)
            val srcMono = FloatArray(totalMonoSamples)
            var pos = 0
            for (chunk in pcmChunks) {
                for (s in chunk) {
                    srcMono[pos++] = s / 32768f
                }
            }

            if (sampleRate == TinyAsrCore.SAMPLE_RATE) return srcMono

            // Linear resample to 16 kHz
            val ratio = sampleRate.toDouble() / TinyAsrCore.SAMPLE_RATE.toDouble()
            val dstLen = (srcMono.size / ratio).toInt().coerceAtLeast(1)
            return FloatArray(dstLen) { i ->
                val srcPos = i * ratio
                val idx0 = srcPos.toInt().coerceIn(0, srcMono.lastIndex)
                val idx1 = (idx0 + 1).coerceAtMost(srcMono.lastIndex)
                val frac = (srcPos - idx0).toFloat()
                srcMono[idx0] * (1f - frac) + srcMono[idx1] * frac
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
            runCatching { tmp.delete() }
        }
    }
}
