package com.zerokun265.znotes.core

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Ultra-fast O(W*H) Marching Squares contour extractor for Study Tape silhouettes.
 * Extracts clean, non-intersecting closed outer boundaries AND interior holes from
 * a compact raster alpha mask (union of overlapping tape strokes minus any partial
 * eraser masks) in ~1 millisecond, then simplifies staircase edges with RDP.
 */
object TapeContourTracer {

    /**
     * Extracts closed polygon loops in page coordinates from an [alpha] byte grid
     * of size [gridW] × [gridH] covering page space starting at ([originX], [originY])
     * with scale [gridPerPageUnit] pixels per page unit.
     */
    fun extractLoops(
        alpha: ByteArray,
        gridW: Int,
        gridH: Int,
        originX: Float,
        originY: Float,
        gridPerPageUnit: Float,
        simplifyEpsilonGrid: Float = 0.9f
    ): List<List<Point>> {
        if (gridW < 3 || gridH < 3 || alpha.size < gridW * gridH || gridPerPageUnit <= 0f) return emptyList()

        // Directed edge map: startKey -> endKey (with rare multi-edge list for saddle points)
        val nextMap = HashMap<Int, Int>(512)
        val multiEdges = HashMap<Int, MutableList<Int>>(16)

        fun addEdge(sx: Int, sy: Int, ex: Int, ey: Int) {
            val sk = (sx shl 16) or (sy and 0xFFFF)
            val ek = (ex shl 16) or (ey and 0xFFFF)
            val prev = nextMap.putIfAbsent(sk, ek)
            if (prev != null) {
                multiEdges.getOrPut(sk) { mutableListOf() }.add(ek)
            }
        }

        fun inside(x: Int, y: Int): Int =
            if ((alpha[y * gridW + x].toInt() and 0xFF) >= 128) 1 else 0

        for (y in 0 until gridH - 1) {
            for (x in 0 until gridW - 1) {
                val c = (inside(x, y) shl 3) or
                    (inside(x + 1, y) shl 2) or
                    (inside(x + 1, y + 1) shl 1) or
                    inside(x, y + 1)
                if (c == 0 || c == 15) continue

                val tx = 2 * x + 1; val ty = 2 * y
                val rx = 2 * x + 2; val ry = 2 * y + 1
                val bx = 2 * x + 1; val by = 2 * y + 2
                val lx = 2 * x;     val ly = 2 * y + 1

                when (c) {
                    1 -> addEdge(lx, ly, bx, by)
                    2 -> addEdge(bx, by, rx, ry)
                    3 -> addEdge(lx, ly, rx, ry)
                    4 -> addEdge(rx, ry, tx, ty)
                    5 -> { addEdge(lx, ly, tx, ty); addEdge(rx, ry, bx, by) }
                    6 -> addEdge(bx, by, tx, ty)
                    7 -> addEdge(lx, ly, tx, ty)
                    8 -> addEdge(tx, ty, lx, ly)
                    9 -> addEdge(tx, ty, bx, by)
                    10 -> { addEdge(tx, ty, rx, ry); addEdge(bx, by, lx, ly) }
                    11 -> addEdge(tx, ty, rx, ry)
                    12 -> addEdge(rx, ry, lx, ly)
                    13 -> addEdge(rx, ry, bx, by)
                    14 -> addEdge(bx, by, lx, ly)
                }
            }
        }

        if (nextMap.isEmpty()) return emptyList()

        fun popNext(key: Int): Int? {
            val primary = nextMap.remove(key)
            if (primary != null) {
                val extras = multiEdges[key]
                if (!extras.isNullOrEmpty()) {
                    nextMap[key] = extras.removeAt(extras.lastIndex)
                    if (extras.isEmpty()) multiEdges.remove(key)
                }
                return primary
            }
            return null
        }

        val invScale = 1f / gridPerPageUnit
        val loops = mutableListOf<List<Point>>()
        val rawLoop = ArrayList<Point>(128)

        while (nextMap.isNotEmpty()) {
            val startKey = nextMap.keys.first()
            rawLoop.clear()
            var cur = startKey
            var guard = 0
            while (guard < 20000) {
                guard++
                val gx = (cur ushr 16) * 0.5f
                val gy = (cur and 0xFFFF) * 0.5f
                rawLoop.add(Point(gx, gy))
                val nxt = popNext(cur) ?: break
                cur = nxt
                if (cur == startKey) break
            }
            if (rawLoop.size < 4) continue

            // Simplify dense staircase grid vertices with RDP, then lightly smooth corners
            val simplified = simplifyClosedRdp(rawLoop, simplifyEpsilonGrid)
            if (simplified.size < 3) continue
            val smoothed = chaikinClosedOnce(simplified)
            loops.add(smoothed.map { pt ->
                Point(originX + pt.x * invScale, originY + pt.y * invScale)
            })
        }
        return loops
    }

    private fun simplifyClosedRdp(pts: List<Point>, eps: Float): List<Point> {
        if (pts.size <= 4) return pts
        // Split closed loop at the farthest point from pts[0] so RDP preserves symmetry
        val p0 = pts[0]
        var farIdx = pts.size / 2
        var farD = -1f
        for (i in 1 until pts.size) {
            val d = hypot(pts[i].x - p0.x, pts[i].y - p0.y)
            if (d > farD) { farD = d; farIdx = i }
        }
        val firstHalf = rdpOpen(pts.subList(0, farIdx + 1), eps)
        val secondHalf = rdpOpen(pts.subList(farIdx, pts.size) + p0, eps)
        val merged = ArrayList<Point>(firstHalf.size + secondHalf.size)
        merged.addAll(firstHalf)
        if (secondHalf.size > 2) {
            merged.addAll(secondHalf.subList(1, secondHalf.size - 1))
        }
        return merged
    }

    private fun rdpOpen(pts: List<Point>, eps: Float): List<Point> {
        if (pts.size <= 2) return pts
        val a = pts.first()
        val b = pts.last()
        var maxDist = -1f
        var split = 0
        for (i in 1 until pts.lastIndex) {
            val d = perpDist(pts[i], a, b)
            if (d > maxDist) { maxDist = d; split = i }
        }
        return if (maxDist > eps) {
            val left = rdpOpen(pts.subList(0, split + 1), eps)
            val right = rdpOpen(pts.subList(split, pts.size), eps)
            left.dropLast(1) + right
        } else {
            listOf(a, b)
        }
    }

    private fun perpDist(p: Point, a: Point, b: Point): Float {
        val dx = b.x - a.x; val dy = b.y - a.y
        val len = hypot(dx, dy)
        if (len < 1e-4f) return hypot(p.x - a.x, p.y - a.y)
        return abs(dy * p.x - dx * p.y + b.x * a.y - b.y * a.x) / len
    }

    private fun chaikinClosedOnce(pts: List<Point>): List<Point> {
        val n = pts.size
        if (n < 3) return pts
        val out = ArrayList<Point>(n * 2)
        for (i in 0 until n) {
            val a = pts[i]
            val b = pts[(i + 1) % n]
            out.add(Point(a.x * 0.75f + b.x * 0.25f, a.y * 0.75f + b.y * 0.25f))
            out.add(Point(a.x * 0.25f + b.x * 0.75f, a.y * 0.25f + b.y * 0.75f))
        }
        return out
    }
}
