package com.zerokun265.znotes.core

/**
 * Pure-Kotlin spatial clusterer that splits a page's handwritten ink strokes into
 * tight, reading-order regions (words / lines / short paragraphs) for offline OCR indexing.
 *
 * Rendering each tight cluster individually instead of shrinking an entire page into a
 * single bitmap gives page-level OCR indexing the exact same high-DPI clarity as manually
 * lassoing each handwritten block.
 */
object StrokeClusterer {

    private data class StrokeBox(
        val stroke: Stroke,
        val minX: Float,
        val minY: Float,
        val maxX: Float,
        val maxY: Float,
        val isLargeDrawing: Boolean
    ) {
        val width: Float get() = maxX - minX
        val height: Float get() = maxY - minY
        val centerY: Float get() = (minY + maxY) * 0.5f
    }

    /**
     * Groups handwritten strokes on visible layers into reading-order clusters.
     *
     * @param padX Horizontal proximity tolerance (page units) to merge letters/words on the same line.
     * @param padY Vertical proximity tolerance (page units) to merge strokes on the same line or tight block.
     * @param maxClusters Upper bound on returned clusters so dense multi-paragraph pages stay fast.
     */
    fun clusterPageInkStrokes(
        page: Page,
        padX: Float = 96f,
        padY: Float = 38f,
        maxClusters: Int = 18
    ): List<List<Stroke>> {
        val visibleLayers = page.layers.filter { it.visible }.map { it.id }.toHashSet()
        val ink = page.strokes.filter { s ->
            s.layerId in visibleLayers &&
                (s.tool == Tool.PEN || s.tool == Tool.BALLPOINT || s.tool == Tool.PENCIL) &&
                s.points.isNotEmpty()
        }
        if (ink.isEmpty()) return emptyList()

        val boxes = ArrayList<StrokeBox>(ink.size)
        for (s in ink) {
            val runs = if (s.masks.isEmpty()) listOf(s.points) else LassoSelector.visibleStrokeRuns(s)
            var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
            for (run in runs) {
                for (p in run) {
                    if (p.x < minX) minX = p.x
                    if (p.y < minY) minY = p.y
                    if (p.x > maxX) maxX = p.x
                    if (p.y > maxY) maxY = p.y
                }
            }
            if (minX <= maxX && minY <= maxY) {
                val w = maxX - minX
                val h = maxY - minY
                // Huge frames/boxes/dividers shouldn't swallow unrelated handwriting inside them
                val largeDrawing = (w > 460f && h > 220f) || h > 340f
                boxes.add(StrokeBox(s, minX, minY, maxX, maxY, largeDrawing))
            }
        }
        if (boxes.isEmpty()) return emptyList()

        // Union-Find over non-giant handwriting strokes whose expanded AABBs intersect
        val n = boxes.size
        val parent = IntArray(n) { it }
        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) {
                parent[r] = parent[parent[r]]
                r = parent[r]
            }
            return r
        }
        fun union(a: Int, b: Int) {
            val ra = find(a); val rb = find(b)
            if (ra != rb) parent[ra] = rb
        }

        for (i in 0 until n) {
            val a = boxes[i]
            if (a.isLargeDrawing) continue
            val aL = a.minX - padX; val aR = a.maxX + padX
            val aT = a.minY - padY; val aB = a.maxY + padY
            for (j in i + 1 until n) {
                val b = boxes[j]
                if (b.isLargeDrawing) continue
                if (aL <= b.maxX && aR >= b.minX && aT <= b.maxY && aB >= b.minY) {
                    union(i, j)
                }
            }
        }

        val grouped = LinkedHashMap<Int, MutableList<StrokeBox>>()
        for (i in 0 until n) {
            if (boxes[i].isLargeDrawing) continue
            grouped.getOrPut(find(i)) { ArrayList() }.add(boxes[i])
        }
        // Fallback: if every stroke on the page was classified as huge, cluster all of them together
        if (grouped.isEmpty()) {
            return listOf(boxes.map { it.stroke })
        }

        data class Cluster(
            val items: MutableList<StrokeBox>,
            var minX: Float,
            var minY: Float,
            var maxX: Float,
            var maxY: Float
        )

        val clusters = grouped.values.map { list ->
            Cluster(
                items = list,
                minX = list.minOf { it.minX },
                minY = list.minOf { it.minY },
                maxX = list.maxOf { it.maxX },
                maxY = list.maxOf { it.maxY }
            )
        }.toMutableList()

        // Sort in reading order: top-to-bottom bands (60pt tolerance), then left-to-right
        clusters.sortWith { a, b ->
            val aCy = (a.minY + a.maxY) * 0.5f
            val bCy = (b.minY + b.maxY) * 0.5f
            if (kotlin.math.abs(aCy - bCy) > 60f) aCy.compareTo(bCy) else a.minX.compareTo(b.minX)
        }

        // If a dense page has many separate blocks, coalesce consecutive vertically-adjacent blocks
        // until we are within maxClusters (keeps OCR snappy while keeping crops tight)
        while (clusters.size > maxClusters) {
            var bestIdx = 0
            var bestGap = Float.MAX_VALUE
            for (i in 0 until clusters.size - 1) {
                val a = clusters[i]; val b = clusters[i + 1]
                val mergedH = maxOf(a.maxY, b.maxY) - minOf(a.minY, b.minY)
                val mergedW = maxOf(a.maxX, b.maxX) - minOf(a.minX, b.minX)
                val cost = mergedH + mergedW * 0.25f
                if (cost < bestGap) {
                    bestGap = cost
                    bestIdx = i
                }
            }
            val a = clusters[bestIdx]
            val b = clusters.removeAt(bestIdx + 1)
            a.items.addAll(b.items)
            a.minX = minOf(a.minX, b.minX)
            a.minY = minOf(a.minY, b.minY)
            a.maxX = maxOf(a.maxX, b.maxX)
            a.maxY = maxOf(a.maxY, b.maxY)
        }

        return clusters.map { c -> c.items.map { it.stroke } }
    }
}
