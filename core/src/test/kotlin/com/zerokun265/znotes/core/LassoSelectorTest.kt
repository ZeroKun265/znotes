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
}
