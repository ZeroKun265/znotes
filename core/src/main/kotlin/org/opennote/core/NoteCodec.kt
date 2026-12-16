package org.opennote.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Reads and writes .onote files (see docs/FORMAT.md): a ZIP of UTF-8 JSON with a
 * manifest, one numbered file per page, and optional binary assets under assets/.
 * Readers reject a newer version and an unknown format.
 */
object NoteCodec {
    const val FORMAT = "onote"
    const val VERSION = 1

    @Serializable
    private data class PointDto(val x: Float, val y: Float, val pressure: Float)

    @Serializable
    private data class StrokeDto(val tool: String, val color: String, val width: Float, val points: List<PointDto>)

    @Serializable
    private data class TemplateDto(
        val template: String = "plain",
        val spacing: Float = TemplateSpec.DEFAULT_SPACING,
        val patternColor: String = "#FF808080",
        val paperColor: String = "#FFFFFFFF"
    )

    @Serializable
    private data class PageDto(
        val width: Float = Page.WIDTH,
        val height: Float = Page.HEIGHT,
        val template: String = "plain",
        val patternSpacing: Float = TemplateSpec.DEFAULT_SPACING,
        val patternColor: String = "#FF808080",
        val paperColor: String = "#FFFFFFFF",
        val backgroundAsset: String? = null,
        val strokes: List<StrokeDto> = emptyList()
    )

    @Serializable
    private data class ManifestDto(
        val format: String,
        val version: Int,
        val pages: Int,
        val kind: String = "notebook",
        val defaultTemplate: TemplateDto? = null
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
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
                defaultTemplate = doc.defaultTemplate.toDto()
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
                    z.putNextEntry(ZipEntry(cleanPath))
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
                        val num = name.removePrefix("pages/").removeSuffix(".json").toInt()
                        byIndex[num] = json.decodeFromString(PageDto.serializer(), raw.toString(Charsets.UTF_8))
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
                kind = parseKind(m.kind),
                defaultTemplate = m.defaultTemplate?.toModel() ?: TemplateSpec(),
                pages = pages,
                assets = assets
            )
        }
    }

    private fun TemplateSpec.toDto() = TemplateDto(
        template = template.name.lowercase(),
        spacing = spacing,
        patternColor = ColorHex.format(patternColor),
        paperColor = ColorHex.format(paperColor)
    )

    private fun TemplateDto.toModel() = TemplateSpec(
        template = parseTemplate(template),
        spacing = spacing.coerceIn(TemplateSpec.MIN_SPACING, TemplateSpec.MAX_SPACING),
        patternColor = runCatching { ColorHex.parse(patternColor) }.getOrDefault(TemplateSpec.DEFAULT_PATTERN_COLOR),
        paperColor = runCatching { ColorHex.parse(paperColor) }.getOrDefault(TemplateSpec.DEFAULT_PAPER_COLOR)
    )

    private fun Page.toDto() = PageDto(
        width = width,
        height = height,
        template = template.name.lowercase(),
        patternSpacing = patternSpacing,
        patternColor = ColorHex.format(patternColor),
        paperColor = ColorHex.format(paperColor),
        backgroundAsset = backgroundAsset,
        strokes = strokes.map { it.toDto() }
    )

    private fun Stroke.toDto() = StrokeDto(
        tool = tool.name.lowercase(),
        color = ColorHex.format(color),
        width = width,
        points = points.map { PointDto(it.x, it.y, it.pressure) }
    )

    private fun PageDto.toModel() = Page(
        strokes = strokes.map { it.toModel() },
        width = width.takeIf { it > 0f } ?: Page.WIDTH,
        height = height.takeIf { it > 0f } ?: Page.HEIGHT,
        template = parseTemplate(template),
        patternSpacing = patternSpacing.coerceIn(TemplateSpec.MIN_SPACING, TemplateSpec.MAX_SPACING),
        patternColor = runCatching { ColorHex.parse(patternColor) }.getOrDefault(TemplateSpec.DEFAULT_PATTERN_COLOR),
        paperColor = runCatching { ColorHex.parse(paperColor) }.getOrDefault(TemplateSpec.DEFAULT_PAPER_COLOR),
        backgroundAsset = backgroundAsset
    )

    private fun StrokeDto.toModel() = Stroke(
        points = points.map { Point(it.x, it.y, it.pressure) },
        color = ColorHex.parse(color),
        width = width,
        tool = runCatching { Tool.valueOf(tool.uppercase()) }.getOrDefault(Tool.PEN)
    )

    private fun parseTemplate(name: String): PageTemplate =
        runCatching { PageTemplate.valueOf(name.uppercase()) }.getOrDefault(PageTemplate.PLAIN)

    private fun parseKind(name: String): NoteKind =
        runCatching { NoteKind.valueOf(name.uppercase()) }.getOrDefault(NoteKind.NOTEBOOK)
}
