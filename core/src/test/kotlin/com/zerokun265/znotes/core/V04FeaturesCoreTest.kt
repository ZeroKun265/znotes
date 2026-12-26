package com.zerokun265.znotes.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class V04FeaturesCoreTest {

    private fun obj(id: String, layerId: String = DEFAULT_LAYER_ID, aboveInk: Boolean = false) =
        PageObject(id = id, kind = PageItemKind.SHAPE, x = 0f, y = 0f, width = 100f, height = 100f, layerId = layerId, aboveInk = aboveInk)

    @Test
    fun zOrderObjectForwardBackwardPromotesAcrossInk() {
        val list = listOf(obj("a"), obj("b"))
        // Bring "a" forward over "b"
        val step1 = ZOrderHelper.reorderObject(list, "a", hasLayerStrokes = true, ZOrderAction.BRING_FORWARD)!!
        assertEquals(listOf("b", "a"), step1.map { it.id })
        assertFalse(step1.first { it.id == "a" }.aboveInk)

        // Bring "a" forward again -> promotes above ink!
        val step2 = ZOrderHelper.reorderObject(step1, "a", hasLayerStrokes = true, ZOrderAction.BRING_FORWARD)!!
        assertTrue(step2.first { it.id == "a" }.aboveInk)
        // Hit test puts above-ink object first
        assertEquals(listOf("a", "b"), ZOrderHelper.orderedForHitTest(step2, DEFAULT_LAYER_ID).map { it.id })

        // Send "a" backward -> demotes back below ink
        val step3 = ZOrderHelper.reorderObject(step2, "a", hasLayerStrokes = true, ZOrderAction.SEND_BACKWARD)!!
        assertFalse(step3.first { it.id == "a" }.aboveInk)

        // Send "a" to back
        val step4 = ZOrderHelper.reorderObject(step3, "a", hasLayerStrokes = true, ZOrderAction.SEND_TO_BACK)!!
        assertEquals(listOf("a", "b"), step4.map { it.id })
        // Already at back -> returns null
        assertNull(ZOrderHelper.reorderObject(step4, "a", hasLayerStrokes = true, ZOrderAction.SEND_TO_BACK))
    }

    @Test
    fun zOrderStrokesReordersWithinActiveLayer() {
        val s1 = Stroke(listOf(Point(0f, 0f)), 0xFF000000.toInt(), 4f)
        val s2 = Stroke(listOf(Point(10f, 10f)), 0xFF111111.toInt(), 4f)
        val s3 = Stroke(listOf(Point(20f, 20f)), 0xFF222222.toInt(), 4f)
        val strokes = listOf(s1, s2, s3)

        val toFront = ZOrderHelper.reorderStrokes(strokes, DEFAULT_LAYER_ID, ZOrderAction.BRING_TO_FRONT) { it === s1 }!!
        assertTrue(toFront[2] === s1)

        val backward = ZOrderHelper.reorderStrokes(toFront, DEFAULT_LAYER_ID, ZOrderAction.SEND_BACKWARD) { it === s1 }!!
        assertTrue(backward[1] === s1)

        val toBack = ZOrderHelper.reorderStrokes(backward, DEFAULT_LAYER_ID, ZOrderAction.SEND_TO_BACK) { it === s1 }!!
        assertTrue(toBack[0] === s1)
    }

    @Test
    fun outlineEditorCrudAndPageShift() {
        var list = emptyList<OutlineEntry>()
        list = OutlineEditor.add(list, "Chapter 1", 0, 0, pageCount = 10)
        list = OutlineEditor.add(list, "Section 1.1", 2, 0, pageCount = 10)
        list = OutlineEditor.indent(list, 1)
        assertEquals(1, list[1].level)

        list = OutlineEditor.moveUp(list, 1)
        assertEquals("Section 1.1", list[0].title)
        list = OutlineEditor.moveDown(list, 0)
        assertEquals("Chapter 1", list[0].title)

        list = OutlineEditor.update(list, 1, "Section 1.1 Revised", 3, 2, pageCount = 10)
        assertEquals("Section 1.1 Revised", list[1].title)
        assertEquals(3, list[1].pageIndex)
        assertEquals(2, list[1].level)

        // Page inserted at index 1 shifts pageIndex >= 1 by +1
        val shifted = OutlineEditor.onPageInserted(list, 1)
        assertEquals(0, shifted[0].pageIndex)
        assertEquals(4, shifted[1].pageIndex)

        // Deleting page 0 removes Chapter 1 and shifts Section down
        val afterDel = OutlineEditor.onPageDeleted(shifted, 0, remainingCount = 10)
        assertEquals(1, afterDel.size)
        assertEquals(3, afterDel[0].pageIndex)
    }

    @Test
    fun pageRangeParserHandlesRangesAndErrors() {
        assertEquals(listOf(0, 1, 2, 3, 4), PageRangeParser.parse("", 5).getOrThrow())
        assertEquals(listOf(0, 1, 2, 4, 7, 8, 9), PageRangeParser.parse("1-3, 5, 10-8, 2", 10).getOrThrow())
        assertEquals(listOf(0, 1, 2), PageRangeParser.parse("-3", 5).getOrThrow())
        assertEquals(listOf(3, 4), PageRangeParser.parse("4-", 5).getOrThrow())
        assertTrue(PageRangeParser.parse("0-2", 5).isFailure)
        assertTrue(PageRangeParser.parse("1-9", 5).isFailure)
        assertTrue(PageRangeParser.parse("abc", 5).isFailure)
    }

    @Test
    fun noteSearchEngineSearchesAllSourcesIncludingOcrAndLatex() {
        val doc = NotebookDoc(
            outlines = listOf(OutlineEntry("Maxwell Equations", 0, 0)),
            pages = listOf(
                Page(
                    objects = listOf(
                        PageObject("t1", PageItemKind.TEXT, 0f, 0f, 100f, 50f, text = "Gauss law for magnetism"),
                        PageObject("l1", PageItemKind.LATEX, 0f, 0f, 100f, 50f, text = "\\nabla \\cdot B = 0")
                    ),
                    extractedText = "Electromagnetism chapter summary",
                    ocrText = "teorema della divergenza Gauss"
                )
            )
        )
        val gaussHits = NoteSearchEngine.searchDocument(doc, "gauss", noteId = "n1", noteTitle = "Physics")
        assertEquals(2, gaussHits.size)
        assertTrue(gaussHits.any { it.source == SearchHitSource.TEXT_BOX })
        assertTrue(gaussHits.any { it.source == SearchHitSource.OCR_HANDWRITING })

        val latexHits = NoteSearchEngine.searchDocument(doc, "nabla")
        assertEquals(1, latexHits.size)
        assertEquals(SearchHitSource.LATEX, latexHits[0].source)

        val outlineHits = NoteSearchEngine.searchDocument(doc, "maxwell")
        assertEquals(1, outlineHits.size)
        assertEquals(SearchHitSource.OUTLINE, outlineHits[0].source)
    }

    @Test
    fun onoteV1RoundTripPreservesV04OptionalFields() {
        val original = NotebookDoc(
            defaultTemplate = TemplateSpec(customTemplateId = "tpl_custom_1"),
            cover = CoverStyle.NONE,
            customCoverId = "cov_custom_2",
            pages = listOf(
                Page(
                    objects = listOf(obj("topObj", aboveInk = true)),
                    ocrText = "handwritten indexed keywords"
                )
            )
        )
        val buf = ByteArrayOutputStream()
        NoteCodec.writeDoc(original, buf)
        val loaded = NoteCodec.readDoc(ByteArrayInputStream(buf.toByteArray()))
        assertEquals("tpl_custom_1", loaded.defaultTemplate.customTemplateId)
        assertEquals("cov_custom_2", loaded.customCoverId)
        assertEquals("handwritten indexed keywords", loaded.pages[0].ocrText)
        assertTrue(loaded.pages[0].objects[0].aboveInk)
    }

    @Test
    fun svgExporterSupportsPageSubsetAndAnnotationsToggle() {
        val doc = NotebookDoc(
            pages = listOf(
                Page(strokes = listOf(Stroke(listOf(Point(10f, 10f), Point(90f, 90f)), 0xFF000000.toInt(), 4f))),
                Page(strokes = listOf(Stroke(listOf(Point(20f, 20f), Point(80f, 80f)), 0xFF0000FF.toInt(), 4f)))
            )
        )
        val subset = SvgExporter.exportDocument(doc, pageIndices = listOf(1), includeAnnotations = false)
        assertTrue(subset.contains("id=\"page-1\""))
        assertFalse(subset.contains("id=\"page-2\""))
        assertFalse(subset.contains("<path d=\"M"))
        assertNotNull(subset)
    }

    @Test
    fun strokeClustererSplitsFarApartWordsAndIgnoresGiantFrames() {
        val wordTop = listOf(
            Stroke(listOf(Point(100f, 100f), Point(130f, 120f)), 0xFF000000.toInt(), 4f),
            Stroke(listOf(Point(145f, 102f), Point(175f, 122f)), 0xFF000000.toInt(), 4f)
        )
        val wordBottom = listOf(
            Stroke(listOf(Point(120f, 900f), Point(160f, 930f)), 0xFF000000.toInt(), 4f)
        )
        val giantFrame = Stroke(
            listOf(Point(20f, 20f), Point(950f, 20f), Point(950f, 1300f), Point(20f, 1300f)),
            0xFF000000.toInt(),
            4f
        )
        val page = Page(strokes = wordTop + wordBottom + listOf(giantFrame))
        val clusters = StrokeClusterer.clusterPageInkStrokes(page)
        assertEquals(2, clusters.size)
        assertEquals(2, clusters[0].size)
        assertEquals(1, clusters[1].size)
    }

    @Test
    fun noteSearchEngineSupportsOptionalFuzzyFind() {
        val doc = NotebookDoc(
            pages = listOf(
                Page(
                    ocrText = "Teorema della continuità e velocità di Maxwell"
                )
            )
        )
        // Exact mode rejects typos and missing accents
        assertTrue(NoteSearchEngine.searchDocument(doc, "Maxvell", fuzzy = false).isEmpty())
        assertTrue(NoteSearchEngine.searchDocument(doc, "continuita", fuzzy = false).isEmpty())

        // Fuzzy mode matches typos, missing accents, and multi-word queries
        val typoHits = NoteSearchEngine.searchDocument(doc, "Maxvell", fuzzy = true)
        assertEquals(1, typoHits.size)
        assertEquals("Maxwell", typoHits[0].matchedToken)

        val accentHits = NoteSearchEngine.searchDocument(doc, "continuita velocita", fuzzy = true)
        assertEquals(1, accentHits.size)

        // Unrelated words still do not match
        assertTrue(NoteSearchEngine.searchDocument(doc, "elefante", fuzzy = true).isEmpty())
    }

    @Test
    fun noteSearchEngineRespectsSourceFiltersAndImageOcr() {
        val doc = NotebookDoc(
            pages = listOf(
                Page(
                    extractedText = "Textbook mention of entropy",
                    ocrText = "handwritten entropy note",
                    imageOcrText = "diagram label entropy"
                )
            )
        )
        // Excluding DOCUMENT_TEXT skips the textbook body while keeping handwriting & image OCR
        val noBook = NoteSearchEngine.searchDocument(
            doc,
            "entropy",
            enabledSources = setOf(SearchHitSource.OCR_HANDWRITING, SearchHitSource.IMAGE_OCR)
        )
        assertEquals(2, noBook.size)
        assertTrue(noBook.none { it.source == SearchHitSource.DOCUMENT_TEXT })
        assertTrue(noBook.any { it.source == SearchHitSource.IMAGE_OCR })

        // Round-trip imageOcrText in .onote v1
        val buf = ByteArrayOutputStream()
        NoteCodec.writeDoc(doc, buf)
        val loaded = NoteCodec.readDoc(ByteArrayInputStream(buf.toByteArray()))
        assertEquals("diagram label entropy", loaded.pages[0].imageOcrText)
    }
}
