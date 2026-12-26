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

    /**
     * Precomputed flat primitive AABB + squared radius table for a list of masks:
     * 5 floats per mask: `[minX, minY, maxX, maxY, rSq]`. Zero object allocations in inner loops!
     */
    private fun buildMaskAabbTable(masks: List<EraserMask>): FloatArray {
        val table = FloatArray(masks.size * 5)
        for (idx in masks.indices) {
            val m = masks[idx]
            val r = m.width * 0.50f
            var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
            val pts = m.points
            for (k in pts.indices) {
                val p = pts[k]
                if (p.x < minX) minX = p.x
                if (p.y < minY) minY = p.y
                if (p.x > maxX) maxX = p.x
                if (p.y > maxY) maxY = p.y
            }
            val base = idx * 5
            table[base] = minX - r
            table[base + 1] = minY - r
            table[base + 2] = maxX + r
            table[base + 3] = maxY + r
            table[base + 4] = r * r
        }
        return table
    }

    private fun isPointCoveredByMasks(px: Float, py: Float, masks: List<EraserMask>, table: FloatArray): Boolean {
        for (idx in masks.indices) {
            val base = idx * 5
            if (px < table[base] || px > table[base + 2] || py < table[base + 1] || py > table[base + 3]) continue
            if (isWithinPolylineSqXY(px, py, masks[idx].points, table[base + 4])) return true
        }
        return false
    }

    /** True if precision [mask] visually touches [stroke]. */
    fun doesMaskIntersectStroke(stroke: Stroke, mask: EraserMask): Boolean {
        if (stroke.points.isEmpty() || mask.points.isEmpty()) return false
        var mMinX = Float.MAX_VALUE; var mMinY = Float.MAX_VALUE
        var mMaxX = -Float.MAX_VALUE; var mMaxY = -Float.MAX_VALUE
        for (p in mask.points) {
            if (p.x < mMinX) mMinX = p.x; if (p.y < mMinY) mMinY = p.y
            if (p.x > mMaxX) mMaxX = p.x; if (p.y > mMaxY) mMaxY = p.y
        }
        return doesMaskIntersectStrokeFast(stroke, mask, mMinX, mMinY, mMaxX, mMaxY)
    }

    private fun doesMaskIntersectStrokeFast(
        stroke: Stroke,
        mask: EraserMask,
        mMinX: Float,
        mMinY: Float,
        mMaxX: Float,
        mMaxY: Float
    ): Boolean {
        val sPts = stroke.points
        val mPts = mask.points
        if (sPts.isEmpty() || mPts.isEmpty()) return false
        val reach = (stroke.width + mask.width) * 0.5f + 2f

        var sMinX = Float.MAX_VALUE; var sMinY = Float.MAX_VALUE
        var sMaxX = -Float.MAX_VALUE; var sMaxY = -Float.MAX_VALUE
        for (i in sPts.indices) {
            val p = sPts[i]
            if (p.x < sMinX) sMinX = p.x; if (p.y < sMinY) sMinY = p.y
            if (p.x > sMaxX) sMaxX = p.x; if (p.y > sMaxY) sMaxY = p.y
        }
        if (sMaxX + reach < mMinX || mMaxX + reach < sMinX || sMaxY + reach < mMinY || mMaxY + reach < sMinY) {
            return false
        }

        if (stroke.isRectTape && sPts.size >= 3 && mPts.any { LassoSelector.containsPoint(it, sPts) }) return true

        val reachSq = reach * reach
        val mMinXR = mMinX - reach; val mMaxXR = mMaxX + reach
        val mMinYR = mMinY - reach; val mMaxYR = mMaxY + reach
        for (i in sPts.indices) {
            val p = sPts[i]
            if (p.x < mMinXR || p.x > mMaxXR || p.y < mMinYR || p.y > mMaxYR) continue
            if (isWithinPolylineSqXY(p.x, p.y, mPts, reachSq)) return true
        }
        val sMinXR = sMinX - reach; val sMaxXR = sMaxX + reach
        val sMinYR = sMinY - reach; val sMaxYR = sMaxY + reach
        for (i in mPts.indices) {
            val p = mPts[i]
            if (p.x < sMinXR || p.x > sMaxXR || p.y < sMinYR || p.y > sMaxYR) continue
            if (isWithinPolylineSqXY(p.x, p.y, sPts, reachSq)) return true
        }

        // Catch long straight segments crossing without close endpoints (with segment AABB reject)
        val segCount = if (stroke.isRectTape && sPts.size >= 4) sPts.size else sPts.lastIndex
        for (i in 0 until segCount) {
            val a = sPts[i]; val b = sPts[(i + 1) % sPts.size]
            val segMinX = minOf(a.x, b.x); val segMaxX = maxOf(a.x, b.x)
            val segMinY = minOf(a.y, b.y); val segMaxY = maxOf(a.y, b.y)
            if (segMaxX < mMinX || segMinX > mMaxX || segMaxY < mMinY || segMinY > mMaxY) continue
            for (j in 0 until mPts.lastIndex) {
                val c = mPts[j]; val d = mPts[j + 1]
                if (maxOf(c.x, d.x) < segMinX || minOf(c.x, d.x) > segMaxX ||
                    maxOf(c.y, d.y) < segMinY || minOf(c.y, d.y) > segMaxY
                ) continue
                if (segmentsIntersect(a, b, c, d)) return true
            }
        }
        return false
    }

    /**
     * Returns true ONLY when [stroke]'s accumulated [Stroke.masks] genuinely cover
     * virtually all visible ink of [stroke] (strict visual eraser radius, dense
     * center + edge sampling), preventing premature deletion when a visible chunk
     * still remains. Uses flat mask AABBs and squared distance with early-exit.
     */
    fun isStrokeFullyErased(stroke: Stroke): Boolean {
        val pts = stroke.points
        if (pts.isEmpty()) return true
        val masks = stroke.masks
        if (masks.isEmpty()) return false
        val table = buildMaskAabbTable(masks)

        // Filled rectangle study tape: sample a dense 10x10 interior grid (early exit once >1 uncovered!)
        if (stroke.isRectTape && pts.size >= 4) {
            val tl = pts[0]; val tr = pts[1]; val bl = pts[3]
            val ux = tr.x - tl.x; val uy = tr.y - tl.y
            val vx = bl.x - tl.x; val vy = bl.y - tl.y
            var uncovered = 0
            for (iu in 0..9) {
                val u = 0.05f + (iu / 9f) * 0.90f
                for (iv in 0..9) {
                    val v = 0.05f + (iv / 9f) * 0.90f
                    if (!isPointCoveredByMasks(tl.x + ux * u + vx * v, tl.y + uy * u + vy * v, masks, table)) {
                        uncovered++
                        if (uncovered > 1) return false // 98/100 < 0.99
                    }
                }
            }
            return uncovered <= 1
        }

        val halfW = stroke.width * 0.44f
        if (pts.size == 1) {
            val c = pts[0]
            if (!isPointCoveredByMasks(c.x, c.y, masks, table)) return false
            if (halfW >= 3f) {
                return isPointCoveredByMasks(c.x + halfW, c.y, masks, table) &&
                    isPointCoveredByMasks(c.x - halfW, c.y, masks, table) &&
                    isPointCoveredByMasks(c.x, c.y + halfW, masks, table) &&
                    isPointCoveredByMasks(c.x, c.y - halfW, masks, table)
            }
            return true
        }

        // Fast 3-point anchor check: if both endpoints and midpoint are uncovered, cannot possibly be 99.5% erased
        val step = maxOf(4f, minOf(stroke.width * 0.35f, 10f))
        var estCenterTotal = 0
        for (i in 0 until pts.lastIndex) {
            val dx = pts[i + 1].x - pts[i].x
            val dy = pts[i + 1].y - pts[i].y
            estCenterTotal += ceil(hypot(dx, dy) / step).toInt().coerceAtLeast(1) + 1
        }
        val maxUncoveredCenter = kotlin.math.floor(estCenterTotal * 0.005f).toInt()
        val probesPerCenter = if (halfW >= 3f) 3 else 1
        val maxUncoveredTotal = kotlin.math.floor(estCenterTotal * probesPerCenter * 0.015f).toInt()

        var centerTotal = 0; var centerUncovered = 0
        var totalProbes = 0; var totalUncovered = 0
        for (i in 0 until pts.lastIndex) {
            val a = pts[i]
            val b = pts[i + 1]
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
                if (!isPointCoveredByMasks(cx, cy, masks, table)) {
                    centerUncovered++; totalUncovered++
                    if (centerUncovered > maxUncoveredCenter || totalUncovered > maxUncoveredTotal) return false
                }
                if (halfW >= 3f) {
                    totalProbes += 2
                    if (!isPointCoveredByMasks(cx + nx * halfW, cy + ny * halfW, masks, table)) {
                        totalUncovered++
                        if (totalUncovered > maxUncoveredTotal) return false
                    }
                    if (!isPointCoveredByMasks(cx - nx * halfW, cy - ny * halfW, masks, table)) {
                        totalUncovered++
                        if (totalUncovered > maxUncoveredTotal) return false
                    }
                }
            }
        }
        if (totalProbes == 0) return true
        val centerRatio = (centerTotal - centerUncovered).toFloat() / centerTotal.coerceAtLeast(1)
        val totalRatio = (totalProbes - totalUncovered).toFloat() / totalProbes
        return centerRatio >= 0.995f && totalRatio >= 0.985f
    }

    /** True if precision [mask] intersects a [PageItemKind.SHAPE] object (including fast swipes across it). */
    fun doesMaskIntersectShape(obj: PageObject, mask: EraserMask): Boolean {
        if (obj.kind != PageItemKind.SHAPE || mask.points.isEmpty()) return false
        val radius = mask.width * 0.5f + obj.strokeWidth * 0.5f + 2f
        val cx = obj.x + obj.width * 0.5f
        val cy = obj.y + obj.height * 0.5f
        val l = obj.x - radius; val t = obj.y - radius
        val r = obj.x + obj.width + radius; val b = obj.y + obj.height + radius
        val rot = obj.rotation
        val hasRot = kotlin.math.abs(rot) > 0.05f
        fun toLocal(p: Point): Point = if (hasRot) LassoSelector.rotatePoint(p, cx, cy, -rot) else p
        fun segIntersectsBox(ax: Float, ay: Float, bx: Float, by: Float): Boolean {
            if ((ax in l..r && ay in t..b) || (bx in l..r && by in t..b)) return true
            if (maxOf(ax, bx) < l || minOf(ax, bx) > r || maxOf(ay, by) < t || minOf(ay, by) > b) return false
            val pa = Point(ax, ay); val pb = Point(bx, by)
            val tl = Point(l, t); val tr = Point(r, t); val br = Point(r, b); val bl = Point(l, b)
            return segmentsIntersect(pa, pb, tl, tr) ||
                segmentsIntersect(pa, pb, tr, br) ||
                segmentsIntersect(pa, pb, br, bl) ||
                segmentsIntersect(pa, pb, bl, tl)
        }
        val mPts = mask.points
        if (mPts.size == 1) {
            val lp = toLocal(mPts[0])
            return lp.x in l..r && lp.y in t..b
        }
        var prev = toLocal(mPts[0])
        if (prev.x in l..r && prev.y in t..b) return true
        for (i in 1 until mPts.size) {
            val cur = toLocal(mPts[i])
            if (segIntersectsBox(prev.x, prev.y, cur.x, cur.y)) return true
            prev = cur
        }
        return false
    }

    /** True ONLY when [obj]'s accumulated masks cover virtually the entire visible shape geometry. */
    fun isShapeFullyErased(obj: PageObject): Boolean {
        val masks = obj.masks
        if (obj.kind != PageItemKind.SHAPE || masks.isEmpty()) return false
        val table = buildMaskAabbTable(masks)

        val cx = obj.x + obj.width * 0.5f
        val cy = obj.y + obj.height * 0.5f
        val rx = obj.width * 0.5f
        val ry = obj.height * 0.5f
        val rot = obj.rotation
        val hasRot = kotlin.math.abs(rot) > 0.05f
        fun probeCovered(lx: Float, ly: Float): Boolean {
            return if (hasRot) {
                val p = LassoSelector.rotatePoint(Point(lx, ly), cx, cy, rot)
                isPointCoveredByMasks(p.x, p.y, masks, table)
            } else {
                isPointCoveredByMasks(lx, ly, masks, table)
            }
        }

        val shapeType = (obj.shapeType ?: "rectangle").lowercase()
        val hasFill = ((obj.fillColor ushr 24) > 0) || ((obj.gradientEndColor ushr 24) > 0)
        val outlinePoly: List<Point>? = when (shapeType) {
            "triangle" -> listOf(Point(cx, obj.y), Point(obj.x + obj.width, obj.y + obj.height), Point(obj.x, obj.y + obj.height))
            "diamond" -> listOf(Point(cx, obj.y), Point(obj.x + obj.width, cy), Point(cx, obj.y + obj.height), Point(obj.x, cy))
            "pentagon", "hexagon" -> {
                val sides = if (shapeType == "pentagon") 5 else 6
                (0 until sides).map { i ->
                    val a = -kotlin.math.PI / 2.0 + i * (2.0 * kotlin.math.PI / sides)
                    Point(cx + (rx * kotlin.math.cos(a)).toFloat(), cy + (ry * kotlin.math.sin(a)).toFloat())
                }
            }
            "star" -> (0 until 10).map { i ->
                val a = -kotlin.math.PI / 2.0 + i * (kotlin.math.PI / 5.0)
                val f = if (i % 2 == 0) 1f else 0.40f
                Point(cx + (rx * f * kotlin.math.cos(a)).toFloat(), cy + (ry * f * kotlin.math.sin(a)).toFloat())
            }
            "arrow" -> {
                val st = cy - ry * 0.35f; val sb = cy + ry * 0.35f; val hx = obj.x + obj.width * 0.62f
                listOf(
                    Point(obj.x, st), Point(hx, st), Point(hx, obj.y),
                    Point(obj.x + obj.width, cy), Point(hx, obj.y + obj.height),
                    Point(hx, sb), Point(obj.x, sb)
                )
            }
            else -> null
        }

        if (hasFill) {
            var total = 0
            var uncovered = 0
            val radC = minOf(rx, ry).coerceAtLeast(1f)
            val rxSafe = rx.coerceAtLeast(1f)
            val rySafe = ry.coerceAtLeast(1f)
            for (iu in 0..9) {
                val u = 0.05f + (iu / 9f) * 0.90f
                val lx = obj.x + obj.width * u
                for (iv in 0..9) {
                    val v = 0.05f + (iv / 9f) * 0.90f
                    val ly = obj.y + obj.height * v
                    val inside = when {
                        shapeType == "circle" -> {
                            val dx = lx - cx; val dy = ly - cy
                            dx * dx + dy * dy <= radC * radC
                        }
                        shapeType == "ellipse" -> {
                            val dx = (lx - cx) / rxSafe; val dy = (ly - cy) / rySafe
                            dx * dx + dy * dy <= 1f
                        }
                        outlinePoly != null -> LassoSelector.containsPoint(Point(lx, ly), outlinePoly)
                        else -> true
                    }
                    if (!inside) continue
                    total++
                    if (!probeCovered(lx, ly)) {
                        uncovered++
                        if (uncovered > 1) return false
                    }
                }
            }
            return total == 0 || uncovered <= 1
        } else {
            // Unfilled shape: probe actual perimeter densely
            when {
                shapeType == "circle" || shapeType == "ellipse" -> {
                    val radX = if (shapeType == "circle") minOf(rx, ry) else rx
                    val radY = if (shapeType == "circle") minOf(rx, ry) else ry
                    val samples = 48
                    for (k in 0 until samples) {
                        val a = (k.toDouble() / samples) * 2.0 * kotlin.math.PI
                        val lx = cx + (radX * kotlin.math.cos(a)).toFloat()
                        val ly = cy + (radY * kotlin.math.sin(a)).toFloat()
                        if (!probeCovered(lx, ly)) return false
                    }
                    return true
                }
                outlinePoly != null -> {
                    val edgeSteps = 8
                    for (i in outlinePoly.indices) {
                        val a = outlinePoly[i]
                        val b = outlinePoly[(i + 1) % outlinePoly.size]
                        for (k in 0..edgeSteps) {
                            val t = k.toFloat() / edgeSteps
                            if (!probeCovered(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)) return false
                        }
                    }
                    return true
                }
                else -> {
                    val perimSteps = 12
                    for (k in 0..perimSteps) {
                        val t = k.toFloat() / perimSteps
                        val px = obj.x + obj.width * t
                        val py = obj.y + obj.height * t
                        if (!probeCovered(px, obj.y)) return false
                        if (!probeCovered(px, obj.y + obj.height)) return false
                        if (!probeCovered(obj.x, py)) return false
                        if (!probeCovered(obj.x + obj.width, py)) return false
                    }
                    return true
                }
            }
        }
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
        var mMinX = Float.MAX_VALUE; var mMinY = Float.MAX_VALUE
        var mMaxX = -Float.MAX_VALUE; var mMaxY = -Float.MAX_VALUE
        for (p in maskPoints) {
            if (p.x < mMinX) mMinX = p.x; if (p.y < mMinY) mMinY = p.y
            if (p.x > mMaxX) mMaxX = p.x; if (p.y > mMaxY) mMaxY = p.y
        }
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
            if (targetMatches && doesMaskIntersectStrokeFast(s, mask, mMinX, mMinY, mMaxX, mMaxY)) {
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

    /** Squared perpendicular distance from [px, py] to the segment [a]-[b] (avoids sqrt in hot loops). */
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

    private fun isWithinPolylineSq(p: Point, poly: List<Point>, threshSq: Float): Boolean =
        isWithinPolylineSqXY(p.x, p.y, poly, threshSq)

    private fun isWithinPolylineSqXY(px: Float, py: Float, poly: List<Point>, threshSq: Float): Boolean {
        val n = poly.size
        if (n == 0) return false
        if (n == 1) {
            val ox = px - poly[0].x; val oy = py - poly[0].y
            return ox * ox + oy * oy <= threshSq
        }
        var i = 0
        while (i < n - 1) {
            if (distanceSqToSegment(px, py, poly[i], poly[i + 1]) <= threshSq) return true
            i++
        }
        return false
    }

    /** Returns true if [p] falls inside any precision [EraserMask] in [masks]. */
    fun isPointInMasks(p: Point, masks: List<EraserMask>): Boolean {
        if (masks.isEmpty()) return false
        val table = buildMaskAabbTable(masks)
        return isPointCoveredByMasks(p.x, p.y, masks, table)
    }

    /**
     * Strokes erased by dragging [path]. Accounts for each stroke's actual rendered
     * half-width so wide strokes (highlighters, thick pens, study tapes) erase as soon
     * as the eraser touches their outer visible edge rather than requiring the user to
     * reach the stroke's centerline. Also ignores invisible partially-erased tails and
     * uses fast AABB pre-filtering + squared-distance early-exit for 120Hz–240Hz erasing.
     */
    fun findStrokesToErase(
        strokes: List<Stroke>,
        path: List<Point>,
        threshold: Float = DEFAULT_THRESHOLD
    ): List<Stroke> {
        if (strokes.isEmpty() || path.isEmpty()) return emptyList()

        var rawPMinX = Float.MAX_VALUE; var rawPMinY = Float.MAX_VALUE
        var rawPMaxX = -Float.MAX_VALUE; var rawPMaxY = -Float.MAX_VALUE
        for (i in path.indices) {
            val p = path[i]
            if (p.x < rawPMinX) rawPMinX = p.x
            if (p.y < rawPMinY) rawPMinY = p.y
            if (p.x > rawPMaxX) rawPMaxX = p.x
            if (p.y > rawPMaxY) rawPMaxY = p.y
        }

        fun runHitByPath(run: List<Point>, reachSq: Float): Boolean {
            if (run.isEmpty()) return false
            for (k in run.indices) {
                if (isWithinPolylineSq(run[k], path, reachSq)) return true
            }
            for (k in path.indices) {
                if (isWithinPolylineSq(path[k], run, reachSq)) return true
            }
            if (run.size >= 2 && path.size >= 2) {
                for (i in 0 until path.size - 1) {
                    val pa = path[i]; val pb = path[i + 1]
                    val eMinX = minOf(pa.x, pb.x); val eMaxX = maxOf(pa.x, pb.x)
                    val eMinY = minOf(pa.y, pb.y); val eMaxY = maxOf(pa.y, pb.y)
                    for (j in 0 until run.size - 1) {
                        val sa = run[j]; val sb = run[j + 1]
                        if (maxOf(sa.x, sb.x) < eMinX || minOf(sa.x, sb.x) > eMaxX ||
                            maxOf(sa.y, sb.y) < eMinY || minOf(sa.y, sb.y) > eMaxY) continue
                        if (segmentsIntersect(pa, pb, sa, sb)) return true
                    }
                }
            }
            return false
        }

        val out = ArrayList<Stroke>()
        for (sIdx in strokes.indices) {
            val stroke = strokes[sIdx]
            val pts = stroke.points
            if (pts.isEmpty()) continue

            val strokeHalfW = when {
                stroke.tool == Tool.TAPE -> maxOf(stroke.width, 22f) * 0.50f
                stroke.style == StrokeStyle.DOUBLE -> stroke.width * 0.90f
                else -> stroke.width * 0.50f
            }
            val effectiveReach = threshold + strokeHalfW
            val reachSq = effectiveReach * effectiveReach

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
            if (sMaxX < rawPMinX - effectiveReach || sMinX > rawPMaxX + effectiveReach ||
                sMaxY < rawPMinY - effectiveReach || sMinY > rawPMaxY + effectiveReach) continue

            // Rectangle study tape: erase if any eraser point falls inside a visible region of the rectangle
            if (stroke.isRectTape && pts.size >= 3) {
                val insideVisible = if (stroke.masks.isEmpty()) {
                    path.any { LassoSelector.containsPoint(it, pts) }
                } else {
                    val table = buildMaskAabbTable(stroke.masks)
                    path.any { LassoSelector.containsPoint(it, pts) && !isPointCoveredByMasks(it.x, it.y, stroke.masks, table) }
                }
                if (insideVisible) {
                    out.add(stroke)
                    continue
                }
            }

            val hit = if (stroke.masks.isEmpty()) {
                val effectivePts = if (stroke.isRectTape && pts.size >= 4) pts + pts.first() else pts
                runHitByPath(effectivePts, reachSq)
            } else {
                val runs = LassoSelector.visibleStrokeRuns(stroke)
                runs.any { runHitByPath(it, reachSq) }
            }
            if (hit) out.add(stroke)
        }
        return out
    }

    /** Default eraser reach in page units. */
    const val DEFAULT_THRESHOLD = 24f
}
