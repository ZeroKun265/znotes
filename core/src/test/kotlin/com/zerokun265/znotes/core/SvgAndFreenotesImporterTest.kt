package com.zerokun265.znotes.core

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SvgAndFreenotesImporterTest {

    @Test
    fun svgExportAndImportRoundTripsMaskedPrecisionEraser() {
        val hl = Stroke(
            points = listOf(Point(40f, 100f), Point(260f, 100f), Point(40f, 140f), Point(260f, 140f)),
            color = 0xFFFCA5A5.toInt(),
            width = 36f,
            tool = Tool.HIGHLIGHTER,
            opacity = 0.45f,
            roundCap = true,
            masks = listOf(
                EraserMask(listOf(Point(130f, 100f), Point(170f, 120f), Point(130f, 140f)), width = 24f)
            )
        )
        val txt = PageObject("t1", PageItemKind.TEXT, 60f, 300f, 220f, 60f, text = "Hello SVG", fontSize = 30f, bold = true, rotation = 15f)
        val doc = NotebookDoc(pages = listOf(Page(strokes = listOf(hl), objects = listOf(txt))))

        val svg = SvgExporter.exportPage(doc, 0, HighlighterBlendMode.NORMAL)
        assertTrue(svg.contains("""<mask id="erase_mask_0""""), "Expected SVG <mask> for precision eraser")
        assertTrue(svg.contains("""mask="url(#erase_mask_0)""""))
        assertTrue(svg.contains("""rotate(15"""), "Expected rotated object transform in SVG")

        val imported = SvgImporter.importSvg(svg)
        assertEquals(1, imported.pages.size)
        val p = imported.pages[0]
        val importedHl = p.strokes.firstOrNull { it.tool == Tool.HIGHLIGHTER }
        assertTrue(importedHl != null, "Highlighter stroke should import")
        assertTrue(importedHl.masks.isNotEmpty(), "SVG <mask> should import back as attached EraserMask on stroke")
        assertEquals("Hello SVG", p.objects.first().text)
        assertEquals(15f, p.objects.first().rotation, 0.1f)
    }

    @Test
    fun freenotesImporterReadsMultiPageSvgZipAndJsonArchive() {
        // 1. Multi-page SVG zip (like FreeNotes SVG export)
        val svg1 = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 800 1000"><path d="M 10 20 L 200 200" stroke="#2563EB" stroke-width="5"/></svg>"""
        val svg2 = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 800 1000"><path d="M 50 50 Q 100 150 250 80" stroke="#DC2626" stroke-width="6"/></svg>"""
        val zip1 = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { z ->
                z.putNextEntry(ZipEntry("page_1.svg")); z.write(svg1.toByteArray()); z.closeEntry()
                z.putNextEntry(ZipEntry("page_2.svg")); z.write(svg2.toByteArray()); z.closeEntry()
            }
        }.toByteArray()
        val res1 = FreenotesImporter.importBytes(zip1)
        val doc1 = requireNotNull(res1.doc)
        assertEquals(2, doc1.pages.size)
        assertEquals(1, doc1.pages[0].strokes.size)
        assertEquals(1, doc1.pages[1].strokes.size)

        // 2. JSON stroke bundle inside .freenotes ZIP
        val jsonPayload = """{"pages":[{"width":1000,"height":1414,"strokes":[{"tool":"highlighter","color":"#FDE047","width":24,"points":[[10,20,1],[200,20,1]]}]}]}"""
        val zip2 = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { z ->
                z.putNextEntry(ZipEntry("note.json")); z.write(jsonPayload.toByteArray()); z.closeEntry()
            }
        }.toByteArray()
        val res2 = FreenotesImporter.importBytes(zip2)
        val doc2 = requireNotNull(res2.doc)
        assertEquals(1, doc2.pages.size)
        assertEquals(Tool.HIGHLIGHTER, doc2.pages[0].strokes[0].tool)
    }
}
