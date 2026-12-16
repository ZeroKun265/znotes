package org.opennote.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShapeRecognizerTest {

    private fun samplePolygon(vertices: List<Point>, stepsPerEdge: Int = 10): List<Point> {
        val out = mutableListOf<Point>()
        for (i in vertices.indices) {
            val a = vertices[i]
            val b = vertices[(i + 1) % vertices.size]
            for (s in 0 until stepsPerEdge) {
                val t = s.toFloat() / stepsPerEdge
                out.add(Point(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
            }
        }
        out.add(vertices.first())
        return out
    }

    @Test
    fun recognizesStraightLine() {
        val raw = (0..10).map { i -> Point(i * 20f, i * 10f + if (i % 2 == 0) 1f else -1f) }
        val snapped = ShapeRecognizer.recognize(raw)
        assertNotNull(snapped)
        assertEquals(2, snapped.size)
        assertEquals(0f, snapped[0].x)
        assertEquals(200f, snapped[1].x)
    }

    @Test
    fun recognizesTriangle() {
        val tri = samplePolygon(listOf(Point(200f, 50f), Point(350f, 300f), Point(50f, 300f)))
        val snapped = ShapeRecognizer.recognize(tri)
        assertNotNull(snapped)
        assertEquals(4, snapped.size) // 3 vertices + closing point
    }

    @Test
    fun recognizesSquareAndRectangle() {
        val sq = samplePolygon(listOf(Point(100f, 100f), Point(300f, 100f), Point(300f, 295f), Point(100f, 295f)))
        val snappedSq = ShapeRecognizer.recognize(sq)
        assertNotNull(snappedSq)
        assertEquals(5, snappedSq.size)
        val w = snappedSq.maxOf { it.x } - snappedSq.minOf { it.x }
        val h = snappedSq.maxOf { it.y } - snappedSq.minOf { it.y }
        assertTrue(abs(w - h) < 2f, "Expected square, got ${w}x${h}")

        val rect = samplePolygon(listOf(Point(100f, 100f), Point(420f, 100f), Point(420f, 240f), Point(100f, 240f)))
        val snappedRect = ShapeRecognizer.recognize(rect)
        assertNotNull(snappedRect)
        assertEquals(5, snappedRect.size)
        val rw = snappedRect.maxOf { it.x } - snappedRect.minOf { it.x }
        val rh = snappedRect.maxOf { it.y } - snappedRect.minOf { it.y }
        assertTrue(rw > rh * 1.8f, "Expected rectangle, got ${rw}x${rh}")
    }

    @Test
    fun recognizesPentagon() {
        val verts = (0 until 5).map { i ->
            val a = -PI / 2.0 + i * (2.0 * PI / 5.0)
            Point(200f + (120f * cos(a)).toFloat(), 200f + (120f * sin(a)).toFloat())
        }
        val snapped = ShapeRecognizer.recognize(samplePolygon(verts, 12))
        assertNotNull(snapped)
        assertEquals(6, snapped.size) // 5 vertices + closing point
    }

    @Test
    fun recognizesHexagon() {
        val verts = (0 until 6).map { i ->
            val a = i * (2.0 * PI / 6.0)
            Point(250f + (120f * cos(a)).toFloat(), 250f + (120f * sin(a)).toFloat())
        }
        val snapped = ShapeRecognizer.recognize(samplePolygon(verts, 12))
        assertNotNull(snapped)
        assertEquals(7, snapped.size) // 6 vertices + closing point
    }

    @Test
    fun recognizesStarOutlineAndPentagram() {
        // 10-vertex outline star
        val outlineVerts = (0 until 10).map { i ->
            val a = -PI / 2.0 + i * (PI / 5.0)
            val r = if (i % 2 == 0) 130f else 52f
            Point(250f + (r * cos(a)).toFloat(), 250f + (r * sin(a)).toFloat())
        }
        val snappedOutline = ShapeRecognizer.recognize(samplePolygon(outlineVerts, 8))
        assertNotNull(snappedOutline)
        assertEquals(11, snappedOutline.size) // 10 star vertices + closing point

        // 5-stroke continuous pentagram star (connecting every 2nd outer vertex: 0->2->4->1->3->0)
        val tips = (0 until 5).map { i ->
            val a = -PI / 2.0 + i * (2.0 * PI / 5.0)
            Point(250f + (130f * cos(a)).toFloat(), 250f + (130f * sin(a)).toFloat())
        }
        val pentagram = samplePolygon(listOf(tips[0], tips[2], tips[4], tips[1], tips[3]), 14)
        val snappedPentagram = ShapeRecognizer.recognize(pentagram)
        assertNotNull(snappedPentagram)
        assertEquals(11, snappedPentagram.size)
    }

    @Test
    fun recognizesCircleAndEllipse() {
        val circle = (0..40).map { i ->
            val a = (i / 40.0) * 2.0 * PI
            Point(200f + (90f * cos(a)).toFloat(), 200f + (90f * sin(a)).toFloat())
        }
        val snappedC = ShapeRecognizer.recognize(circle)
        assertNotNull(snappedC)
        assertTrue(snappedC.size >= 40)

        val ellipse = (0..40).map { i ->
            val a = (i / 40.0) * 2.0 * PI
            Point(200f + (150f * cos(a)).toFloat(), 200f + (70f * sin(a)).toFloat())
        }
        val snappedE = ShapeRecognizer.recognize(ellipse)
        assertNotNull(snappedE)
        assertTrue(snappedE.size >= 40)
        val ew = snappedE.maxOf { it.x } - snappedE.minOf { it.x }
        val eh = snappedE.maxOf { it.y } - snappedE.minOf { it.y }
        assertTrue(ew > eh * 1.7f)
    }

    @Test
    fun ignoresTinyOrOpenScribble() {
        val raw = listOf(Point(0f, 0f), Point(5f, 5f))
        assertNull(ShapeRecognizer.recognize(raw))
    }
}
