package com.zerokun265.znotes.core

import kotlin.math.hypot

/**
 * Pure-Kotlin real-time & post-stroke stabilization (adaptive streamline filter
 * + multi-pass Gaussian smoothing) and legacy partial-stroke splitting helper.
 */
object StrokeSmoother {

    /**
     * Real-time velocity-adaptive streamline filter applied live while writing.
     * `level = 0` returns [raw] untouched; `1..5` progressively damps hand tremor
     * in real time while preserving crisp fast strokes.
     */
    fun smoothLivePoint(prevFiltered: Point, raw: Point, level: Int): Point {
        val lvl = level.coerceIn(0, 5)
        if (lvl == 0) return raw
        val baseAlpha = when (lvl) {
            1 -> 0.56f
            2 -> 0.38f
            3 -> 0.25f
            4 -> 0.16f
            else -> 0.10f
        }
        val dist = hypot(raw.x - prevFiltered.x, raw.y - prevFiltered.y)
        // Gently increase responsiveness during fast sweeps so lines never lag behind the nib
        val speedBoost = ((dist - 16f) / 80f).coerceIn(0f, 0.32f)
        val alpha = (baseAlpha + speedBoost).coerceIn(0.08f, 0.90f)
        return Point(
            x = prevFiltered.x + (raw.x - prevFiltered.x) * alpha,
            y = prevFiltered.y + (raw.y - prevFiltered.y) * alpha,
            pressure = prevFiltered.pressure + (raw.pressure - prevFiltered.pressure) * (alpha + 0.15f).coerceAtMost(1f)
        )
    }

    /**
     * Applies multi-pass Gaussian smoothing while keeping endpoints anchored.
     * Stronger levels (3..5) visibly straighten hand jitter on commit.
     */
    fun smooth(points: List<Point>, level: Int): List<Point> {
        val lvl = level.coerceIn(0, 5)
        if (lvl == 0 || points.size < 3) return points
        val passes = lvl * 2
        var cur = points
        repeat(passes) {
            val next = ArrayList<Point>(cur.size)
            next.add(cur.first())
            for (i in 1 until cur.lastIndex) {
                val p0 = cur[(i - 2).coerceAtLeast(0)]
                val p1 = cur[i - 1]
                val p2 = cur[i]
                val p3 = cur[i + 1]
                val p4 = cur[(i + 2).coerceAtMost(cur.lastIndex)]
                next.add(
                    Point(
                        x = p0.x * 0.10f + p1.x * 0.22f + p2.x * 0.36f + p3.x * 0.22f + p4.x * 0.10f,
                        y = p0.y * 0.10f + p1.y * 0.22f + p2.y * 0.36f + p3.y * 0.22f + p4.y * 0.10f,
                        pressure = p1.pressure * 0.25f + p2.pressure * 0.50f + p3.pressure * 0.25f
                    )
                )
            }
            next.add(cur.last())
            cur = next
        }
        return cur
    }

    /** Legacy partial-stroke splitter (precision eraser now uses non-destructive [EraserMask]s). */
    fun erasePartial(strokes: List<Stroke>, erasePath: List<Point>, radius: Float): List<Stroke> {
        if (erasePath.isEmpty()) return strokes
        val out = ArrayList<Stroke>(strokes.size)
        for (stroke in strokes) {
            var currentRun = ArrayList<Point>()
            var touched = false
            for (pt in stroke.points) {
                val hit = if (erasePath.size == 1) {
                    hypot(pt.x - erasePath[0].x, pt.y - erasePath[0].y) <= radius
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
