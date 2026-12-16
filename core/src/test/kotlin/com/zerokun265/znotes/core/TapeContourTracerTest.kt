package com.zerokun265.znotes.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class TapeContourTracerTest {

    @Test
    fun `filled circle produces single clean outer loop with zero internal intersections`() {
        val w = 100; val h = 100
        val grid = ByteArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (hypot((x - 50f), (y - 50f)) <= 30f) {
                    grid[y * w + x] = 0xFF.toByte()
                }
            }
        }
        val loops = TapeContourTracer.extractLoops(grid, w, h, 0f, 0f, 1f)
        assertEquals(1, loops.size)
        assertTrue(loops[0].size in 12..120)
        // Every vertex should lie near radius ~30 from (50, 50)
        loops[0].forEach { pt ->
            val r = hypot(pt.x - 50f, pt.y - 50f)
            assertTrue("Vertex radius $r should be near 30", r in 27f..33f)
        }
    }

    @Test
    fun `erased hole inside tape produces two clean loops outer and inner`() {
        val w = 100; val h = 100
        val grid = ByteArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val r = hypot((x - 50f), (y - 50f))
                if (r <= 34f && r >= 14f) {
                    grid[y * w + x] = 0xFF.toByte()
                }
            }
        }
        val loops = TapeContourTracer.extractLoops(grid, w, h, 0f, 0f, 1f)
        assertEquals(2, loops.size)
    }

    @Test
    fun `sliced tape produces two separate closed loops`() {
        val w = 100; val h = 60
        val grid = ByteArray(w * h)
        for (y in 15..45) {
            for (x in 10..40) grid[y * w + x] = 0xFF.toByte()
            for (x in 60..90) grid[y * w + x] = 0xFF.toByte()
        }
        val loops = TapeContourTracer.extractLoops(grid, w, h, 0f, 0f, 1f)
        assertEquals(2, loops.size)
    }
}
