package com.zerokun265.znotes.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

data class TinyAsrConfig(
    val maxAudioSamples: Int = 640_000,
    val languageSlots: Map<String, Int> = mapOf("en" to 0),
    val sharedVocabSize: Int = 32,
    val languageVocabSize: Int = 1024,
    val contextSize: Int = 2,
    val joinerHiddenSize: Int = 512,
    val decoderHiddenSize: Int = 0,
    val blankIdx: Int = 0,
    val eouIdx: Int = 12,
    val subsamplingFactor: Int = 4,
    val maxTokensPerStep: Int = 3,
    val firstBlockAll: Boolean = true,
    val languageCharacters: Map<String, String> = emptyMap()
)

/**
 * Pure-Kotlin signal processing and decoding helpers for Telegram TinyASR ONNX models:
 * - Exact Kaldi `kaldi_vosk` 80-bin log-mel filterbank extractor (16 kHz, 25 ms Povey window,
 *   10 ms hop, symmetric padding, DC removal, 0.97 pre-emphasis, 20–7600 Hz Kaldi mel scale)
 * - Config/vocab parsers, per-language vocabulary masking, SentencePiece detokenizer, and
 *   silence-aware chunk splitting for long recordings (> 35 s).
 */
object TinyAsrCore {

    const val SAMPLE_RATE = 16_000
    const val N_FFT = 512
    const val WIN_LENGTH = 400
    const val HOP_LENGTH = 160
    const val NUM_MEL_BINS = 80
    private const val PREEMPH = 0.97f
    private const val LOW_FREQ = 20.0
    private const val HIGH_FREQ = 7600.0 // Nyquist (8000) - 400
    private const val FLOAT_EPS = 1.1920929e-7f

    private val json = Json { ignoreUnknownKeys = true }

    private val poveyWindow: FloatArray by lazy {
        FloatArray(WIN_LENGTH) { i ->
            val hann = 0.5 - 0.5 * cos(2.0 * PI * i / (WIN_LENGTH - 1))
            hann.coerceAtLeast(0.0).pow(0.85).toFloat()
        }
    }

    /** 80 x 257 Kaldi triangular mel filterbank matrix (20 Hz .. 7600 Hz). */
    private val melFilterbank: Array<FloatArray> by lazy {
        buildKaldiMelFilterbank()
    }

    private fun hzToKaldiMel(hz: Double): Double = 1127.0 * ln(1.0 + hz / 700.0)

    private fun buildKaldiMelFilterbank(): Array<FloatArray> {
        val numBins = N_FFT / 2 + 1 // 257
        val fftBinWidth = SAMPLE_RATE.toDouble() / N_FFT
        val melLow = hzToKaldiMel(LOW_FREQ)
        val melHigh = hzToKaldiMel(HIGH_FREQ)
        val melDelta = (melHigh - melLow) / (NUM_MEL_BINS + 1)

        return Array(NUM_MEL_BINS) { m ->
            val leftMel = melLow + m * melDelta
            val centerMel = melLow + (m + 1) * melDelta
            val rightMel = melLow + (m + 2) * melDelta
            FloatArray(numBins) { k ->
                val mel = hzToKaldiMel(k * fftBinWidth)
                val up = (mel - leftMel) / (centerMel - leftMel)
                val down = (rightMel - mel) / (rightMel - centerMel)
                minOf(up, down).coerceAtLeast(0.0).toFloat()
            }
        }
    }

    /**
     * Extracts `[numFrames, 80]` Kaldi-Vosk log-mel features as a flat row-major FloatArray,
     * returning `(flatFeatures, numFrames)`.
     */
    fun extractKaldiVoskFeatures(pcm16k: FloatArray): Pair<FloatArray, Int> {
        val n = pcm16k.size
        if (n == 0) return FloatArray(0) to 0

        val padLeft = WIN_LENGTH / 2 - HOP_LENGTH / 2 // 120
        val padRight = WIN_LENGTH / 2                  // 200
        val padded = FloatArray(n + padLeft + padRight)

        // Symmetric reflection padding (matches numpy np.pad(..., mode="symmetric"))
        for (i in 0 until padLeft) {
            val src = (padLeft - 1 - i).coerceIn(0, n - 1)
            padded[i] = pcm16k[src]
        }
        System.arraycopy(pcm16k, 0, padded, padLeft, n)
        for (i in 0 until padRight) {
            val src = (n - 1 - i).coerceIn(0, n - 1)
            padded[padLeft + n + i] = pcm16k[src]
        }

        val numFrames = ((n + HOP_LENGTH / 2) / HOP_LENGTH).coerceAtLeast(1)
        val out = FloatArray(numFrames * NUM_MEL_BINS)
        val frame = FloatArray(WIN_LENGTH)
        val real = DoubleArray(N_FFT)
        val imag = DoubleArray(N_FFT)
        val power = FloatArray(N_FFT / 2 + 1)
        val win = poveyWindow
        val fbanks = melFilterbank

        for (t in 0 until numFrames) {
            val offset = t * HOP_LENGTH
            if (offset + WIN_LENGTH > padded.size) break

            // 1. Copy & remove DC offset
            var sum = 0.0
            for (k in 0 until WIN_LENGTH) {
                val v = padded[offset + k]
                frame[k] = v
                sum += v
            }
            val mean = (sum / WIN_LENGTH).toFloat()
            for (k in 0 until WIN_LENGTH) frame[k] -= mean

            // 2. Pre-emphasis (edge-padded: x[0] -= 0.97 * x[0])
            for (k in WIN_LENGTH - 1 downTo 1) {
                frame[k] = frame[k] - PREEMPH * frame[k - 1]
            }
            frame[0] = frame[0] * (1f - PREEMPH)

            // 3. Povey window & zero-pad to 512
            for (k in 0 until WIN_LENGTH) {
                real[k] = (frame[k] * win[k]).toDouble()
                imag[k] = 0.0
            }
            for (k in WIN_LENGTH until N_FFT) {
                real[k] = 0.0
                imag[k] = 0.0
            }

            // 4. 512-point in-place Radix-2 FFT
            fft512(real, imag)

            // 5. Power spectrum |FFT|^2
            for (k in 0..N_FFT / 2) {
                val r = real[k]
                val im = imag[k]
                power[k] = (r * r + im * im).toFloat()
            }

            // 6. 80-bin mel energies + natural log
            val rowOff = t * NUM_MEL_BINS
            for (m in 0 until NUM_MEL_BINS) {
                val filt = fbanks[m]
                var energy = 0f
                for (k in filt.indices) {
                    val w = filt[k]
                    if (w != 0f) energy += power[k] * w
                }
                out[rowOff + m] = ln(maxOf(energy, FLOAT_EPS))
            }
        }
        return out to numFrames
    }

    /** In-place iterative Cooley-Tukey Radix-2 FFT for N = 512. */
    private fun fft512(real: DoubleArray, imag: DoubleArray) {
        val n = N_FFT
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val half = len shr 1
            val ang = -2.0 * PI / len
            val wLenR = cos(ang)
            val wLenI = sin(ang)
            var i = 0
            while (i < n) {
                var wR = 1.0
                var wI = 0.0
                for (k in 0 until half) {
                    val uR = real[i + k]
                    val uI = imag[i + k]
                    val vR = real[i + k + half] * wR - imag[i + k + half] * wI
                    val vI = real[i + k + half] * wI + imag[i + k + half] * wR
                    real[i + k] = uR + vR
                    imag[i + k] = uI + vI
                    real[i + k + half] = uR - vR
                    imag[i + k + half] = uI - vI
                    val nextR = wR * wLenR - wI * wLenI
                    wI = wR * wLenI + wI * wLenR
                    wR = nextR
                }
                i += len
            }
            len = len shl 1
        }
    }

    fun parseConfig(rawJson: String): TinyAsrConfig {
        val obj = json.parseToJsonElement(rawJson).jsonObject
        val langSlots = LinkedHashMap<String, Int>()
        obj["language_slots"]?.jsonObject?.forEach { (k, v) ->
            v.jsonPrimitive.intOrNull?.let { langSlots[k] = it }
        }
        val langChars = LinkedHashMap<String, String>()
        obj["language_characters"]?.jsonObject?.forEach { (k, v) ->
            langChars[k] = v.jsonPrimitive.content
        }
        return TinyAsrConfig(
            maxAudioSamples = obj["max_audio_samples"]?.jsonPrimitive?.intOrNull ?: 640_000,
            languageSlots = langSlots.ifEmpty { mapOf("en" to 0) },
            sharedVocabSize = obj["shared_vocab_size"]?.jsonPrimitive?.intOrNull ?: 32,
            languageVocabSize = obj["language_vocab_size"]?.jsonPrimitive?.intOrNull ?: 1024,
            contextSize = obj["context_size"]?.jsonPrimitive?.intOrNull ?: 2,
            joinerHiddenSize = obj["joiner_hidden_size"]?.jsonPrimitive?.intOrNull ?: 512,
            decoderHiddenSize = obj["decoder_hidden_size"]?.jsonPrimitive?.intOrNull ?: 0,
            blankIdx = obj["blank_idx"]?.jsonPrimitive?.intOrNull ?: 0,
            eouIdx = obj["eou_idx"]?.jsonPrimitive?.intOrNull ?: 12,
            subsamplingFactor = obj["subsampling_factor"]?.jsonPrimitive?.intOrNull ?: 4,
            maxTokensPerStep = obj["max_tokens_per_step"]?.jsonPrimitive?.intOrNull ?: 3,
            firstBlockAll = obj["first_block_all"]?.jsonPrimitive?.booleanOrNull ?: true,
            languageCharacters = langChars
        )
    }

    fun parseTokens(rawJson: String): List<String> {
        val arr = json.parseToJsonElement(rawJson).jsonArray
        return List(arr.size) { arr[it].jsonPrimitive.content }
    }

    /**
     * Builds a boolean mask (true = masked out / -Infinity) for foreign vocabulary blocks,
     * matching `onnx-asr`'s `_language_masks` exactly.
     */
    fun buildLanguageMask(tokens: List<String>, config: TinyAsrConfig, langCode: String): BooleanArray {
        val slot = config.languageSlots[langCode.lowercase()] ?: 0
        val mask = BooleanArray(tokens.size) { true }
        val sharedEnd = (config.sharedVocabSize + if (config.firstBlockAll) config.languageVocabSize else 0)
            .coerceAtMost(tokens.size)
        for (i in 0 until sharedEnd) mask[i] = false

        val blockStart = config.sharedVocabSize + slot * config.languageVocabSize
        val blockEnd = (blockStart + config.languageVocabSize).coerceAtMost(tokens.size)
        for (i in blockStart until blockEnd) {
            if (i in mask.indices) mask[i] = false
        }

        if (config.languageCharacters.isNotEmpty()) {
            val allReserved = config.languageCharacters.values.joinToString("").toSet()
            val allowed = config.languageCharacters[langCode.lowercase()].orEmpty().toSet()
            val forbidden = allReserved - allowed
            if (forbidden.isNotEmpty()) {
                for (i in tokens.indices) {
                    if (tokens[i].any { it in forbidden }) mask[i] = true
                }
            }
        }
        return mask
    }

    fun tokenContext(emitted: List<Int>, contextSize: Int, blankIdx: Int): LongArray {
        val ctx = LongArray(contextSize) { blankIdx.toLong() }
        val n = emitted.size
        val copy = minOf(n, contextSize)
        for (i in 0 until copy) {
            ctx[contextSize - copy + i] = emitted[n - copy + i].toLong()
        }
        return ctx
    }

    fun detokenize(tokenIds: List<Int>, tokens: List<String>, eouIdx: Int): String {
        val sb = StringBuilder(tokenIds.size * 4)
        for (id in tokenIds) {
            if (id == eouIdx || id !in tokens.indices) continue
            sb.append(tokens[id].replace('\u2581', ' '))
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    /**
     * Splits long 16 kHz mono recordings into chunks of at most [maxChunkSamples] (~35 s),
     * picking the quietest 100 ms valley inside the final 5 s of each window so words aren't clipped.
     * Returns list of `(startSample, chunkSamples)`.
     */
    fun splitAudioIntoChunks(pcm16k: FloatArray, maxChunkSamples: Int = 560_000): List<Pair<Int, FloatArray>> {
        if (pcm16k.isEmpty()) return emptyList()
        if (pcm16k.size <= maxChunkSamples) return listOf(0 to pcm16k)

        val chunks = ArrayList<Pair<Int, FloatArray>>()
        val searchBack = SAMPLE_RATE * 5 // search last 5 seconds for silence valley
        val win = SAMPLE_RATE / 10       // 100 ms RMS window
        var start = 0
        while (start < pcm16k.size) {
            val hardEnd = (start + maxChunkSamples).coerceAtMost(pcm16k.size)
            val cut = if (hardEnd >= pcm16k.size) {
                pcm16k.size
            } else {
                val searchStart = (hardEnd - searchBack).coerceAtLeast(start + SAMPLE_RATE * 10)
                var bestCut = hardEnd
                var bestEnergy = Float.MAX_VALUE
                var pos = searchStart
                while (pos + win <= hardEnd) {
                    var e = 0f
                    for (k in pos until pos + win) {
                        val s = pcm16k[k]
                        e += s * s
                    }
                    if (e < bestEnergy) {
                        bestEnergy = e
                        bestCut = pos + win / 2
                    }
                    pos += win / 2
                }
                bestCut
            }
            chunks.add(start to pcm16k.copyOfRange(start, cut))
            start = cut
        }
        return chunks
    }
}
