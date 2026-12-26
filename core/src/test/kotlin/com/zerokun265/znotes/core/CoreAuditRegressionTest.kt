package com.zerokun265.znotes.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreAuditRegressionTest {

    @Test
    fun svgImporterHandlesMalformedPathsAndArcsAndCss8Hex() {
        // Must not infinite-loop on leading numbers or post-Z numbers
        assertTrue(SvgImporter.parsePathData("10 20 30").isEmpty())
        val postZ = SvgImporter.parsePathData("M 0 0 L 10 10 Z 50 60")
        assertEquals(1, postZ.size)
        assertEquals(3, postZ[0].size)

        // ZNotes exported circle uses M ... A ... A ... Z — must parse smoothly without spikes
        val arcPaths = SvgImporter.parsePathData("M 100 150 A 50 50 0 1 0 200 150 A 50 50 0 1 0 100 150 Z")
        assertEquals(1, arcPaths.size)
        assertTrue(arcPaths[0].size >= 20, "Arc should sample smoothly")
        assertTrue(arcPaths[0].all { it.x in 99f..201f && it.y in 99f..201f })

        // 8-digit CSS hex #RRGGBBAA -> ARGB (#80FF0000)
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="400" height="400">
              <g id="p0_background"><rect width="400" height="400" fill="#ffffff"/></g>
              <rect x="0" y="0" width="80" height="40" transform="translate(50 60)" stroke="#ff000080" stroke-width="4" fill="none"/>
            </svg>
        """.trimIndent()
        val (page, _) = SvgImporter.parsePage(svg)
        assertEquals(1, page.strokes.size)
        assertEquals(0x80FF0000.toInt(), page.strokes[0].color)
        assertEquals(50f, page.strokes[0].points.first().x, 0.5f)
        assertEquals(60f, page.strokes[0].points.first().y, 0.5f)
    }

    @Test
    fun ocrFuzzyCleanerPreservesItalianAccentsAndLanguageScoping() {
        val accented = listOf(listOf(OcrWordSpan("perché", 0.72f), OcrWordSpan("velocità", 0.70f), OcrWordSpan("continuità", 0.68f)))
        assertEquals("perché velocità continuità", OcrFuzzyCleaner.cleanLines(accented, level = 2, language = "it"))

        // Level 0 should NOT uppercase identity-protected lowercase shorthands, and SHOULD expand punctuation-wrapped ones
        val level0 = listOf(listOf(OcrWordSpan("def.", 0.8f), OcrWordSpan("(CONS.)", 0.9f)))
        assertEquals(
            "def. (conservativo)",
            OcrFuzzyCleaner.cleanLines(level0, level = 0, language = "it", customShorthands = mapOf("DEF." to "DEF.", "CONS." to "conservativo"))
        )
    }

    @Test
    fun pageRotate90RotatesShapeMasksToo() {
        val shape = PageObject(
            id = "s1",
            kind = PageItemKind.SHAPE,
            x = 100f, y = 200f, width = 80f, height = 60f,
            masks = listOf(EraserMask(listOf(Point(110f, 220f)), 20f))
        )
        val page = Page(width = 1000f, height = 1400f, objects = listOf(shape))
        val rotated = page.rotate90()
        val rotPt = rotated.objects.first().masks.first().points.first()
        assertEquals(1400f - 220f, rotPt.x, 0.01f)
        assertEquals(110f, rotPt.y, 0.01f)
    }

    @Test
    fun noteMergerPreservesEmbeddedAssetsPdfAudioOutlinesAndLinkOffsets() {
        val doc1 = NotebookDoc(
            pages = listOf(
                Page(
                    pdfAssetPath = "assets/source.pdf",
                    pdfPageIndex = 0,
                    objects = listOf(PageObject("img1", PageItemKind.IMAGE, 10f, 10f, 50f, 50f, assetPath = "assets/img.png"))
                )
            ),
            outlines = listOf(OutlineEntry("Ch1", 0)),
            audioClips = listOf(AudioClip("a1", "Rec1", "assets/a1.m4a", 5000L)),
            assets = mapOf(
                "assets/source.pdf" to byteArrayOf(1, 2),
                "assets/img.png" to byteArrayOf(3, 4),
                "assets/a1.m4a" to byteArrayOf(5, 6)
            )
        )
        val doc2 = NotebookDoc(
            pages = listOf(
                Page(
                    pdfAssetPath = "assets/source.pdf",
                    pdfPageIndex = 0,
                    objects = listOf(PageObject("lnk1", PageItemKind.LINK, 10f, 10f, 50f, 50f, linkPageIndex = 0))
                )
            ),
            outlines = listOf(OutlineEntry("Ch2", 0)),
            assets = mapOf("assets/source.pdf" to byteArrayOf(7, 8, 9))
        )
        val merged = NoteMerger.merge(listOf(doc1, doc2))
        assertEquals(2, merged.pages.size)
        assertEquals("assets/m0_source.pdf", merged.pages[0].pdfAssetPath)
        assertEquals("assets/m1_source.pdf", merged.pages[1].pdfAssetPath)
        assertEquals(2, merged.assets["assets/m0_source.pdf"]?.size)
        assertEquals(3, merged.assets["assets/m1_source.pdf"]?.size)
        assertEquals("assets/m0_img.png", merged.pages[0].objects.first().assetPath)
        assertEquals(1, merged.pages[1].objects.first().linkPageIndex)
        assertEquals(listOf(0, 1), merged.outlines.map { it.pageIndex })
        assertEquals(1, merged.audioClips.size)
        assertTrue(merged.assets.containsKey(merged.audioClips.first().assetPath))
    }

    @Test
    fun eraserDeletesErasedCircleAndHandlesTransparentFillAndFastSwipes() {
        // Circle with 0%-alpha fill (ColorPickerDialog encodes 0% black as 0x00010101)
        val circle = PageObject(
            id = "c1", kind = PageItemKind.SHAPE, shapeType = "circle",
            x = 100f, y = 100f, width = 100f, height = 100f,
            fillColor = 0x00010101, strokeWidth = 4f
        )
        // Fast 2-point swipe straight across circle without landing a vertex inside
        val fastMask = EraserMask(listOf(Point(0f, 150f), Point(300f, 150f)), 20f)
        assertTrue(Eraser.doesMaskIntersectShape(circle, fastMask))

        // Circle covered around its perimeter (corners of bounding box left uncovered!)
        val ringMask = EraserMask(
            points = (0..36).map { k ->
                val a = (k / 36.0) * 2.0 * kotlin.math.PI
                Point(150f + (50.0 * kotlin.math.cos(a)).toFloat(), 150f + (50.0 * kotlin.math.sin(a)).toFloat())
            },
            width = 24f
        )
        assertTrue(Eraser.isShapeFullyErased(circle.copy(masks = listOf(ringMask))))
    }

    @Test
    fun lassoNegativeScaleDoesNotProduceNaNWidth() {
        val s = Stroke(listOf(Point(10f, 10f), Point(50f, 50f)), 0xFF000000.toInt(), 6f)
        val flipped = LassoSelector.transformStroke(s, 10f, 10f, 10f, 10f, -1f, 1f)
        assertFalse(flipped.width.isNaN())
        assertEquals(6f, flipped.width, 0.01f)
    }

    @Test
    fun libraryPurgeExpiredTrashReturnsCascadedSubfolderNotes() {
        val lib = Library()
        val parent = lib.createFolder("Parent")
        val child = lib.createFolder("Child", parentId = parent.id)
        val note = lib.createNote("Inside", folderId = child.id)
        lib.trashFolder(parent.id)
        val purged = lib.purgeExpiredTrash(0L, now = System.currentTimeMillis() + 1000L)
        assertTrue(note.id in purged, "Purging expired folder must return nested note IDs for disk deletion")
        assertTrue(lib.folders.isEmpty())
        assertTrue(lib.notes.isEmpty())
    }

    @Test
    fun codecToleratesMissingLibraryFieldsAndInvalidStrokeColorAndUnknownEnums() {
        val lib = LibraryCodec.read(ByteArrayInputStream("""{"version":1}""".toByteArray()))
        assertTrue(lib.folders.isEmpty() && lib.notes.isEmpty() && lib.tags.isEmpty())

        val settings = SettingsCodec.read(ByteArrayInputStream("""{"version":1,"viewMode":"FUTURE_MODE"}""".toByteArray()))
        assertEquals(ViewMode.SYSTEM, settings.viewMode)

        // DocumentTextHelper handles supplementary Unicode entities > 0xFFFF
        assertEquals("\uD835\uDC65", DocumentTextHelper.decodeEntities("&#x1D465;"))

        // VideoSiteControls rejects backslash userinfo trick & leading dot host
        assertNull(VideoSiteControls.detectSite("https://evil.com\\@webex.com/path"))
        assertFalse(VideoSiteControls.matchesHostPattern(".webex.com", "*.webex.com"))

        // OcrTokenizers tolerates malformed JSON
        assertTrue(OcrTokenizers.parseHfTokenizerVocab("{not-json").isEmpty())
        assertTrue(OcrTokenizers.parseTexletVocab("").isEmpty())
    }
}
