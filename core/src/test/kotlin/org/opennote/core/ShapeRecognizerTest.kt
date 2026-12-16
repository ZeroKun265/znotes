package org.opennote.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShapeRecognizerTest {

    @Test
    fun recognizesStraightLine() {
        val raw = (0..10).map { i -> Point(i * 20f, i * 10f + if (i % 2 == 0) 1f else -1f) }
        val snapped = ShapeRecognizer.recognize(raw)
        assertNotNull(snapped)
        assertEquals(2, snapped.size)
        assertEquals(0f, snapped[0].x)
        assertEquals(200f, snapped[1].x)
    }

    @Test
    fun recognizesCircle() {
        val raw = (0..36).map { i ->
            val a = (i / 36.0) * 2.0 * PI
            Point(200f + (80f * cos(a)).toFloat(), 200f + (80f * sin(a)).toFloat())
        }
        val snapped = ShapeRecognizer.recognize(raw)
        assertNotNull(snapped)
        assertTrue(snapped.size >= 40)
    }

    @Test
    fun ignoresTinyOrOpenScribble() {
        val raw = listOf(Point(0f, 0f), Point(5f, 5f))
        assertNull(ShapeRecognizer.recognize(raw))
    }
}
