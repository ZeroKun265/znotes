package com.zerokun265.znotes.core

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Freehand/box lasso selection geometry (low-threshold edge/overlap hit test)
 * and bulk stroke/object transforms (translate, resize/stretch, rotate) that
 * preserve attached per-stroke [EraserMask] cutouts.
 */
object LassoSelector {

    fun containsPoint(p: Point, polygon: List<Point>): Boolean {
        if (polygon.size < 3) return false
        var inside = false
        var j = polygon.lastIndex
        for (i in polygon.indices) {
            val pi = polygon[i]
            val pj = polygon[j]
            val intersects = ((pi.y > p.y) != (pj.y > p.y)) &&
                (p.x < (pj.x - pi.x) * (p.y - pi.y) / ((pj.y - pi.y).takeIf { it != 0f } ?: 1e-6f) + pi.x)
            if (intersects) inside = !inside
            j = i
        }
        return inside
    }

    fun rotatePoint(p: Point, cx: Float, cy: Float, angleDeg: Float): Point {
        if (angleDeg == 0f) return p
        val rad = Math.toRadians(angleDeg.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        val dx = p.x - cx
        val dy = p.y - cy
        return Point(cx + dx * c - dy * s, cy + dx * s + dy * c, p.pressure)
    }

    /** Returns the 4 world-space corners of [o], respecting its [PageObject.rotation]. */
    fun objectCorners(o: PageObject): List<Point> {
        val ew = o.effectiveWidth()
        val eh = o.effectiveHeight()
        val cx = o.x + ew * 0.5f
        val cy = o.y + eh * 0.5f
        val raw = listOf(
            Point(o.x, o.y),
            Point(o.x + ew, o.y),
            Point(o.x + ew, o.y + eh),
            Point(o.x, o.y + eh)
        )
        return if (o.rotation == 0f) raw else raw.map { rotatePoint(it, cx, cy, o.rotation) }
    }

    private data class Bounds(val minX: Float, val minY: Float, val maxX: Float, val maxY: Float)

    private fun pointsBounds(pts: List<Point>, pad: Float = 0f): Bounds? {
        if (pts.isEmpty()) return null
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (p in pts) {
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
        }
        return Bounds(minX - pad, minY - pad, maxX + pad, maxY + pad)
    }

    private fun boundsOverlap(a: Bounds, b: Bounds): Boolean =
        a.maxX >= b.minX && a.minX <= b.maxX && a.maxY >= b.minY && a.minY <= b.maxY

    /** Thins dense 120Hz raw stylus lasso vertices (~300 pts -> ~30-50 pts) with zero visible loss. */
    private fun simplifyPolygon(polygon: List<Point>, minSpacing: Float = 4f): List<Point> {
        if (polygon.size <= 16) return polygon
        val minSq = minSpacing * minSpacing
        val out = ArrayList<Point>(polygon.size / 3 + 2)
        var last = polygon[0]
        out.add(last)
        for (i in 1 until polygon.size) {
            val p = polygon[i]
            val dx = p.x - last.x
            val dy = p.y - last.y
            if (dx * dx + dy * dy >= minSq) {
                out.add(p)
                last = p
            }
        }
        return if (out.size >= 3) out else polygon
    }

    /** Returns `true` if [p] is hidden underneath any precision [EraserMask] in [masks]. */
    fun isPointMasked(p: Point, masks: List<EraserMask>): Boolean {
        if (masks.isEmpty()) return false
        for (m in masks) {
            if (m.points.isEmpty()) continue
            val r = m.width * 0.50f
            if (Eraser.distanceToPolyline(p, m.points) <= r) return true
        }
        return false
    }

    private fun isPointMaskedFast(p: Point, masks: List<EraserMask>, maskBounds: List<Bounds?>): Boolean {
        for (i in masks.indices) {
            val mb = maskBounds[i] ?: continue
            if (p.x < mb.minX || p.x > mb.maxX || p.y < mb.minY || p.y > mb.maxY) continue
            val m = masks[i]
            if (Eraser.distanceToPolyline(p, m.points) <= m.width * 0.50f) return true
        }
        return false
    }

    /**
     * Extracts the visible (non-masked) sample runs of [stroke] so lasso selection
     * and selection bounds only react to visible ink—never invisible erased tails!
     */
    fun visibleStrokeRuns(stroke: Stroke): List<List<Point>> {
        if (stroke.points.isEmpty()) return emptyList()
        if (stroke.masks.isEmpty()) return listOf(stroke.points)

        val maskBounds = stroke.masks.map { m -> pointsBounds(m.points, m.width * 0.50f) }
        val sampled = ArrayList<Point>(stroke.points.size * 2)
        if (stroke.points.size == 1) {
            sampled.add(stroke.points[0])
        } else {
            val maxStep = 12f
            for (i in 0 until stroke.points.lastIndex) {
                val a = stroke.points[i]
                val b = stroke.points[i + 1]
                val dx = b.x - a.x
                val dy = b.y - a.y
                val distSq = dx * dx + dy * dy
                if (distSq <= maxStep * maxStep) {
                    sampled.add(a)
                } else {
                    val dist = sqrt(distSq.toDouble()).toFloat()
                    val steps = (dist / maxStep).toInt().coerceAtLeast(1)
                    for (k in 0 until steps) {
                        val t = k.toFloat() / steps
                        sampled.add(Point(a.x + dx * t, a.y + dy * t, a.pressure + (b.pressure - a.pressure) * t))
                    }
                }
            }
            sampled.add(stroke.points.last())
        }

        val runs = mutableListOf<List<Point>>()
        var cur = mutableListOf<Point>()
        for (p in sampled) {
            if (!isPointMaskedFast(p, stroke.masks, maskBounds)) {
                cur.add(p)
            } else if (cur.isNotEmpty()) {
                runs.add(cur)
                cur = mutableListOf()
            }
        }
        if (cur.isNotEmpty()) runs.add(cur)
        return runs
    }

    /**
     * Precise, mask-aware stroke selection with fast AABB rejection + polygon thinning:
     * selects a stroke on [activeLayerId] ONLY when its **visible** (unmasked) ink lies
     * inside [polygon], crosses a polygon edge, or (for wide brushes like highlighters/tapes)
     * is touched within its real visual half-width.
     */
    fun selectStrokes(strokes: List<Stroke>, polygon: List<Point>, activeLayerId: String? = null): List<Stroke> {
        if (polygon.size < 3 || strokes.isEmpty()) return emptyList()
        val poly = simplifyPolygon(polygon, minSpacing = 4f)
        val polyBounds = pointsBounds(poly) ?: return emptyList()

        return strokes.filter { s ->
            if (activeLayerId != null && s.layerId != activeLayerId) return@filter false
            if (s.points.isEmpty()) return@filter false

            val visualHalfW = if (s.tool == Tool.TAPE) maxOf(s.width, 22f) * 0.50f else s.width * 0.50f
            val hitPad = if (visualHalfW >= 5f) visualHalfW else 0f
            // Fast O(N) AABB rejection: skips ~98% of strokes on the page immediately!
            val sBounds = pointsBounds(s.points, hitPad) ?: return@filter false
            if (!boundsOverlap(sBounds, polyBounds)) return@filter false

            // Rectangle study tape stores its 4 corners: check visible corners/edges/interior
            if (s.isRectTape && s.points.size >= 4) {
                val quad = s.points.take(4)
                val maskBounds = s.masks.map { m -> pointsBounds(m.points, m.width * 0.50f) }
                val visibleCorners = quad.filterNot { isPointMaskedFast(it, s.masks, maskBounds) }
                if (visibleCorners.any { containsPoint(it, poly) }) return@filter true
                if (poly.any { !isPointMaskedFast(it, s.masks, maskBounds) && containsPoint(it, quad) }) return@filter true
                for (i in quad.indices) {
                    val a = quad[i]; val b = quad[(i + 1) % quad.size]
                    val mid = Point((a.x + b.x) * 0.5f, (a.y + b.y) * 0.5f)
                    if (isPointMaskedFast(mid, s.masks, maskBounds) &&
                        isPointMaskedFast(a, s.masks, maskBounds) &&
                        isPointMaskedFast(b, s.masks, maskBounds)
                    ) continue
                    for (j in poly.indices) {
                        val c = poly[j]; val d = poly[(j + 1) % poly.size]
                        if (Eraser.segmentsIntersect(a, b, c, d)) return@filter true
                    }
                }
                return@filter false
            }

            val runs = visibleStrokeRuns(s)
            if (runs.isEmpty()) return@filter false

            for (run in runs) {
                val rBounds = pointsBounds(run, hitPad) ?: continue
                if (!boundsOverlap(rBounds, polyBounds)) continue

                for (p in run) {
                    if (p.x >= polyBounds.minX && p.x <= polyBounds.maxX &&
                        p.y >= polyBounds.minY && p.y <= polyBounds.maxY &&
                        containsPoint(p, poly)
                    ) return@filter true
                }
                if (visualHalfW >= 5f) {
                    for (pv in poly) {
                        if (pv.x >= rBounds.minX && pv.x <= rBounds.maxX &&
                            pv.y >= rBounds.minY && pv.y <= rBounds.maxY &&
                            Eraser.distanceToPolyline(pv, run) <= visualHalfW
                        ) return@filter true
                    }
                }
                for (i in 0 until run.lastIndex) {
                    val a = run[i]; val b = run[i + 1]
                    val segMinX = minOf(a.x, b.x); val segMaxX = maxOf(a.x, b.x)
                    val segMinY = minOf(a.y, b.y); val segMaxY = maxOf(a.y, b.y)
                    if (segMaxX < polyBounds.minX || segMinX > polyBounds.maxX ||
                        segMaxY < polyBounds.minY || segMinY > polyBounds.maxY
                    ) continue
                    for (j in poly.indices) {
                        val c = poly[j]
                        val d = poly[(j + 1) % poly.size]
                        if (maxOf(c.x, d.x) < segMinX || minOf(c.x, d.x) > segMaxX ||
                            maxOf(c.y, d.y) < segMinY || minOf(c.y, d.y) > segMaxY
                        ) continue
                        if (Eraser.segmentsIntersect(a, b, c, d)) return@filter true
                    }
                }
            }
            false
        }
    }

    /**
     * Low-threshold, mask-aware object selection with fast AABB rejection: selects any
     * object whose rotated bounding quad overlaps or touches [polygon] (for partially-erased
     * shapes, ignores points that fall strictly inside erased masks).
     */
    fun selectObjects(objects: List<PageObject>, polygon: List<Point>, activeLayerId: String? = null): List<PageObject> {
        if (polygon.size < 3 || objects.isEmpty()) return emptyList()
        val poly = simplifyPolygon(polygon, minSpacing = 4f)
        val polyBounds = pointsBounds(poly) ?: return emptyList()

        return objects.filter { o ->
            if (activeLayerId != null && o.layerId != activeLayerId) return@filter false
            val quad = objectCorners(o)
            val oBounds = pointsBounds(quad) ?: return@filter false
            if (!boundsOverlap(oBounds, polyBounds)) return@filter false

            val center = Point(o.x + o.effectiveWidth() * 0.5f, o.y + o.effectiveHeight() * 0.5f)
            if (o.masks.isEmpty()) {
                if (containsPoint(center, poly)) return@filter true
                if (quad.any { containsPoint(it, poly) }) return@filter true
                if (poly.any { containsPoint(it, quad) }) return@filter true
                for (i in quad.indices) {
                    val a = quad[i]; val b = quad[(i + 1) % quad.size]
                    for (j in poly.indices) {
                        val c = poly[j]; val d = poly[(j + 1) % poly.size]
                        if (Eraser.segmentsIntersect(a, b, c, d)) return@filter true
                    }
                }
                false
            } else {
                val maskBounds = o.masks.map { m -> pointsBounds(m.points, m.width * 0.50f) }
                if (!isPointMaskedFast(center, o.masks, maskBounds) && containsPoint(center, poly)) return@filter true
                if (quad.any { !isPointMaskedFast(it, o.masks, maskBounds) && containsPoint(it, poly) }) return@filter true
                if (poly.any { !isPointMaskedFast(it, o.masks, maskBounds) && containsPoint(it, quad) }) return@filter true
                val ew = o.effectiveWidth(); val eh = o.effectiveHeight()
                val cx = o.x + ew * 0.5f; val cy = o.y + eh * 0.5f
                for (iy in 0..5) {
                    for (ix in 0..5) {
                        val raw = Point(o.x + ew * (ix / 5f), o.y + eh * (iy / 5f))
                        val wp = if (o.rotation == 0f) raw else rotatePoint(raw, cx, cy, o.rotation)
                        if (wp.x >= polyBounds.minX && wp.x <= polyBounds.maxX &&
                            wp.y >= polyBounds.minY && wp.y <= polyBounds.maxY &&
                            !isPointMaskedFast(wp, o.masks, maskBounds) && containsPoint(wp, poly)
                        ) return@filter true
                    }
                }
                false
            }
        }
    }

    fun translateStroke(stroke: Stroke, dx: Float, dy: Float): Stroke =
        stroke.copy(
            points = stroke.points.map { it.copy(x = it.x + dx, y = it.y + dy) },
            masks = stroke.masks.map { m ->
                m.copy(points = m.points.map { it.copy(x = it.x + dx, y = it.y + dy) })
            }
        )

    fun scaleStroke(stroke: Stroke, pivotX: Float, pivotY: Float, factor: Float): Stroke =
        stroke.copy(
            width = (stroke.width * factor).coerceIn(1f, 96f),
            points = stroke.points.map {
                it.copy(x = pivotX + (it.x - pivotX) * factor, y = pivotY + (it.y - pivotY) * factor)
            },
            masks = stroke.masks.map { m ->
                m.copy(
                    width = (m.width * factor).coerceIn(2f, 240f),
                    points = m.points.map {
                        it.copy(x = pivotX + (it.x - pivotX) * factor, y = pivotY + (it.y - pivotY) * factor)
                    }
                )
            }
        )

    fun transformStroke(
        stroke: Stroke,
        origLeft: Float,
        origTop: Float,
        targetLeft: Float,
        targetTop: Float,
        sx: Float,
        sy: Float
    ): Stroke {
        val wScale = sqrt(kotlin.math.abs((sx * sy).toDouble())).toFloat()
        return stroke.copy(
            width = (stroke.width * wScale).coerceIn(1f, 96f),
            points = stroke.points.map { p ->
                Point(targetLeft + (p.x - origLeft) * sx, targetTop + (p.y - origTop) * sy, p.pressure)
            },
            masks = stroke.masks.map { m ->
                m.copy(
                    width = (m.width * wScale).coerceIn(2f, 240f),
                    points = m.points.map { p ->
                        Point(targetLeft + (p.x - origLeft) * sx, targetTop + (p.y - origTop) * sy, p.pressure)
                    }
                )
            }
        )
    }

    fun rotateStroke(stroke: Stroke, cx: Float, cy: Float, angleDeg: Float): Stroke =
        stroke.copy(
            points = stroke.points.map { rotatePoint(it, cx, cy, angleDeg) },
            masks = stroke.masks.map { m ->
                m.copy(points = m.points.map { rotatePoint(it, cx, cy, angleDeg) })
            }
        )

    /**
     * Transforms all non-destructive [EraserMask] cutouts attached to [obj]
     * from its current frame `(x, y, width, height, rotation)` into the new
     * frame `(newX, newY, newW, newH, newRot)`.
     */
    fun transformObjectMasks(
        obj: PageObject,
        newX: Float,
        newY: Float,
        newW: Float,
        newH: Float,
        newRot: Float
    ): List<EraserMask> {
        if (obj.masks.isEmpty()) return emptyList()
        val oldW = obj.width.coerceAtLeast(1f)
        val oldH = obj.height.coerceAtLeast(1f)
        val sx = newW / oldW
        val sy = newH / oldH
        val avgScale = sqrt(kotlin.math.abs((sx * sy).toDouble())).toFloat().coerceIn(0.2f, 5f)
        val oldCx = obj.x + oldW * 0.5f
        val oldCy = obj.y + oldH * 0.5f
        val newCx = newX + newW * 0.5f
        val newCy = newY + newH * 0.5f
        val dRot = newRot - obj.rotation
        return obj.masks.map { m ->
            val pts = m.points.map { p ->
                val unrot = if (kotlin.math.abs(obj.rotation) > 0.05f) rotatePoint(p, oldCx, oldCy, -obj.rotation) else p
                val scaled = Point(newX + (unrot.x - obj.x) * sx, newY + (unrot.y - obj.y) * sy, p.pressure)
                if (kotlin.math.abs(newRot) > 0.05f || kotlin.math.abs(dRot) > 0.05f) {
                    rotatePoint(scaled, newCx, newCy, newRot)
                } else scaled
            }
            m.copy(points = pts, width = (m.width * avgScale).coerceAtLeast(2f))
        }
    }

    fun translateObject(obj: PageObject, dx: Float, dy: Float): PageObject =
        obj.copy(
            x = obj.x + dx,
            y = obj.y + dy,
            masks = obj.masks.map { m ->
                m.copy(points = m.points.map { it.copy(x = it.x + dx, y = it.y + dy) })
            }
        )

    fun transformObject(
        obj: PageObject,
        origLeft: Float,
        origTop: Float,
        targetLeft: Float,
        targetTop: Float,
        sx: Float,
        sy: Float
    ): PageObject {
        val nx = targetLeft + (obj.x - origLeft) * sx
        val ny = targetTop + (obj.y - origTop) * sy
        val nw = (obj.width * sx).coerceAtLeast(36f)
        val nh = (obj.height * sy).coerceAtLeast(28f)
        return obj.copy(
            x = nx,
            y = ny,
            width = nw,
            height = nh,
            masks = transformObjectMasks(obj, nx, ny, nw, nh, obj.rotation)
        )
    }

    fun rotateObject(obj: PageObject, cx: Float, cy: Float, deltaDeg: Float): PageObject {
        val ocx = obj.x + obj.effectiveWidth() * 0.5f
        val ocy = obj.y + obj.effectiveHeight() * 0.5f
        val newCenter = rotatePoint(Point(ocx, ocy), cx, cy, deltaDeg)
        val normRot = (((obj.rotation + deltaDeg) % 360f) + 360f) % 360f
        val finalRot = if (normRot > 180f) normRot - 360f else normRot
        val nx = newCenter.x - obj.effectiveWidth() * 0.5f
        val ny = newCenter.y - obj.effectiveHeight() * 0.5f
        return obj.copy(
            x = nx,
            y = ny,
            rotation = finalRot,
            masks = obj.masks.map { m ->
                m.copy(points = m.points.map { rotatePoint(it, cx, cy, deltaDeg) })
            }
        )
    }

    fun scaleObject(obj: PageObject, pivotX: Float, pivotY: Float, factor: Float): PageObject {
        val nx = pivotX + (obj.x - pivotX) * factor
        val ny = pivotY + (obj.y - pivotY) * factor
        val nw = (obj.width * factor).coerceAtLeast(36f)
        val nh = (obj.height * factor).coerceAtLeast(28f)
        return obj.copy(
            x = nx,
            y = ny,
            width = nw,
            height = nh,
            masks = transformObjectMasks(obj, nx, ny, nw, nh, obj.rotation)
        )
    }

    /**
     * Computes the new `(x, y, width, height)` for [obj] when its underlying image is cropped
     * to normalized bounds `[normLeft..normRight, normTop..normBottom]` (each in `0f..1f`),
     * preserving the exact on-page visual placement even when [obj.rotation] is non-zero.
     */
    fun cropObjectFrame(
        obj: PageObject,
        normLeft: Float,
        normTop: Float,
        normRight: Float,
        normBottom: Float
    ): PageObject {
        val nL = normLeft.coerceIn(0f, 1f)
        val nT = normTop.coerceIn(0f, 1f)
        val nR = normRight.coerceIn(nL + 0.001f, 1f)
        val nB = normBottom.coerceIn(nT + 0.001f, 1f)
        val newW = (obj.width * (nR - nL)).coerceAtLeast(16f)
        val newH = (obj.height * (nB - nT)).coerceAtLeast(16f)
        val oldCx = obj.x + obj.width * 0.5f
        val oldCy = obj.y + obj.height * 0.5f
        val localDx = ((nL + nR) * 0.5f - 0.5f) * obj.width
        val localDy = ((nT + nB) * 0.5f - 0.5f) * obj.height
        val rotated = if (kotlin.math.abs(obj.rotation) > 0.05f) {
            rotatePoint(Point(localDx, localDy), 0f, 0f, obj.rotation)
        } else {
            Point(localDx, localDy)
        }
        val newCx = oldCx + rotated.x
        val newCy = oldCy + rotated.y
        return obj.copy(
            x = newCx - newW * 0.5f,
            y = newCy - newH * 0.5f,
            width = newW,
            height = newH
        )
    }
}
