package com.zerokun265.znotes.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LassoSelectorTest {

    @Test
    fun selectsStrokesAndObjectsInsidePolygon() {
        val poly = listOf(Point(0f, 0f), Point(100f, 0f), Point(100f, 100f), Point(0f, 100f))
        val inside = Stroke(listOf(Point(20f, 20f), Point(50f, 50f)), 0xFF000000.toInt(), 3f)
        val outside = Stroke(listOf(Point(150f, 150f), Point(180f, 180f)), 0xFF000000.toInt(), 3f)

        val picked = LassoSelector.selectStrokes(listOf(inside, outside), poly)
        assertEquals(listOf(inside), picked)

        val moved = LassoSelector.translateStroke(inside, 10f, -5f)
        assertEquals(Point(30f, 15f), moved.points[0])

        val objIn = PageObject("1", PageItemKind.TEXT, 10f, 10f, 40f, 40f, text = "Hi")
        val objOut = PageObject("2", PageItemKind.TEXT, 200f, 200f, 40f, 40f, text = "Far")
        assertEquals(listOf(objIn), LassoSelector.selectObjects(listOf(objIn, objOut), poly))
        assertTrue(LassoSelector.containsPoint(Point(50f, 50f), poly))
        assertFalse(LassoSelector.containsPoint(Point(150f, 50f), poly))
    }

    @Test
    fun lowThresholdSelectsCrossingStrokesAndEdgeTouchingObjects() {
        val poly = listOf(Point(40f, 40f), Point(70f, 40f), Point(70f, 70f), Point(40f, 70f))
        // Long straight line whose endpoints are both far outside the small lasso box
        val crossingLine = Stroke(listOf(Point(0f, 55f), Point(200f, 55f)), 0xFF000000.toInt(), 4f)
        assertEquals(listOf(crossingLine), LassoSelector.selectStrokes(listOf(crossingLine), poly))

        // Large image whose center (200, 200) is far outside the lasso, but its top-left corner overlaps (60, 60)
        val bigImg = PageObject("img1", PageItemKind.IMAGE, 60f, 60f, 280f, 280f)
        assertEquals(listOf(bigImg), LassoSelector.selectObjects(listOf(bigImg), poly))
    }

    @Test
    fun transformAndRotatePreserveAttachedEraserMasks() {
        val mask = EraserMask(listOf(Point(50f, 50f), Point(60f, 50f)), width = 20f)
        val hl = Stroke(
            points = listOf(Point(0f, 50f), Point(100f, 50f)),
            color = 0xFFFDE047.toInt(),
            width = 30f,
            tool = Tool.HIGHLIGHTER,
            masks = listOf(mask)
        )
        val resized = LassoSelector.transformStroke(hl, 0f, 0f, 10f, 20f, 2f, 2f)
        assertEquals(1, resized.masks.size)
        assertEquals(40f, resized.masks[0].width, 0.01f)
        assertEquals(110f, resized.masks[0].points[0].x, 0.01f)
        assertEquals(120f, resized.masks[0].points[0].y, 0.01f)

        val rotated = LassoSelector.rotateStroke(hl, 50f, 50f, 90f)
        assertEquals(1, rotated.masks.size)
        assertEquals(50f, rotated.masks[0].points[0].x, 0.01f)
        assertEquals(50f, rotated.masks[0].points[0].y, 0.01f)
        assertEquals(50f, rotated.masks[0].points[1].x, 0.01f)
        assertEquals(60f, rotated.masks[0].points[1].y, 0.01f)
    }

    @Test
    fun shapeObjectMasksFollowTranslateScaleAndRotate() {
        val shape = PageObject(
            id = "s1",
            kind = PageItemKind.SHAPE,
            x = 100f,
            y = 100f,
            width = 100f,
            height = 100f,
            masks = listOf(EraserMask(listOf(Point(150f, 120f)), width = 20f))
        )
        val moved = LassoSelector.translateObject(shape, 40f, -20f)
        assertEquals(190f, moved.masks[0].points[0].x, 0.01f)
        assertEquals(100f, moved.masks[0].points[0].y, 0.01f)

        val scaled = LassoSelector.scaleObject(shape, 100f, 100f, 2f)
        assertEquals(200f, scaled.masks[0].points[0].x, 0.01f)
        assertEquals(140f, scaled.masks[0].points[0].y, 0.01f)
        assertEquals(40f, scaled.masks[0].width, 0.01f)

        val rotated = LassoSelector.rotateObject(shape, 150f, 150f, 90f)
        assertEquals(180f, rotated.masks[0].points[0].x, 0.01f)
        assertEquals(150f, rotated.masks[0].points[0].y, 0.01f)
    }

    @Test
    fun nearbyStrokeIsNotGrabbedByPhantomHaloAndErasedTailIsIgnored() {
        // Two thin pen strokes 8 units apart (x=50 and x=58)
        val leftStroke = Stroke(listOf(Point(50f, 20f), Point(50f, 80f)), 0xFF000000.toInt(), 3f)
        val rightStroke = Stroke(listOf(Point(58f, 20f), Point(58f, 80f)), 0xFF000000.toInt(), 3f)
        // Lasso tightly around leftStroke passing through x=54 (only 4px from rightStroke)
        val leftPoly = listOf(Point(42f, 15f), Point(54f, 15f), Point(54f, 85f), Point(42f, 85f))
        assertEquals(listOf(leftStroke), LassoSelector.selectStrokes(listOf(leftStroke, rightStroke), leftPoly))

        // Stroke whose left half (x=20..60) was partially erased by a precision mask
        val maskedStroke = Stroke(
            points = listOf(Point(20f, 50f), Point(120f, 50f)),
            color = 0xFF000000.toInt(),
            width = 4f,
            masks = listOf(EraserMask(listOf(Point(20f, 50f), Point(60f, 50f)), width = 20f))
        )
        // Circling only the invisible erased region (x=15..50) must NOT grab maskedStroke
        val erasedAreaPoly = listOf(Point(15f, 35f), Point(50f, 35f), Point(50f, 65f), Point(15f, 65f))
        assertTrue(LassoSelector.selectStrokes(listOf(maskedStroke), erasedAreaPoly).isEmpty())

        // Circling the visible right half (x=85..115) MUST select maskedStroke
        val visibleAreaPoly = listOf(Point(85f, 35f), Point(115f, 35f), Point(115f, 65f), Point(85f, 65f))
        assertEquals(listOf(maskedStroke), LassoSelector.selectStrokes(listOf(maskedStroke), visibleAreaPoly))
    }

    @Test
    fun densePageWithLargeLassoSelectsInMilliseconds() {
        // 400 strokes x 80 points each + 360-vertex freehand lasso circle around a small area
        val strokes = (0 until 400).map { idx ->
            val ox = (idx % 20) * 50f
            val oy = (idx / 20) * 70f
            val pts = (0 until 80).map { k -> Point(ox + k * 0.5f, oy + (k % 10) * 3f) }
            Stroke(pts, 0xFF000000.toInt(), 3f)
        }
        val poly = (0 until 360).map { deg ->
            val rad = Math.toRadians(deg.toDouble())
            Point(120f + (35.0 * kotlin.math.cos(rad)).toFloat(), 155f + (35.0 * kotlin.math.sin(rad)).toFloat())
        }
        val t0 = System.nanoTime()
        val picked = LassoSelector.selectStrokes(strokes, poly)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        assertTrue(picked.isNotEmpty(), "Should select strokes inside the circle")
        assertTrue(picked.size < 10, "Should only grab strokes near the small circle, got ${picked.size}")
        assertTrue(elapsedMs < 100L, "Expected fast lasso selection (<100ms), took ${elapsedMs}ms")
    }
}
