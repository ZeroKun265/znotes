package com.zerokun265.znotes.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class NoteCodecTest {
    private fun samplePages() = listOf(
        Page().add(Stroke(listOf(Point(1f, 2f, 0.5f), Point(3f, 4f, 1f)), 0xFF00FF00.toInt(), 3f)),
        Page().add(Stroke(listOf(Point(10f, 20f, 0.2f)), 0xFFFF0000.toInt(), 6f, Tool.PEN))
    )

    @Test
    fun roundTripPreservesPages() {
        val pages = samplePages()
        val out = ByteArrayOutputStream()
        NoteCodec.write(pages, out)
        val back = NoteCodec.read(ByteArrayInputStream(out.toByteArray()))
        assertEquals(2, back.size)
        assertEquals(pages[0].strokes[0].color, back[0].strokes[0].color)
        assertEquals(pages[0].strokes[0].points, back[0].strokes[0].points)
        assertEquals(3f, back[0].strokes[0].width)
        assertEquals(0xFFFF0000.toInt(), back[1].strokes[0].color)
    }

    @Test
    fun manifestHasFormatVersionPages() {
        val out = ByteArrayOutputStream()
        NoteCodec.write(samplePages(), out)
        val text = java.util.zip.ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { z ->
            var m: String? = null
            while (true) {
                val e = z.nextEntry ?: break
                if (e.name == "manifest.json") {
                    m = z.readBytes().toString(Charsets.UTF_8)
                }
                z.closeEntry()
            }
            m
        }
        assertTrue(text!!.contains("\"format\":\"onote\""), text)
        assertTrue(text.contains("\"version\":1"), text)
        assertTrue(text.contains("\"pages\":2"), text)
    }

    @Test
    fun newerVersionRejected() {
        val tooNew = """{"format":"onote","version":2,"pages":0}"""
        val zip = ByteArrayOutputStream()
        ZipOutputStream(zip).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("manifest.json"))
            z.write(tooNew.toByteArray())
            z.closeEntry()
        }
        assertFailsWith<IllegalArgumentException> {
            NoteCodec.read(ByteArrayInputStream(zip.toByteArray()))
        }
    }

    @Test
    fun emptyPagesRoundTrip() {
        val zip = ByteArrayOutputStream()
        ZipOutputStream(zip).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("manifest.json"))
            z.write("""{"format":"onote","version":1,"pages":0}""".toByteArray())
            z.closeEntry()
        }
        val back = NoteCodec.read(ByteArrayInputStream(zip.toByteArray()))
        assertTrue(back.isEmpty())
    }

    @Test
    fun notebookDocPreservesTemplatesKindAndAssets() {
        val spec = TemplateSpec(PageTemplate.DOTS, 32f, 0xFF808080.toInt(), 0xFFFFFBF0.toInt())
        val p1 = Page.fromTemplate(spec, width = 1600f, height = 900f, backgroundAsset = "assets/slide_1.png")
            .add(Stroke(listOf(Point(5f, 6f, 0.8f)), 0xFF0000FF.toInt(), 4f, Tool.HIGHLIGHTER))
        val doc = NotebookDoc(
            kind = NoteKind.WHITEBOARD,
            defaultTemplate = spec,
            pages = listOf(p1),
            assets = mapOf("assets/slide_1.png" to byteArrayOf(1, 2, 3, 4))
        )
        val out = ByteArrayOutputStream()
        NoteCodec.writeDoc(doc, out)
        val back = NoteCodec.readDoc(ByteArrayInputStream(out.toByteArray()))
        assertEquals(NoteKind.WHITEBOARD, back.kind)
        assertEquals(spec, back.defaultTemplate)
        assertEquals(1, back.pages.size)
        assertEquals(PageTemplate.DOTS, back.pages[0].template)
        assertEquals(32f, back.pages[0].patternSpacing)
        assertEquals(1600f, back.pages[0].width)
        assertEquals(900f, back.pages[0].height)
        assertEquals("assets/slide_1.png", back.pages[0].backgroundAsset)
        assertEquals(Tool.HIGHLIGHTER, back.pages[0].strokes[0].tool)
        assertEquals(listOf<Byte>(1, 2, 3, 4), back.assets["assets/slide_1.png"]?.toList())
    }

    @Test
    fun roundTripPreservesLayersObjectsOutlinesAudioAndFlags() {
        val layer2 = PageLayer("layer_2", "Ink", visible = true, locked = false)
        val obj = PageObject("o1", PageItemKind.TEXT, 40f, 60f, 220f, 80f, text = "Formula", layerId = "layer_2")
        val page = Page(
            strokes = listOf(Stroke(listOf(Point(10f, 20f)), 0xFF111827.toInt(), 4f, Tool.BALLPOINT, "layer_2")),
            objects = listOf(obj),
            layers = listOf(PageLayer(), layer2),
            activeLayerId = "layer_2",
            bookmarked = true,
            extractedText = "Vector Calculus"
        )
        val doc = NotebookDoc(
            cover = CoverStyle.CLASSIC_NAVY,
            pages = listOf(page),
            outlines = listOf(OutlineEntry("Chapter 1", 0, 0)),
            audioClips = listOf(AudioClip("a1", "Lecture", "assets/audio_1.m4a", 5000L, 100L)),
            turnHorizontal = true,
            autoAddPage = true,
            smartDarkInversion = true,
            lockPinHash = "1234hash"
        )
        val out = ByteArrayOutputStream()
        NoteCodec.writeDoc(doc, out)
        val back = NoteCodec.readDoc(ByteArrayInputStream(out.toByteArray()))
        assertEquals(CoverStyle.CLASSIC_NAVY, back.cover)
        assertTrue(back.turnHorizontal)
        assertTrue(back.autoAddPage)
        assertTrue(back.smartDarkInversion)
        assertEquals("1234hash", back.lockPinHash)
        assertEquals(1, back.outlines.size)
        assertEquals(1, back.audioClips.size)
        assertTrue(back.pages[0].bookmarked)
        assertEquals("Vector Calculus", back.pages[0].extractedText)
        assertEquals(2, back.pages[0].layers.size)
        assertEquals("Formula", back.pages[0].objects[0].text)
        assertEquals(Tool.BALLPOINT, back.pages[0].strokes[0].tool)
    }

    @Test
    fun roundTripPreservesStylesTapeStickyNotesLinksAndSpread() {
        val richText = PageObject(
            id = "rt1", kind = PageItemKind.TEXT, x = 10f, y = 20f, width = 300f, height = 100f,
            text = "Important", color = 0xFFEF4444.toInt(), fontSize = 36f,
            bold = true, italic = true, underline = true, strikethrough = false
        )
        val sticky = PageObject(
            id = "sn1", kind = PageItemKind.STICKY_NOTE, x = 50f, y = 60f, width = 260f, height = 220f,
            text = "Remember theorem", bgColor = 0xFFFFF59D.toInt(), collapsed = true, isBookmark = true, rotation = 30f
        )
        val link = PageObject(
            id = "lk1", kind = PageItemKind.LINK, x = 90f, y = 300f, width = 240f, height = 64f,
            text = "See page 2", linkPageIndex = 1
        )
        val wavy = Stroke(
            listOf(Point(0f, 0f), Point(50f, 50f)), 0xFF2563EB.toInt(), 5f, Tool.PENCIL,
            style = StrokeStyle.WAVY, opacity = 0.65f, feather = 0.8f,
            masks = listOf(EraserMask(listOf(Point(20f, 20f), Point(30f, 30f)), 18f))
        )
        val tape = Stroke(listOf(Point(10f, 10f), Point(200f, 10f)), 0xFFF59E0B.toInt(), 40f, Tool.TAPE, revealed = true, roundCap = false, tapePattern = TapePattern.CHECKER)
        val eraserMask = Stroke(listOf(Point(20f, 20f), Point(80f, 20f)), 0, 22f, Tool.ERASER, eraserTarget = EraserTarget.HIGHLIGHTER)
        val cover = Page.coverPage(TemplateSpec(), CoverStyle.SAGE).add(wavy)
        val doc = NotebookDoc(
            cover = CoverStyle.SAGE,
            pages = listOf(cover, Page(strokes = listOf(wavy, tape, eraserMask), objects = listOf(richText, sticky, link))),
            twoPageSpread = true,
            allTapeRevealed = true
        )
        val out = ByteArrayOutputStream()
        NoteCodec.writeDoc(doc, out)
        val back = NoteCodec.readDoc(ByteArrayInputStream(out.toByteArray()))
        assertTrue(back.twoPageSpread)
        assertTrue(back.allTapeRevealed)
        assertTrue(back.pages[0].isCover)
        assertEquals(CoverStyle.SAGE, back.pages[0].coverStyle)
        assertEquals(1, back.pages[0].strokes.size)
        val p = back.pages[1]
        assertEquals(StrokeStyle.WAVY, p.strokes[0].style)
        assertEquals(0.65f, p.strokes[0].opacity, 0.01f)
        assertEquals(0.8f, p.strokes[0].feather, 0.01f)
        assertEquals(1, p.strokes[0].masks.size)
        assertEquals(18f, p.strokes[0].masks[0].width, 0.01f)
        assertEquals(Tool.TAPE, p.strokes[1].tool)
        assertTrue(p.strokes[1].revealed)
        assertEquals(false, p.strokes[1].roundCap)
        assertEquals(TapePattern.CHECKER, p.strokes[1].tapePattern)
        assertEquals(Tool.ERASER, p.strokes[2].tool)
        assertEquals(EraserTarget.HIGHLIGHTER, p.strokes[2].eraserTarget)
        assertEquals(PageItemKind.TEXT, p.objects[0].kind)
        assertTrue(p.objects[0].bold && p.objects[0].italic && p.objects[0].underline)
        assertEquals(PageItemKind.STICKY_NOTE, p.objects[1].kind)
        assertEquals(0xFFFFF59D.toInt(), p.objects[1].bgColor)
        assertTrue(p.objects[1].collapsed)
        assertTrue(p.objects[1].isBookmark)
        assertEquals(30f, p.objects[1].rotation, 0.01f)
        assertEquals(PageItemKind.LINK, p.objects[2].kind)
        assertEquals(1, p.objects[2].linkPageIndex)
    }
}
