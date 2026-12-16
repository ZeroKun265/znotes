package org.opennote.core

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
}
