package org.opennote.core

import kotlinx.serialization.Serializable

/** Coordinates are page units, not screen pixels. A standard page is 1000 x 1414 (A4 ratio). */
data class Point(val x: Float, val y: Float, val pressure: Float = 1f)

/** Drawing tools. */
@Serializable
enum class Tool { PEN, HIGHLIGHTER, ERASER }

/** Page background pattern templates. */
@Serializable
enum class PageTemplate { PLAIN, DOTS, GRID, RULE }

/** Notebook container mode: paginated notebook vs infinite whiteboard canvas. */
@Serializable
enum class NoteKind { NOTEBOOK, WHITEBOARD }

/**
 * Appearance settings for a page or default template of a notebook.
 * Spacing is in page units (default 40f). Colors are ARGB ints (default mid grey pattern on white).
 */
@Serializable
data class TemplateSpec(
    val template: PageTemplate = PageTemplate.PLAIN,
    val spacing: Float = DEFAULT_SPACING,
    val patternColor: Int = DEFAULT_PATTERN_COLOR,
    val paperColor: Int = DEFAULT_PAPER_COLOR
) {
    companion object {
        const val DEFAULT_SPACING = 40f
        const val MIN_SPACING = 16f
        const val MAX_SPACING = 100f
        const val DEFAULT_PATTERN_COLOR = 0xFF808080.toInt()
        const val DEFAULT_PAPER_COLOR = 0xFFFFFFFF.toInt()
    }
}

/** color is ARGB, width is in page units. [tool] records which tool drew the stroke. */
data class Stroke(val points: List<Point>, val color: Int, val width: Float, val tool: Tool = Tool.PEN)

/**
 * One page (or the unbounded canvas of a whiteboard).
 * Coordinates in notebooks normally fall within [0..width] x [0..height], whereas
 * whiteboard strokes can lie at arbitrary coordinates.
 */
data class Page(
    val strokes: List<Stroke> = emptyList(),
    val width: Float = WIDTH,
    val height: Float = HEIGHT,
    val template: PageTemplate = PageTemplate.PLAIN,
    val patternSpacing: Float = TemplateSpec.DEFAULT_SPACING,
    val patternColor: Int = TemplateSpec.DEFAULT_PATTERN_COLOR,
    val paperColor: Int = TemplateSpec.DEFAULT_PAPER_COLOR,
    val backgroundAsset: String? = null
) {
    fun add(stroke: Stroke) = copy(strokes = strokes + stroke)

    fun templateSpec() = TemplateSpec(template, patternSpacing, patternColor, paperColor)

    fun withTemplate(spec: TemplateSpec) = copy(
        template = spec.template,
        patternSpacing = spec.spacing.coerceIn(TemplateSpec.MIN_SPACING, TemplateSpec.MAX_SPACING),
        patternColor = spec.patternColor,
        paperColor = spec.paperColor
    )

    companion object {
        const val WIDTH = 1000f
        const val HEIGHT = 1414f

        fun fromTemplate(
            spec: TemplateSpec,
            width: Float = WIDTH,
            height: Float = HEIGHT,
            backgroundAsset: String? = null
        ) = Page(
            width = width,
            height = height,
            template = spec.template,
            patternSpacing = spec.spacing.coerceIn(TemplateSpec.MIN_SPACING, TemplateSpec.MAX_SPACING),
            patternColor = spec.patternColor,
            paperColor = spec.paperColor,
            backgroundAsset = backgroundAsset
        )
    }
}

/** Full in-memory representation of a .onote archive including embedded binary assets. */
data class NotebookDoc(
    val kind: NoteKind = NoteKind.NOTEBOOK,
    val defaultTemplate: TemplateSpec = TemplateSpec(),
    val pages: List<Page> = listOf(Page()),
    val assets: Map<String, ByteArray> = emptyMap()
)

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
