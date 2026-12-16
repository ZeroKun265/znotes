package com.zerokun265.znotes.core

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure-Kotlin HSL color transforms for Smart Dark Paper mode, shared cleanly
 * between Android canvas/PDF/PNG rendering and pure-Kotlin SVG export.
 */
object SmartDarkColors {

    const val DARK_PAPER_ARGB: Int = 0xFF16181D.toInt()

    fun invertPaper(argb: Int): Int {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        val lum = (r * 299 + g * 587 + b * 114) / 1000
        return if (lum > 140) DARK_PAPER_ARGB else argb
    }

    /**
     * Flips ink lightness in HSL space while preserving hue and saturation,
     * so black becomes crisp off-white and dark blues/greens/reds become
     * bright, legible colors against dark paper.
     */
    fun invertInk(argb: Int): Int {
        val a = (argb ushr 24) and 0xFF
        val (h, s, l) = rgbToHsl(argb)
        val newL = when {
            l < 0.08f -> 0.92f
            l > 0.92f -> 0.14f
            else -> (1f - l).coerceIn(0.18f, 0.92f)
        }
        val newS = if (s > 0.08f) (s * 1.08f).coerceAtMost(0.95f) else s
        return hslToArgb(a, h, newS, newL)
    }

    /**
     * Adapts highlighter ink for dark paper: preserves hue while mapping
     * lightness into a vivid dark-mode-friendly band so inverted light text
     * remains crisp over the highlight.
     */
    fun invertHighlighter(argb: Int): Int {
        val a = (argb ushr 24) and 0xFF
        val (h, s, l) = rgbToHsl(argb)
        val newL = (1f - l).coerceIn(0.32f, 0.66f)
        val newS = if (s > 0.08f) maxOf(s, 0.58f).coerceAtMost(0.95f) else s
        return hslToArgb(a, h, newS, newL)
    }

    private fun rgbToHsl(argb: Int): Triple<Float, Float, Float> {
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val l = (max + min) * 0.5f
        val d = max - min
        if (d < 1e-5f) return Triple(0f, 0f, l)
        val s = if (l > 0.5f) d / (2f - max - min) else d / (max + min)
        val h = when (max) {
            r -> ((g - b) / d + if (g < b) 6f else 0f) / 6f
            g -> ((b - r) / d + 2f) / 6f
            else -> ((r - g) / d + 4f) / 6f
        }
        return Triple(h, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
    }

    private fun hslToArgb(a: Int, h: Float, s: Float, l: Float): Int {
        val c = (1f - abs(2f * l - 1f)) * s
        val x = c * (1f - abs((h * 6f) % 2f - 1f))
        val m = l - c * 0.5f
        val (r1, g1, b1) = when ((h * 6f).toInt().coerceIn(0, 5)) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
        return ((a and 0xFF) shl 24) or (r shl 16) or (g shl 8) or b
    }
}
