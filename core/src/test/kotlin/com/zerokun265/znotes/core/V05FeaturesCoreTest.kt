package com.zerokun265.znotes.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class V05FeaturesCoreTest {

    @Test
    fun noteMergerPreservesDistinctEmbeddedPdfsAndSidecarPaths() {
        val pdfA = "%PDF-1.4\nA".toByteArray()
        val pdfB = "%PDF-1.4\nB".toByteArray()
        val docA = NotebookDoc(
            pages = listOf(
                Page(pdfAssetPath = "assets/source.pdf", pdfPageIndex = 0),
                Page(pdfAssetPath = "assets/source.pdf", pdfPageIndex = 1)
            ),
            assets = mapOf("assets/source.pdf" to pdfA)
        )
        val docB = NotebookDoc(
            pages = listOf(
                Page(pdfAssetPath = "assets/source.pdf", pdfPageIndex = 0),
                Page(pdfAssetPath = "file:pdf_unmaterialized.pdf", pdfPageIndex = 2)
            ),
            assets = mapOf("assets/source.pdf" to pdfB)
        )
        val merged = NoteMerger.merge(listOf(docA, docB))
        assertEquals(4, merged.pages.size)
        val path0 = merged.pages[0].pdfAssetPath!!
        val path2 = merged.pages[2].pdfAssetPath!!
        assertTrue(path0 != path2)
        assertTrue(merged.assets[path0]!!.contentEquals(pdfA))
        assertTrue(merged.assets[path2]!!.contentEquals(pdfB))
        assertEquals(1, merged.pages[1].pdfPageIndex)
        // Unmaterialized sidecar path is preserved instead of broken into a missing assets/ entry
        assertEquals("file:pdf_unmaterialized.pdf", merged.pages[3].pdfAssetPath)
    }

    @Test
    fun svgExporterMultiPassOrderAndBackgroundToggles() {
        val page = Page(
            template = PageTemplate.DOTS,
            pdfAssetPath = "assets/source.pdf",
            pdfPageIndex = 0,
            strokes = listOf(
                Stroke(listOf(Point(10f, 10f), Point(90f, 10f)), color = 0xFF0A0B0C.toInt(), width = 7f, tool = Tool.PEN),
                Stroke(listOf(Point(10f, 20f), Point(90f, 20f)), color = 0x88FFFF00.toInt(), width = 18f, tool = Tool.HIGHLIGHTER),
                Stroke(listOf(Point(10f, 30f), Point(90f, 30f)), color = 0xFF2563EB.toInt(), width = 20f, tool = Tool.TAPE)
            ),
            objects = listOf(
                PageObject(id = "shp1", kind = PageItemKind.SHAPE, x = 5f, y = 5f, width = 50f, height = 50f, fillColor = 0xFF123456.toInt()),
                PageObject(id = "txt1", kind = PageItemKind.TEXT, x = 5f, y = 40f, width = 120f, height = 40f, text = "HelloLayer")
            )
        )
        val doc = NotebookDoc(pages = listOf(page))
        val fakePdfPng = byteArrayOf(1, 2, 3, 4)

        val svgFull = SvgExporter.exportPage(doc, 0, includePattern = true, includePdfBackground = true) { fakePdfPng }
        assertTrue(svgFull.contains("bg-pattern"))
        assertTrue(svgFull.contains("data:image/png;base64,"))

        // Verify pass order inside layer body (after </defs>): Shape < Highlighter < Text Box < Pen Ink < Tape
        val bodyPart = svgFull.substringAfter("</defs>")
        val idxShape = bodyPart.indexOf("#123456")
        val idxHi = bodyPart.indexOf("stroke-width=\"18\"")
        val idxText = bodyPart.indexOf("HelloLayer")
        val idxPen = bodyPart.indexOf("#0A0B0C")
        val idxTape = bodyPart.indexOf("url(#tape_pat_")
        assertTrue(idxShape in 0 until idxHi, "Shape must render below highlighter")
        assertTrue(idxHi in 0 until idxText, "Highlighter must render below text box")
        assertTrue(idxText in 0 until idxPen, "Text box must render below pen ink")
        assertTrue(idxPen in 0 until idxTape, "Pen ink must render below study tape")

        // Hide pattern + hide PDF background
        val svgClean = SvgExporter.exportPage(doc, 0, includePattern = false, includePdfBackground = false) { fakePdfPng }
        assertFalse(svgClean.contains("bg-pattern"))
        assertFalse(svgClean.contains("data:image/png;base64,"))
    }

    @Test
    fun tinyAsrCoreMelFeaturesMasksDetokenizerAndChunking() {
        // 1 second of 440 Hz tone at 16 kHz
        val pcm = FloatArray(16_000) { i -> (0.4 * sin(2.0 * PI * 440.0 * i / 16_000.0)).toFloat() }
        val (feats, frames) = TinyAsrCore.extractKaldiVoskFeatures(pcm)
        assertEquals(100, frames)
        assertEquals(100 * TinyAsrCore.NUM_MEL_BINS, feats.size)
        assertTrue(feats.all { it.isFinite() })

        val cfg = TinyAsrCore.parseConfig(
            """{"max_audio_samples":640000,"language_slots":{"en":0,"it":2},"shared_vocab_size":4,"language_vocab_size":4,"context_size":2,"blank_idx":0,"eou_idx":3,"first_block_all":true}"""
        )
        val tokens = (0 until 16).map { i -> if (i == 5) "▁Ciao" else if (i == 13) "▁mondo!" else "t$i" }
        val itMask = TinyAsrCore.buildLanguageMask(tokens, cfg, "it")
        // Shared (0..3) + first block (4..7) + Italian slot 2 (12..15) unmasked; slot 1 (8..11) masked!
        assertFalse(itMask[0])
        assertFalse(itMask[5])
        assertTrue(itMask[9])
        assertFalse(itMask[13])

        val ctx = TinyAsrCore.tokenContext(listOf(5), cfg.contextSize, cfg.blankIdx)
        assertEquals(listOf(0L, 5L), ctx.toList())
        assertEquals("Ciao mondo!", TinyAsrCore.detokenize(listOf(5, 3, 13), tokens, cfg.eouIdx))

        // Chunking a 45s recording splits cleanly into 2 chunks <= 35s
        val longPcm = FloatArray(16_000 * 45) { i -> if (i in (16_000 * 32)..(16_000 * 33)) 0f else 0.2f }
        val chunks = TinyAsrCore.splitAudioIntoChunks(longPcm, maxChunkSamples = 16_000 * 35)
        assertEquals(2, chunks.size)
        assertTrue(chunks[0].second.size in (16_000 * 30)..(16_000 * 35))
        assertEquals(longPcm.size, chunks.sumOf { it.second.size })
    }

    @Test
    fun audioClipTranscriptAndStickerManifestRoundTrip() {
        val doc = NotebookDoc(
            pages = listOf(Page()),
            audioClips = listOf(
                AudioClip(
                    id = "c1",
                    title = "Lecture 1",
                    assetPath = "assets/audio_c1.m4a",
                    durationMs = 12_000L,
                    transcript = "Gauss's law relates electric flux to enclosed charge.",
                    language = "en"
                )
            )
        )
        val out = ByteArrayOutputStream()
        NoteCodec.writeDoc(doc, out)
        val restored = NoteCodec.readDoc(ByteArrayInputStream(out.toByteArray()))
        assertEquals(1, restored.audioClips.size)
        assertEquals("Gauss's law relates electric flux to enclosed charge.", restored.audioClips[0].transcript)
        assertEquals("en", restored.audioClips[0].language)

        val manifest = StickerLibraryManifest(
            sections = listOf(StickerSection("s1", "Physics"), StickerSection("s2", "D&D")),
            itemSections = mapOf("vec_1" to "s1")
        )
        val decoded = StickerManifestCodec.decode(StickerManifestCodec.encode(manifest))
        assertEquals(manifest, decoded)
    }

    @Test
    fun cropObjectFramePreservesVisualPlacementUnrotatedAndRotated() {
        val img = PageObject(
            id = "img1",
            kind = PageItemKind.IMAGE,
            x = 100f,
            y = 200f,
            width = 200f,
            height = 100f
        )
        // Crop right half, bottom half: [0.5..1.0, 0.5..1.0]
        val c1 = LassoSelector.cropObjectFrame(img, 0.5f, 0.5f, 1f, 1f)
        assertEquals(200f, c1.x, 0.05f)
        assertEquals(250f, c1.y, 0.05f)
        assertEquals(100f, c1.width, 0.05f)
        assertEquals(50f, c1.height, 0.05f)

        // Rotated 90° clockwise around center (200, 250): local (+50, 0) rotates to world (0, +50) -> new center (200, 300)
        val rotImg = img.copy(rotation = 90f)
        val c2 = LassoSelector.cropObjectFrame(rotImg, 0.5f, 0f, 1f, 1f)
        assertEquals(100f, c2.width, 0.05f)
        assertEquals(100f, c2.height, 0.05f)
        assertEquals(200f, c2.x + c2.width * 0.5f, 0.1f)
        assertEquals(300f, c2.y + c2.height * 0.5f, 0.1f)
    }
}
