package com.zerokun265.znotes.core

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
    fun recognizesStraightLineAndRebuild() {
        val raw = (0..10).map { i -> Point(i * 20f, i * 10f + if (i % 2 == 0) 1f else -1f) }
        val res = ShapeRecognizer.recognizeDetailed(raw)
        assertNotNull(res)
        assertEquals(ShapeKind.LINE, res.kind)
        assertEquals(0f, res.anchorStart.x, 0.5f)
        assertEquals(200f, res.anchorEnd.x, 0.5f)
        assertTrue(res.points.size >= 8, "Line should be subdivided for crisp rendering")

        val dragged = ShapeRecognizer.rebuildLine(res.anchorStart, Point(300f, 3f), 1f)
        assertEquals(0f, dragged.first().x, 0.1f)
        assertEquals(0f, dragged.last().y, 1f) // snapped horizontal within 3.5 deg!
    }

    @Test
    fun recognizesTapeLineOnly() {
        val raw = (0..8).map { i -> Point(10f + i * 30f, 100f + if (i % 2 == 0) 2f else -2f) }
        val line = ShapeRecognizer.recognizeLineOnly(raw)
        assertNotNull(line)
        assertEquals(ShapeKind.LINE, line.kind)
    }

    @Test
    fun recognizesTriangle() {
        val tri = samplePolygon(listOf(Point(200f, 50f), Point(350f, 300f), Point(50f, 300f)))
        val res = ShapeRecognizer.recognizeDetailed(tri)
        assertNotNull(res)
        assertEquals(ShapeKind.TRIANGLE, res.kind)
        assertTrue(res.points.size > 20, "Triangle edges should be densely subdivided so corners stay sharp")
    }

    @Test
    fun recognizesSquareAndRectangle() {
        val sq = samplePolygon(listOf(Point(100f, 100f), Point(300f, 100f), Point(300f, 295f), Point(100f, 295f)))
        val resSq = ShapeRecognizer.recognizeDetailed(sq)
        assertNotNull(resSq)
        assertEquals(ShapeKind.SQUARE, resSq.kind)
        val w = resSq.points.maxOf { it.x } - resSq.points.minOf { it.x }
        val h = resSq.points.maxOf { it.y } - resSq.points.minOf { it.y }
        assertTrue(abs(w - h) < 2f, "Expected square, got ${w}x${h}")

        val rect = samplePolygon(listOf(Point(100f, 100f), Point(420f, 100f), Point(420f, 240f), Point(100f, 240f)))
        val resRect = ShapeRecognizer.recognizeDetailed(rect)
        assertNotNull(resRect)
        assertEquals(ShapeKind.RECTANGLE, resRect.kind)
        val rw = resRect.points.maxOf { it.x } - resRect.points.minOf { it.x }
        val rh = resRect.points.maxOf { it.y } - resRect.points.minOf { it.y }
        assertTrue(rw > rh * 1.8f, "Expected rectangle, got ${rw}x${rh}")

        // Uniform aspect-locked post-snap scaling
        val grown = ShapeRecognizer.scaleShape(resRect, 1.5f)
        val gw = grown.maxOf { it.x } - grown.minOf { it.x }
        val gh = grown.maxOf { it.y } - grown.minOf { it.y }
        assertEquals(rw / rh, gw / gh, 0.02f)
    }

    @Test
    fun recognizesPentagon() {
        val verts = (0 until 5).map { i ->
            val a = -PI / 2.0 + i * (2.0 * PI / 5.0)
            Point(200f + (120f * cos(a)).toFloat(), 200f + (120f * sin(a)).toFloat())
        }
        val res = ShapeRecognizer.recognizeDetailed(samplePolygon(verts, 12))
        assertNotNull(res)
        assertEquals(ShapeKind.PENTAGON, res.kind)
    }

    @Test
    fun recognizesHexagon() {
        val verts = (0 until 6).map { i ->
            val a = i * (2.0 * PI / 6.0)
            Point(250f + (120f * cos(a)).toFloat(), 250f + (120f * sin(a)).toFloat())
        }
        val res = ShapeRecognizer.recognizeDetailed(samplePolygon(verts, 12))
        assertNotNull(res)
        assertEquals(ShapeKind.HEXAGON, res.kind)
    }

    @Test
    fun recognizesStarOutlineAndPentagram() {
        // 10-vertex outline star (with slight hand jitter)
        val outlineVerts = (0 until 10).map { i ->
            val a = -PI / 2.0 + i * (PI / 5.0)
            val r = if (i % 2 == 0) 130f + (i % 3) * 4f else 52f - (i % 2) * 3f
            Point(250f + (r * cos(a)).toFloat(), 250f + (r * sin(a)).toFloat())
        }
        val resOutline = ShapeRecognizer.recognizeDetailed(samplePolygon(outlineVerts, 10))
        assertNotNull(resOutline)
        assertEquals(ShapeKind.STAR, resOutline.kind)

        // 5-stroke continuous pentagram star (0->2->4->1->3->0)
        val tips = (0 until 5).map { i ->
            val a = -PI / 2.0 + i * (2.0 * PI / 5.0)
            Point(250f + (130f * cos(a)).toFloat(), 250f + (130f * sin(a)).toFloat())
        }
        val pentagram = samplePolygon(listOf(tips[0], tips[2], tips[4], tips[1], tips[3]), 14)
        val resPentagram = ShapeRecognizer.recognizeDetailed(pentagram)
        assertNotNull(resPentagram)
        assertEquals(ShapeKind.STAR, resPentagram.kind)
    }

    @Test
    fun recognizesCircleAndEllipse() {
        val circle = (0..40).map { i ->
            val a = (i / 40.0) * 2.0 * PI
            Point(200f + (90f * cos(a)).toFloat(), 200f + (90f * sin(a)).toFloat())
        }
        val resC = ShapeRecognizer.recognizeDetailed(circle)
        assertNotNull(resC)
        assertEquals(ShapeKind.CIRCLE, resC.kind)

        val ellipse = (0..40).map { i ->
            val a = (i / 40.0) * 2.0 * PI
            Point(200f + (150f * cos(a)).toFloat(), 200f + (70f * sin(a)).toFloat())
        }
        val resE = ShapeRecognizer.recognizeDetailed(ellipse)
        assertNotNull(resE)
        assertEquals(ShapeKind.ELLIPSE, resE.kind)
        val ew = resE.points.maxOf { it.x } - resE.points.minOf { it.x }
        val eh = resE.points.maxOf { it.y } - resE.points.minOf { it.y }
        assertTrue(ew > eh * 1.7f)
    }

    @Test
    fun recognizesCircularArc() {
        // 135-degree smooth open circular arc
        val arc = (0..24).map { i ->
            val a = -PI * 0.75 + (i / 24.0) * (PI * 0.75)
            Point(200f + (120f * cos(a)).toFloat(), 200f + (120f * sin(a)).toFloat())
        }
        val res = ShapeRecognizer.recognizeDetailed(arc)
        assertNotNull(res)
        assertEquals(ShapeKind.ARC, res.kind)
        assertTrue(res.points.size >= 40)
    }

    @Test
    fun ignoresTinyOrOpenScribble() {
        val raw = listOf(Point(0f, 0f), Point(5f, 5f))
        assertNull(ShapeRecognizer.recognizeDetailed(raw))
    }
}
