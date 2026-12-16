package com.zerokun265.znotes.core

import kotlin.test.Test
import kotlin.test.assertEquals

class ModelTest {
    @Test
    fun addKeepsOriginalPageUnchanged() {
        val empty = Page()
        val one = empty.add(Stroke(listOf(Point(1f, 2f)), 0, 3f))
        assertEquals(0, empty.strokes.size)
        assertEquals(1, one.strokes.size)
    }
}
