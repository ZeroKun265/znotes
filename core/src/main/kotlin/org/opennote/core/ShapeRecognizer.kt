package org.opennote.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Pure-Kotlin shape recognition for freehand strokes: accurately distinguishes
 * and snaps Straight Lines, Triangles, Squares, Rectangles, Pentagons, Hexagons,
 * 5-Point Stars (both outline and 5-stroke pentagram), Circles, and Ellipses.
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

        val avgP = points.map { it.pressure }.average().toFloat()
        val endDist = hypot(points.last().x - points.first().x, points.last().y - points.first().y)

        // 1. Straight line
        if (endDist > 0f && pathLen / endDist <= 1.10f) {
            val maxDev = points.maxOf { Eraser.distanceToSegment(it, points.first(), points.last()) }
            if (maxDev <= pathLen * 0.06f) {
                return listOf(
                    Point(points.first().x, points.first().y, avgP),
                    Point(points.last().x, points.last().y, avgP)
                )
            }
        }

        // Closed-shape gate (slightly more forgiving for long pentagram paths)
        val closeLimit = if (pathLen > span * 2.6f) span * 0.55f else span * 0.42f
        if (endDist > closeLimit) return null

        val resampled = resampleClosed(points, 128)
        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val rx = (maxX - minX) * 0.5f
        val ry = (maxY - minY) * 0.5f

        // 2. 5-Point Star detection (both 5-stroke pentagram ★ and 10-vertex star outline)
        detectStar(resampled, pathLen, span, cx, cy, avgP)?.let { return it }

        // 3. Polygon corner extraction (BEFORE ellipse/circle so squares, pentagons & hexagons aren't hijacked!)
        val poly = extractClosedPolygon(resampled, cx, cy, span)
        val ellipseErr = computeEllipseError(resampled, cx, cy, rx, ry)
        val polyErr = if (poly.size >= 3) computePolygonError(resampled, poly, span) else Float.MAX_VALUE

        // Polygon beats ellipse when it has 3..6 clear vertices and fits significantly better than an ellipse
        if (poly.size in 3..6 && polyErr < 0.058f) {
            val polygonWins = when (poly.size) {
                3 -> polyErr < ellipseErr * 0.95f || ellipseErr > 0.06f
                4 -> polyErr < ellipseErr * 0.85f || ellipseErr > 0.055f
                5 -> polyErr < ellipseErr * 0.80f
                6 -> polyErr < ellipseErr * 0.75f
                else -> false
            }
            if (polygonWins) {
                return regularizePolygon(poly, cx, cy, avgP)
            }
        }

        // 4. Circle / Ellipse
        if (rx > 8f && ry > 8f && ellipseErr < 0.095f) {
            val isCircle = abs(rx - ry) / maxOf(rx, ry) < 0.16f
            val finalRx = if (isCircle) (rx + ry) * 0.5f else rx
            val finalRy = if (isCircle) (rx + ry) * 0.5f else ry
            return (0..48).map { i ->
                val a = (i / 48.0) * 2.0 * PI
                Point(cx + (finalRx * cos(a)).toFloat(), cy + (finalRy * sin(a)).toFloat(), avgP)
            }
        }

        return null
    }

    /** Detects either a 5-stroke self-intersecting pentagram ★ or a 10-vertex star outline. */
    private fun detectStar(
        pts: List<Point>,
        pathLen: Float,
        span: Float,
        cx: Float,
        cy: Float,
        avgP: Float
    ): List<Point>? {
        val n = pts.size
        // Method A: Classic 5-stroke pentagram drawn without lifting pen (5 sharp acute tips, long path)
        val radii = pts.map { hypot(it.x - cx, it.y - cy) }
        val maxR = radii.maxOrNull() ?: return null
        val meanR = radii.average().toFloat().coerceAtLeast(1f)
        if (pathLen > maxR * 7.2f) {
            val acuteTips = findAcuteTips(pts, cx, cy, maxR)
            if (acuteTips.size == 5) {
                // Verify the 5 tips are spread around all 5 angular sectors (~72 deg apart)
                val angles = acuteTips.map { atan2((it.y - cy).toDouble(), (it.x - cx).toDouble()) }.sorted()
                val gaps = (0 until 5).map { i ->
                    val next = if (i == 4) angles[0] + 2.0 * PI else angles[i + 1]
                    next - angles[i]
                }
                val expectedGap = 2.0 * PI / 5.0
                if (gaps.all { abs(it - expectedGap) < expectedGap * 0.48 }) {
                    val outerR = acuteTips.map { hypot(it.x - cx, it.y - cy) }.average().toFloat()
                    val baseAngle = pickStarStartAngle(angles)
                    return buildRegularStar(cx, cy, outerR, outerR * 0.40f, baseAngle, avgP)
                }
            }
        }

        // Method B: 10-vertex star perimeter outline (5 alternating outer peaks + 5 inner valleys)
        val finePoly = extractClosedPolygon(pts, cx, cy, span, epsFactor = 0.042f, minEdgeFactor = 0.085f, minTurnDeg = 20f)
        if (finePoly.size == 10) {
            val vRadii = finePoly.map { hypot(it.x - cx, it.y - cy) }
            val evenR = (0 until 10 step 2).map { vRadii[it] }
            val oddR = (1 until 10 step 2).map { vRadii[it] }
            val evenAvg = evenR.average().toFloat()
            val oddAvg = oddR.average().toFloat()
            val (outerIdx, outerR, innerR) = if (evenAvg > oddAvg) {
                Triple((0 until 10 step 2).toList(), evenAvg, oddAvg)
            } else {
                Triple((1 until 10 step 2).toList(), oddAvg, evenAvg)
            }
            if (innerR > 1f && outerR / innerR >= 1.38f) {
                val outerConsistent = outerIdx.all { abs(vRadii[it] - outerR) / outerR < 0.35f }
                if (outerConsistent && meanR > 4f) {
                    val angles = outerIdx.map { atan2((finePoly[it].y - cy).toDouble(), (finePoly[it].x - cx).toDouble()) }.sorted()
                    val baseAngle = pickStarStartAngle(angles)
                    return buildRegularStar(cx, cy, outerR, innerR.coerceIn(outerR * 0.32f, outerR * 0.55f), baseAngle, avgP)
                }
            }
        }
        return null
    }

    private fun findAcuteTips(pts: List<Point>, cx: Float, cy: Float, maxR: Float): List<Point> {
        val n = pts.size
        val step = (n / 24).coerceAtLeast(3)
        val candidates = mutableListOf<Pair<Int, Float>>()
        for (i in 0 until n) {
            val prev = pts[(i - step + n) % n]
            val cur = pts[i]
            val next = pts[(i + step) % n]
            val r = hypot(cur.x - cx, cur.y - cy)
            if (r < maxR * 0.62f) continue
            val turn = turningAngleDeg(prev, cur, next)
            if (turn >= 95f) {
                candidates.add(i to (turn * r))
            }
        }
        // Non-maximum suppression within circular window
        val minSep = n / 10
        val chosen = mutableListOf<Int>()
        for ((idx, _) in candidates.sortedByDescending { it.second }) {
            val tooClose = chosen.any { c ->
                val d = abs(c - idx)
                minOf(d, n - d) < minSep
            }
            if (!tooClose) chosen.add(idx)
        }
        return chosen.sorted().map { pts[it] }
    }

    private fun pickStarStartAngle(sortedAngles: List<Double>): Double {
        // Prefer aligning the top tip straight up (-PI/2) if close, otherwise preserve drawn phase
        val topTarget = -PI / 2.0
        val closest = sortedAngles.minByOrNull { abs(normalizeAngle(it - topTarget)) } ?: topTarget
        return if (abs(normalizeAngle(closest - topTarget)) < 0.25) topTarget else closest
    }

    private fun buildRegularStar(cx: Float, cy: Float, outerR: Float, innerR: Float, startAngle: Double, avgP: Float): List<Point> {
        val verts = (0 until 10).map { i ->
            val a = startAngle + i * (PI / 5.0)
            val r = if (i % 2 == 0) outerR else innerR
            Point(cx + (r * cos(a)).toFloat(), cy + (r * sin(a)).toFloat(), avgP)
        }
        return verts + verts.first()
    }

    private fun regularizePolygon(poly: List<Point>, cx: Float, cy: Float, avgP: Float): List<Point> {
        return when (poly.size) {
            3 -> {
                val p0 = poly[0].copy(pressure = avgP)
                val p1 = poly[1].copy(pressure = avgP)
                val p2 = poly[2].copy(pressure = avgP)
                listOf(p0, p1, p2, p0)
            }
            4 -> snapQuadOrRect(poly, avgP)
            5, 6 -> snapRegularOrCleanPoly(poly, cx, cy, avgP)
            else -> poly.map { it.copy(pressure = avgP) } + poly.first().copy(pressure = avgP)
        }
    }

    private fun snapQuadOrRect(poly: List<Point>, avgP: Float): List<Point> {
        // Check if all 4 corners are roughly 90 degrees
        val angles = (0 until 4).map { i ->
            val prev = poly[(i + 3) % 4]
            val cur = poly[i]
            val next = poly[(i + 1) % 4]
            180f - turningAngleDeg(prev, cur, next)
        }
        val isRectLike = angles.all { abs(it - 90f) <= 28f }
        if (!isRectLike) {
            val closed = poly.map { it.copy(pressure = avgP) }
            return closed + closed.first()
        }

        // Compute orientation angle of first edge; snap to axis-aligned if within 14 deg
        val dx = poly[1].x - poly[0].x
        val dy = poly[1].y - poly[0].y
        var theta = atan2(dy.toDouble(), dx.toDouble())
        val snappedAxis = (kotlin.math.round(theta / (PI / 2.0)) * (PI / 2.0))
        if (abs(normalizeAngle(theta - snappedAxis)) < Math.toRadians(14.0)) {
            theta = snappedAxis
        }

        val c = cos(-theta).toFloat()
        val s = sin(-theta).toFloat()
        val rcx = poly.map { it.x }.average().toFloat()
        val rcy = poly.map { it.y }.average().toFloat()
        val local = poly.map { p ->
            val ox = p.x - rcx; val oy = p.y - rcy
            (ox * c - oy * s) to (ox * s + oy * c)
        }
        var minLx = local.minOf { it.first }; var maxLx = local.maxOf { it.first }
        var minLy = local.minOf { it.second }; var maxLy = local.maxOf { it.second }
        val w = maxLx - minLx; val h = maxLy - minLy
        if (abs(w - h) / maxOf(w, h, 1f) < 0.16f) {
            val side = (w + h) * 0.5f
            val mx = (minLx + maxLx) * 0.5f; val my = (minLy + maxLy) * 0.5f
            minLx = mx - side * 0.5f; maxLx = mx + side * 0.5f
            minLy = my - side * 0.5f; maxLy = my + side * 0.5f
        }
        val rc = cos(theta).toFloat(); val rs = sin(theta).toFloat()
        fun toWorld(lx: Float, ly: Float) = Point(rcx + lx * rc - ly * rs, rcy + lx * rs + ly * rc, avgP)
        val c0 = toWorld(minLx, minLy)
        val c1 = toWorld(maxLx, minLy)
        val c2 = toWorld(maxLx, maxLy)
        val c3 = toWorld(minLx, maxLy)
        return listOf(c0, c1, c2, c3, c0)
    }

    private fun snapRegularOrCleanPoly(poly: List<Point>, cx: Float, cy: Float, avgP: Float): List<Point> {
        val n = poly.size
        val vCx = poly.map { it.x }.average().toFloat()
        val vCy = poly.map { it.y }.average().toFloat()
        val radii = poly.map { hypot(it.x - vCx, it.y - vCy) }
        val meanR = radii.average().toFloat().coerceAtLeast(1f)
        val maxRelDev = radii.maxOf { abs(it - meanR) / meanR }

        if (maxRelDev < 0.34f && isConvex(poly)) {
            // Regularize into a crisp regular n-gon aligned with the drawn orientation
            val firstAngle = atan2((poly[0].y - vCy).toDouble(), (poly[0].x - vCx).toDouble())
            val topTarget = -PI / 2.0
            val angles = poly.map { atan2((it.y - vCy).toDouble(), (it.x - vCx).toDouble()) }
            val closestTop = angles.minByOrNull { abs(normalizeAngle(it - topTarget)) } ?: firstAngle
            val startAngle = if (abs(normalizeAngle(closestTop - topTarget)) < 0.22) topTarget else firstAngle
            val verts = (0 until n).map { i ->
                val a = startAngle + i * (2.0 * PI / n)
                Point(vCx + (meanR * cos(a)).toFloat(), vCy + (meanR * sin(a)).toFloat(), avgP)
            }
            return verts + verts.first()
        }

        val clean = poly.map { it.copy(pressure = avgP) }
        return clean + clean.first()
    }

    /**
     * Diameter-split closed-loop Douglas-Peucker simplification followed by
     * short-edge merging and near-collinear vertex pruning.
     */
    private fun extractClosedPolygon(
        pts: List<Point>,
        cx: Float,
        cy: Float,
        span: Float,
        epsFactor: Float = 0.052f,
        minEdgeFactor: Float = 0.13f,
        minTurnDeg: Float = 24f
    ): List<Point> {
        if (pts.size < 4) return pts
        val idxA = pts.indices.maxByOrNull { hypot(pts[it].x - cx, pts[it].y - cy) } ?: 0
        val pA = pts[idxA]
        val idxB = pts.indices.maxByOrNull { hypot(pts[it].x - pA.x, pts[it].y - pA.y) } ?: (pts.size / 2)
        if (idxA == idxB) return emptyList()

        val firstIdx = minOf(idxA, idxB)
        val secondIdx = maxOf(idxA, idxB)
        val half1 = pts.subList(firstIdx, secondIdx + 1)
        val half2 = pts.subList(secondIdx, pts.size) + pts.subList(0, firstIdx + 1)

        val eps = span * epsFactor
        val simp1 = douglasPeucker(half1, eps)
        val simp2 = douglasPeucker(half2, eps)
        val verts = (simp1.dropLast(1) + simp2.dropLast(1)).toMutableList()

        // Merge vertices that are too close together
        val minEdge = span * minEdgeFactor
        var merged = true
        while (merged && verts.size > 3) {
            merged = false
            for (i in verts.indices) {
                val j = (i + 1) % verts.size
                if (hypot(verts[i].x - verts[j].x, verts[i].y - verts[j].y) < minEdge) {
                    val mid = Point((verts[i].x + verts[j].x) * 0.5f, (verts[i].y + verts[j].y) * 0.5f)
                    verts[i] = mid
                    verts.removeAt(j)
                    merged = true
                    break
                }
            }
        }

        // Prune near-collinear vertices
        var pruned = true
        while (pruned && verts.size > 3) {
            pruned = false
            for (i in verts.indices) {
                val prev = verts[(i - 1 + verts.size) % verts.size]
                val cur = verts[i]
                val next = verts[(i + 1) % verts.size]
                if (turningAngleDeg(prev, cur, next) < minTurnDeg) {
                    verts.removeAt(i)
                    pruned = true
                    break
                }
            }
        }
        return verts
    }

    private fun computePolygonError(pts: List<Point>, poly: List<Point>, span: Float): Float {
        if (poly.size < 3 || span <= 0f) return Float.MAX_VALUE
        var sum = 0f
        for (p in pts) {
            var best = Float.MAX_VALUE
            for (i in poly.indices) {
                val a = poly[i]
                val b = poly[(i + 1) % poly.size]
                val d = Eraser.distanceToSegment(p, a, b)
                if (d < best) best = d
            }
            sum += best
        }
        return (sum / pts.size) / span
    }

    private fun computeEllipseError(pts: List<Point>, cx: Float, cy: Float, rx: Float, ry: Float): Float {
        if (rx < 4f || ry < 4f) return Float.MAX_VALUE
        val radii = pts.map { p -> hypot((p.x - cx) / rx, (p.y - cy) / ry) }
        val mean = radii.average()
        return radii.map { abs(it - mean) }.average().toFloat()
    }

    private fun countSharpCorners(poly: List<Point>, minTurnDeg: Float): Int {
        if (poly.size < 3) return 0
        var count = 0
        for (i in poly.indices) {
            val prev = poly[(i - 1 + poly.size) % poly.size]
            val cur = poly[i]
            val next = poly[(i + 1) % poly.size]
            if (turningAngleDeg(prev, cur, next) >= minTurnDeg) count++
        }
        return count
    }

    private fun isConvex(poly: List<Point>): Boolean {
        if (poly.size < 3) return false
        var sign = 0f
        for (i in poly.indices) {
            val a = poly[i]
            val b = poly[(i + 1) % poly.size]
            val c = poly[(i + 2) % poly.size]
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            if (abs(cross) > 1e-3f) {
                if (sign == 0f) sign = cross else if (sign * cross < 0f) return false
            }
        }
        return true
    }

    private fun turningAngleDeg(a: Point, b: Point, c: Point): Float {
        val v1x = b.x - a.x; val v1y = b.y - a.y
        val v2x = c.x - b.x; val v2y = c.y - b.y
        val l1 = hypot(v1x, v1y); val l2 = hypot(v2x, v2y)
        if (l1 < 1e-4f || l2 < 1e-4f) return 0f
        val dot = ((v1x * v2x + v1y * v2y) / (l1 * l2)).coerceIn(-1f, 1f)
        return Math.toDegrees(acos(dot.toDouble())).toFloat()
    }

    private fun normalizeAngle(a: Double): Double {
        var x = a
        while (x > PI) x -= 2.0 * PI
        while (x < -PI) x += 2.0 * PI
        return x
    }

    private fun resampleClosed(pts: List<Point>, count: Int): List<Point> {
        val closed = if (hypot(pts.first().x - pts.last().x, pts.first().y - pts.last().y) > 1f) {
            pts + pts.first()
        } else pts
        val total = polylineLength(closed).coerceAtLeast(1f)
        val step = total / count
        val out = ArrayList<Point>(count)
        out.add(closed.first())
        var acc = 0f
        var i = 1
        var prev = closed[0]
        while (out.size < count && i < closed.size) {
            val cur = closed[i]
            val d = hypot(cur.x - prev.x, cur.y - prev.y)
            if (acc + d >= step) {
                val t = if (d > 1e-5f) (step - acc) / d else 0f
                val nx = prev.x + (cur.x - prev.x) * t
                val ny = prev.y + (cur.y - prev.y) * t
                val np = Point(nx, ny, prev.pressure + (cur.pressure - prev.pressure) * t)
                out.add(np)
                prev = np
                acc = 0f
            } else {
                acc += d
                prev = cur
                i++
            }
        }
        while (out.size < count) out.add(closed.last())
        return out
    }

    private fun polylineLength(pts: List<Point>): Float {
        var total = 0f
        for (i in 1 until pts.size) {
            total += hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
        }
        return total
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
