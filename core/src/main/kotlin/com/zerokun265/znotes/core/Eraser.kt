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

        if (stroke.isRectTape && stroke.points.size >= 3 && mask.points.any { LassoSelector.containsPoint(it, stroke.points) }) return true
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
     * Returns true ONLY when [stroke]'s accumulated [Stroke.masks] genuinely cover
     * virtually all visible ink of [stroke] (strict visual eraser radius, dense
     * center + edge sampling), preventing premature deletion when a visible chunk
     * still remains.
     */
    fun isStrokeFullyErased(stroke: Stroke): Boolean {
        if (stroke.points.isEmpty()) return true
        if (stroke.masks.isEmpty()) return false

        // Strictly match the visual eraser radius (no artificial radius inflation!)
        fun isCovered(q: Point): Boolean =
            stroke.masks.any { m -> distanceToPolyline(q, m.points) <= m.width * 0.50f }

        // Filled rectangle study tape: sample a dense 10x10 interior grid
        if (stroke.isRectTape && stroke.points.size >= 4) {
            val tl = stroke.points[0]; val tr = stroke.points[1]; val bl = stroke.points[3]
            val ux = tr.x - tl.x; val uy = tr.y - tl.y
            val vx = bl.x - tl.x; val vy = bl.y - tl.y
            var total = 0; var covered = 0
            for (iu in 0..9) {
                val u = 0.05f + (iu / 9f) * 0.90f
                for (iv in 0..9) {
                    val v = 0.05f + (iv / 9f) * 0.90f
                    total++
                    if (isCovered(Point(tl.x + ux * u + vx * v, tl.y + uy * u + vy * v))) covered++
                }
            }
            return total > 0 && covered.toFloat() / total >= 0.99f
        }

        val halfW = stroke.width * 0.44f
        if (stroke.points.size == 1) {
            val c = stroke.points[0]
            if (!isCovered(c)) return false
            if (halfW >= 3f) {
                return isCovered(Point(c.x + halfW, c.y)) &&
                    isCovered(Point(c.x - halfW, c.y)) &&
                    isCovered(Point(c.x, c.y + halfW)) &&
                    isCovered(Point(c.x, c.y - halfW))
            }
            return true
        }

        var centerTotal = 0; var centerCovered = 0
        var totalProbes = 0; var coveredProbes = 0
        val step = maxOf(4f, minOf(stroke.width * 0.35f, 10f))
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
                centerTotal++; totalProbes++
                if (isCovered(Point(cx, cy))) {
                    centerCovered++; coveredProbes++
                }
                if (halfW >= 3f) {
                    totalProbes += 2
                    if (isCovered(Point(cx + nx * halfW, cy + ny * halfW))) coveredProbes++
                    if (isCovered(Point(cx - nx * halfW, cy - ny * halfW))) coveredProbes++
                }
            }
        }
        if (totalProbes == 0) return true
        val centerRatio = centerCovered.toFloat() / centerTotal.coerceAtLeast(1)
        val totalRatio = coveredProbes.toFloat() / totalProbes
        return centerRatio >= 0.995f && totalRatio >= 0.985f
    }

    /** True if precision [mask] intersects a [PageItemKind.SHAPE] object. */
    fun doesMaskIntersectShape(obj: PageObject, mask: EraserMask): Boolean {
        if (obj.kind != PageItemKind.SHAPE || mask.points.isEmpty()) return false
        val radius = mask.width * 0.5f + obj.strokeWidth * 0.5f + 2f
        val cx = obj.x + obj.width * 0.5f
        val cy = obj.y + obj.height * 0.5f
        val l = obj.x - radius; val t = obj.y - radius
        val r = obj.x + obj.width + radius; val b = obj.y + obj.height + radius
        val rot = obj.rotation
        fun testPt(p: Point): Boolean {
            val lp = if (kotlin.math.abs(rot) > 0.05f) LassoSelector.rotatePoint(p, cx, cy, -rot) else p
            return lp.x in l..r && lp.y in t..b
        }
        for (i in mask.points.indices) {
            if (testPt(mask.points[i])) return true
            if (i + 1 < mask.points.size) {
                val a = mask.points[i]; val bp = mask.points[i + 1]
                if (testPt(Point((a.x + bp.x) * 0.5f, (a.y + bp.y) * 0.5f))) return true
            }
        }
        return false
    }

    /** True ONLY when [obj]'s accumulated masks cover virtually the entire visible shape. */
    fun isShapeFullyErased(obj: PageObject): Boolean {
        if (obj.kind != PageItemKind.SHAPE || obj.masks.isEmpty()) return false
        fun isCovered(q: Point): Boolean =
            obj.masks.any { m -> distanceToPolyline(q, m.points) <= m.width * 0.50f }

        val cx = obj.x + obj.width * 0.5f
        val cy = obj.y + obj.height * 0.5f
        val rot = obj.rotation
        fun toPage(lx: Float, ly: Float): Point =
            if (kotlin.math.abs(rot) > 0.05f) LassoSelector.rotatePoint(Point(lx, ly), cx, cy, rot) else Point(lx, ly)

        val hasFill = obj.fillColor != 0 || obj.gradientEndColor != 0
        var total = 0; var covered = 0
        if (hasFill) {
            for (iu in 0..9) {
                val u = 0.05f + (iu / 9f) * 0.90f
                for (iv in 0..9) {
                    val v = 0.05f + (iv / 9f) * 0.90f
                    total++
                    if (isCovered(toPage(obj.x + obj.width * u, obj.y + obj.height * v))) covered++
                }
            }
        } else {
            // Unfilled shape: probe perimeter densely
            val perimSteps = 12
            for (k in 0..perimSteps) {
                val t = k.toFloat() / perimSteps
                val pts = listOf(
                    toPage(obj.x + obj.width * t, obj.y),
                    toPage(obj.x + obj.width * t, obj.y + obj.height),
                    toPage(obj.x, obj.y + obj.height * t),
                    toPage(obj.x + obj.width, obj.y + obj.height * t)
                )
                for (p in pts) {
                    total++
                    if (isCovered(p)) covered++
                }
            }
        }
        return total > 0 && covered.toFloat() / total >= 0.99f
    }

    /**
     * Attaches a precision [EraserMask] to every [PageItemKind.SHAPE] object it touches on
     * [layerId], permanently deleting shapes only when fully covered by masks.
     */
    fun applyPrecisionMaskToShapes(
        objects: List<PageObject>,
        layerId: String,
        maskPoints: List<Point>,
        maskDiameter: Float
    ): List<PageObject>? {
        if (maskPoints.isEmpty()) return null
        val mask = EraserMask(points = maskPoints, width = maskDiameter.coerceAtLeast(6f))
        var mutated = false
        val out = ArrayList<PageObject>(objects.size)
        for (obj in objects) {
            if (obj.kind == PageItemKind.SHAPE && obj.layerId == layerId && doesMaskIntersectShape(obj, mask)) {
                mutated = true
                val updated = obj.copy(masks = obj.masks + mask)
                if (!isShapeFullyErased(updated)) {
                    out.add(updated)
                }
            } else {
                out.add(obj)
            }
        }
        return if (mutated) out else null
    }

    /**
     * Attaches a precision [EraserMask] to every matching stroke it intersects on
     * [layerId], and permanently deletes any stroke whose accumulated masks now
     * cover the entire stroke. Note: Study Tape is NEVER erased unless
     * `target == EraserTarget.TAPE`. Returns `null` if no stroke was touched.
     */
    fun applyPrecisionMask(
        strokes: List<Stroke>,
        layerId: String,
        maskPoints: List<Point>,
        maskDiameter: Float,
        target: EraserTarget = EraserTarget.ALL
    ): List<Stroke>? {
        if (maskPoints.isEmpty() || target == EraserTarget.SHAPES) return null
        val mask = EraserMask(points = maskPoints, width = maskDiameter.coerceAtLeast(6f))
        var mutated = false
        val out = ArrayList<Stroke>(strokes.size)
        for (s in strokes) {
            if (s.tool == Tool.ERASER) {
                out.add(s)
                continue
            }
            val targetMatches = s.layerId == layerId && when (target) {
                EraserTarget.ALL -> s.tool != Tool.TAPE
                EraserTarget.HIGHLIGHTER -> s.tool == Tool.HIGHLIGHTER
                EraserTarget.TAPE -> s.tool == Tool.TAPE
                EraserTarget.SHAPES -> false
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

    /** Squared perpendicular distance from [p] to the segment [a]-[b] (avoids sqrt in hot loops). */
    private fun distanceSqToSegment(px: Float, py: Float, a: Point, b: Point): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val lenSq = dx * dx + dy * dy
        return if (lenSq == 0f) {
            val ox = px - a.x; val oy = py - a.y
            ox * ox + oy * oy
        } else {
            val t = (((px - a.x) * dx + (py - a.y) * dy) / lenSq).coerceIn(0f, 1f)
            val ox = px - (a.x + t * dx); val oy = py - (a.y + t * dy)
            ox * ox + oy * oy
        }
    }

    private fun isWithinPolylineSq(p: Point, poly: List<Point>, threshSq: Float): Boolean {
        val n = poly.size
        if (n == 0) return false
        if (n == 1) {
            val ox = p.x - poly[0].x; val oy = p.y - poly[0].y
            return ox * ox + oy * oy <= threshSq
        }
        var i = 0
        while (i < n - 1) {
            if (distanceSqToSegment(p.x, p.y, poly[i], poly[i + 1]) <= threshSq) return true
            i++
        }
        return false
    }

    /**
     * Strokes erased by dragging [path]. Uses fast AABB pre-filtering and
     * squared-distance early-exit checks so 120Hz–240Hz live stroke erasing
     * stays lag-free even on dense pages.
     */
    fun findStrokesToErase(
        strokes: List<Stroke>,
        path: List<Point>,
        threshold: Float = DEFAULT_THRESHOLD
    ): List<Stroke> {
        if (strokes.isEmpty() || path.isEmpty()) return emptyList()
        val threshSq = threshold * threshold

        var pMinX = Float.MAX_VALUE; var pMinY = Float.MAX_VALUE
        var pMaxX = -Float.MAX_VALUE; var pMaxY = -Float.MAX_VALUE
        for (i in path.indices) {
            val p = path[i]
            if (p.x < pMinX) pMinX = p.x
            if (p.y < pMinY) pMinY = p.y
            if (p.x > pMaxX) pMaxX = p.x
            if (p.y > pMaxY) pMaxY = p.y
        }
        pMinX -= threshold; pMinY -= threshold
        pMaxX += threshold; pMaxY += threshold

        val out = ArrayList<Stroke>()
        for (sIdx in strokes.indices) {
            val stroke = strokes[sIdx]
            val pts = stroke.points
            if (pts.isEmpty()) continue

            // Fast AABB reject (O(N) float compares, zero allocations, zero sqrt)
            var sMinX = Float.MAX_VALUE; var sMinY = Float.MAX_VALUE
            var sMaxX = -Float.MAX_VALUE; var sMaxY = -Float.MAX_VALUE
            for (k in pts.indices) {
                val q = pts[k]
                if (q.x < sMinX) sMinX = q.x
                if (q.y < sMinY) sMinY = q.y
                if (q.x > sMaxX) sMaxX = q.x
                if (q.y > sMaxY) sMaxY = q.y
            }
            if (sMaxX < pMinX || sMinX > pMaxX || sMaxY < pMinY || sMinY > pMaxY) continue

            // Rectangle study tape: erase if any eraser point falls inside the filled rectangle
            if (stroke.isRectTape && pts.size >= 3 && path.any { LassoSelector.containsPoint(it, pts) }) {
                out.add(stroke)
                continue
            }

            var hit = false
            for (k in pts.indices) {
                if (isWithinPolylineSq(pts[k], path, threshSq)) { hit = true; break }
            }
            if (!hit) {
                for (k in path.indices) {
                    if (isWithinPolylineSq(path[k], pts, threshSq)) { hit = true; break }
                }
            }
            if (hit) out.add(stroke)
        }
        return out
    }

    /** Default eraser reach in page units. */
    const val DEFAULT_THRESHOLD = 24f
}
