package com.zerokun265.znotes.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.exp

data class OcrWordSpan(
    val text: String,
    val confidence: Float
)

data class CtcDecodeResult(
    val text: String,
    val confidence: Float,
    val words: List<OcrWordSpan>
)

/**
 * Pure-Kotlin tokenizers & decoders for offline ONNX OCR and Math-to-LaTeX models:
 * - HuggingFace ByteLevel BPE (`tokenizer.json`) for Pix2Text MFR 1.5
 * - Atom vocabulary (`tokenizer_meta.json`) for TeXlet INT8
 * - Greedy CTC decoder (`dict.txt`) with per-word confidence scores for PP-OCRv5
 */
object OcrTokenizers {

    private val json = Json { ignoreUnknownKeys = true }

    /** Standard GPT-2 ByteLevel BPE unicode-char -> byte reverse table. */
    private val unicodeToByte: Map<Char, Byte> by lazy {
        val bs = mutableListOf<Int>()
        for (c in '!'.code..'~'.code) bs.add(c)
        for (c in '¡'.code..'¬'.code) bs.add(c)
        for (c in '®'.code..'ÿ'.code) bs.add(c)
        val cs = bs.toMutableList()
        var n = 0
        for (b in 0..255) {
            if (b !in bs) {
                bs.add(b)
                cs.add(256 + n)
                n++
            }
        }
        val map = HashMap<Char, Byte>(256)
        for (i in bs.indices) {
            map[cs[i].toChar()] = bs[i].toByte()
        }
        map
    }

    /** Parses a HuggingFace `tokenizer.json` into an id -> token string table. */
    fun parseHfTokenizerVocab(tokenizerJsonText: String): Map<Int, String> {
        if (tokenizerJsonText.isBlank()) return emptyMap()
        val root = runCatching { json.parseToJsonElement(tokenizerJsonText) as? kotlinx.serialization.json.JsonObject }.getOrNull()
            ?: return emptyMap()
        val idToToken = HashMap<Int, String>()
        val modelObj = root["model"] as? kotlinx.serialization.json.JsonObject
        val vocabElem = modelObj?.get("vocab")
        if (vocabElem is kotlinx.serialization.json.JsonObject) {
            for ((tok, idElem) in vocabElem) {
                val id = (idElem as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull ?: continue
                idToToken[id] = tok
            }
        } else if (vocabElem is kotlinx.serialization.json.JsonArray) {
            // Unigram SentencePiece vocab format: [[token, score], ...]
            for (idx in vocabElem.indices) {
                val pair = vocabElem[idx] as? kotlinx.serialization.json.JsonArray ?: continue
                val tok = (pair.firstOrNull() as? kotlinx.serialization.json.JsonPrimitive)?.content ?: continue
                idToToken[idx] = tok
            }
        }
        val added = root["added_tokens"] as? kotlinx.serialization.json.JsonArray
        if (added != null) {
            for (item in added) {
                val obj = item as? kotlinx.serialization.json.JsonObject ?: continue
                val id = (obj["id"] as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull ?: continue
                val content = (obj["content"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: continue
                idToToken[id] = content
            }
        }
        return idToToken
    }

    /** Decodes Pix2Text MFR 1.5 ByteLevel BPE token IDs into a clean LaTeX string. */
    fun decodeByteLevelBpe(
        tokenIds: List<Int>,
        idToToken: Map<Int, String>,
        skipSpecialIds: Set<Int> = setOf(0, 1, 2, 3, 4)
    ): String {
        val raw = StringBuilder()
        for (id in tokenIds) {
            if (id in skipSpecialIds) continue
            val tok = idToToken[id] ?: continue
            if (tok == "<s>" || tok == "</s>" || tok == "<pad>" || tok == "<unk>" || tok == "<mask>") continue
            raw.append(tok)
        }
        val bytes = ByteArray(raw.length * 4)
        var pos = 0
        for (i in 0 until raw.length) {
            val ch = raw[i]
            val mapped = unicodeToByte[ch]
            if (mapped != null) {
                bytes[pos++] = mapped
            } else {
                val utf8 = ch.toString().toByteArray(Charsets.UTF_8)
                for (b in utf8) bytes[pos++] = b
            }
        }
        return normalizeLatexOutput(String(bytes, 0, pos, Charsets.UTF_8))
    }

    /** Parses TeXlet `tokenizer_meta.json` into a vocab list indexed by token ID. */
    fun parseTexletVocab(tokenizerMetaJson: String): List<String> {
        if (tokenizerMetaJson.isBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(tokenizerMetaJson) as? kotlinx.serialization.json.JsonObject }.getOrNull()
            ?: return emptyList()
        val arr = root["vocab"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return arr.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
    }

    /** Decodes TeXlet atom token IDs into clean LaTeX with safe spacing between commands. */
    fun decodeTexletAtoms(
        tokenIds: List<Int>,
        vocab: List<String>,
        skipSpecialIds: Set<Int> = setOf(0, 1, 2, 3)
    ): String {
        val sb = StringBuilder()
        var prevWasCommand = false
        for (id in tokenIds) {
            if (id in skipSpecialIds) continue
            val tok = vocab.getOrNull(id) ?: continue
            if (tok == "<s>" || tok == "</s>" || tok == "<pad>" || tok == "<unk>") continue
            if (prevWasCommand && tok.isNotEmpty() && tok[0].isLetter()) {
                sb.append(' ')
            }
            sb.append(tok)
            prevWasCommand = tok.startsWith("\\") && tok.length > 1 && tok.last().isLetter()
        }
        return normalizeLatexOutput(sb.toString())
    }

    /** Normalizes common spacing quirks from neural math OCR decoders. */
    fun normalizeLatexOutput(raw: String): String {
        return raw.trim()
            .replace(Regex("""\s+"""), " ")
            .replace(" \\ ", " ")
            .trim()
    }

    /**
     * Greedy CTC decoder for PaddleOCR / PP-OCRv5 output logits or probabilities.
     * Index `0` is CTC blank; `1..dict.size` map to `dict[idx - 1]`; `dict.size + 1` maps to `" "`.
     *
     * @param steps flat row-major array of size `timeSteps * numClasses`
     */
    fun decodeCtcGreedy(
        steps: FloatArray,
        timeSteps: Int,
        numClasses: Int,
        dict: List<String>
    ): CtcDecodeResult {
        if (timeSteps <= 0 || numClasses <= 1 || steps.size < timeSteps * numClasses) {
            return CtcDecodeResult("", 0f, emptyList())
        }
        val chars = StringBuilder()
        val charConfs = ArrayList<Float>()
        var prevIdx = 0

        for (t in 0 until timeSteps) {
            val base = t * numClasses
            var bestIdx = 0
            var bestVal = steps[base]
            var sumExp = 0.0
            var rowSum = bestVal.toDouble()
            var inUnitRange = bestVal >= -0.001f && bestVal <= 1.001f

            for (c in 1 until numClasses) {
                val v = steps[base + c]
                rowSum += v.toDouble()
                if (v < -0.001f || v > 1.001f) inUnitRange = false
                if (v > bestVal) {
                    bestVal = v
                    bestIdx = c
                }
            }
            val alreadyProbs = inUnitRange && kotlin.math.abs(rowSum - 1.0) < 0.05
            if (bestIdx != 0 && bestIdx != prevIdx) {
                val prob = if (alreadyProbs) {
                    bestVal.coerceIn(0f, 1f)
                } else {
                    for (c in 0 until numClasses) {
                        sumExp += exp((steps[base + c] - bestVal).toDouble())
                    }
                    if (sumExp > 0.0) (1.0 / sumExp).toFloat().coerceIn(0f, 1f) else 0f
                }
                val ch = when {
                    bestIdx in 1..dict.size -> dict[bestIdx - 1]
                    bestIdx == dict.size + 1 -> " "
                    else -> ""
                }
                if (ch.isNotEmpty()) {
                    chars.append(ch)
                    repeat(ch.length) { charConfs.add(prob) }
                }
            }
            prevIdx = bestIdx
        }

        val full = chars.toString()
        val words = ArrayList<OcrWordSpan>()
        var i = 0
        while (i < full.length) {
            while (i < full.length && full[i].isWhitespace()) i++
            if (i >= full.length) break
            val start = i
            var sum = 0f
            while (i < full.length && !full[i].isWhitespace()) {
                sum += charConfs.getOrElse(i) { 1f }
                i++
            }
            val len = (i - start).coerceAtLeast(1)
            words.add(OcrWordSpan(full.substring(start, i), sum / len))
        }

        val avgConf = if (charConfs.isEmpty()) 0f else charConfs.sum() / charConfs.size
        return CtcDecodeResult(
            text = words.joinToString(" ") { it.text },
            confidence = avgConf,
            words = words
        )
    }

    /**
     * Detects pathological repetition loops (e.g. `\frac{\frac{\frac{...` or repeated n-grams)
     * during autoregressive math decoding so inference stops cleanly instead of hanging.
     */
    fun isRepetitionLoop(generatedIds: List<Int>): Boolean {
        val n = generatedIds.size
        if (n < 10) return false
        // Check 1..6 token period repeated >= 5 times at the tail
        for (period in 1..6) {
            val need = period * 5
            if (n < need) continue
            var same = true
            for (k in 0 until period * 4) {
                if (generatedIds[n - 1 - k] != generatedIds[n - 1 - k - period]) {
                    same = false
                    break
                }
            }
            if (same) return true
        }
        return false
    }
}
