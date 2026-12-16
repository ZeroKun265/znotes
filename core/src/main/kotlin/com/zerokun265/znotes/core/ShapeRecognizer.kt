package com.zerokun265.znotes.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sin

enum class ShapeKind { LINE, ARC, TRIANGLE, SQUARE, RECTANGLE, PENTAGON, HEXAGON, STAR, CIRCLE, ELLIPSE }

data class RecognizedShape(
    val kind: ShapeKind,
    val points: List<Point>,
    val center: Point,
    val anchorStart: Point = points.first(),
    val anchorEnd: Point = points.last()
)

/**
 * Pure-Kotlin shape recognition for freehand strokes: accurately distinguishes
 * and snaps Straight Lines, Triangles, Squares, Rectangles, Pentagons, Hexagons,
 * 5-Point Stars (both 5-stroke pentagram ★ and 10-vertex outline ☆), Circles,
 * and Ellipses.
 *
 * All straight-edged shapes are densely subdivided with anchored corners so
 * smooth Bezier stroke renderers always draw crisp straight lines and sharp
 * vertices (never rounded blobs or teardrops).
 */
object ShapeRecognizer {

    fun recognize(points: List<Point>): List<Point>? = recognizeDetailed(points)?.points

    /** Recognizes straight lines only (used for Study Tape hold-to-snap). */
    fun recognizeLineOnly(points: List<Point>): RecognizedShape? {
        if (points.size < 3) return null
        val pathLen = polylineLength(points)
        if (pathLen < 28f) return null
        val a = points.first()
        val b = points.last()
        val endDist = hypot(b.x - a.x, b.y - a.y)
        if (endDist < 20f) return null
        val avgP = points.map { it.pressure }.average().toFloat()
        if (pathLen / endDist <= 1.18f) {
            val maxDev = points.maxOf { Eraser.distanceToSegment(it, a, b) }
            if (maxDev <= maxOf(14f, pathLen * 0.085f)) {
                val snappedB = snapLineEndpoint(a, b)
                val pts = subdivideLine(a.copy(pressure = avgP), snappedB.copy(pressure = avgP), avgP)
                val center = Point((a.x + snappedB.x) * 0.5f, (a.y + snappedB.y) * 0.5f, avgP)
                return RecognizedShape(ShapeKind.LINE, pts, center, a.copy(pressure = avgP), snappedB.copy(pressure = avgP))
            }
        }
        return null
    }

    /** Snaps a straight line endpoint to 0°/45°/90° when within ±3.5° for crisp horizontal/vertical lines. */
    fun snapLineEndpoint(start: Point, rawEnd: Point): Point {
        val dx = rawEnd.x - start.x
        val dy = rawEnd.y - start.y
        val len = hypot(dx, dy)
        if (len < 6f) return rawEnd
        val deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
        val step = 45.0
        val nearest = round(deg / step) * step
        return if (abs(deg - nearest) <= 3.5) {
            val rad = Math.toRadians(nearest)
            Point(start.x + (len * cos(rad)).toFloat(), start.y + (len * sin(rad)).toFloat(), rawEnd.pressure)
        } else rawEnd
    }

    /** Rebuilds a snapped line after the user drags its endpoint while still holding the stylus. */
    fun rebuildLine(start: Point, newEnd: Point, pressure: Float): List<Point> {
        val snapped = snapLineEndpoint(start, newEnd)
        return subdivideLine(start.copy(pressure = pressure), snapped.copy(pressure = pressure), pressure)
    }

    /** Uniformly scales a snapped closed shape around its center while preserving exact aspect ratio. */
    fun scaleShape(shape: RecognizedShape, scale: Float): List<Point> {
        val s = scale.coerceIn(0.18f, 6f)
        val cx = shape.center.x
        val cy = shape.center.y
        return shape.points.map { p ->
            Point(cx + (p.x - cx) * s, cy + (p.y - cy) * s, p.pressure)
        }
    }

    fun recognizeDetailed(points: List<Point>): RecognizedShape? {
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
        if (endDist > 0f && pathLen / endDist <= 1.12f) {
            val maxDev = points.maxOf { Eraser.distanceToSegment(it, points.first(), points.last()) }
            if (maxDev <= maxOf(10f, pathLen * 0.065f)) {
                val a = points.first().copy(pressure = avgP)
                val b = snapLineEndpoint(a, points.last()).copy(pressure = avgP)
                val pts = subdivideLine(a, b, avgP)
                return RecognizedShape(ShapeKind.LINE, pts, Point((a.x + b.x) * 0.5f, (a.y + b.y) * 0.5f, avgP), a, b)
            }
        }

        // Closed-shape gate (forgiving for messy starts/ends & pentagrams)
        val closeLimit = if (pathLen > span * 2.5f) span * 0.65f else span * 0.48f
        if (endDist > closeLimit) {
            return detectArc(points, pathLen, span, avgP)
        }

        val resampled = resampleClosed(points, 160)
        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val rx = (maxX - minX) * 0.5f
        val ry = (maxY - minY) * 0.5f

        // 2. 5-Point Star detection (both 5-stroke pentagram ★ and 10-vertex outline ☆)
        detectStar(resampled, pathLen, cx, cy, avgP)?.let { return it }

        // 3. Polygon corner extraction (BEFORE ellipse/circle)
        val poly = extractClosedPolygon(resampled, cx, cy, span)
        val ellipseErr = computeEllipseError(resampled, cx, cy, rx, ry)
        val polyErr = if (poly.size >= 3) computePolygonError(resampled, poly, span) else Float.MAX_VALUE
        val sharpCorners = countSharpCorners(resampled, minTurnDeg = 42f)

        if (poly.size in 3..6 && polyErr < 0.088f) {
            val polygonWins = when (poly.size) {
                3 -> polyErr < ellipseErr * 1.08f || ellipseErr > 0.055f || sharpCorners >= 2
                4 -> polyErr < ellipseErr * 0.96f || ellipseErr > 0.050f || sharpCorners >= 3
                5 -> polyErr < ellipseErr * 0.88f || sharpCorners >= 4
                6 -> polyErr < ellipseErr * 0.84f || sharpCorners >= 5
                else -> false
            }
            if (polygonWins) {
                return regularizePolygon(poly, avgP)
            }
        }

        // 4. Circle / Ellipse
        if (rx > 8f && ry > 8f && ellipseErr < 0.115f) {
            val isCircle = abs(rx - ry) / maxOf(rx, ry) < 0.17f
            val finalRx = if (isCircle) (rx + ry) * 0.5f else rx
            val finalRy = if (isCircle) (rx + ry) * 0.5f else ry
            val circlePts = (0..64).map { i ->
                val a = (i / 64.0) * 2.0 * PI
                Point(cx + (finalRx * cos(a)).toFloat(), cy + (finalRy * sin(a)).toFloat(), avgP)
            }
            return RecognizedShape(
                kind = if (isCircle) ShapeKind.CIRCLE else ShapeKind.ELLIPSE,
                points = circlePts,
                center = Point(cx, cy, avgP)
            )
        }

        return detectArc(points, pathLen, span, avgP)
    }

    /** Recognizes smooth open circular arcs (32°..330°) via 3-point circumcircle fitting. */
    private fun detectArc(points: List<Point>, pathLen: Float, span: Float, avgP: Float): RecognizedShape? {
        if (points.size < 6) return null
        val p1 = points.first()
        val p2 = points[points.size / 2]
        val p3 = points.last()

        val d = 2f * (p1.x * (p2.y - p3.y) + p2.x * (p3.y - p1.y) + p3.x * (p1.y - p2.y))
        if (abs(d) < 1e-2f) return null

        val p1Sq = p1.x * p1.x + p1.y * p1.y
        val p2Sq = p2.x * p2.x + p2.y * p2.y
        val p3Sq = p3.x * p3.x + p3.y * p3.y
        val cx = (p1Sq * (p2.y - p3.y) + p2Sq * (p3.y - p1.y) + p3Sq * (p1.y - p2.y)) / d
        val cy = (p1Sq * (p3.x - p2.x) + p2Sq * (p1.x - p3.x) + p3Sq * (p2.x - p1.x)) / d
        val radius = hypot(p1.x - cx, p1.y - cy)
        if (radius < 18f || radius > span * 5.5f) return null

        var errSum = 0f
        var maxErr = 0f
        for (p in points) {
            val e = abs(hypot(p.x - cx, p.y - cy) - radius)
            errSum += e
            if (e > maxErr) maxErr = e
        }
        val meanRel = (errSum / points.size) / radius
        val maxRel = maxErr / radius
        if (meanRel > 0.085f || maxRel > 0.17f) return null

        val a1 = atan2((p1.y - cy).toDouble(), (p1.x - cx).toDouble())
        val a2 = atan2((p2.y - cy).toDouble(), (p2.x - cx).toDouble())
        val a3 = atan2((p3.y - cy).toDouble(), (p3.x - cx).toDouble())

        val ccw12 = ((a2 - a1) % (2.0 * PI) + 2.0 * PI) % (2.0 * PI)
        val ccw13 = ((a3 - a1) % (2.0 * PI) + 2.0 * PI) % (2.0 * PI)
        val sweep = if (ccw12 <= ccw13) ccw13 else ccw13 - 2.0 * PI
        val sweepDeg = abs(Math.toDegrees(sweep))
        if (sweepDeg < 32.0 || sweepDeg > 330.0) return null

        val expectedLen = (radius * abs(sweep)).toFloat()
        if (abs(pathLen - expectedLen) / expectedLen.coerceAtLeast(1f) > 0.22f) return null

        val steps = 48
        val arcPts = (0..steps).map { i ->
            val a = a1 + sweep * (i.toDouble() / steps)
            Point(cx + (radius * cos(a)).toFloat(), cy + (radius * sin(a)).toFloat(), avgP)
        }
        return RecognizedShape(
            kind = ShapeKind.ARC,
            points = arcPts,
            center = Point(cx, cy, avgP),
            anchorStart = arcPts.first(),
            anchorEnd = arcPts.last()
        )
    }

    /** Detects either a 5-stroke self-intersecting pentagram ★ or a 5-point star perimeter outline ☆. */
    private fun detectStar(
        pts: List<Point>,
        pathLen: Float,
        cx: Float,
        cy: Float,
        avgP: Float
    ): RecognizedShape? {
        val n = pts.size
        val meanCx = pts.map { it.x }.average().toFloat()
        val meanCy = pts.map { it.y }.average().toFloat()
        val radii = FloatArray(n) { i -> hypot(pts[i].x - meanCx, pts[i].y - meanCy) }
        val maxR = radii.maxOrNull() ?: return null
        val minR = radii.minOrNull() ?: return null
        val meanR = radii.average().toFloat().coerceAtLeast(1f)

        // Method A: Classic 5-stroke self-intersecting pentagram ★
        val crossings = countSelfIntersections(pts, stride = 4)
        if (crossings >= 2 && pathLen > meanR * 6.4f) {
            val acuteTips = findAcuteTips(pts, meanCx, meanCy, meanR)
            if (acuteTips.size in 4..6) {
                val angles = acuteTips.map { atan2((it.y - meanCy).toDouble(), (it.x - meanCx).toDouble()) }.sorted()
                val outerR = acuteTips.map { hypot(it.x - meanCx, it.y - meanCy) }.average().toFloat()
                val baseAngle = pickStarStartAngle(angles)
                val starVerts = buildStarVertices(meanCx, meanCy, outerR, outerR * 0.39f, baseAngle, avgP)
                return RecognizedShape(
                    kind = ShapeKind.STAR,
                    points = subdivideClosedPolygon(starVerts, avgP),
                    center = Point(meanCx, meanCy, avgP)
                )
            }
        }

        // Method B: 5-point star outline ☆ via radial peak/valley waveform around centroid
        if (maxR > 12f && (maxR - minR) / maxR >= 0.25f) {
            val smoothR = FloatArray(n) { i ->
                (radii[(i - 2 + n) % n] + radii[(i - 1 + n) % n] * 2f + radii[i] * 3f + radii[(i + 1) % n] * 2f + radii[(i + 2) % n]) / 9f
            }
            val peaks = findCircularExtrema(smoothR, findMax = true, minSep = n / 9)
            val valleys = findCircularExtrema(smoothR, findMax = false, minSep = n / 9)
            val prominenceThreshold = (maxR - minR) * 0.28f
            val strongPeaks = peaks.filter { smoothR[it] >= meanR + prominenceThreshold * 0.25f }
            val strongValleys = valleys.filter { smoothR[it] <= meanR - prominenceThreshold * 0.18f }

            if (strongPeaks.size == 5 && strongValleys.size in 4..6) {
                val outerR = strongPeaks.map { radii[it] }.average().toFloat()
                val innerR = strongValleys.map { radii[it] }.average().toFloat()
                if (innerR > 2f && outerR / innerR >= 1.32f) {
                    val angles = strongPeaks.map { atan2((pts[it].y - meanCy).toDouble(), (pts[it].x - meanCx).toDouble()) }.sorted()
                    val gaps = (0 until 5).map { i ->
                        val next = if (i == 4) angles[0] + 2.0 * PI else angles[i + 1]
                        next - angles[i]
                    }
                    val expectedGap = 2.0 * PI / 5.0
                    if (gaps.all { abs(it - expectedGap) < expectedGap * 0.55 }) {
                        val baseAngle = pickStarStartAngle(angles)
                        val clampedInner = innerR.coerceIn(outerR * 0.34f, outerR * 0.52f)
                        val starVerts = buildStarVertices(meanCx, meanCy, outerR, clampedInner, baseAngle, avgP)
                        return RecognizedShape(
                            kind = ShapeKind.STAR,
                            points = subdivideClosedPolygon(starVerts, avgP),
                            center = Point(meanCx, meanCy, avgP)
                        )
                    }
                }
            }
        }
        return null
    }

    private fun countSelfIntersections(pts: List<Point>, stride: Int): Int {
        val sampled = ArrayList<Point>(pts.size / stride + 1)
        var i = 0
        while (i < pts.size) {
            sampled.add(pts[i])
            i += stride
        }
        var count = 0
        val m = sampled.size
        for (a in 0 until m - 2) {
            val p1 = sampled[a]; val p2 = sampled[a + 1]
            for (b in a + 2 until m - 1) {
                if (a == 0 && b == m - 2) continue
                if (Eraser.segmentsIntersect(p1, p2, sampled[b], sampled[b + 1])) {
                    count++
                }
            }
        }
        return count
    }

    private fun findCircularExtrema(arr: FloatArray, findMax: Boolean, minSep: Int): List<Int> {
        val n = arr.size
        val window = 4
        val candidates = mutableListOf<Pair<Int, Float>>()
        for (i in 0 until n) {
            val v = arr[i]
            var isExtremum = true
            for (d in 1..window) {
                val left = arr[(i - d + n) % n]
                val right = arr[(i + d) % n]
                if (findMax) {
                    if (v < left || v < right) { isExtremum = false; break }
                } else {
                    if (v > left || v > right) { isExtremum = false; break }
                }
            }
            if (isExtremum) candidates.add(i to v)
        }
        val sorted = if (findMax) candidates.sortedByDescending { it.second } else candidates.sortedBy { it.second }
        val chosen = mutableListOf<Int>()
        for ((idx, _) in sorted) {
            val tooClose = chosen.any { c ->
                val d = abs(c - idx)
                minOf(d, n - d) < minSep
            }
            if (!tooClose) chosen.add(idx)
        }
        return chosen.sorted()
    }

    private fun findAcuteTips(pts: List<Point>, cx: Float, cy: Float, meanR: Float): List<Point> {
        val n = pts.size
        val step = (n / 22).coerceAtLeast(3)
        val candidates = mutableListOf<Pair<Int, Float>>()
        for (i in 0 until n) {
            val prev = pts[(i - step + n) % n]
            val cur = pts[i]
            val next = pts[(i + step) % n]
            val r = hypot(cur.x - cx, cur.y - cy)
            if (r < meanR * 0.80f) continue
            val turn = turningAngleDeg(prev, cur, next)
            if (turn >= 78f) {
                candidates.add(i to (turn * r))
            }
        }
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
        val topTarget = -PI / 2.0
        val closest = sortedAngles.minByOrNull { abs(normalizeAngle(it - topTarget)) } ?: topTarget
        return if (abs(normalizeAngle(closest - topTarget)) < 0.30) topTarget else closest
    }

    private fun buildStarVertices(cx: Float, cy: Float, outerR: Float, innerR: Float, startAngle: Double, avgP: Float): List<Point> =
        (0 until 10).map { i ->
            val a = startAngle + i * (PI / 5.0)
            val r = if (i % 2 == 0) outerR else innerR
            Point(cx + (r * cos(a)).toFloat(), cy + (r * sin(a)).toFloat(), avgP)
        }

    private fun regularizePolygon(poly: List<Point>, avgP: Float): RecognizedShape {
        val (kind, verts) = when (poly.size) {
            3 -> ShapeKind.TRIANGLE to poly.map { it.copy(pressure = avgP) }
            4 -> snapQuadOrRect(poly, avgP)
            5 -> ShapeKind.PENTAGON to snapRegularOrCleanPoly(poly, avgP)
            6 -> ShapeKind.HEXAGON to snapRegularOrCleanPoly(poly, avgP)
            else -> ShapeKind.HEXAGON to poly.map { it.copy(pressure = avgP) }
        }
        val vCx = verts.map { it.x }.average().toFloat()
        val vCy = verts.map { it.y }.average().toFloat()
        return RecognizedShape(
            kind = kind,
            points = subdivideClosedPolygon(verts, avgP),
            center = Point(vCx, vCy, avgP)
        )
    }

    private fun snapQuadOrRect(poly: List<Point>, avgP: Float): Pair<ShapeKind, List<Point>> {
        val angles = (0 until 4).map { i ->
            val prev = poly[(i + 3) % 4]
            val cur = poly[i]
            val next = poly[(i + 1) % 4]
            180f - turningAngleDeg(prev, cur, next)
        }
        val isRectLike = angles.all { abs(it - 90f) <= 32f }
        if (!isRectLike) {
            return ShapeKind.RECTANGLE to poly.map { it.copy(pressure = avgP) }
        }

        val dx = poly[1].x - poly[0].x
        val dy = poly[1].y - poly[0].y
        var theta = atan2(dy.toDouble(), dx.toDouble())
        val snappedAxis = round(theta / (PI / 2.0)) * (PI / 2.0)
        if (abs(normalizeAngle(theta - snappedAxis)) < Math.toRadians(16.0)) {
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
        val isSquare = abs(w - h) / maxOf(w, h, 1f) < 0.18f
        if (isSquare) {
            val side = (w + h) * 0.5f
            val mx = (minLx + maxLx) * 0.5f; val my = (minLy + maxLy) * 0.5f
            minLx = mx - side * 0.5f; maxLx = mx + side * 0.5f
            minLy = my - side * 0.5f; maxLy = my + side * 0.5f
        }
        val rc = cos(theta).toFloat(); val rs = sin(theta).toFloat()
        fun toWorld(lx: Float, ly: Float) = Point(rcx + lx * rc - ly * rs, rcy + lx * rs + ly * rc, avgP)
        return (if (isSquare) ShapeKind.SQUARE else ShapeKind.RECTANGLE) to listOf(
            toWorld(minLx, minLy),
            toWorld(maxLx, minLy),
            toWorld(maxLx, maxLy),
            toWorld(minLx, maxLy)
        )
    }

    private fun snapRegularOrCleanPoly(poly: List<Point>, avgP: Float): List<Point> {
        val n = poly.size
        val vCx = poly.map { it.x }.average().toFloat()
        val vCy = poly.map { it.y }.average().toFloat()
        val radii = poly.map { hypot(it.x - vCx, it.y - vCy) }
        val meanR = radii.average().toFloat().coerceAtLeast(1f)
        val maxRelDev = radii.maxOf { abs(it - meanR) / meanR }

        if (maxRelDev < 0.38f && isConvex(poly)) {
            val firstAngle = atan2((poly[0].y - vCy).toDouble(), (poly[0].x - vCx).toDouble())
            val topTarget = -PI / 2.0
            val angles = poly.map { atan2((it.y - vCy).toDouble(), (it.x - vCx).toDouble()) }
            val closestTop = angles.minByOrNull { abs(normalizeAngle(it - topTarget)) } ?: firstAngle
            val startAngle = if (abs(normalizeAngle(closestTop - topTarget)) < 0.26) topTarget else firstAngle
            return (0 until n).map { i ->
                val a = startAngle + i * (2.0 * PI / n)
                Point(vCx + (meanR * cos(a)).toFloat(), vCy + (meanR * sin(a)).toFloat(), avgP)
            }
        }
        return poly.map { it.copy(pressure = avgP) }
    }

    /**
     * Densely subdivides every straight edge of a closed polygon and doubles each
     * vertex so Bezier-smoothed stroke renderers draw crisp straight edges and sharp corners.
     */
    private fun subdivideClosedPolygon(vertices: List<Point>, avgP: Float): List<Point> {
        if (vertices.size < 2) return vertices
        val out = ArrayList<Point>(vertices.size * 12)
        for (i in vertices.indices) {
            val a = vertices[i]
            val b = vertices[(i + 1) % vertices.size]
            val seg = subdivideLine(a, b, avgP)
            if (out.isEmpty()) {
                out.addAll(seg)
            } else {
                // Anchor the corner explicitly so quadratic midpoint smoothing stays razor-sharp
                out.add(a.copy(pressure = avgP))
                out.addAll(seg.drop(1))
            }
        }
        out.add(vertices.first().copy(pressure = avgP))
        return out
    }

    private fun subdivideLine(a: Point, b: Point, avgP: Float): List<Point> {
        val len = hypot(b.x - a.x, b.y - a.y)
        val steps = ceil(len / 8f).toInt().coerceIn(6, 64)
        val out = ArrayList<Point>(steps + 3)
        out.add(Point(a.x, a.y, avgP))
        // Tight anchor point near start & end keeps corners sharp under midpoint Bezier rendering
        if (len > 2f) {
            val eps = (0.8f / len).coerceAtMost(0.04f)
            out.add(Point(a.x + (b.x - a.x) * eps, a.y + (b.y - a.y) * eps, avgP))
        }
        for (k in 1 until steps) {
            val t = k.toFloat() / steps
            out.add(Point(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, avgP))
        }
        if (len > 2f) {
            val eps = 1f - (0.8f / len).coerceAtMost(0.04f)
            out.add(Point(a.x + (b.x - a.x) * eps, a.y + (b.y - a.y) * eps, avgP))
        }
        out.add(Point(b.x, b.y, avgP))
        return out
    }

    private fun extractClosedPolygon(
        pts: List<Point>,
        cx: Float,
        cy: Float,
        span: Float,
        epsFactor: Float = 0.055f,
        minEdgeFactor: Float = 0.14f,
        minTurnDeg: Float = 26f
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

    private fun countSharpCorners(pts: List<Point>, minTurnDeg: Float): Int {
        val n = pts.size
        val step = (n / 20).coerceAtLeast(4)
        val candidates = mutableListOf<Pair<Int, Float>>()
        for (i in 0 until n) {
            val prev = pts[(i - step + n) % n]
            val cur = pts[i]
            val next = pts[(i + step) % n]
            val turn = turningAngleDeg(prev, cur, next)
            if (turn >= minTurnDeg) candidates.add(i to turn)
        }
        val minSep = n / 9
        val chosen = mutableListOf<Int>()
        for ((idx, _) in candidates.sortedByDescending { it.second }) {
            val tooClose = chosen.any { c ->
                val d = abs(c - idx)
                minOf(d, n - d) < minSep
            }
            if (!tooClose) chosen.add(idx)
        }
        return chosen.size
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
