package org.opennote.core

/**
 * Freehand lasso selection geometry and bulk stroke/object transforms.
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

    fun selectStrokes(strokes: List<Stroke>, polygon: List<Point>, activeLayerId: String? = null): List<Stroke> {
        if (polygon.size < 3) return emptyList()
        return strokes.filter { s ->
            (activeLayerId == null || s.layerId == activeLayerId) &&
                s.points.any { containsPoint(it, polygon) }
        }
    }

    fun selectObjects(objects: List<PageObject>, polygon: List<Point>, activeLayerId: String? = null): List<PageObject> {
        if (polygon.size < 3) return emptyList()
        return objects.filter { o ->
            (activeLayerId == null || o.layerId == activeLayerId) &&
                containsPoint(Point(o.x + o.width * 0.5f, o.y + o.height * 0.5f), polygon)
        }
    }

    fun translateStroke(stroke: Stroke, dx: Float, dy: Float): Stroke =
        stroke.copy(points = stroke.points.map { it.copy(x = it.x + dx, y = it.y + dy) })

    fun scaleStroke(stroke: Stroke, pivotX: Float, pivotY: Float, factor: Float): Stroke =
        stroke.copy(
            width = (stroke.width * factor).coerceIn(1f, 80f),
            points = stroke.points.map {
                it.copy(x = pivotX + (it.x - pivotX) * factor, y = pivotY + (it.y - pivotY) * factor)
            }
        )
}
