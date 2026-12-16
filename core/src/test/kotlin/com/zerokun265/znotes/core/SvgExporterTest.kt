package com.zerokun265.znotes.core

import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SvgExporterTest {

    private fun assertValidXml(svg: String) {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val builder = factory.newDocumentBuilder()
        builder.parse(ByteArrayInputStream(svg.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun unifiesBackgroundIntoSingleGroupWithReusablePattern() {
        val spec = TemplateSpec(PageTemplate.DOTS, spacing = 40f)
        val page = Page.fromTemplate(spec).add(
            Stroke(listOf(Point(10f, 10f), Point(200f, 100f)), 0xFF000000.toInt(), 4f, Tool.PEN)
        )
        val doc = NotebookDoc(pages = listOf(page))
        val svg = SvgExporter.exportPage(doc, 0)
        assertValidXml(svg)

        assertTrue(svg.contains("""<pattern id="bg-pattern""""))
        assertTrue(svg.contains("""<g id="background""""))
        assertTrue(svg.contains("""fill="url(#bg-pattern)""""))
        // Should NOT emit hundreds of individual <circle> elements for a dotted page
        val circleCount = Regex("<circle ").findAll(svg).count()
        assertTrue(circleCount == 1, "Expected 1 pattern <circle>, got $circleCount")
    }

    @Test
    fun respectsSmartDarkForPaperPenAndHighlighterAndBookmarkSticky() {
        val penStroke = Stroke(listOf(Point(20f, 20f), Point(120f, 40f)), 0xFF111827.toInt(), 5f, Tool.PEN)
        val hlStroke = Stroke(listOf(Point(20f, 50f), Point(160f, 50f)), 0xFFFDE047.toInt(), 24f, Tool.HIGHLIGHTER)
        val bookmarkSticky = PageObject(
            id = "bm1", kind = PageItemKind.STICKY_NOTE, x = 80f, y = 120f, width = 220f, height = 90f,
            text = "Key Formula", bgColor = 0xFFFFF59D.toInt(), isBookmark = true
        )
        val missingRotatedImage = PageObject(
            id = "img_missing", kind = PageItemKind.IMAGE, x = 100f, y = 100f, width = 200f, height = 150f,
            assetPath = "missing.png", rotation = 25f
        )
        val starShape = PageObject(
            id = "sh1", kind = PageItemKind.SHAPE, x = 250f, y = 300f, width = 180f, height = 180f,
            shapeType = "star", color = 0xFF2563EB.toInt(), bgColor = 0x8838BDF8.toInt(),
            gradientEndColor = 0xFF7C3AED.toInt(), fillGradientAngle = 60f,
            borderGradientEndColor = 0xFFEC4899.toInt(), borderGradientAngle = 15f
        )
        val page = Page(strokes = listOf(penStroke, hlStroke), objects = listOf(bookmarkSticky, missingRotatedImage, starShape))
        val doc = NotebookDoc(pages = listOf(page), smartDarkInversion = true)

        val svg = SvgExporter.exportPage(doc, 0, HighlighterBlendMode.SCREEN)
        assertValidXml(svg)
        assertTrue(svg.contains("#16181D"), "Expected dark paper background")
        assertFalse(svg.contains("""stroke="#111827""""), "Pen ink should be inverted in Smart Dark mode")
        assertFalse(svg.contains("""stroke="#FDE047""""), "Highlighter ink should be adapted in Smart Dark mode")
        assertTrue(svg.contains("mix-blend-mode:screen"))
        assertTrue(svg.contains("<polygon "), "Bookmark sticky note and star should export as polygon")
        assertTrue(svg.contains("Key Formula"))
        assertTrue(svg.contains("<linearGradient "))
        assertFalse(svg.contains("#66000000"), "Should not emit invalid 8-digit SVG hex colors")

        // Verify SmartDarkColors transforms both dark pen and bright highlighter cleanly
        assertNotEquals(0xFF111827.toInt(), SmartDarkColors.invertInk(0xFF111827.toInt()))
        assertNotEquals(0xFF2563EB.toInt(), SmartDarkColors.invertInk(0xFF2563EB.toInt()))
        assertNotEquals(0xFFFDE047.toInt(), SmartDarkColors.invertHighlighter(0xFFFDE047.toInt()))
    }

    @Test
    fun exportsWholeNotebookAsValidMultiPageSvgWithPdfBackground() {
        val p1 = Page(
            template = PageTemplate.RULE,
            strokes = listOf(Stroke(listOf(Point(10f, 10f), Point(300f, 120f)), 0xFF111827.toInt(), 4f, Tool.PEN))
        )
        val p2 = Page(
            template = PageTemplate.PLAIN,
            pdfAssetPath = "pdf_page_1.pdf",
            pdfPageIndex = 1,
            objects = listOf(
                PageObject(id = "t2", kind = PageItemKind.TEXT, x = 50f, y = 80f, width = 300f, height = 60f, text = "Page 2 Note")
            )
        )
        val doc = NotebookDoc(pages = listOf(p1, p2))
        val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val svg = SvgExporter.exportDocument(doc) { idx -> if (idx == 1) fakePng else null }
        assertValidXml(svg)

        assertTrue(svg.contains("<sodipodi:namedview"))
        assertTrue(svg.contains("""id="inkscape_page_1""""))
        assertTrue(svg.contains("""id="inkscape_page_2""""))
        assertTrue(svg.contains("""<g id="page-1""""))
        assertTrue(svg.contains("""<g id="page-2""""))
        assertTrue(svg.contains("data:image/png;base64,"))
        assertTrue(svg.contains("Page 2 Note"))
    }

    @Test
    fun exportsHeartStickerAndRegularAndBookmarkStickyNotesFaithfully() {
        val heart = PageObject(
            id = "h1", kind = PageItemKind.STICKER, x = 200f, y = 200f, width = 160f, height = 160f,
            color = 0xFFE11D48.toInt(), stickerId = "heart"
        )
        val sticky = PageObject(
            id = "s1", kind = PageItemKind.STICKY_NOTE, x = 50f, y = 50f, width = 300f, height = 220f,
            text = "Hello Sticky", bgColor = 0xFFFFF59D.toInt(), isBookmark = false
        )
        val bookmark = PageObject(
            id = "s2", kind = PageItemKind.STICKY_NOTE, x = 50f, y = 320f, width = 260f, height = 90f,
            text = "Bookmark Note", bgColor = 0xFFFFF59D.toInt(), isBookmark = true
        )
        val doc = NotebookDoc(pages = listOf(Page(objects = listOf(heart, sticky, bookmark))))
        val svg = SvgExporter.exportPage(doc, 0)
        assertValidXml(svg)
        // Heart must export as cubic bezier <path>, NOT placeholder <rect>
        assertTrue(svg.contains("C ") && svg.contains("""fill="#E11D48""""))
        // Regular sticky note has top header <path> + text
        assertTrue(svg.contains("Hello Sticky"))
        // Bookmark sticky note has arrow <polygon> + left strip + text
        assertTrue(svg.contains("<polygon ") && svg.contains("Bookmark Note"))
    }
}
