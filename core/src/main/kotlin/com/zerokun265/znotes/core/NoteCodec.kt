package com.zerokun265.znotes.core

import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Reads and writes .onote files (see docs/FORMAT.md): a ZIP of UTF-8 JSON with a
 * manifest, one numbered file per page, and optional binary assets under assets/.
 */
object NoteCodec {
    const val FORMAT = "onote"
    const val VERSION = 1

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    fun write(pages: List<Page>, out: OutputStream) =
        writeDoc(NotebookDoc(pages = pages), out)

    fun read(input: InputStream): List<Page> = readDoc(input).pages

    fun writeDoc(doc: NotebookDoc, out: OutputStream) {
        ZipOutputStream(out).use { z ->
            val manifest = ManifestDto(
                format = FORMAT,
                version = VERSION,
                pages = doc.pages.size,
                kind = doc.kind.name.lowercase(),
                cover = doc.cover.name.lowercase(),
                customCoverId = doc.customCoverId,
                defaultTemplate = doc.defaultTemplate.toDto(),
                outlines = doc.outlines,
                audioClips = doc.audioClips,
                turnHorizontal = doc.turnHorizontal,
                twoPageSpread = doc.twoPageSpread,
                allTapeRevealed = doc.allTapeRevealed,
                autoAddPage = doc.autoAddPage,
                smartDarkInversion = doc.smartDarkInversion,
                lockPinHash = doc.lockPinHash
            )
            z.putNextEntry(ZipEntry("manifest.json"))
            z.write(json.encodeToString(ManifestDto.serializer(), manifest).toByteArray(Charsets.UTF_8))
            z.closeEntry()

            doc.pages.forEachIndexed { i, page ->
                z.putNextEntry(ZipEntry("pages/${i + 1}.json"))
                z.write(json.encodeToString(PageDto.serializer(), page.toDto()).toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }

            doc.assets.forEach { (path, bytes) ->
                val cleanPath = path.removePrefix("/")
                if (cleanPath.startsWith("assets/")) {
                    val entry = ZipEntry(cleanPath)
                    val lower = cleanPath.lowercase()
                    val alreadyCompressed = lower.endsWith(".pdf") || lower.endsWith(".png") ||
                        lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
                        lower.endsWith(".webp") || lower.endsWith(".m4a")
                    if (alreadyCompressed) {
                        val crc = CRC32().apply { update(bytes) }.value
                        entry.method = ZipEntry.STORED
                        entry.size = bytes.size.toLong()
                        entry.compressedSize = bytes.size.toLong()
                        entry.crc = crc
                    }
                    z.putNextEntry(entry)
                    z.write(bytes)
                    z.closeEntry()
                }
            }
        }
    }

    fun readDoc(input: InputStream): NotebookDoc {
        return ZipInputStream(input).use { z ->
            var manifest: ManifestDto? = null
            val byIndex = HashMap<Int, PageDto>()
            val assets = LinkedHashMap<String, ByteArray>()
            while (true) {
                val entry = z.nextEntry ?: break
                val name = entry.name
                val raw = z.readBytes()
                when {
                    name == "manifest.json" ->
                        manifest = json.decodeFromString(ManifestDto.serializer(), raw.toString(Charsets.UTF_8))
                    name.startsWith("pages/") && name.endsWith(".json") -> {
                        val num = name.removePrefix("pages/").removeSuffix(".json").toIntOrNull()
                        if (num != null) {
                            byIndex[num] = json.decodeFromString(PageDto.serializer(), raw.toString(Charsets.UTF_8))
                        }
                    }
                    name.startsWith("assets/") && !entry.isDirectory ->
                        assets[name] = raw
                }
                z.closeEntry()
            }
            val m = manifest ?: throw IllegalArgumentException("manifest.json missing")
            require(m.format == FORMAT) { "unexpected format '${m.format}'" }
            require(m.version <= VERSION) { "version ${m.version} is newer than supported $VERSION" }
            val pages = (1..m.pages).map { n ->
                (byIndex[n] ?: throw IllegalArgumentException("missing page $n")).toModel()
            }
            NotebookDoc(
                kind = parseEnum(m.kind, NoteKind.NOTEBOOK),
                defaultTemplate = m.defaultTemplate?.toModel() ?: TemplateSpec(),
                cover = parseEnum(m.cover, CoverStyle.NONE),
                customCoverId = m.customCoverId,
                pages = pages,
                outlines = m.outlines,
                audioClips = m.audioClips,
                assets = assets,
                turnHorizontal = m.turnHorizontal,
                twoPageSpread = m.twoPageSpread,
                allTapeRevealed = m.allTapeRevealed,
                autoAddPage = m.autoAddPage,
                smartDarkInversion = m.smartDarkInversion,
                lockPinHash = m.lockPinHash
            )
        }
    }

    private fun TemplateSpec.toDto() = TemplateDto(
        template = template.name.lowercase(),
        spacing = spacing,
        patternColor = ColorHex.format(patternColor),
        paperColor = ColorHex.format(paperColor),
        pageSize = pageSize.name,
        orientation = orientation.name,
        customTemplateId = customTemplateId
    )

    private fun TemplateDto.toModel() = TemplateSpec(
        template = parseEnum(template, PageTemplate.PLAIN),
        spacing = spacing.coerceIn(TemplateSpec.MIN_SPACING, TemplateSpec.MAX_SPACING),
        patternColor = runCatching { ColorHex.parse(patternColor) }.getOrDefault(TemplateSpec.DEFAULT_PATTERN_COLOR),
        paperColor = runCatching { ColorHex.parse(paperColor) }.getOrDefault(TemplateSpec.DEFAULT_PAPER_COLOR),
        pageSize = parseEnum(pageSize, PageSize.A4),
        orientation = parseEnum(orientation, PageOrientation.PORTRAIT),
        customTemplateId = customTemplateId
    )

    private fun Page.toDto() = PageDto(
        width = width,
        height = height,
        template = template.name.lowercase(),
        patternSpacing = patternSpacing,
        patternColor = ColorHex.format(patternColor),
        paperColor = ColorHex.format(paperColor),
        backgroundAsset = backgroundAsset,
        pdfAssetPath = pdfAssetPath,
        pdfPageIndex = pdfPageIndex,
        strokes = strokes.map { it.toDto() },
        objects = objects.map { it.toDto() },
        layers = layers.map { PageLayerDto(it.id, it.name, it.visible, it.locked) },
        activeLayerId = activeLayerId,
        bookmarked = bookmarked,
        extractedText = extractedText,
        ocrText = ocrText,
        imageOcrText = imageOcrText,
        isCover = isCover,
        coverStyle = coverStyle.name.lowercase()
    )

    private fun Stroke.toDto() = StrokeDto(
        tool = tool.name.lowercase(),
        color = ColorHex.format(color),
        width = width,
        points = points.map { PointDto(it.x, it.y, it.pressure) },
        layerId = layerId,
        style = style.name.lowercase(),
        opacity = opacity,
        revealed = revealed,
        roundCap = roundCap,
        feather = feather,
        tapePattern = tapePattern.name.lowercase(),
        isRectTape = isRectTape,
        eraserTarget = eraserTarget.name.lowercase(),
        masks = masks.map { m -> EraserMaskDto(m.points.map { PointDto(it.x, it.y, it.pressure) }, m.width) },
        audioClipId = audioClipId,
        audioTimeMs = audioTimeMs
    )

    private fun PageObject.toDto() = PageObjectDto(
        id = id,
        kind = kind.name.lowercase(),
        x = x, y = y, width = width, height = height,
        text = text,
        color = ColorHex.format(color),
        bgColor = ColorHex.format(bgColor),
        fontSize = fontSize,
        bold = bold,
        italic = italic,
        underline = underline,
        strikethrough = strikethrough,
        assetPath = assetPath,
        stickerId = stickerId,
        linkUrl = linkUrl,
        linkPageIndex = linkPageIndex,
        collapsed = collapsed,
        isBookmark = isBookmark,
        rotation = rotation,
        shapeType = shapeType,
        fillColor = ColorHex.format(fillColor),
        gradientEndColor = ColorHex.format(gradientEndColor),
        fillGradientAngle = fillGradientAngle,
        borderGradientEndColor = ColorHex.format(borderGradientEndColor),
        borderGradientAngle = borderGradientAngle,
        strokeWidth = strokeWidth,
        hasShadow = hasShadow,
        masks = masks.map { m -> EraserMaskDto(m.points.map { PointDto(it.x, it.y, it.pressure) }, m.width) },
        layerId = layerId,
        svgMarkup = svgMarkup,
        aboveInk = aboveInk
    )

    private fun PageDto.toModel(): Page {
        val modelLayers = layers.map { PageLayer(it.id, it.name, it.visible, it.locked) }
            .ifEmpty { listOf(PageLayer()) }
        return Page(
            strokes = strokes.map { it.toModel() },
            width = width.takeIf { it > 0f } ?: Page.WIDTH,
            height = height.takeIf { it > 0f } ?: Page.HEIGHT,
            template = parseEnum(template, PageTemplate.PLAIN),
            patternSpacing = patternSpacing.coerceIn(TemplateSpec.MIN_SPACING, TemplateSpec.MAX_SPACING),
            patternColor = runCatching { ColorHex.parse(patternColor) }.getOrDefault(TemplateSpec.DEFAULT_PATTERN_COLOR),
            paperColor = runCatching { ColorHex.parse(paperColor) }.getOrDefault(TemplateSpec.DEFAULT_PAPER_COLOR),
            backgroundAsset = backgroundAsset,
            pdfAssetPath = pdfAssetPath,
            pdfPageIndex = pdfPageIndex,
            objects = objects.map { it.toModel() },
            layers = modelLayers,
            activeLayerId = activeLayerId.takeIf { id -> id.isNotBlank() && modelLayers.any { it.id == id } }
                ?: modelLayers.first().id,
            bookmarked = bookmarked,
            extractedText = extractedText,
            ocrText = ocrText,
            imageOcrText = imageOcrText,
            isCover = isCover,
            coverStyle = parseEnum(coverStyle, CoverStyle.NONE)
        )
    }

    private fun StrokeDto.toModel() = Stroke(
        points = points.map { Point(it.x, it.y, it.pressure) },
        color = runCatching { ColorHex.parse(color) }.getOrDefault(0xFF111827.toInt()),
        width = width,
        tool = parseEnum(tool, Tool.PEN),
        layerId = layerId.ifBlank { DEFAULT_LAYER_ID },
        style = parseEnum(style, StrokeStyle.SOLID),
        opacity = opacity.coerceIn(0.05f, 1f),
        revealed = revealed,
        roundCap = roundCap,
        feather = feather.coerceIn(0f, 1f),
        tapePattern = parseEnum(tapePattern, TapePattern.STRIPED),
        isRectTape = isRectTape,
        eraserTarget = parseEnum(eraserTarget, EraserTarget.ALL),
        masks = masks.map { m -> EraserMask(m.points.map { Point(it.x, it.y, it.pressure) }, m.width) },
        audioClipId = audioClipId,
        audioTimeMs = audioTimeMs
    )

    private fun PageObjectDto.toModel() = PageObject(
        id = id,
        kind = parseEnum(kind, PageItemKind.TEXT),
        x = x, y = y, width = width, height = height,
        text = text,
        color = runCatching { ColorHex.parse(color) }.getOrDefault(0xFF111827.toInt()),
        bgColor = runCatching { ColorHex.parse(bgColor) }.getOrDefault(0),
        fontSize = fontSize,
        bold = bold,
        italic = italic,
        underline = underline,
        strikethrough = strikethrough,
        assetPath = assetPath,
        stickerId = stickerId,
        linkUrl = linkUrl,
        linkPageIndex = linkPageIndex,
        collapsed = collapsed,
        isBookmark = isBookmark,
        rotation = rotation,
        shapeType = shapeType,
        fillColor = runCatching { ColorHex.parse(fillColor) }.getOrDefault(0),
        gradientEndColor = runCatching { ColorHex.parse(gradientEndColor) }.getOrDefault(0),
        fillGradientAngle = fillGradientAngle,
        borderGradientEndColor = runCatching { ColorHex.parse(borderGradientEndColor) }.getOrDefault(0),
        borderGradientAngle = borderGradientAngle,
        strokeWidth = strokeWidth,
        hasShadow = hasShadow,
        masks = masks.map { m -> EraserMask(m.points.map { Point(it.x, it.y, it.pressure) }, m.width) },
        layerId = layerId.ifBlank { DEFAULT_LAYER_ID },
        svgMarkup = svgMarkup,
        aboveInk = aboveInk
    )

    private inline fun <reified E : Enum<E>> parseEnum(raw: String, fallback: E): E =
        runCatching { enumValueOf<E>(raw.uppercase()) }.getOrDefault(fallback)
}
