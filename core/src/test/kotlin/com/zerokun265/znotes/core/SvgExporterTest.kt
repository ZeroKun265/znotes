package com.zerokun265.znotes.core

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SvgExporterTest {

    @Test
    fun unifiesBackgroundIntoSingleGroupWithReusablePattern() {
        val spec = TemplateSpec(PageTemplate.DOTS, spacing = 40f)
        val page = Page.fromTemplate(spec).add(
            Stroke(listOf(Point(10f, 10f), Point(200f, 100f)), 0xFF000000.toInt(), 4f, Tool.PEN)
        )
        val doc = NotebookDoc(pages = listOf(page))
        val svg = SvgExporter.exportPage(doc, 0)

        assertTrue(svg.contains("""<pattern id="bg-pattern""""))
        assertTrue(svg.contains("""<g id="background">"""))
        assertTrue(svg.contains("""fill="url(#bg-pattern)"/>"""))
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
        val page = Page(strokes = listOf(penStroke, hlStroke), objects = listOf(bookmarkSticky))
        val doc = NotebookDoc(pages = listOf(page), smartDarkInversion = true)

        val svg = SvgExporter.exportPage(doc, 0, HighlighterBlendMode.SCREEN)
        assertTrue(svg.contains("#16181D"), "Expected dark paper background")
        assertFalse(svg.contains("""stroke="#111827""""), "Pen ink should be inverted in Smart Dark mode")
        assertFalse(svg.contains("""stroke="#FDE047""""), "Highlighter ink should be adapted in Smart Dark mode")
        assertTrue(svg.contains("mix-blend-mode:screen"))
        assertTrue(svg.contains("<polygon "), "Bookmark sticky note should export as arrow polygon")
        assertTrue(svg.contains("Key Formula"))

        // Verify SmartDarkColors transforms both dark pen and bright highlighter cleanly
        assertNotEquals(0xFF111827.toInt(), SmartDarkColors.invertInk(0xFF111827.toInt()))
        assertNotEquals(0xFF2563EB.toInt(), SmartDarkColors.invertInk(0xFF2563EB.toInt()))
        assertNotEquals(0xFFFDE047.toInt(), SmartDarkColors.invertHighlighter(0xFFFDE047.toInt()))
    }
}
