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

    /**
     * Low-threshold stroke selection: selects any stroke on [activeLayerId] that
     * has ANY point inside [polygon], crosses ANY edge of [polygon], or is
     * touched by ANY vertex of [polygon] within its stroke thickness.
     */
    fun selectStrokes(strokes: List<Stroke>, polygon: List<Point>, activeLayerId: String? = null): List<Stroke> {
        if (polygon.size < 3) return emptyList()
        return strokes.filter { s ->
            if (activeLayerId != null && s.layerId != activeLayerId) return@filter false
            if (s.points.isEmpty()) return@filter false
            if (s.points.any { containsPoint(it, polygon) }) return@filter true
            val touchTol = maxOf(s.width * 0.55f, 12f)
            if (polygon.any { Eraser.distanceToPolyline(it, s.points) <= touchTol }) return@filter true
            // Check segment-edge crossings (catches long straight lines / highlighters whose endpoints lie outside)
            for (i in 0 until s.points.lastIndex) {
                val a = s.points[i]; val b = s.points[i + 1]
                for (j in polygon.indices) {
                    val c = polygon[j]
                    val d = polygon[(j + 1) % polygon.size]
                    if (Eraser.segmentsIntersect(a, b, c, d)) return@filter true
                }
            }
            false
        }
    }

    /**
     * Low-threshold object selection: selects any object whose rotated bounding
     * quad overlaps or touches [polygon] in any way (any corner/center inside
     * [polygon], any polygon vertex inside the object, or any edge intersection).
     */
    fun selectObjects(objects: List<PageObject>, polygon: List<Point>, activeLayerId: String? = null): List<PageObject> {
        if (polygon.size < 3) return emptyList()
        return objects.filter { o ->
            if (activeLayerId != null && o.layerId != activeLayerId) return@filter false
            val quad = objectCorners(o)
            val center = Point(o.x + o.effectiveWidth() * 0.5f, o.y + o.effectiveHeight() * 0.5f)
            if (containsPoint(center, polygon)) return@filter true
            if (quad.any { containsPoint(it, polygon) }) return@filter true
            if (polygon.any { containsPoint(it, quad) }) return@filter true
            for (i in quad.indices) {
                val a = quad[i]; val b = quad[(i + 1) % quad.size]
                for (j in polygon.indices) {
                    val c = polygon[j]; val d = polygon[(j + 1) % polygon.size]
                    if (Eraser.segmentsIntersect(a, b, c, d)) return@filter true
                }
            }
            false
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
        val wScale = sqrt((sx * sy).toDouble()).toFloat()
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
}
