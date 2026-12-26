package com.zerokun265.znotes.core

enum class OcrModelKind { TEXT, MATH }

data class OcrModelFileSpec(
    val fileName: String,
    val url: String,
    val approxBytes: Long
)

data class OcrModelSpec(
    val id: String,
    val kind: OcrModelKind,
    val displayName: String,
    val license: String,
    val approxSizeMb: Float,
    val files: List<OcrModelFileSpec>
)

/**
 * Pure-Kotlin catalog of downloadable offline ONNX models for handwriting/image text OCR
 * and handwritten math-to-LaTeX recognition. All models run 100% locally via ONNX Runtime
 * once downloaded; zero cloud/network inference is ever performed.
 */
object OcrModelCatalog {

    // Text / Handwriting OCR models
    const val ID_PPOCR_LATIN = "ppocr_v5_latin"
    const val ID_PPOCR_SERVER_LATIN = "ppocr_v5_server_latin"
    const val ID_PPOCR_SERVER_FULL = "ppocr_v5_server_full"
    const val ID_PPOCR_EN = "ppocr_v5_en"

    // Math -> LaTeX models
    const val ID_PIX2TEXT_MFR = "pix2text_mfr_15"
    const val ID_UNIMERNET_SMALL = "unimernet_small"
    const val ID_TEXLET_INT8 = "texlet_int8"

    private const val DET_V5_MOBILE_URL =
        "https://huggingface.co/breezedeus/cnstd-ppocr-ch_PP-OCRv5_det/resolve/main/ch_PP-OCRv5_det_infer.onnx"
    private const val DET_V5_SERVER_URL =
        "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/detection/v5/det.onnx"
    private const val REC_V5_LATIN_URL =
        "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/latin/rec.onnx"
    private const val DICT_V5_LATIN_URL =
        "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/latin/dict.txt"

    val ALL: List<OcrModelSpec> = listOf(
        // ---- Text & Handwriting Models ----
        OcrModelSpec(
            id = ID_PPOCR_LATIN,
            kind = OcrModelKind.TEXT,
            displayName = "PP-OCRv5 Mobile Latin (Fast)",
            license = "Apache-2.0",
            approxSizeMb = 12.7f,
            files = listOf(
                OcrModelFileSpec("det.onnx", DET_V5_MOBILE_URL, 4_819_576L),
                OcrModelFileSpec("rec.onnx", REC_V5_LATIN_URL, 7_862_832L),
                OcrModelFileSpec("dict.txt", DICT_V5_LATIN_URL, 1_634L)
            )
        ),
        OcrModelSpec(
            id = ID_PPOCR_SERVER_LATIN,
            kind = OcrModelKind.TEXT,
            displayName = "PP-OCRv5 Server Det + Latin (High Accuracy IT/EN)",
            license = "Apache-2.0",
            approxSizeMb = 95.9f,
            files = listOf(
                OcrModelFileSpec("det.onnx", DET_V5_SERVER_URL, 88_030_804L),
                OcrModelFileSpec("rec.onnx", REC_V5_LATIN_URL, 7_862_832L),
                OcrModelFileSpec("dict.txt", DICT_V5_LATIN_URL, 1_634L)
            )
        ),
        OcrModelSpec(
            id = ID_PPOCR_SERVER_FULL,
            kind = OcrModelKind.TEXT,
            displayName = "PP-OCRv5 Server Full (Max Power + Math Symbols)",
            license = "Apache-2.0",
            approxSizeMb = 172.6f,
            files = listOf(
                OcrModelFileSpec("det.onnx", DET_V5_SERVER_URL, 88_030_804L),
                OcrModelFileSpec(
                    "rec.onnx",
                    "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/chinese/rec.onnx",
                    84_468_836L
                ),
                OcrModelFileSpec(
                    "dict.txt",
                    "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/chinese/dict.txt",
                    74_012L
                )
            )
        ),
        OcrModelSpec(
            id = ID_PPOCR_EN,
            kind = OcrModelKind.TEXT,
            displayName = "PP-OCRv5 Mobile English (Fast EN-Only)",
            license = "Apache-2.0",
            approxSizeMb = 12.6f,
            files = listOf(
                OcrModelFileSpec("det.onnx", DET_V5_MOBILE_URL, 4_819_576L),
                OcrModelFileSpec(
                    "rec.onnx",
                    "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/english/rec.onnx",
                    7_830_888L
                ),
                OcrModelFileSpec(
                    "dict.txt",
                    "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/english/dict.txt",
                    1_416L
                )
            )
        ),

        // ---- Math -> LaTeX Models ----
        OcrModelSpec(
            id = ID_PIX2TEXT_MFR,
            kind = OcrModelKind.MATH,
            displayName = "Pix2Text MFR 1.5 (Balanced / Recommended)",
            license = "MIT",
            approxSizeMb = 119.6f,
            files = listOf(
                OcrModelFileSpec(
                    "encoder_model.onnx",
                    "https://huggingface.co/breezedeus/pix2text-mfr-1.5/resolve/main/encoder_model.onnx",
                    87_510_770L
                ),
                OcrModelFileSpec(
                    "decoder_model.onnx",
                    "https://huggingface.co/breezedeus/pix2text-mfr-1.5/resolve/main/decoder_model.onnx",
                    32_026_253L
                ),
                OcrModelFileSpec(
                    "tokenizer.json",
                    "https://huggingface.co/breezedeus/pix2text-mfr-1.5/resolve/main/tokenizer.json",
                    113_168L
                )
            )
        ),
        OcrModelSpec(
            id = ID_UNIMERNET_SMALL,
            kind = OcrModelKind.MATH,
            displayName = "UniMERNet Small INT8 (Heavy / Wide & Matrices)",
            license = "Apache-2.0",
            approxSizeMb = 349.9f,
            files = listOf(
                OcrModelFileSpec(
                    "encoder_model.onnx",
                    "https://huggingface.co/Cooper114/unimernet-onnx/resolve/main/small/encoder_model_quantized.onnx",
                    64_884_402L
                ),
                OcrModelFileSpec(
                    "decoder_model.onnx",
                    "https://huggingface.co/Cooper114/unimernet-onnx/resolve/main/small/decoder_model_quantized.onnx",
                    144_823_893L
                ),
                OcrModelFileSpec(
                    "decoder_with_past_model.onnx",
                    "https://huggingface.co/Cooper114/unimernet-onnx/resolve/main/small/decoder_with_past_model_quantized.onnx",
                    138_075_003L
                ),
                OcrModelFileSpec(
                    "tokenizer.json",
                    "https://huggingface.co/Cooper114/unimernet-onnx/resolve/main/small/tokenizer.json",
                    2_140_013L
                )
            )
        ),
        OcrModelSpec(
            id = ID_TEXLET_INT8,
            kind = OcrModelKind.MATH,
            displayName = "TeXlet INT8 (Ultra-Light / Experimental)",
            license = "AGPL-3.0",
            approxSizeMb = 21.6f,
            files = listOf(
                OcrModelFileSpec(
                    "encoder.onnx",
                    "https://huggingface.co/aloudreader/texlet/resolve/main/onnx/int8/encoder.onnx",
                    16_040_718L
                ),
                OcrModelFileSpec(
                    "decoder.onnx",
                    "https://huggingface.co/aloudreader/texlet/resolve/main/onnx/int8/decoder.onnx",
                    5_520_873L
                ),
                OcrModelFileSpec(
                    "tokenizer_meta.json",
                    "https://huggingface.co/aloudreader/texlet/resolve/main/onnx/int8/tokenizer_meta.json",
                    8_641L
                )
            )
        )
    )

    fun textModels(): List<OcrModelSpec> = ALL.filter { it.kind == OcrModelKind.TEXT }

    fun mathModels(): List<OcrModelSpec> = ALL.filter { it.kind == OcrModelKind.MATH }

    fun byId(id: String): OcrModelSpec? = ALL.firstOrNull { it.id == id }
}
