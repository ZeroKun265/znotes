package com.zerokun265.znotes.core

import kotlin.math.ceil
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

    /** Minimum distance from [p] to any segment (or single point) of [poly]. */
    fun distanceToPolyline(p: Point, poly: List<Point>): Float {
        if (poly.isEmpty()) return Float.MAX_VALUE
        if (poly.size == 1) return hypot(p.x - poly[0].x, p.y - poly[0].y)
        var min = Float.MAX_VALUE
        var i = 0
        while (i < poly.size - 1) {
            min = minOf(min, distanceToSegment(p, poly[i], poly[i + 1]))
            i++
        }
        return min
    }

    /** True when two line segments `[a]-[b]` and `[c]-[d]` intersect. */
    fun segmentsIntersect(a: Point, b: Point, c: Point, d: Point): Boolean {
        fun orient(p: Point, q: Point, r: Point): Float =
            (q.x - p.x) * (r.y - p.y) - (q.y - p.y) * (r.x - p.x)
        fun onSeg(p: Point, q: Point, r: Point): Boolean =
            q.x >= minOf(p.x, r.x) - 1e-4f && q.x <= maxOf(p.x, r.x) + 1e-4f &&
                q.y >= minOf(p.y, r.y) - 1e-4f && q.y <= maxOf(p.y, r.y) + 1e-4f

        val o1 = orient(a, b, c)
        val o2 = orient(a, b, d)
        val o3 = orient(c, d, a)
        val o4 = orient(c, d, b)
        if ((o1 > 0f && o2 < 0f || o1 < 0f && o2 > 0f) && (o3 > 0f && o4 < 0f || o3 < 0f && o4 > 0f)) return true
        if (kotlin.math.abs(o1) < 1e-4f && onSeg(a, c, b)) return true
        if (kotlin.math.abs(o2) < 1e-4f && onSeg(a, d, b)) return true
        if (kotlin.math.abs(o3) < 1e-4f && onSeg(c, a, d)) return true
        if (kotlin.math.abs(o4) < 1e-4f && onSeg(c, b, d)) return true
        return false
    }

    /** True if precision [mask] visually touches [stroke]. */
    fun doesMaskIntersectStroke(stroke: Stroke, mask: EraserMask): Boolean {
        if (stroke.points.isEmpty() || mask.points.isEmpty()) return false
        val reach = (stroke.width + mask.width) * 0.5f + 2f

        // Fast AABB reject
        var sMinX = Float.MAX_VALUE; var sMinY = Float.MAX_VALUE
        var sMaxX = -Float.MAX_VALUE; var sMaxY = -Float.MAX_VALUE
        for (p in stroke.points) {
            if (p.x < sMinX) sMinX = p.x; if (p.y < sMinY) sMinY = p.y
            if (p.x > sMaxX) sMaxX = p.x; if (p.y > sMaxY) sMaxY = p.y
        }
        var mMinX = Float.MAX_VALUE; var mMinY = Float.MAX_VALUE
        var mMaxX = -Float.MAX_VALUE; var mMaxY = -Float.MAX_VALUE
        for (p in mask.points) {
            if (p.x < mMinX) mMinX = p.x; if (p.y < mMinY) mMinY = p.y
            if (p.x > mMaxX) mMaxX = p.x; if (p.y > mMaxY) mMaxY = p.y
        }
        if (sMaxX + reach < mMinX || mMaxX + reach < sMinX || sMaxY + reach < mMinY || mMaxY + reach < sMinY) {
            return false
        }

        if (stroke.points.any { distanceToPolyline(it, mask.points) <= reach }) return true
        if (mask.points.any { distanceToPolyline(it, stroke.points) <= reach }) return true

        // Catch long straight segments crossing without close endpoints
        for (i in 0 until stroke.points.lastIndex) {
            val a = stroke.points[i]; val b = stroke.points[i + 1]
            for (j in 0 until mask.points.lastIndex) {
                if (segmentsIntersect(a, b, mask.points[j], mask.points[j + 1])) return true
            }
        }
        return false
    }

    /**
     * Returns true when [stroke]'s accumulated [Stroke.masks] completely cover
     * the entire visible body of [stroke], so the stroke should be permanently deleted.
     */
    fun isStrokeFullyErased(stroke: Stroke): Boolean {
        if (stroke.points.isEmpty()) return true
        if (stroke.masks.isEmpty()) return false

        fun isCovered(q: Point): Boolean =
            stroke.masks.any { m -> distanceToPolyline(q, m.points) <= m.width * 0.52f }

        val halfW = stroke.width * 0.44f
        if (stroke.points.size == 1) {
            val c = stroke.points[0]
            if (!isCovered(c)) return false
            if (halfW >= 3f) {
                if (!isCovered(Point(c.x + halfW, c.y))) return false
                if (!isCovered(Point(c.x - halfW, c.y))) return false
                if (!isCovered(Point(c.x, c.y + halfW))) return false
                if (!isCovered(Point(c.x, c.y - halfW))) return false
            }
            return true
        }

        val step = maxOf(4f, minOf(stroke.width * 0.4f, 12f))
        for (i in 0 until stroke.points.lastIndex) {
            val a = stroke.points[i]
            val b = stroke.points[i + 1]
            val dx = b.x - a.x
            val dy = b.y - a.y
            val len = hypot(dx, dy)
            val steps = ceil(len / step).toInt().coerceAtLeast(1)
            val nx = if (len > 1e-3f) -dy / len else 0f
            val ny = if (len > 1e-3f) dx / len else 0f

            for (k in 0..steps) {
                val t = k.toFloat() / steps
                val cx = a.x + dx * t
                val cy = a.y + dy * t
                if (!isCovered(Point(cx, cy))) return false
                if (halfW >= 3f) {
                    if (!isCovered(Point(cx + nx * halfW, cy + ny * halfW))) return false
                    if (!isCovered(Point(cx - nx * halfW, cy - ny * halfW))) return false
                    if (halfW >= 14f) {
                        val midW = halfW * 0.5f
                        if (!isCovered(Point(cx + nx * midW, cy + ny * midW))) return false
                        if (!isCovered(Point(cx - nx * midW, cy - ny * midW))) return false
                    }
                }
            }
        }
        return true
    }

    /**
     * Attaches a precision [EraserMask] to every matching stroke it intersects on
     * [layerId], and permanently deletes any stroke whose accumulated masks now
     * cover the entire stroke. Returns `null` if no stroke was touched.
     */
    fun applyPrecisionMask(
        strokes: List<Stroke>,
        layerId: String,
        maskPoints: List<Point>,
        maskDiameter: Float,
        target: EraserTarget = EraserTarget.ALL
    ): List<Stroke>? {
        if (maskPoints.isEmpty()) return null
        val mask = EraserMask(points = maskPoints, width = maskDiameter.coerceAtLeast(6f))
        var mutated = false
        val out = ArrayList<Stroke>(strokes.size)
        for (s in strokes) {
            if (s.tool == Tool.ERASER) {
                out.add(s)
                continue
            }
            val targetMatches = s.layerId == layerId && when (target) {
                EraserTarget.ALL -> true
                EraserTarget.HIGHLIGHTER -> s.tool == Tool.HIGHLIGHTER
                EraserTarget.TAPE -> s.tool == Tool.TAPE
            }
            if (targetMatches && doesMaskIntersectStroke(s, mask)) {
                mutated = true
                val updated = s.copy(masks = s.masks + mask)
                if (!isStrokeFullyErased(updated)) {
                    out.add(updated)
                }
            } else {
                out.add(s)
            }
        }
        return if (mutated) out else null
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
