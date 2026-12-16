package com.zerokun265.znotes.core

import kotlin.test.Test
import kotlin.test.assertEquals

class NoteMergerTest {

    @Test
    fun mergeCombinesPagesAndRemapsCollidingAssets() {
        val doc1 = NotebookDoc(
            pages = listOf(
                Page(backgroundAsset = "assets/pdf_1.png")
                    .add(Stroke(listOf(Point(1f, 2f)), 0xFF000000.toInt(), 3f)),
                Page(template = PageTemplate.DOTS)
            ),
            assets = mapOf("assets/pdf_1.png" to byteArrayOf(1, 2))
        )
        val doc2 = NotebookDoc(
            pages = listOf(Page(backgroundAsset = "assets/pdf_1.png")),
            assets = mapOf("assets/pdf_1.png" to byteArrayOf(3, 4))
        )

        val merged = NoteMerger.merge(listOf(doc1, doc2))
        assertEquals(3, merged.pages.size)
        assertEquals(1, merged.pages[0].strokes.size)
        assertEquals(PageTemplate.DOTS, merged.pages[1].template)

        val a0 = merged.pages[0].backgroundAsset!!
        val a2 = merged.pages[2].backgroundAsset!!
        assertEquals(listOf<Byte>(1, 2), merged.assets[a0]?.toList())
        assertEquals(listOf<Byte>(3, 4), merged.assets[a2]?.toList())
    }

    @Test
    fun mergeRejectsWhiteboards() {
        val wb = NotebookDoc(kind = NoteKind.WHITEBOARD)
        val nb = NotebookDoc(kind = NoteKind.NOTEBOOK)
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            NoteMerger.merge(listOf(nb, wb))
        }
    }
}
