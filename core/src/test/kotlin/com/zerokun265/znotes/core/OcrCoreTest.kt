package com.zerokun265.znotes.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OcrCoreTest {

    @Test
    fun byteLevelBpeDecodesLatexCleanly() {
        val tokJson = """
            {
              "added_tokens": [{"id": 0, "content": "<pad>"}, {"id": 1, "content": "<s>"}, {"id": 2, "content": "</s>"}],
              "model": {
                "type": "BPE",
                "vocab": {
                  "\\frac": 10,
                  "{": 11,
                  "\\partial": 12,
                  "ĠF": 13,
                  "}": 14,
                  "x": 15
                }
              }
            }
        """.trimIndent()
        val vocab = OcrTokenizers.parseHfTokenizerVocab(tokJson)
        val out = OcrTokenizers.decodeByteLevelBpe(listOf(1, 10, 11, 12, 13, 14, 11, 15, 14, 2), vocab)
        assertEquals("""\frac{\partial F}{x}""", out)
    }

    @Test
    fun texletAtomDecoderInsertsSpaceAfterCommandBeforeLetter() {
        val meta = """{"vocab": ["<s>", "<pad>", "</s>", "<unk>", "\\partial", "F", "+", "x"]}"""
        val vocab = OcrTokenizers.parseTexletVocab(meta)
        val out = OcrTokenizers.decodeTexletAtoms(listOf(0, 4, 5, 6, 7, 2), vocab)
        assertEquals("""\partial F+x""", out)
    }

    @Test
    fun ctcGreedyDecoderHandlesBlanksRepeatsSpacesAndConfidence() {
        // dict: 1='a', 2='b', 3=' ' (dict.size + 1)
        val dict = listOf("a", "b")
        // 6 steps, 4 classes (0=blank, 1='a', 2='b', 3=' '): a, a, blank, b, ' ', a
        val steps = floatArrayOf(
            0.05f, 0.90f, 0.03f, 0.02f, // a
            0.05f, 0.85f, 0.05f, 0.05f, // a (collapsed)
            0.92f, 0.03f, 0.03f, 0.02f, // blank
            0.04f, 0.04f, 0.88f, 0.04f, // b
            0.02f, 0.03f, 0.05f, 0.90f, // space
            0.05f, 0.80f, 0.10f, 0.05f  // a
        )
        val res = OcrTokenizers.decodeCtcGreedy(steps, timeSteps = 6, numClasses = 4, dict = dict)
        assertEquals("ab a", res.text)
        assertEquals(2, res.words.size)
        assertEquals("ab", res.words[0].text)
        assertEquals("a", res.words[1].text)
        assertTrue(res.confidence > 0.8f)
    }

    @Test
    fun repetitionLoopDetectorCatchesRunawayDecoding() {
        val normal = listOf(1, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24)
        assertFalse(OcrTokenizers.isRepetitionLoop(normal))
        val looped = listOf(1, 5, 6) + List(12) { idx -> if (idx % 2 == 0) 42 else 43 }
        assertTrue(OcrTokenizers.isRepetitionLoop(looped))
    }

    @Test
    fun fuzzyCleanerFixesNoisyItalianStemWordsAndRespectsShorthandsAndLevels() {
        val raw = listOf(
            listOf(
                OcrWordSpan("TEONEMA", 0.65f),    // R->N swap -> TEOREMA
                OcrWordSpan("IRROT.", 0.55f),     // Protected shorthand -> must NOT be mangled
                OcrWordSpan("funzi0ne", 0.72f),   // o->0 swap -> funzione
                OcrWordSpan("fOTENZIALE", 0.62f), // P->f swap -> POTENZIALE
                OcrWordSpan("50luzione", 0.60f)   // s->5, o->0 -> soluzione
            )
        )
        // Level 0 (Off): keeps exact raw words
        val off = OcrFuzzyCleaner.cleanLines(raw, level = 0, language = "it")
        assertEquals("TEONEMA IRROT. funzi0ne fOTENZIALE 50luzione", off)

        // Level 2 (Balanced): fixes noisy OCR words, preserves casing, leaves IRROT. intact!
        val balanced = OcrFuzzyCleaner.cleanLines(raw, level = 2, language = "it")
        assertEquals("TEOREMA IRROT. funzione POTENZIALE soluzione", balanced)

        // High-confidence unknown word is untouched at Gentle/Balanced
        val highConf = listOf(listOf(OcrWordSpan("teonema", 0.97f)))
        assertEquals("teonema", OcrFuzzyCleaner.cleanLines(highConf, level = 2, language = "it"))
        // Aggressive (level 3) catches even high-confidence near-misses
        assertEquals("teorema", OcrFuzzyCleaner.cleanLines(highConf, level = 3, language = "it"))

        // Custom shorthand expansion works even at level 0
        val expanded = OcrFuzzyCleaner.cleanLines(
            listOf(listOf(OcrWordSpan("CONS.", 0.99f))),
            level = 0,
            language = "it",
            customShorthands = mapOf("CONS." to "conservativo")
        )
        assertEquals("conservativo", expanded)
    }

    @Test
    fun latexPageObjectRoundTripsInOnoteAndExportsVectorSvg() {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 200 60"><path d="M0 0 L10 10" fill="currentColor"/></svg>"""
        val obj = PageObject(
            id = "lx_1",
            kind = PageItemKind.LATEX,
            x = 120f,
            y = 240f,
            width = 300f,
            height = 90f,
            text = """\nabla \times \vec{F} = 0""",
            color = 0xFF111827.toInt(),
            assetPath = "assets/latex_lx_1.png",
            svgMarkup = svg
        )
        val doc = NotebookDoc(
            pages = listOf(Page(objects = listOf(obj))),
            assets = mapOf("assets/latex_lx_1.png" to byteArrayOf(1, 2, 3))
        )
        val buf = ByteArrayOutputStream()
        NoteCodec.writeDoc(doc, buf)
        val restored = NoteCodec.readDoc(ByteArrayInputStream(buf.toByteArray()))
        val restoredObj = restored.pages.first().objects.first()
        assertEquals(PageItemKind.LATEX, restoredObj.kind)
        assertEquals("""\nabla \times \vec{F} = 0""", restoredObj.text)
        assertEquals(svg, restoredObj.svgMarkup)

        val exportedSvg = SvgExporter.exportPage(restored, 0)
        assertTrue(exportedSvg.contains("data-latex="), "SVG export should preserve LaTeX metadata")
        assertTrue(exportedSvg.contains("""viewBox="0 0 200 60""""), "SVG export should embed vector MathJax SVG")
    }
}
