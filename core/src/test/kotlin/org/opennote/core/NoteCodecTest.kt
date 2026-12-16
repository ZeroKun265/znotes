package org.opennote.core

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
}
