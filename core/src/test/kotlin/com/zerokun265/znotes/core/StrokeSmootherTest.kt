package com.zerokun265.znotes.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StrokeSmootherTest {

    @Test
    fun smoothingPreservesEndpointsAndReducesJitter() {
        val raw = listOf(Point(0f, 0f), Point(10f, 20f), Point(20f, 0f), Point(30f, 20f), Point(40f, 0f))
        val out = StrokeSmoother.smooth(raw, 2)
        assertEquals(raw.first(), out.first())
        assertEquals(raw.last(), out.last())
        assertTrue(out[1].y < 20f)
    }

    @Test
    fun precisionEraserSplitsStrokeAroundEraser() {
        val pts = (0..10).map { i -> Point(i * 10f, 0f) }
        val stroke = Stroke(pts, 0xFF000000.toInt(), 4f)
        val result = StrokeSmoother.erasePartial(listOf(stroke), listOf(Point(50f, 0f)), 12f)
        assertEquals(2, result.size)
        assertTrue(result[0].points.last().x < 40f)
        assertTrue(result[1].points.first().x > 60f)
    }
}
