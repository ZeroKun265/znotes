package com.zerokun265.znotes.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EraserTest {

    private fun stroke(vararg pts: Point) = Stroke(pts.toList(), 0, 3f)

    @Test
    fun perpendicularDistanceToMiddleSegment() {
        // Point 5 above the middle of a horizontal segment.
        val d = Eraser.distanceToSegment(Point(5f, 5f), Point(0f, 0f), Point(10f, 0f))
        assertEquals(5f, d, 0.01f)
    }

    @Test
    fun distanceClampsToEndpointBeyondSegment() {
        // Point past the end measures to the endpoint, not an infinite line.
        val d = Eraser.distanceToSegment(Point(15f, 0f), Point(0f, 0f), Point(10f, 0f))
        assertEquals(5f, d, 0.01f)
    }

    @Test
    fun closeParallelStrokeIsErased() {
        val stroke = stroke(Point(5f, 0f), Point(5f, 10f))
        val path = listOf(Point(5f, 6f), Point(12f, 6f))
        assertTrue(Eraser.findStrokesToErase(listOf(stroke), path).contains(stroke))
    }

    @Test
    fun farStrokeIsNotErased() {
        val stroke = stroke(Point(0f, 0f), Point(0f, 10f))
        val path = listOf(Point(30f, 0f), Point(30f, 10f))
        assertFalse(Eraser.findStrokesToErase(listOf(stroke), path).contains(stroke))
    }

    @Test
    fun dragPassingNearMiddleErasesStroke() {
        // A drag that passes near the middle of a stroke erases it even though the
        // drag's endpoints stay far away. Endpoint-only matching misses this; the
        // dense drag samples a point near the stroke's middle.
        val stroke = stroke(Point(5f, 0f), Point(5f, 10f))
        val path = listOf(Point(0f, 4f), Point(5f, 5f), Point(10f, 6f))
        assertTrue(Eraser.findStrokesToErase(listOf(stroke), path).contains(stroke))
    }

    @Test
    fun thresholdLimitsErasing() {
        // Stroke has width=3f (outer edge at x=1.5f), path is at x=6f (4.5f from edge).
        val stroke = stroke(Point(0f, 0f), Point(0f, 10f))
        val path = listOf(Point(6f, 0f), Point(6f, 10f))
        assertTrue(Eraser.findStrokesToErase(listOf(stroke), path, threshold = 5f).contains(stroke))
        assertFalse(Eraser.findStrokesToErase(listOf(stroke), path, threshold = 4f).contains(stroke))
    }

    @Test
    fun fullEraserHitsOuterEdgeOfWideStrokeWithoutTouchingNearbyThinStroke() {
        // Wide highlighter (width=44f, outer visual edge y=78..122) behind thin pen text (width=3f, y=98.5..101.5)
        val wideHighlighter = Stroke(
            points = listOf(Point(0f, 100f), Point(200f, 100f)),
            color = 0xFFFDE047.toInt(),
            width = 44f,
            tool = Tool.HIGHLIGHTER
        )
        val smallText = Stroke(
            points = listOf(Point(40f, 100f), Point(160f, 100f)),
            color = 0xFF000000.toInt(),
            width = 3f,
            tool = Tool.PEN
        )
        // Eraser (radius=4f) touches the outer edge of the highlighter at y=76f (24f from center, 2f past edge)
        val edgeTouchPath = listOf(Point(100f, 76f), Point(105f, 76f))
        val erased = Eraser.findStrokesToErase(listOf(wideHighlighter, smallText), edgeTouchPath, threshold = 4f)
        assertEquals(listOf(wideHighlighter), erased, "Touching the outer edge of a wide stroke should erase it without hitting inner thin text")

        // Touching an invisible partially-erased tail must NOT delete the stroke
        val maskedTailStroke = Stroke(
            points = listOf(Point(0f, 50f), Point(100f, 50f), Point(200f, 50f)),
            color = 0xFF000000.toInt(),
            width = 10f,
            masks = listOf(EraserMask(listOf(Point(130f, 50f), Point(210f, 50f)), width = 30f))
        )
        val erasedOnInvisibleTail = Eraser.findStrokesToErase(
            listOf(maskedTailStroke),
            listOf(Point(180f, 50f)),
            threshold = 6f
        )
        assertTrue(erasedOnInvisibleTail.isEmpty(), "Touching an invisible erased tail must not delete the stroke")
    }

    @Test
    fun singlePointStrokeNearPathIsErased() {
        val stroke = stroke(Point(5f, 5f))
        val path = listOf(Point(5f, 0f), Point(5f, 10f))
        assertTrue(Eraser.findStrokesToErase(listOf(stroke), path).contains(stroke))
    }

    @Test
    fun precisionMaskAttachesOnPartialEraseAndDeletesWhenFullyCovered() {
        val hl = Stroke(
            points = listOf(Point(0f, 50f), Point(200f, 50f)),
            color = 0xFFFCA5A5.toInt(),
            width = 20f,
            tool = Tool.HIGHLIGHTER
        )
        // Partial cutout in the middle keeps the stroke with 1 attached EraserMask
        val afterPartial = Eraser.applyPrecisionMask(
            strokes = listOf(hl),
            layerId = DEFAULT_LAYER_ID,
            maskPoints = listOf(Point(100f, 40f), Point(100f, 60f)),
            maskDiameter = 26f,
            target = EraserTarget.HIGHLIGHTER
        )!!
        assertEquals(1, afterPartial.size)
        assertEquals(1, afterPartial[0].masks.size)

        // Full-coverage precision mask across the entire stroke permanently deletes it
        val afterFull = Eraser.applyPrecisionMask(
            strokes = afterPartial,
            layerId = DEFAULT_LAYER_ID,
            maskPoints = listOf(Point(-10f, 50f), Point(210f, 50f)),
            maskDiameter = 32f,
            target = EraserTarget.HIGHLIGHTER
        )!!
        assertTrue(afterFull.isEmpty(), "Expected 100%-masked stroke to be permanently deleted")
    }

    @Test
    fun defaultEraserNeverErasesStudyTapeUnlessTapeTargetSelected() {
        val tape = Stroke(listOf(Point(0f, 50f), Point(150f, 50f)), 0xFFF59E0B.toInt(), 36f, Tool.TAPE)
        val hl = Stroke(listOf(Point(0f, 50f), Point(150f, 50f)), 0xFFFDE047.toInt(), 24f, Tool.HIGHLIGHTER)

        val defaultRes = Eraser.applyPrecisionMask(
            strokes = listOf(tape, hl),
            layerId = DEFAULT_LAYER_ID,
            maskPoints = listOf(Point(60f, 30f), Point(60f, 70f)),
            maskDiameter = 24f,
            target = EraserTarget.ALL
        )!!
        assertTrue(defaultRes[0].masks.isEmpty(), "Default eraser must NOT erase Study Tape")
        assertTrue(defaultRes[1].masks.isNotEmpty(), "Default eraser SHOULD erase Highlighter")

        val tapeOnlyRes = Eraser.applyPrecisionMask(
            strokes = listOf(tape, hl),
            layerId = DEFAULT_LAYER_ID,
            maskPoints = listOf(Point(60f, 30f), Point(60f, 70f)),
            maskDiameter = 24f,
            target = EraserTarget.TAPE
        )!!
        assertTrue(tapeOnlyRes[0].masks.isNotEmpty(), "Tape-only eraser SHOULD erase Study Tape")
        assertTrue(tapeOnlyRes[1].masks.isEmpty(), "Tape-only eraser must NOT erase Highlighter")
    }

    @Test
    fun partialEraseDoesNotPrematurelyDeleteWhenVisibleChunkRemainsAndSupportsShapes() {
        // Erase 90% of a stroke -> MUST NOT delete since 10% is still visibly left!
        val stroke = Stroke(listOf(Point(0f, 50f), Point(200f, 50f)), 0xFF000000.toInt(), 10f, Tool.PEN)
        val after90 = Eraser.applyPrecisionMask(
            strokes = listOf(stroke),
            layerId = DEFAULT_LAYER_ID,
            maskPoints = listOf(Point(0f, 50f), Point(172f, 50f)),
            maskDiameter = 20f,
            target = EraserTarget.ALL
        )!!
        assertEquals(1, after90.size, "Stroke with visible remaining chunk should NOT be deleted")
        assertEquals(1, after90[0].masks.size)

        // Precision partial erase on a SHAPE attaches mask, and deletes only when fully covered
        val shape = PageObject(
            id = "sh1", kind = PageItemKind.SHAPE, x = 50f, y = 50f, width = 100f, height = 100f,
            shapeType = "rectangle", fillColor = 0x882563EB.toInt()
        )
        val afterShapePartial = Eraser.applyPrecisionMaskToShapes(
            objects = listOf(shape),
            layerId = DEFAULT_LAYER_ID,
            maskPoints = listOf(Point(60f, 60f), Point(90f, 90f)),
            maskDiameter = 24f
        )!!
        assertEquals(1, afterShapePartial.size)
        assertEquals(1, afterShapePartial[0].masks.size)

        val afterShapeFull = Eraser.applyPrecisionMaskToShapes(
            objects = afterShapePartial,
            layerId = DEFAULT_LAYER_ID,
            maskPoints = listOf(Point(50f, 100f), Point(150f, 100f)),
            maskDiameter = 220f
        )!!
        assertTrue(afterShapeFull.isEmpty(), "Fully masked shape should be deleted")
    }

    @Test
    fun densePagePrecisionEraseCommitsInMilliseconds() {
        val strokes = (0 until 400).map { idx ->
            val ox = (idx % 20) * 50f
            val oy = (idx / 20) * 70f
            val pts = (0 until 60).map { k -> Point(ox + k * 0.7f, oy + (k % 8) * 3f) }
            Stroke(pts, 0xFF000000.toInt(), 4f)
        }
        val erasePath = (0 until 120).map { k -> Point(100f + k * 1.2f, 145f + (k % 5) * 2f) }
        val t0 = System.nanoTime()
        val updated = Eraser.applyPrecisionMask(strokes, DEFAULT_LAYER_ID, erasePath, 24f, EraserTarget.ALL)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        assertTrue(updated != null, "Expected strokes along path to be partially erased")
        assertTrue(elapsedMs < 100L, "Expected fast precision erase (<100ms), took ${elapsedMs}ms")
    }
}
