package com.zerokun265.znotes.core

import kotlinx.serialization.Serializable

const val DEFAULT_LAYER_ID = "layer_1"

/** Non-destructive precision-eraser cutout path attached to a [Stroke] or [PageObject]. */
@Serializable
data class EraserMask(
    val points: List<Point>,
    val width: Float
)

/** color is ARGB, width is in page units. */
data class Stroke(
    val points: List<Point>,
    val color: Int,
    val width: Float,
    val tool: Tool = Tool.PEN,
    val layerId: String = DEFAULT_LAYER_ID,
    val style: StrokeStyle = StrokeStyle.SOLID,
    val opacity: Float = 1f,
    val revealed: Boolean = false,
    val roundCap: Boolean = true,
    val feather: Float = 0.5f,
    val tapePattern: TapePattern = TapePattern.STRIPED,
    val isRectTape: Boolean = false,
    val eraserTarget: EraserTarget = EraserTarget.ALL,
    val masks: List<EraserMask> = emptyList(),
    val audioClipId: String? = null,
    val audioTimeMs: Long? = null
)

@Serializable
data class PageLayer(
    val id: String = DEFAULT_LAYER_ID,
    val name: String = "Layer 1",
    val visible: Boolean = true,
    val locked: Boolean = false
)

@Serializable
enum class PageItemKind { IMAGE, TEXT, STICKER, STICKY_NOTE, LINK, SHAPE, LATEX }

/** Movable/resizable embedded element on a page (image, rich text, sticker, sticky note, hyperlink, styled shape). */
@Serializable
data class PageObject(
    val id: String,
    val kind: PageItemKind,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val text: String = "",
    val color: Int = 0xFF111827.toInt(),
    val bgColor: Int = 0,
    val fontSize: Float = 28f,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikethrough: Boolean = false,
    val assetPath: String? = null,
    val stickerId: String? = null,
    val linkUrl: String? = null,
    val linkPageIndex: Int? = null,
    val collapsed: Boolean = false,
    val isBookmark: Boolean = false,
    val rotation: Float = 0f,
    val shapeType: String? = null,
    val fillColor: Int = 0,
    val gradientEndColor: Int = 0,
    val fillGradientAngle: Float = 45f,
    val borderGradientEndColor: Int = 0,
    val borderGradientAngle: Float = 45f,
    val strokeWidth: Float = 4f,
    val hasShadow: Boolean = false,
    val masks: List<EraserMask> = emptyList(),
    val layerId: String = DEFAULT_LAYER_ID,
    val svgMarkup: String? = null,
    val aboveInk: Boolean = false
) {
    /** Effective visual/hit-test width (compact badge when a sticky note is collapsed). */
    fun effectiveWidth(): Float = if (kind == PageItemKind.STICKY_NOTE && collapsed) {
        if (isBookmark) 88f else 58f
    } else width

    /** Effective visual/hit-test height (compact badge when a sticky note is collapsed). */
    fun effectiveHeight(): Float = if (kind == PageItemKind.STICKY_NOTE && collapsed) {
        if (isBookmark) 46f else 40f
    } else height
}

@Serializable
data class OutlineEntry(
    val title: String,
    val pageIndex: Int,
    val level: Int = 0
)

@Serializable
data class AudioClip(
    val id: String,
    val title: String,
    val assetPath: String,
    val durationMs: Long = 0L,
    val created: Long = 0L,
    val waveform: List<Int> = emptyList(),
    val transcript: String = "",
    val language: String = ""
)

/**
 * One page (or the unbounded canvas of a whiteboard), supporting layers,
 * strokes, embedded objects, bookmarks, vector PDF pages, rotation, and search text.
 */
data class Page(
    val strokes: List<Stroke> = emptyList(),
    val width: Float = WIDTH,
    val height: Float = HEIGHT,
    val template: PageTemplate = PageTemplate.PLAIN,
    val patternSpacing: Float = TemplateSpec.DEFAULT_SPACING,
    val patternColor: Int = TemplateSpec.DEFAULT_PATTERN_COLOR,
    val paperColor: Int = TemplateSpec.DEFAULT_PAPER_COLOR,
    val backgroundAsset: String? = null,
    val pdfAssetPath: String? = null,
    val pdfPageIndex: Int? = null,
    val objects: List<PageObject> = emptyList(),
    val layers: List<PageLayer> = listOf(PageLayer()),
    val activeLayerId: String = DEFAULT_LAYER_ID,
    val bookmarked: Boolean = false,
    val extractedText: String = "",
    val ocrText: String = "",
    val imageOcrText: String = "",
    val isCover: Boolean = false,
    val coverStyle: CoverStyle = CoverStyle.NONE
) {
    fun add(stroke: Stroke) = copy(strokes = strokes + stroke)

    fun hasAnnotations(): Boolean = strokes.isNotEmpty() || objects.isNotEmpty()

    fun templateSpec() = TemplateSpec(template, patternSpacing, patternColor, paperColor)

    fun withTemplate(spec: TemplateSpec) = copy(
        template = spec.template,
        patternSpacing = spec.spacing.coerceIn(TemplateSpec.MIN_SPACING, TemplateSpec.MAX_SPACING),
        patternColor = spec.patternColor,
        paperColor = spec.paperColor
    )

    fun rotate90(): Page {
        val rotStrokes = strokes.map { s ->
            s.copy(
                points = s.points.map { p -> Point(height - p.y, p.x, p.pressure) },
                masks = s.masks.map { m ->
                    m.copy(points = m.points.map { p -> Point(height - p.y, p.x, p.pressure) })
                }
            )
        }
        val rotObjects = objects.map { o ->
            val cx = o.x + o.width * 0.5f
            val cy = o.y + o.height * 0.5f
            val ncx = height - cy
            val ncy = cx
            o.copy(
                x = ncx - o.width * 0.5f,
                y = ncy - o.height * 0.5f,
                rotation = (o.rotation + 90f) % 360f,
                masks = o.masks.map { m ->
                    m.copy(points = m.points.map { p -> Point(height - p.y, p.x, p.pressure) })
                }
            )
        }
        return copy(width = height, height = width, strokes = rotStrokes, objects = rotObjects)
    }

    fun expandBy(extraWidth: Float, extraHeight: Float): Page =
        copy(width = (width + extraWidth).coerceAtLeast(300f), height = (height + extraHeight).coerceAtLeast(300f))

    companion object {
        const val WIDTH = 1000f
        const val HEIGHT = 1414f

        fun fromTemplate(
            spec: TemplateSpec,
            width: Float? = null,
            height: Float? = null,
            backgroundAsset: String? = null
        ): Page {
            val (dw, dh) = spec.dimensions()
            return Page(
                width = width ?: dw,
                height = height ?: dh,
                template = spec.template,
                patternSpacing = spec.spacing.coerceIn(TemplateSpec.MIN_SPACING, TemplateSpec.MAX_SPACING),
                patternColor = spec.patternColor,
                paperColor = spec.paperColor,
                backgroundAsset = backgroundAsset
            )
        }

        /** Creates a writable cover page as page 0 of a notebook. */
        fun coverPage(spec: TemplateSpec, cover: CoverStyle, backgroundAsset: String? = null): Page {
            val (dw, dh) = spec.dimensions()
            return Page(
                width = dw,
                height = dh,
                template = PageTemplate.PLAIN,
                patternSpacing = spec.spacing,
                patternColor = spec.patternColor,
                paperColor = runCatching { ColorHex.parse(cover.colorHex) }.getOrDefault(0xFF1E3A8A.toInt()),
                backgroundAsset = backgroundAsset,
                isCover = true,
                coverStyle = cover
            )
        }
    }
}

/** Full in-memory representation of a .onote archive including embedded binary assets. */
data class NotebookDoc(
    val kind: NoteKind = NoteKind.NOTEBOOK,
    val defaultTemplate: TemplateSpec = TemplateSpec(),
    val cover: CoverStyle = CoverStyle.NONE,
    val customCoverId: String? = null,
    val pages: List<Page> = listOf(Page()),
    val outlines: List<OutlineEntry> = emptyList(),
    val audioClips: List<AudioClip> = emptyList(),
    val assets: Map<String, ByteArray> = emptyMap(),
    val turnHorizontal: Boolean = false,
    val twoPageSpread: Boolean = false,
    val allTapeRevealed: Boolean = false,
    val autoAddPage: Boolean = false,
    val smartDarkInversion: Boolean = false,
    val lockPinHash: String? = null
)
