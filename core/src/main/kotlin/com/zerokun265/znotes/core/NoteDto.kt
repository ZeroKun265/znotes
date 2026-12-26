package com.zerokun265.znotes.core

import kotlinx.serialization.Serializable

@Serializable
internal data class PointDto(val x: Float, val y: Float, val pressure: Float)

@Serializable
internal data class EraserMaskDto(val points: List<PointDto>, val width: Float)

@Serializable
internal data class StrokeDto(
    val tool: String,
    val color: String,
    val width: Float,
    val points: List<PointDto>,
    val layerId: String = DEFAULT_LAYER_ID,
    val style: String = "solid",
    val opacity: Float = 1f,
    val revealed: Boolean = false,
    val roundCap: Boolean = true,
    val feather: Float = 0.5f,
    val tapePattern: String = "striped",
    val isRectTape: Boolean = false,
    val eraserTarget: String = "all",
    val masks: List<EraserMaskDto> = emptyList(),
    val audioClipId: String? = null,
    val audioTimeMs: Long? = null
)

@Serializable
internal data class PageObjectDto(
    val id: String,
    val kind: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val text: String = "",
    val color: String = "#FF111827",
    val bgColor: String = "#00000000",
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
    val fillColor: String = "#00000000",
    val gradientEndColor: String = "#00000000",
    val fillGradientAngle: Float = 45f,
    val borderGradientEndColor: String = "#00000000",
    val borderGradientAngle: Float = 45f,
    val strokeWidth: Float = 4f,
    val hasShadow: Boolean = false,
    val masks: List<EraserMaskDto> = emptyList(),
    val layerId: String = DEFAULT_LAYER_ID,
    val svgMarkup: String? = null,
    val aboveInk: Boolean = false
)

@Serializable
internal data class PageLayerDto(
    val id: String = DEFAULT_LAYER_ID,
    val name: String = "Layer 1",
    val visible: Boolean = true,
    val locked: Boolean = false
)

@Serializable
internal data class TemplateDto(
    val template: String = "plain",
    val spacing: Float = TemplateSpec.DEFAULT_SPACING,
    val patternColor: String = "#FF808080",
    val paperColor: String = "#FFFFFFFF",
    val pageSize: String = "A4",
    val orientation: String = "PORTRAIT",
    val customTemplateId: String? = null
)

@Serializable
internal data class PageDto(
    val width: Float = Page.WIDTH,
    val height: Float = Page.HEIGHT,
    val template: String = "plain",
    val patternSpacing: Float = TemplateSpec.DEFAULT_SPACING,
    val patternColor: String = "#FF808080",
    val paperColor: String = "#FFFFFFFF",
    val backgroundAsset: String? = null,
    val pdfAssetPath: String? = null,
    val pdfPageIndex: Int? = null,
    val strokes: List<StrokeDto> = emptyList(),
    val objects: List<PageObjectDto> = emptyList(),
    val layers: List<PageLayerDto> = listOf(PageLayerDto()),
    val activeLayerId: String = DEFAULT_LAYER_ID,
    val bookmarked: Boolean = false,
    val extractedText: String = "",
    val ocrText: String = "",
    val imageOcrText: String = "",
    val isCover: Boolean = false,
    val coverStyle: String = "none"
)

@Serializable
internal data class ManifestDto(
    val format: String,
    val version: Int,
    val pages: Int,
    val kind: String = "notebook",
    val cover: String = "none",
    val customCoverId: String? = null,
    val defaultTemplate: TemplateDto? = null,
    val outlines: List<OutlineEntry> = emptyList(),
    val audioClips: List<AudioClip> = emptyList(),
    val turnHorizontal: Boolean = false,
    val twoPageSpread: Boolean = false,
    val allTapeRevealed: Boolean = false,
    val autoAddPage: Boolean = false,
    val smartDarkInversion: Boolean = false,
    val lockPinHash: String? = null
)
