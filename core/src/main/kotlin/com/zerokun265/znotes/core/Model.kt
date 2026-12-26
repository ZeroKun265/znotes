package com.zerokun265.znotes.core

import kotlinx.serialization.Serializable

/** Coordinates are page units, not screen pixels. A standard A4 page is 1000 x 1414. */
@Serializable
data class Point(val x: Float, val y: Float, val pressure: Float = 1f)

/** Drawing brush and tool types. */
@Serializable
enum class Tool { PEN, BALLPOINT, PENCIL, HIGHLIGHTER, TAPE, ERASER, LASER }

/** Line style for pens & technical/underline strokes. */
@Serializable
enum class StrokeStyle { SOLID, DASHED, DOTTED, WAVY, ZIGZAG, DOUBLE }

/** Visual pattern for Study Tape strips, tinted by the selected palette color. */
@Serializable
enum class TapePattern(val label: String) {
    SOLID("Solid"),
    STRIPED("Stripes"),
    DOTS("Dots"),
    GRID("Grid"),
    CHECKER("Checker"),
    WAVY("Waves")
}

/** Global canvas blend mode for Highlighter strokes. */
@Serializable
enum class HighlighterBlendMode(val label: String) {
    NORMAL("Normal (Translucent)"),
    MULTIPLY("Multiply"),
    SCREEN("Screen")
}

/** Which stroke/object categories a precision [Tool.ERASER] mask cuts out. */
@Serializable
enum class EraserTarget { ALL, HIGHLIGHTER, TAPE, SHAPES }

/** Page background pattern templates. */
@Serializable
enum class PageTemplate { PLAIN, DOTS, GRID, RULE, CORNELL_RULE, CORNELL_GRID, STAFF, WEEKLY }

/** Notebook container mode: paginated notebook vs infinite whiteboard canvas. */
@Serializable
enum class NoteKind { NOTEBOOK, WHITEBOARD }

/** Standard paper sizes scaled relative to A4 width = 1000 units. */
@Serializable
enum class PageSize(val label: String, val w: Float, val h: Float) {
    A3("A3", 1414f, 2000f),
    A4("A4", 1000f, 1414f),
    A5("A5", 707f, 1000f),
    A6("A6", 500f, 707f),
    A7("A7", 354f, 500f),
    LETTER("Letter", 1000f, 1294f),
    LEGAL("Legal", 1000f, 1647f),
    TABLOID("Tabloid", 1294f, 2000f)
}

@Serializable
enum class PageOrientation { PORTRAIT, LANDSCAPE }

@Serializable
enum class CoverStyle(val label: String, val colorHex: String, val accentHex: String) {
    NONE("No Cover", "#00000000", "#FF64748B"),
    CLASSIC_NAVY("Classic Navy", "#FF1E3A8A", "#FF93C5FD"),
    KRAFT("Kraft Paper", "#FFC4A484", "#FF78350F"),
    SKY_GRID("Sky Blue", "#FFBFDBFE", "#FF2563EB"),
    SAGE("Sage Green", "#FFBBF7D0", "#FF059669"),
    TERRACOTTA("Terracotta", "#FFFECACA", "#FFDC2626"),
    GRAPHITE("Graphite", "#FF334155", "#FFCBD5E1"),
    ROSE_PASTEL("Rose Pastel", "#FFFBCFE8", "#FFDB2777")
}

@Serializable
data class TemplateSpec(
    val template: PageTemplate = PageTemplate.PLAIN,
    val spacing: Float = DEFAULT_SPACING,
    val patternColor: Int = DEFAULT_PATTERN_COLOR,
    val paperColor: Int = DEFAULT_PAPER_COLOR,
    val pageSize: PageSize = PageSize.A4,
    val orientation: PageOrientation = PageOrientation.PORTRAIT,
    val customTemplateId: String? = null
) {
    fun dimensions(): Pair<Float, Float> =
        if (orientation == PageOrientation.PORTRAIT) pageSize.w to pageSize.h else pageSize.h to pageSize.w

    companion object {
        const val DEFAULT_SPACING = 40f
        const val MIN_SPACING = 16f
        const val MAX_SPACING = 100f
        const val DEFAULT_PATTERN_COLOR = 0xFF808080.toInt()
        const val DEFAULT_PAPER_COLOR = 0xFFFFFFFF.toInt()
    }
}

object ColorHex {
    fun format(color: Int): String = String.format("#%08X", color)

    fun parse(value: String): Int {
        var v = value.trim().removePrefix("#")
        if (v.length == 6) v = "FF$v"
        require(v.length == 8) { "bad color '$value'" }
        val a = v.substring(0, 2).toInt(16)
        val r = v.substring(2, 4).toInt(16)
        val g = v.substring(4, 6).toInt(16)
        val b = v.substring(6, 8).toInt(16)
        return ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
    }
}
