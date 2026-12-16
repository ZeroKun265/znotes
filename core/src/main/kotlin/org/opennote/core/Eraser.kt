package org.opennote.core

import kotlin.math.hypot

/**
 * Distance-based stroke erasing.
 *
 * A stroke is erased when it comes close to the erase drag path, measured against the
 * *segments* of both shapes rather than just their endpoints. That keeps thin strokes
 * and short drags catchable: a drag that passes near the middle of a stroke still
 * removes it even though neither endpoint is close.
 */
object Eraser {

    /** Perpendicular distance from [p] to the segment [a]-[b]. */
    fun distanceToSegment(p: Point, a: Point, b: Point): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val lenSq = dx * dx + dy * dy
        return if (lenSq == 0f) {
            hypot(p.x - a.x, p.y - a.y)
        } else {
            val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq).coerceIn(0f, 1f)
            hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
        }
    }

    /** Minimum distance from [p] to any segment of the polyline [poly]. */
    fun distanceToPolyline(p: Point, poly: List<Point>): Float {
        var min = Float.MAX_VALUE
        var i = 0
        while (i < poly.size - 1) {
            min = minOf(min, distanceToSegment(p, poly[i], poly[i + 1]))
            i++
        }
        return min
    }

    /**
     * Strokes erased by dragging [path]. A stroke matches when one of its points is
     * within [threshold] of the drag path, or the drag path is within [threshold] of one
     * of the stroke's segments. Page units; default [threshold] covers a thin stroke.
     */
    fun findStrokesToErase(
        strokes: List<Stroke>,
        path: List<Point>,
        threshold: Float = DEFAULT_THRESHOLD
    ): List<Stroke> {
        return strokes.filter { stroke ->
            stroke.points.any { distanceToPolyline(it, path) <= threshold } ||
                path.any { distanceToPolyline(it, stroke.points) <= threshold }
        }
    }

    /** Default eraser reach in page units. */
    const val DEFAULT_THRESHOLD = 24f
}
