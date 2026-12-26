package com.zerokun265.znotes.core

/**
 * Pure-Kotlin helper for editing hierarchical notebook Table of Contents / Outline entries.
 */
object OutlineEditor {
    const val MAX_LEVEL = 3

    fun add(
        outlines: List<OutlineEntry>,
        title: String,
        pageIndex: Int,
        level: Int = 0,
        pageCount: Int = Int.MAX_VALUE
    ): List<OutlineEntry> {
        val clean = title.trim()
        if (clean.isEmpty()) return outlines
        val maxPage = (pageCount - 1).coerceAtLeast(0)
        return outlines + OutlineEntry(
            title = clean,
            pageIndex = pageIndex.coerceIn(0, maxPage),
            level = level.coerceIn(0, MAX_LEVEL)
        )
    }

    fun update(
        outlines: List<OutlineEntry>,
        index: Int,
        title: String,
        pageIndex: Int,
        level: Int,
        pageCount: Int = Int.MAX_VALUE
    ): List<OutlineEntry> {
        if (index !in outlines.indices) return outlines
        val clean = title.trim()
        if (clean.isEmpty()) return outlines
        val maxPage = (pageCount - 1).coerceAtLeast(0)
        return outlines.mapIndexed { i, e ->
            if (i == index) e.copy(
                title = clean,
                pageIndex = pageIndex.coerceIn(0, maxPage),
                level = level.coerceIn(0, MAX_LEVEL)
            ) else e
        }
    }

    fun delete(outlines: List<OutlineEntry>, index: Int): List<OutlineEntry> {
        if (index !in outlines.indices) return outlines
        return outlines.filterIndexed { i, _ -> i != index }
    }

    fun moveUp(outlines: List<OutlineEntry>, index: Int): List<OutlineEntry> {
        if (index <= 0 || index !in outlines.indices) return outlines
        val copy = outlines.toMutableList()
        val tmp = copy[index]
        copy[index] = copy[index - 1]
        copy[index - 1] = tmp
        return copy
    }

    fun moveDown(outlines: List<OutlineEntry>, index: Int): List<OutlineEntry> {
        if (index < 0 || index >= outlines.lastIndex) return outlines
        val copy = outlines.toMutableList()
        val tmp = copy[index]
        copy[index] = copy[index + 1]
        copy[index + 1] = tmp
        return copy
    }

    fun indent(outlines: List<OutlineEntry>, index: Int): List<OutlineEntry> {
        if (index !in outlines.indices) return outlines
        return outlines.mapIndexed { i, e ->
            if (i == index) e.copy(level = (e.level + 1).coerceAtMost(MAX_LEVEL)) else e
        }
    }

    fun outdent(outlines: List<OutlineEntry>, index: Int): List<OutlineEntry> {
        if (index !in outlines.indices) return outlines
        return outlines.mapIndexed { i, e ->
            if (i == index) e.copy(level = (e.level - 1).coerceAtLeast(0)) else e
        }
    }

    /** Adjusts outline page indices after a page is inserted at [insertedIndex]. */
    fun onPageInserted(outlines: List<OutlineEntry>, insertedIndex: Int): List<OutlineEntry> =
        outlines.map { e ->
            if (e.pageIndex >= insertedIndex) e.copy(pageIndex = e.pageIndex + 1) else e
        }

    /** Adjusts outline page indices after a page is removed at [deletedIndex]. */
    fun onPageDeleted(outlines: List<OutlineEntry>, deletedIndex: Int, remainingCount: Int): List<OutlineEntry> {
        val maxPage = (remainingCount - 1).coerceAtLeast(0)
        return outlines.mapNotNull { e ->
            when {
                e.pageIndex == deletedIndex -> null
                e.pageIndex > deletedIndex -> e.copy(pageIndex = (e.pageIndex - 1).coerceIn(0, maxPage))
                else -> e.copy(pageIndex = e.pageIndex.coerceIn(0, maxPage))
            }
        }
    }
}
