package com.zerokun265.znotes.core

/**
 * Parses 1-based user page range strings (e.g. `"1-3, 5, 8-10"`) into sorted,
 * deduplicated 0-based page indices for selective PDF/SVG export.
 *
 * Blank or `"all"` selects every page (`0 until pageCount`).
 */
object PageRangeParser {

    fun parse(raw: String, pageCount: Int): Result<List<Int>> {
        if (pageCount <= 0) return Result.failure(IllegalArgumentException("No pages to export"))
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.equals("all", ignoreCase = true)) {
            return Result.success((0 until pageCount).toList())
        }

        val indices = LinkedHashSet<Int>()
        val tokens = trimmed.split(',', ';')
        for (rawTok in tokens) {
            val tok = rawTok.trim()
            if (tok.isEmpty()) continue
            val dashIdx = tok.indexOf('-')
            if (dashIdx >= 0) {
                val startStr = tok.substring(0, dashIdx).trim()
                val endStr = tok.substring(dashIdx + 1).trim()
                val start = if (startStr.isEmpty()) 1 else startStr.toIntOrNull()
                    ?: return Result.failure(IllegalArgumentException("Invalid page number: '$tok'"))
                val end = if (endStr.isEmpty()) pageCount else endStr.toIntOrNull()
                    ?: return Result.failure(IllegalArgumentException("Invalid page number: '$tok'"))
                if (start < 1 || end < 1 || start > pageCount || end > pageCount) {
                    return Result.failure(IllegalArgumentException("Page range out of bounds (1..$pageCount): '$tok'"))
                }
                val lo = minOf(start, end)
                val hi = maxOf(start, end)
                for (p in lo..hi) indices.add(p - 1)
            } else {
                val page = tok.toIntOrNull()
                    ?: return Result.failure(IllegalArgumentException("Invalid page number: '$tok'"))
                if (page !in 1..pageCount) {
                    return Result.failure(IllegalArgumentException("Page out of bounds (1..$pageCount): $page"))
                }
                indices.add(page - 1)
            }
        }

        if (indices.isEmpty()) {
            return Result.failure(IllegalArgumentException("No valid pages specified"))
        }
        return Result.success(indices.sorted())
    }
}
