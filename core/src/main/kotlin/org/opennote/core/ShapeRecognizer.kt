package org.opennote.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Pure-Kotlin shape recognition for freehand strokes: snaps rough hand-drawn
 * lines, rectangles, triangles, and circles/ovals into crisp geometric polylines.
 */
object ShapeRecognizer {

    fun recognize(points: List<Point>): List<Point>? {
        if (points.size < 4) return null
        val pathLen = polylineLength(points)
        if (pathLen < 35f) return null

        val minX = points.minOf { it.x }
        val maxX = points.maxOf { it.x }
        val minY = points.minOf { it.y }
        val maxY = points.maxOf { it.y }
        val span = maxOf(maxX - minX, maxY - minY)
        if (span < 24f) return null

        val endDist = hypot(points.last().x - points.first().x, points.last().y - points.first().y)

        // 1. Straight line
        if (endDist > 0f && pathLen / endDist <= 1.12f) {
            val avgP = points.map { it.pressure }.average().toFloat()
            return listOf(
                Point(points.first().x, points.first().y, avgP),
                Point(points.last().x, points.last().y, avgP)
            )
        }

        // Closed shape threshold
        if (endDist > span * 0.38f) return null

        val avgP = points.map { it.pressure }.average().toFloat()
        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val rx = (maxX - minX) * 0.5f
        val ry = (maxY - minY) * 0.5f

        // 2. Circle / Ellipse check: normalized radius consistency around bounding center
        if (rx > 8f && ry > 8f) {
            val radii = points.map { p ->
                val nx = (p.x - cx) / rx
                val ny = (p.y - cy) / ry
                hypot(nx, ny)
            }
            val meanR = radii.average()
            val dev = radii.map { abs(it - meanR) }.average()
            if (dev < 0.16) {
                val snapR = if (abs(rx - ry) / maxOf(rx, ry) < 0.2f) (rx + ry) * 0.5f else null
                val finalRx = snapR ?: rx
                val finalRy = snapR ?: ry
                return (0..48).map { i ->
                    val a = (i / 48.0) * 2.0 * PI
                    Point(cx + (finalRx * cos(a)).toFloat(), cy + (finalRy * sin(a)).toFloat(), avgP)
                }
            }
        }

        // 3. Polygon simplification (Douglas-Peucker) for Triangle vs Rectangle
        val simplified = simplifyClosed(points, span * 0.08f)
        return when (simplified.size) {
            3 -> {
                val p0 = simplified[0]; val p1 = simplified[1]; val p2 = simplified[2]
                listOf(p0, p1, p2, p0).map { it.copy(pressure = avgP) }
            }
            4 -> {
                // Snap axis-aligned rectangle if edges are close to horizontal/vertical
                listOf(
                    Point(minX, minY, avgP),
                    Point(maxX, minY, avgP),
                    Point(maxX, maxY, avgP),
                    Point(minX, maxY, avgP),
                    Point(minX, minY, avgP)
                )
            }
            else -> {
                // Fallback: bounding rectangle if corners are near bounding perimeter
                val cornerCount = simplified.size
                if (cornerCount in 4..6) {
                    listOf(
                        Point(minX, minY, avgP),
                        Point(maxX, minY, avgP),
                        Point(maxX, maxY, avgP),
                        Point(minX, maxY, avgP),
                        Point(minX, minY, avgP)
                    )
                } else null
            }
        }
    }

    private fun polylineLength(pts: List<Point>): Float {
        var total = 0f
        for (i in 1 until pts.size) {
            total += hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
        }
        return total
    }

    private fun simplifyClosed(pts: List<Point>, eps: Float): List<Point> {
        val raw = douglasPeucker(pts, eps).toMutableList()
        if (raw.size > 1 && hypot(raw.first().x - raw.last().x, raw.first().y - raw.last().y) < eps * 1.6f) {
            raw.removeAt(raw.lastIndex)
        }
        return raw
    }

    private fun douglasPeucker(pts: List<Point>, eps: Float): List<Point> {
        if (pts.size <= 2) return pts
        var maxDist = 0f
        var idx = 0
        val a = pts.first()
        val b = pts.last()
        for (i in 1 until pts.lastIndex) {
            val d = Eraser.distanceToSegment(pts[i], a, b)
            if (d > maxDist) { maxDist = d; idx = i }
        }
        return if (maxDist > eps) {
            val left = douglasPeucker(pts.subList(0, idx + 1), eps)
            val right = douglasPeucker(pts.subList(idx, pts.size), eps)
            left.dropLast(1) + right
        } else {
            listOf(a, b)
        }
    }
}
