package org.opennote.core

/**
 * Pure-Kotlin stroke stabilization (streamline moving average) and precision
 * partial-stroke erasing.
 */
object StrokeSmoother {

    /** Applies weighted moving-average smoothing while keeping endpoints anchored. */
    fun smooth(points: List<Point>, level: Int): List<Point> {
        val passes = level.coerceIn(0, 5)
        if (passes == 0 || points.size < 3) return points
        var cur = points
        repeat(passes) {
            val next = ArrayList<Point>(cur.size)
            next.add(cur.first())
            for (i in 1 until cur.lastIndex) {
                val a = cur[i - 1]
                val b = cur[i]
                val c = cur[i + 1]
                next.add(
                    Point(
                        x = a.x * 0.25f + b.x * 0.5f + c.x * 0.25f,
                        y = a.y * 0.25f + b.y * 0.5f + c.y * 0.25f,
                        pressure = a.pressure * 0.25f + b.pressure * 0.5f + c.pressure * 0.25f
                    )
                )
            }
            next.add(cur.last())
            cur = next
        }
        return cur
    }

    /**
     * Precision eraser: splits any stroke whose points intersect [erasePath] within
     * [radius], preserving untouched segments instead of removing the whole stroke.
     */
    fun erasePartial(strokes: List<Stroke>, erasePath: List<Point>, radius: Float): List<Stroke> {
        if (erasePath.isEmpty()) return strokes
        val out = ArrayList<Stroke>(strokes.size)
        for (stroke in strokes) {
            var currentRun = ArrayList<Point>()
            var touched = false
            for (pt in stroke.points) {
                val hit = if (erasePath.size == 1) {
                    kotlin.math.hypot(pt.x - erasePath[0].x, pt.y - erasePath[0].y) <= radius
                } else {
                    Eraser.distanceToPolyline(pt, erasePath) <= radius
                }
                if (hit) {
                    touched = true
                    if (currentRun.size >= 2) {
                        out.add(stroke.copy(points = currentRun))
                    }
                    currentRun = ArrayList()
                } else {
                    currentRun.add(pt)
                }
            }
            if (!touched) {
                out.add(stroke)
            } else if (currentRun.size >= 2) {
                out.add(stroke.copy(points = currentRun))
            }
        }
        return out
    }
}
