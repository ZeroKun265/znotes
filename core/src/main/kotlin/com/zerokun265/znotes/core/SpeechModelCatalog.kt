package com.zerokun265.znotes.core

data class SpeechModelFileSpec(
    val fileName: String,
    val url: String,
    val approxBytes: Long
)

data class SpeechModelSpec(
    val id: String,
    val displayName: String,
    val license: String,
    val approxSizeMb: Float,
    val languages: List<String>,
    val files: List<SpeechModelFileSpec>
)

/**
 * Pure-Kotlin catalog of downloadable offline Telegram TinyASR ONNX INT4 models
 * (from `istupakov/tinyasr-onnx`, GPL-3.0) for on-device speech-to-text transcription.
 * Runs 100% locally via ONNX Runtime with punctuation, capitalization, and timestamps.
 */
object SpeechModelCatalog {

    const val ID_TINYASR_EN_ES_IT_PT = "tinyasr_en_es_it_pt"
    const val ID_TINYASR_FR_DE = "tinyasr_fr_de"
    const val ID_TINYASR_EN_RU_UK = "tinyasr_en_ru_uk"

    private const val BASE = "https://huggingface.co/istupakov/tinyasr-onnx/resolve/main"

    private fun packFiles(sub: String, encBytes: Long, decBytes: Long, joinBytes: Long): List<SpeechModelFileSpec> = listOf(
        SpeechModelFileSpec("encoder.int4.onnx", "$BASE/$sub/encoder.int4.onnx", encBytes),
        SpeechModelFileSpec("decoder.int4.onnx", "$BASE/$sub/decoder.int4.onnx", decBytes),
        SpeechModelFileSpec("joiner.int4.onnx", "$BASE/$sub/joiner.int4.onnx", joinBytes),
        SpeechModelFileSpec("config.json", "$BASE/$sub/config.json", 512L),
        SpeechModelFileSpec("tokens.json", "$BASE/$sub/tokens.json", 48_000L)
    )

    val ALL: List<SpeechModelSpec> = listOf(
        SpeechModelSpec(
            id = ID_TINYASR_EN_ES_IT_PT,
            displayName = "Telegram TinyASR EN / IT / ES / PT (INT4)",
            license = "GPL-3.0",
            approxSizeMb = 44.9f,
            languages = listOf("en", "it", "es", "pt"),
            files = packFiles("en-es-it-pt", 42_429_261L, 2_400_814L, 2_152_402L)
        ),
        SpeechModelSpec(
            id = ID_TINYASR_FR_DE,
            displayName = "Telegram TinyASR FR / DE (INT4)",
            license = "GPL-3.0",
            approxSizeMb = 45.2f,
            languages = listOf("fr", "de"),
            files = packFiles("fr-de", 42_500_000L, 2_500_000L, 2_200_000L)
        ),
        SpeechModelSpec(
            id = ID_TINYASR_EN_RU_UK,
            displayName = "Telegram TinyASR EN / RU / UK (INT4)",
            license = "GPL-3.0",
            approxSizeMb = 46.2f,
            languages = listOf("en", "ru", "uk"),
            files = packFiles("en-ru-uk", 43_000_000L, 2_800_000L, 2_200_000L)
        )
    )

    fun byId(id: String): SpeechModelSpec? = ALL.firstOrNull { it.id == id }

    fun languageDisplayName(code: String): String = when (code.lowercase()) {
        "en" -> "English"
        "it" -> "Italiano"
        "es" -> "Español"
        "pt" -> "Português"
        "fr" -> "Français"
        "de" -> "Deutsch"
        "ru" -> "Русский"
        "uk" -> "Українська"
        else -> code.uppercase()
    }
}
