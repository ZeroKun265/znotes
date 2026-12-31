package com.zerokun265.znotes.core

import java.util.Base64
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Pure-Kotlin SVG exporter supporting BOTH single-page SVG and full multi-page
 * notebook SVG (compatible with Inkscape `<inkscape:page>` multi-page documents,
 * Illustrator, Figma, and web browsers).
 *
 * Unifies each page's background (paper fill, cover art, PDF/PNG image, and
 * template pattern) into ONE `<g id="background">` layer, exports all 10 Shape
 * geometries with angled fill/border gradients, and preserves non-destructive
 * `<mask>` eraser cutouts.
 */
object SvgExporter {

    private const val PAGE_GAP = 40f

    fun exportPage(
        doc: NotebookDoc,
        pageIndex: Int,
        highlighterBlendMode: HighlighterBlendMode = HighlighterBlendMode.NORMAL,
        includeAnnotations: Boolean = true,
        includePattern: Boolean = true,
        includePdfBackground: Boolean = true,
        pdfPagePngLookup: (Int) -> ByteArray? = { null }
    ): String {
        val safeIdx = pageIndex.coerceIn(0, (doc.pages.size - 1).coerceAtLeast(0))
        val page = doc.pages.getOrElse(safeIdx) { Page() }
        val defs = StringBuilder()
        val body = StringBuilder(8192)
        renderPageContent(
            doc = doc,
            page = page,
            pageIndex = safeIdx,
            idPrefix = "",
            highlighterBlendMode = highlighterBlendMode,
            includeAnnotations = includeAnnotations,
            includePattern = includePattern,
            includePdfBackground = includePdfBackground,
            pdfBgBytes = if (includePdfBackground) pdfPagePngLookup(safeIdx) else null,
            defs = defs,
            body = body
        )
        val w = fmt(page.width)
        val h = fmt(page.height)
        val sb = StringBuilder(defs.length + body.length + 512)
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        sb.append("""<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" viewBox="0 0 $w $h" width="$w" height="$h">""").append('\n')
        if (defs.isNotEmpty()) {
            sb.append("  <defs>\n").append(defs).append("  </defs>\n")
        }
        sb.append(body)
        sb.append("</svg>\n")
        return sb.toString()
    }

    /**
     * Exports ALL pages of [doc] into a single multi-page SVG document.
     * Emits `<inkscape:page>` metadata so Inkscape opens each page natively,
     * and stacks `<g id="page-N">` groups vertically so browsers & other editors
     * render every page cleanly from top to bottom.
     */
    fun exportDocument(
        doc: NotebookDoc,
        highlighterBlendMode: HighlighterBlendMode = HighlighterBlendMode.NORMAL,
        pageIndices: List<Int>? = null,
        includeAnnotations: Boolean = true,
        includePattern: Boolean = true,
        includePdfBackground: Boolean = true,
        pdfPagePngLookup: (Int) -> ByteArray? = { null }
    ): String {
        val allPages = doc.pages.ifEmpty { listOf(Page()) }
        val selectedIndices = (pageIndices?.filter { it in allPages.indices }?.ifEmpty { null })
            ?: allPages.indices.toList()
        val pages = selectedIndices.map { it to allPages[it] }
        val maxW = pages.maxOf { it.second.width }.coerceAtLeast(100f)
        val defs = StringBuilder()
        val namedView = StringBuilder()
        val body = StringBuilder(pages.size * 6144)

        var yCursor = 0f
        pages.forEachIndexed { outPos, (origIdx, page) ->
            val xOff = (maxW - page.width) * 0.5f
            namedView.append(
                """    <inkscape:page x="${fmt(xOff)}" y="${fmt(yCursor)}" width="${fmt(page.width)}" height="${fmt(page.height)}" id="inkscape_page_${outPos + 1}"/>"""
            ).append('\n')

            val pageBody = StringBuilder(4096)
            renderPageContent(
                doc = doc,
                page = page,
                pageIndex = origIdx,
                idPrefix = "p${outPos}_",
                highlighterBlendMode = highlighterBlendMode,
                includeAnnotations = includeAnnotations,
                includePattern = includePattern,
                includePdfBackground = includePdfBackground,
                pdfBgBytes = if (includePdfBackground) pdfPagePngLookup(origIdx) else null,
                defs = defs,
                body = pageBody
            )

            body.append("""  <g id="page-${outPos + 1}" transform="translate(${fmt(xOff)}, ${fmt(yCursor)})">""").append('\n')
            body.append(pageBody)
            body.append("  </g>\n")
            yCursor += page.height + PAGE_GAP
        }
        val totalH = (yCursor - PAGE_GAP).coerceAtLeast(100f)

        val sb = StringBuilder(defs.length + namedView.length + body.length + 768)
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        sb.append(
            """<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" xmlns:inkscape="http://www.inkscape.org/namespaces/inkscape" xmlns:sodipodi="http://sodipodi.sourceforge.net/DTD/sodipodi-0.dtd" viewBox="0 0 ${fmt(maxW)} ${fmt(totalH)}" width="${fmt(maxW)}" height="${fmt(totalH)}">"""
        ).append('\n')
        sb.append("  <sodipodi:namedview>\n").append(namedView).append("  </sodipodi:namedview>\n")
        if (defs.isNotEmpty()) {
            sb.append("  <defs>\n").append(defs).append("  </defs>\n")
        }
        sb.append(body)
        sb.append("</svg>\n")
        return sb.toString()
    }

    private fun renderPageContent(
        doc: NotebookDoc,
        page: Page,
        @Suppress("UNUSED_PARAMETER") pageIndex: Int,
        idPrefix: String,
        highlighterBlendMode: HighlighterBlendMode,
        includeAnnotations: Boolean,
        includePattern: Boolean,
        includePdfBackground: Boolean,
        pdfBgBytes: ByteArray?,
        defs: StringBuilder,
        body: StringBuilder
    ) {
        val dark = doc.smartDarkInversion
        val w = fmt(page.width)
        val h = fmt(page.height)
        val clipId = "${idPrefix}page_clip"
        defs.append("""    <clipPath id="$clipId"><rect x="0" y="0" width="$w" height="$h"/></clipPath>""").append('\n')

        val patColor = if (dark) SmartDarkColors.invertInk(page.patternColor) else page.patternColor
        val patHex = cssHex(patColor)
        val step = page.patternSpacing.coerceAtLeast(8f)
        val bgPatternId = if (!page.isCover && includePattern) buildBgPatternDef(defs, "${idPrefix}bg-pattern", page.template, step, patHex) else null

        val visibleLayers = page.layers.filter { it.visible }
        val tapePatternIds = LinkedHashMap<Pair<Int, TapePattern>, String>()
        val strokeMaskMap = HashMap<Pair<String, Int>, String>()
        val maskCache = LinkedHashMap<List<EraserMask>, String>()

        visibleLayers.forEach { layer ->
            val layerStrokes = page.strokes.filter { it.layerId == layer.id }
            layerStrokes.forEachIndexed { idx, s ->
                if (s.tool == Tool.TAPE && !(s.revealed || doc.allTapeRevealed)) {
                    val key = s.color to s.tapePattern
                    if (key !in tapePatternIds) {
                        val id = "${idPrefix}tape_pat_${tapePatternIds.size}"
                        tapePatternIds[key] = id
                        buildTapePatternDef(defs, id, s.color, s.tapePattern)
                    }
                }
                if (s.tool != Tool.ERASER) {
                    val combinedMasks = ArrayList<EraserMask>(s.masks.size)
                    combinedMasks.addAll(s.masks)
                    for (j in (idx + 1) until layerStrokes.size) {
                        val m = layerStrokes[j]
                        if (m.tool != Tool.ERASER) continue
                        val applies = when (m.eraserTarget) {
                            EraserTarget.ALL -> s.tool != Tool.TAPE
                            EraserTarget.HIGHLIGHTER -> s.tool == Tool.HIGHLIGHTER
                            EraserTarget.TAPE -> s.tool == Tool.TAPE
                            EraserTarget.SHAPES -> false
                        }
                        if (applies) combinedMasks.add(EraserMask(m.points, m.width))
                    }
                    if (combinedMasks.isNotEmpty()) {
                        val maskId = maskCache.getOrPut(combinedMasks) {
                            val id = "${idPrefix}erase_mask_${maskCache.size}"
                            defs.append("""    <mask id="$id" maskUnits="userSpaceOnUse">""").append('\n')
                            defs.append("""      <rect x="0" y="0" width="$w" height="$h" fill="white"/>""").append('\n')
                            combinedMasks.forEach { ms ->
                                if (ms.points.isNotEmpty()) {
                                    val md = buildSmoothPathData(ms.points)
                                    defs.append("""      <path d="$md" fill="none" stroke="black" stroke-width="${fmt(ms.width)}" stroke-linecap="round" stroke-linejoin="round"/>""").append('\n')
                                }
                            }
                            defs.append("    </mask>\n")
                            id
                        }
                        strokeMaskMap[layer.id to idx] = maskId
                    }
                }
            }
        }

        val bgGroupId = if (idPrefix.isEmpty()) "background" else "${idPrefix}background"
        body.append("""  <g id="$bgGroupId" clip-path="url(#$clipId)">""").append('\n')
        val coverImgBytes = if (page.isCover) page.backgroundAsset?.let { doc.assets[it] } else null
        if (page.isCover && coverImgBytes != null && coverImgBytes.isNotEmpty()) {
            val b64 = Base64.getEncoder().encodeToString(coverImgBytes)
            val dataUri = "data:image/png;base64,$b64"
            body.append("""    <image x="0" y="0" width="$w" height="$h" preserveAspectRatio="none" href="$dataUri" xlink:href="$dataUri"/>""").append('\n')
        } else if (page.isCover && page.coverStyle != CoverStyle.NONE) {
            appendCoverBackground(body, page)
        } else {
            val paperColor = if (dark) SmartDarkColors.invertPaper(page.paperColor) else page.paperColor
            body.append("""    <rect x="0" y="0" width="$w" height="$h" fill="${cssHex(paperColor)}"/>""").append('\n')
            val bgBytes = if (includePdfBackground) {
                pdfBgBytes ?: page.backgroundAsset?.let { doc.assets[it] }
            } else {
                // Keep non-PDF custom template background only if includePattern is true
                if (includePattern) page.backgroundAsset?.let { doc.assets[it] } else null
            }
            if (bgBytes != null && bgBytes.isNotEmpty()) {
                val b64 = Base64.getEncoder().encodeToString(bgBytes)
                val dataUri = "data:image/png;base64,$b64"
                body.append("""    <image x="0" y="0" width="$w" height="$h" preserveAspectRatio="none" href="$dataUri" xlink:href="$dataUri"/>""").append('\n')
            }
            if (includePattern) {
                appendTemplateBackground(body, page, bgPatternId, patHex, step)
            }
        }
        body.append("  </g>\n")

        if (!includeAnnotations) return

        var gradCounter = 0
        visibleLayers.forEach { layer ->
            val lid = xmlEscape("$idPrefix${layer.id}")
            body.append("""  <g id="$lid" data-name="${xmlEscape(layer.name)}" clip-path="url(#$clipId)">""").append('\n')
            val layerObjects = page.objects.filter { it.layerId == layer.id }
            val layerStrokes = page.strokes.filter { it.layerId == layer.id }

            // Pass 1: Images, stickers, shapes, sticky notes, links (!aboveInk)
            layerObjects.filter { !it.aboveInk && it.kind != PageItemKind.TEXT && it.kind != PageItemKind.LATEX }.forEach { obj ->
                gradCounter = appendObject(body, defs, doc, obj, dark, idPrefix, gradCounter)
            }
            // Pass 2: Highlighters
            layerStrokes.forEachIndexed { idx, stroke ->
                if (stroke.tool == Tool.HIGHLIGHTER) {
                    val maskId = strokeMaskMap[layer.id to idx]
                    appendStroke(body, stroke, dark, doc.allTapeRevealed, highlighterBlendMode, tapePatternIds, maskId)
                }
            }
            // Pass 3: LaTeX & Text boxes (!aboveInk)
            layerObjects.filter { !it.aboveInk && (it.kind == PageItemKind.TEXT || it.kind == PageItemKind.LATEX) }.forEach { obj ->
                gradCounter = appendObject(body, defs, doc, obj, dark, idPrefix, gradCounter)
            }
            // Pass 4: Pen / Ink strokes
            layerStrokes.forEachIndexed { idx, stroke ->
                if (stroke.tool != Tool.ERASER && stroke.tool != Tool.HIGHLIGHTER && stroke.tool != Tool.TAPE) {
                    val maskId = strokeMaskMap[layer.id to idx]
                    appendStroke(body, stroke, dark, doc.allTapeRevealed, highlighterBlendMode, tapePatternIds, maskId)
                }
            }
            // Pass 5: Explicitly above-ink objects
            layerObjects.filter { it.aboveInk }.forEach { obj ->
                gradCounter = appendObject(body, defs, doc, obj, dark, idPrefix, gradCounter)
            }
            // Pass 6: Study Tape (topmost)
            layerStrokes.forEachIndexed { idx, stroke ->
                if (stroke.tool == Tool.TAPE) {
                    val maskId = strokeMaskMap[layer.id to idx]
                    appendStroke(body, stroke, dark, doc.allTapeRevealed, highlighterBlendMode, tapePatternIds, maskId)
                }
            }
            body.append("  </g>\n")
        }
    }

    private fun buildBgPatternDef(defs: StringBuilder, id: String, template: PageTemplate, step: Float, patHex: String): String? {
        val s = fmt(step)
        return when (template) {
            PageTemplate.DOTS -> {
                defs.append("""    <pattern id="$id" width="$s" height="$s" patternUnits="userSpaceOnUse">""").append('\n')
                defs.append("""      <circle cx="${fmt(step * 0.5f)}" cy="${fmt(step * 0.5f)}" r="1.6" fill="$patHex"/>""").append('\n')
                defs.append("    </pattern>\n")
                id
            }
            PageTemplate.GRID, PageTemplate.CORNELL_GRID -> {
                defs.append("""    <pattern id="$id" width="$s" height="$s" patternUnits="userSpaceOnUse">""").append('\n')
                defs.append("""      <path d="M $s 0 L 0 0 0 $s" fill="none" stroke="$patHex" stroke-width="1.1"/>""").append('\n')
                defs.append("    </pattern>\n")
                id
            }
            PageTemplate.RULE, PageTemplate.CORNELL_RULE, PageTemplate.WEEKLY -> {
                defs.append("""    <pattern id="$id" width="$s" height="$s" patternUnits="userSpaceOnUse">""").append('\n')
                defs.append("""      <line x1="0" y1="$s" x2="$s" y2="$s" stroke="$patHex" stroke-width="1.1"/>""").append('\n')
                defs.append("    </pattern>\n")
                id
            }
            PageTemplate.PLAIN, PageTemplate.STAFF -> null
        }
    }

    private fun appendCoverBackground(sb: StringBuilder, page: Page) {
        val main = runCatching { ColorHex.parse(page.coverStyle.colorHex) }.getOrDefault(page.paperColor)
        val acc = runCatching { ColorHex.parse(page.coverStyle.accentHex) }.getOrDefault(0xFF334155.toInt())
        val spineW = (page.width * 0.085f).coerceIn(50f, 110f)
        val plateL = spineW + (page.width - spineW) * 0.14f
        val plateW = page.width - spineW - (page.width - spineW) * 0.28f
        val plateT = page.height * 0.22f
        val plateH = page.height * 0.20f
        sb.append("""    <rect x="0" y="0" width="${fmt(page.width)}" height="${fmt(page.height)}" fill="${cssHex(main)}"/>""").append('\n')
        sb.append("""    <rect x="0" y="0" width="${fmt(spineW)}" height="${fmt(page.height)}" fill="${cssHex(acc)}"/>""").append('\n')
        sb.append("""    <rect x="${fmt(plateL)}" y="${fmt(plateT)}" width="${fmt(plateW)}" height="${fmt(plateH)}" rx="24" fill="#FFFFFF" fill-opacity="0.22" stroke="${cssHex(acc)}" stroke-width="3"/>""").append('\n')
    }

    private fun appendTemplateBackground(sb: StringBuilder, page: Page, patId: String?, patHex: String, step: Float) {
        val w = page.width; val h = page.height
        when (page.template) {
            PageTemplate.PLAIN -> Unit
            PageTemplate.DOTS, PageTemplate.GRID, PageTemplate.RULE -> if (patId != null) {
                sb.append("""    <rect x="0" y="0" width="${fmt(w)}" height="${fmt(h)}" fill="url(#$patId)"/>""").append('\n')
            }
            PageTemplate.CORNELL_RULE, PageTemplate.CORNELL_GRID -> {
                val cueX = w * 0.26f; val headerY = h * 0.08f; val summaryY = h * 0.84f
                if (patId != null) {
                    sb.append("""    <rect x="0" y="${fmt(headerY)}" width="${fmt(w)}" height="${fmt(summaryY - headerY)}" fill="url(#$patId)"/>""").append('\n')
                }
                sb.append("""    <path d="M ${fmt(cueX)} ${fmt(headerY)} V ${fmt(summaryY)} M 0 ${fmt(headerY)} H ${fmt(w)} M 0 ${fmt(summaryY)} H ${fmt(w)}" fill="none" stroke="$patHex" stroke-width="2"/>""").append('\n')
            }
            PageTemplate.STAFF -> {
                val d = StringBuilder()
                val lineGap = (step * 0.38f).coerceAtLeast(8f)
                val staffGap = lineGap * 8.5f
                var y = staffGap * 0.55f
                while (y + lineGap * 4 <= h - 20f) {
                    for (s in 0 until 5) {
                        val ly = y + s * lineGap
                        d.append("M 32 ${fmt(ly)} H ${fmt(w - 32f)} ")
                    }
                    y += staffGap
                }
                if (d.isNotEmpty()) {
                    sb.append("""    <path d="${d.toString().trim()}" fill="none" stroke="$patHex" stroke-width="1.1"/>""").append('\n')
                }
            }
            PageTemplate.WEEKLY -> {
                if (patId != null) {
                    sb.append("""    <rect x="0" y="0" width="${fmt(w)}" height="${fmt(h)}" fill="url(#$patId)"/>""").append('\n')
                }
                val cw = w / 2f; val rh = h / 4f
                val d = "M ${fmt(cw)} 0 V ${fmt(h)} M 0 ${fmt(rh)} H ${fmt(w)} M 0 ${fmt(rh * 2)} H ${fmt(w)} M 0 ${fmt(rh * 3)} H ${fmt(w)}"
                sb.append("""    <path d="$d" fill="none" stroke="$patHex" stroke-width="1.8"/>""").append('\n')
            }
        }
    }

    private fun buildTapePatternDef(defs: StringBuilder, id: String, color: Int, pattern: TapePattern) {
        val baseHex = cssHex(color)
        val r = (color ushr 16) and 0xFF; val g = (color ushr 8) and 0xFF; val b = color and 0xFF
        val lum = (r * 299 + g * 587 + b * 114) / 1000
        val motifHex = if (lum > 155) {
            cssHex(((0xFF shl 24) or ((r * 0.78f).toInt() shl 16) or ((g * 0.78f).toInt() shl 8) or (b * 0.78f).toInt()))
        } else {
            cssHex(((0xFF shl 24) or ((r + 65).coerceAtMost(255) shl 16) or ((g + 65).coerceAtMost(255) shl 8) or (b + 65).coerceAtMost(255)))
        }
        defs.append("""    <pattern id="$id" width="32" height="32" patternUnits="userSpaceOnUse">""").append('\n')
        defs.append("""      <rect width="32" height="32" fill="$baseHex"/>""").append('\n')
        when (pattern) {
            TapePattern.SOLID -> Unit
            TapePattern.STRIPED -> defs.append("""      <path d="M -8 8 L 8 -8 M 0 32 L 32 0 M 24 40 L 40 24" stroke="$motifHex" stroke-width="6"/>""").append('\n')
            TapePattern.DOTS -> defs.append("""      <circle cx="8" cy="8" r="3" fill="$motifHex"/><circle cx="24" cy="24" r="3" fill="$motifHex"/>""").append('\n')
            TapePattern.GRID -> defs.append("""      <path d="M 16 0 V 32 M 0 16 H 32" stroke="$motifHex" stroke-width="2"/>""").append('\n')
            TapePattern.CHECKER -> defs.append("""      <rect x="0" y="0" width="16" height="16" fill="$motifHex"/><rect x="16" y="16" width="16" height="16" fill="$motifHex"/>""").append('\n')
            TapePattern.WAVY -> defs.append("""      <path d="M 0 16 Q 8 6 16 16 T 32 16" fill="none" stroke="$motifHex" stroke-width="3"/>""").append('\n')
        }
        defs.append("    </pattern>\n")
    }

    private fun appendObject(
        sb: StringBuilder,
        defs: StringBuilder,
        doc: NotebookDoc,
        obj: PageObject,
        dark: Boolean,
        idPrefix: String,
        gradCounterIn: Int
    ): Int {
        var gradCounter = gradCounterIn
        if (obj.kind == PageItemKind.IMAGE || (obj.kind == PageItemKind.STICKER && obj.assetPath != null)) {
            val bytes = obj.assetPath?.let { doc.assets[it] } ?: return gradCounter
            val ew = obj.effectiveWidth(); val eh = obj.effectiveHeight()
            val rotated = abs(obj.rotation) > 0.05f
            if (rotated) {
                sb.append("""    <g transform="rotate(${fmt(obj.rotation)} ${fmt(obj.x + ew * 0.5f)} ${fmt(obj.y + eh * 0.5f)})">""").append('\n')
            }
            val b64 = Base64.getEncoder().encodeToString(bytes)
            val dataUri = "data:image/png;base64,$b64"
            sb.append("""    <image x="${fmt(obj.x)}" y="${fmt(obj.y)}" width="${fmt(ew)}" height="${fmt(eh)}" preserveAspectRatio="none" href="$dataUri" xlink:href="$dataUri"/>""").append('\n')
            if (rotated) sb.append("    </g>\n")
            return gradCounter
        }

        val ew = obj.effectiveWidth()
        val eh = obj.effectiveHeight()
        val rotated = abs(obj.rotation) > 0.05f
        val hasShapeMasks = obj.kind == PageItemKind.SHAPE && obj.masks.isNotEmpty()
        var shapeMaskId: String? = null
        if (hasShapeMasks) {
            val mid = "${idPrefix}shape_mask_${gradCounter++}"
            shapeMaskId = mid
            defs.append("""    <mask id="$mid" maskUnits="userSpaceOnUse">""").append('\n')
            defs.append("""      <rect x="-10000" y="-10000" width="30000" height="30000" fill="white"/>""").append('\n')
            obj.masks.forEach { m ->
                if (m.points.isNotEmpty()) {
                    val md = buildSmoothPathData(m.points)
                    defs.append("""      <path d="$md" fill="none" stroke="black" stroke-width="${fmt(m.width)}" stroke-linecap="round" stroke-linejoin="round"/>""").append('\n')
                }
            }
            defs.append("    </mask>\n")
            sb.append("""    <g mask="url(#$mid)">""").append('\n')
        }
        if (rotated) {
            val cx = fmt(obj.x + ew * 0.5f)
            val cy = fmt(obj.y + eh * 0.5f)
            sb.append("""    <g transform="rotate(${fmt(obj.rotation)} $cx $cy)">""").append('\n')
        }
        when (obj.kind) {
            PageItemKind.IMAGE -> Unit
            PageItemKind.TEXT -> {
                val c = if (dark && obj.bgColor == 0) SmartDarkColors.invertInk(obj.color) else obj.color
                if (obj.bgColor != 0) {
                    sb.append("""    <rect x="${fmt(obj.x)}" y="${fmt(obj.y)}" width="${fmt(ew)}" height="${fmt(eh)}" rx="10" fill="${cssHex(obj.bgColor)}" fill-opacity="${fmt(alphaFrac(obj.bgColor))}"/>""").append('\n')
                }
                appendSvgText(sb, obj.text, obj.x + 4f, obj.y + obj.fontSize, obj.fontSize, c, obj.bold, obj.italic, obj.underline, obj.strikethrough)
            }
            PageItemKind.STICKY_NOTE -> {
                val bg = if (obj.bgColor != 0) obj.bgColor else 0xFFFFF59D.toInt()
                val x0 = obj.x; val y0 = obj.y; val x1 = x0 + ew; val y1 = y0 + eh
                if (obj.isBookmark) {
                    val tip = (eh * 0.44f).coerceAtMost(ew * 0.34f)
                    val midY = (y0 + y1) * 0.5f
                    fun arrowPts(dx: Float, dy: Float) =
                        "${fmt(x0 + dx)},${fmt(y0 + dy)} ${fmt(x1 - tip + dx)},${fmt(y0 + dy)} ${fmt(x1 + dx)},${fmt(midY + dy)} ${fmt(x1 - tip + dx)},${fmt(y1 + dy)} ${fmt(x0 + dx)},${fmt(y1 + dy)}"
                    val leftW = (ew * 0.08f).coerceIn(10f, 18f)
                    sb.append("""    <g>""").append('\n')
                    sb.append("""      <polygon points="${arrowPts(3f, 5f)}" fill="#000000" fill-opacity="0.16"/>""").append('\n')
                    sb.append("""      <polygon points="${arrowPts(0f, 0f)}" fill="${cssHex(bg)}"/>""").append('\n')
                    sb.append("""      <rect x="${fmt(x0)}" y="${fmt(y0)}" width="${fmt(leftW)}" height="${fmt(eh)}" fill="${cssHex(darkenColor(bg, 0.82f))}"/>""").append('\n')
                    sb.append("""      <polygon points="${arrowPts(0f, 0f)}" fill="none" stroke="${cssHex(darkenColor(bg, 0.68f))}" stroke-width="2" stroke-linejoin="round"/>""").append('\n')
                    if (!obj.collapsed && obj.text.isNotBlank()) {
                        val fs = obj.fontSize.coerceAtLeast(14f)
                        val lines = obj.text.split('\n')
                        val blockH = lines.size * fs * 1.25f
                        val startY = y0 + ((eh - blockH) * 0.5f).coerceAtLeast(6f) + fs * 0.88f
                        appendSvgText(sb, obj.text, x0 + leftW + 10f, startY, fs, obj.color, obj.bold, obj.italic, obj.underline, obj.strikethrough)
                    }
                    sb.append("    </g>\n")
                } else if (obj.collapsed) {
                    sb.append("""    <g>""").append('\n')
                    sb.append("""      <rect x="${fmt(x0 + 3f)}" y="${fmt(y0 + 4f)}" width="${fmt(ew)}" height="${fmt(eh)}" rx="8" fill="#000000" fill-opacity="0.16"/>""").append('\n')
                    sb.append("""      <rect x="${fmt(x0)}" y="${fmt(y0)}" width="${fmt(ew)}" height="${fmt(eh)}" rx="8" fill="${cssHex(bg)}"/>""").append('\n')
                    sb.append("""      <rect x="${fmt(x0)}" y="${fmt(y0)}" width="${fmt(ew)}" height="11" rx="8" fill="${cssHex(darkenColor(bg, 0.85f))}"/>""").append('\n')
                    sb.append("""      <rect x="${fmt(x0)}" y="${fmt(y0)}" width="${fmt(ew)}" height="${fmt(eh)}" rx="8" fill="none" stroke="${cssHex(darkenColor(bg, 0.68f))}" stroke-width="1.8"/>""").append('\n')
                    sb.append("    </g>\n")
                } else {
                    val hdrH = 26f.coerceAtMost(eh * 0.45f)
                    val r = 14f.coerceAtMost(hdrH * 0.5f)
                    val hdrPath = "M ${fmt(x0)} ${fmt(y0 + hdrH)} L ${fmt(x0)} ${fmt(y0 + r)} Q ${fmt(x0)} ${fmt(y0)} ${fmt(x0 + r)} ${fmt(y0)} " +
                        "L ${fmt(x1 - r)} ${fmt(y0)} Q ${fmt(x1)} ${fmt(y0)} ${fmt(x1)} ${fmt(y0 + r)} L ${fmt(x1)} ${fmt(y0 + hdrH)} Z"
                    sb.append("""    <g>""").append('\n')
                    sb.append("""      <rect x="${fmt(x0 + 4f)}" y="${fmt(y0 + 6f)}" width="${fmt(ew)}" height="${fmt(eh)}" rx="14" fill="#000000" fill-opacity="0.16"/>""").append('\n')
                    sb.append("""      <rect x="${fmt(x0)}" y="${fmt(y0)}" width="${fmt(ew)}" height="${fmt(eh)}" rx="14" fill="${cssHex(bg)}"/>""").append('\n')
                    sb.append("""      <path d="$hdrPath" fill="${cssHex(darkenColor(bg, 0.88f))}"/>""").append('\n')
                    sb.append("""      <rect x="${fmt(x0)}" y="${fmt(y0)}" width="${fmt(ew)}" height="${fmt(eh)}" rx="14" fill="none" stroke="${cssHex(darkenColor(bg, 0.72f))}" stroke-width="1.6"/>""").append('\n')
                    if (obj.text.isNotBlank()) {
                        val fs = obj.fontSize.coerceAtLeast(14f)
                        appendSvgText(sb, obj.text, x0 + 14f, y0 + hdrH + 8f + fs * 0.88f, fs, obj.color, obj.bold, obj.italic, obj.underline, obj.strikethrough)
                    }
                    sb.append("    </g>\n")
                }
            }
            PageItemKind.LINK -> {
                val accent = if (obj.color != 0) obj.color else 0xFF2563EB.toInt()
                sb.append("""    <rect x="${fmt(obj.x)}" y="${fmt(obj.y)}" width="${fmt(ew)}" height="${fmt(eh)}" rx="14" fill="${cssHex(accent)}" fill-opacity="0.12" stroke="${cssHex(accent)}" stroke-width="2"/>""").append('\n')
                appendSvgText(sb, obj.text.ifBlank { obj.linkUrl ?: "Link" }, obj.x + 12f, obj.y + eh * 0.62f, obj.fontSize.coerceIn(16f, 34f), accent, bold = true, italic = false, underline = true, strike = false)
            }
            PageItemKind.STICKER -> {
                val c = if (dark) SmartDarkColors.invertInk(obj.color) else obj.color
                appendStickerSvg(sb, obj.stickerId.orEmpty(), obj.x, obj.y, ew, eh, c)
            }
            PageItemKind.SHAPE -> {
                val fillAttr: String
                val fillOpacityAttr: String
                if (obj.gradientEndColor != 0) {
                    val gid = "${idPrefix}grad_${gradCounter++}"
                    val startC = if (obj.fillColor != 0) obj.fillColor else obj.color
                    appendLinearGradDef(defs, gid, obj.fillGradientAngle, startC, obj.gradientEndColor)
                    fillAttr = "url(#$gid)"
                    fillOpacityAttr = ""
                } else if (obj.fillColor != 0) {
                    fillAttr = cssHex(obj.fillColor)
                    fillOpacityAttr = """ fill-opacity="${fmt(alphaFrac(obj.fillColor))}""""
                } else {
                    fillAttr = "none"
                    fillOpacityAttr = ""
                }

                val strokeAttr: String
                val strokeOpacityAttr: String
                if (obj.strokeWidth > 0.2f) {
                    val startB = if (dark) SmartDarkColors.invertInk(obj.color) else obj.color
                    if (obj.borderGradientEndColor != 0) {
                        val bgid = "${idPrefix}grad_${gradCounter++}"
                        val endB = if (dark) SmartDarkColors.invertInk(obj.borderGradientEndColor) else obj.borderGradientEndColor
                        appendLinearGradDef(defs, bgid, obj.borderGradientAngle, startB, endB)
                        strokeAttr = "url(#$bgid)"
                        strokeOpacityAttr = ""
                    } else {
                        strokeAttr = cssHex(startB)
                        val sa = alphaFrac(startB)
                        strokeOpacityAttr = if (sa < 0.999f) """ stroke-opacity="${fmt(sa)}"""" else ""
                    }
                } else {
                    strokeAttr = "none"
                    strokeOpacityAttr = ""
                }

                val d = buildShapeSvgPath(obj.shapeType ?: "rectangle", obj.x, obj.y, ew, eh)
                sb.append("""    <path d="$d" fill="$fillAttr"$fillOpacityAttr stroke="$strokeAttr"$strokeOpacityAttr stroke-width="${fmt(obj.strokeWidth)}" stroke-linejoin="round" stroke-linecap="round"/>""").append('\n')
            }
            PageItemKind.LATEX -> {
                val inkColor = if (dark) SmartDarkColors.invertInk(obj.color) else obj.color
                val svg = obj.svgMarkup?.trim()
                if (!svg.isNullOrEmpty() && svg.contains("<svg", ignoreCase = true)) {
                    val vbMatch = Regex("""viewBox\s*=\s*"([^"]+)"""").find(svg)
                    val svgTagStart = svg.indexOf("<svg", ignoreCase = true)
                    val innerStart = if (svgTagStart >= 0) svg.indexOf('>', svgTagStart) else -1
                    val innerEnd = svg.lastIndexOf("</svg>", ignoreCase = true)
                    if (innerStart in 0 until innerEnd) {
                        val inner = svg.substring(innerStart + 1, innerEnd)
                        val vbAttr = vbMatch?.groupValues?.get(1)?.let { """ viewBox="$it"""" }.orEmpty()
                        sb.append(
                            """    <svg x="${fmt(obj.x)}" y="${fmt(obj.y)}" width="${fmt(ew)}" height="${fmt(eh)}"$vbAttr preserveAspectRatio="xMidYMid meet" color="${cssHex(inkColor)}" data-latex="${xmlEscape(obj.text)}">"""
                        ).append('\n')
                        sb.append(inner).append('\n')
                        sb.append("    </svg>\n")
                    }
                } else {
                    val bytes = obj.assetPath?.let { doc.assets[it] }
                    if (bytes != null && bytes.isNotEmpty()) {
                        val b64 = Base64.getEncoder().encodeToString(bytes)
                        val dataUri = "data:image/png;base64,$b64"
                        sb.append("""    <image x="${fmt(obj.x)}" y="${fmt(obj.y)}" width="${fmt(ew)}" height="${fmt(eh)}" preserveAspectRatio="xMidYMid meet" href="$dataUri" xlink:href="$dataUri" data-latex="${xmlEscape(obj.text)}"/>""").append('\n')
                    } else if (obj.text.isNotBlank()) {
                        appendSvgText(sb, obj.text, obj.x, obj.y + eh * 0.72f, obj.fontSize.coerceIn(16f, 40f), inkColor, false, false, false, false)
                    }
                }
            }
        }
        if (rotated) {
            sb.append("    </g>\n")
        }
        if (shapeMaskId != null) {
            sb.append("    </g>\n")
        }
        return gradCounter
    }

    private fun darkenColor(color: Int, factor: Float): Int {
        val a = (color ushr 24) and 0xFF
        val r = (((color ushr 16) and 0xFF) * factor).toInt().coerceIn(0, 255)
        val g = (((color ushr 8) and 0xFF) * factor).toInt().coerceIn(0, 255)
        val b = ((color and 0xFF) * factor).toInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** Exports all 12 FOSS procedural vector stickers faithfully matching StickerRenderer. */
    private fun appendStickerSvg(sb: StringBuilder, stickerId: String, x: Float, y: Float, w: Float, h: Float, color: Int) {
        val cx = x + w * 0.5f
        val cy = y + h * 0.5f
        val r = minOf(w, h) * 0.42f
        val hex = cssHex(color)
        sb.append("    <g>\n")
        when (stickerId) {
            "check_badge" -> {
                val sw = fmt(r * 0.16f)
                sb.append("""      <circle cx="${fmt(cx)}" cy="${fmt(cy)}" r="${fmt(r)}" fill="$hex" fill-opacity="0.16" stroke="$hex" stroke-width="$sw"/>""").append('\n')
                val d = "M ${fmt(cx - r * 0.42f)} ${fmt(cy + r * 0.02f)} L ${fmt(cx - r * 0.10f)} ${fmt(cy + r * 0.36f)} L ${fmt(cx + r * 0.48f)} ${fmt(cy - r * 0.34f)}"
                sb.append("""      <path d="$d" fill="none" stroke="$hex" stroke-width="$sw" stroke-linecap="round" stroke-linejoin="round"/>""").append('\n')
            }
            "star" -> {
                val pts = StringBuilder()
                for (i in 0 until 10) {
                    val rad = if (i % 2 == 0) r else r * 0.44f
                    val a = -PI / 2.0 + i * PI / 5.0
                    if (i > 0) pts.append(' ')
                    pts.append(fmt(cx + (rad * cos(a)).toFloat())).append(',').append(fmt(cy + (rad * sin(a)).toFloat()))
                }
                sb.append("""      <polygon points="$pts" fill="$hex" stroke="$hex" stroke-width="${fmt(r * 0.08f)}" stroke-linejoin="round"/>""").append('\n')
            }
            "important", "question" -> {
                val rr = fmt(r * 0.4f)
                val sw = fmt(r * 0.14f)
                val sym = if (stickerId == "important") "!" else "?"
                sb.append("""      <rect x="${fmt(x)}" y="${fmt(y)}" width="${fmt(w)}" height="${fmt(h)}" rx="$rr" fill="$hex" fill-opacity="0.15" stroke="$hex" stroke-width="$sw"/>""").append('\n')
                sb.append("""      <text x="${fmt(cx)}" y="${fmt(cy + r * 0.42f)}" fill="$hex" font-family="sans-serif" font-size="${fmt(r * 1.25f)}" font-weight="bold" text-anchor="middle">$sym</text>""").append('\n')
            }
            "lightbulb" -> {
                val sw = fmt(r * 0.14f)
                sb.append("""      <circle cx="${fmt(cx)}" cy="${fmt(cy - r * 0.15f)}" r="${fmt(r * 0.55f)}" fill="none" stroke="$hex" stroke-width="$sw"/>""").append('\n')
                sb.append("""      <line x1="${fmt(cx - r * 0.28f)}" y1="${fmt(cy + r * 0.55f)}" x2="${fmt(cx + r * 0.28f)}" y2="${fmt(cy + r * 0.55f)}" stroke="$hex" stroke-width="$sw" stroke-linecap="round"/>""").append('\n')
                sb.append("""      <line x1="${fmt(cx - r * 0.20f)}" y1="${fmt(cy + r * 0.78f)}" x2="${fmt(cx + r * 0.20f)}" y2="${fmt(cy + r * 0.78f)}" stroke="$hex" stroke-width="$sw" stroke-linecap="round"/>""").append('\n')
            }
            "bookmark" -> {
                val pts = "${fmt(cx - r * 0.6f)},${fmt(cy - r * 0.85f)} ${fmt(cx + r * 0.6f)},${fmt(cy - r * 0.85f)} " +
                    "${fmt(cx + r * 0.6f)},${fmt(cy + r * 0.85f)} ${fmt(cx)},${fmt(cy + r * 0.35f)} ${fmt(cx - r * 0.6f)},${fmt(cy + r * 0.85f)}"
                sb.append("""      <polygon points="$pts" fill="$hex"/>""").append('\n')
            }
            "arrow_right" -> {
                val sw = fmt(r * 0.18f)
                val d = "M ${fmt(x + w * 0.12f)} ${fmt(cy)} L ${fmt(x + w - w * 0.16f)} ${fmt(cy)} " +
                    "M ${fmt(x + w - w * 0.34f)} ${fmt(cy - r * 0.45f)} L ${fmt(x + w - w * 0.14f)} ${fmt(cy)} L ${fmt(x + w - w * 0.34f)} ${fmt(cy + r * 0.45f)}"
                sb.append("""      <path d="$d" fill="none" stroke="$hex" stroke-width="$sw" stroke-linecap="round" stroke-linejoin="round"/>""").append('\n')
            }
            "arrow_down" -> {
                val sw = fmt(r * 0.18f)
                val d = "M ${fmt(cx)} ${fmt(y + h * 0.12f)} L ${fmt(cx)} ${fmt(y + h - h * 0.16f)} " +
                    "M ${fmt(cx - r * 0.45f)} ${fmt(y + h - h * 0.34f)} L ${fmt(cx)} ${fmt(y + h - h * 0.14f)} L ${fmt(cx + r * 0.45f)} ${fmt(y + h - h * 0.34f)}"
                sb.append("""      <path d="$d" fill="none" stroke="$hex" stroke-width="$sw" stroke-linecap="round" stroke-linejoin="round"/>""").append('\n')
            }
            "bracket" -> {
                val rr = fmt(r * 0.25f)
                val sw = fmt(r * 0.12f)
                sb.append("""      <rect x="${fmt(x)}" y="${fmt(y)}" width="${fmt(w)}" height="${fmt(h)}" rx="$rr" fill="$hex" fill-opacity="0.10" stroke="$hex" stroke-width="$sw"/>""").append('\n')
            }
            "axes" -> {
                val sw = fmt(r * 0.12f)
                val ox = x + w * 0.2f
                val oy = y + h - h * 0.2f
                val d = "M ${fmt(ox)} ${fmt(y + h - h * 0.08f)} L ${fmt(ox)} ${fmt(y + h * 0.1f)} M ${fmt(x + w * 0.08f)} ${fmt(oy)} L ${fmt(x + w - w * 0.1f)} ${fmt(oy)}"
                sb.append("""      <path d="$d" fill="none" stroke="$hex" stroke-width="$sw" stroke-linecap="round"/>""").append('\n')
            }
            "heart" -> {
                val d = "M ${fmt(cx)} ${fmt(cy + r * 0.72f)} " +
                    "C ${fmt(cx - r * 1.15f)} ${fmt(cy + r * 0.05f)} ${fmt(cx - r * 0.85f)} ${fmt(cy - r * 0.9f)} ${fmt(cx)} ${fmt(cy - r * 0.25f)} " +
                    "C ${fmt(cx + r * 0.85f)} ${fmt(cy - r * 0.9f)} ${fmt(cx + r * 1.15f)} ${fmt(cy + r * 0.05f)} ${fmt(cx)} ${fmt(cy + r * 0.72f)} Z"
                sb.append("""      <path d="$d" fill="$hex"/>""").append('\n')
            }
            else -> {
                val sw = fmt(r * 0.16f)
                sb.append("""      <circle cx="${fmt(cx)}" cy="${fmt(cy - r * 0.25f)}" r="${fmt(r * 0.45f)}" fill="$hex"/>""").append('\n')
                sb.append("""      <line x1="${fmt(cx)}" y1="${fmt(cy + r * 0.2f)}" x2="${fmt(cx)}" y2="${fmt(cy + r * 0.85f)}" stroke="$hex" stroke-width="$sw" stroke-linecap="round"/>""").append('\n')
            }
        }
        sb.append("    </g>\n")
    }

    private fun appendLinearGradDef(defs: StringBuilder, id: String, angleDeg: Float, startColor: Int, endColor: Int) {
        val rad = Math.toRadians(angleDeg.toDouble())
        val dx = cos(rad).toFloat() * 0.5f
        val dy = sin(rad).toFloat() * 0.5f
        val x1 = (0.5f - dx).coerceIn(0f, 1f) * 100f
        val y1 = (0.5f - dy).coerceIn(0f, 1f) * 100f
        val x2 = (0.5f + dx).coerceIn(0f, 1f) * 100f
        val y2 = (0.5f + dy).coerceIn(0f, 1f) * 100f
        defs.append("""    <linearGradient id="$id" x1="${fmt(x1)}%" y1="${fmt(y1)}%" x2="${fmt(x2)}%" y2="${fmt(y2)}%">""").append('\n')
        defs.append("""      <stop offset="0%" stop-color="${cssHex(startColor)}" stop-opacity="${fmt(alphaFrac(startColor))}"/>""").append('\n')
        defs.append("""      <stop offset="100%" stop-color="${cssHex(endColor)}" stop-opacity="${fmt(alphaFrac(endColor))}"/>""").append('\n')
        defs.append("    </linearGradient>\n")
    }

    private fun buildShapeSvgPath(type: String, x: Float, y: Float, w: Float, h: Float): String {
        val cx = x + w * 0.5f; val cy = y + h * 0.5f
        val rx = w * 0.5f; val ry = h * 0.5f
        val x2 = x + w; val y2 = y + h
        return when (type.lowercase()) {
            "circle" -> {
                val r = minOf(rx, ry)
                "M ${fmt(cx - r)} ${fmt(cy)} A ${fmt(r)} ${fmt(r)} 0 1 0 ${fmt(cx + r)} ${fmt(cy)} A ${fmt(r)} ${fmt(r)} 0 1 0 ${fmt(cx - r)} ${fmt(cy)} Z"
            }
            "ellipse" -> "M ${fmt(x)} ${fmt(cy)} A ${fmt(rx)} ${fmt(ry)} 0 1 0 ${fmt(x2)} ${fmt(cy)} A ${fmt(rx)} ${fmt(ry)} 0 1 0 ${fmt(x)} ${fmt(cy)} Z"
            "rounded_rect" -> {
                val r = (minOf(w, h) * 0.18f).coerceIn(8f, 44f)
                "M ${fmt(x + r)} ${fmt(y)} H ${fmt(x2 - r)} Q ${fmt(x2)} ${fmt(y)} ${fmt(x2)} ${fmt(y + r)} V ${fmt(y2 - r)} Q ${fmt(x2)} ${fmt(y2)} ${fmt(x2 - r)} ${fmt(y2)} H ${fmt(x + r)} Q ${fmt(x)} ${fmt(y2)} ${fmt(x)} ${fmt(y2 - r)} V ${fmt(y + r)} Q ${fmt(x)} ${fmt(y)} ${fmt(x + r)} ${fmt(y)} Z"
            }
            "triangle" -> "M ${fmt(cx)} ${fmt(y)} L ${fmt(x2)} ${fmt(y2)} L ${fmt(x)} ${fmt(y2)} Z"
            "diamond" -> "M ${fmt(cx)} ${fmt(y)} L ${fmt(x2)} ${fmt(cy)} L ${fmt(cx)} ${fmt(y2)} L ${fmt(x)} ${fmt(cy)} Z"
            "pentagon", "hexagon" -> {
                val sides = if (type.lowercase() == "pentagon") 5 else 6
                buildString {
                    for (i in 0 until sides) {
                        val a = -PI / 2.0 + i * (2.0 * PI / sides)
                        val px = cx + (rx * cos(a)).toFloat()
                        val py = cy + (ry * sin(a)).toFloat()
                        append(if (i == 0) "M " else " L ").append(fmt(px)).append(' ').append(fmt(py))
                    }
                    append(" Z")
                }
            }
            "star" -> buildString {
                for (i in 0 until 10) {
                    val a = -PI / 2.0 + i * (PI / 5.0)
                    val f = if (i % 2 == 0) 1f else 0.40f
                    val px = cx + (rx * f * cos(a)).toFloat()
                    val py = cy + (ry * f * sin(a)).toFloat()
                    append(if (i == 0) "M " else " L ").append(fmt(px)).append(' ').append(fmt(py))
                }
                append(" Z")
            }
            "arrow" -> {
                val st = cy - ry * 0.35f; val sb = cy + ry * 0.35f; val hx = x + w * 0.62f
                "M ${fmt(x)} ${fmt(st)} L ${fmt(hx)} ${fmt(st)} L ${fmt(hx)} ${fmt(y)} L ${fmt(x2)} ${fmt(cy)} L ${fmt(hx)} ${fmt(y2)} L ${fmt(hx)} ${fmt(sb)} L ${fmt(x)} ${fmt(sb)} Z"
            }
            else -> "M ${fmt(x)} ${fmt(y)} H ${fmt(x2)} V ${fmt(y2)} H ${fmt(x)} Z"
        }
    }

    private fun appendSvgText(
        sb: StringBuilder,
        text: String,
        x: Float,
        baselineY: Float,
        fontSize: Float,
        color: Int,
        bold: Boolean,
        italic: Boolean,
        underline: Boolean,
        strike: Boolean
    ) {
        val weight = if (bold) """ font-weight="bold"""" else ""
        val style = if (italic) """ font-style="italic"""" else ""
        val deco = when {
            underline && strike -> """ text-decoration="underline line-through""""
            underline -> """ text-decoration="underline""""
            strike -> """ text-decoration="line-through""""
            else -> ""
        }
        val lines = text.split('\n')
        lines.forEachIndexed { idx, line ->
            val ly = baselineY + idx * fontSize * 1.25f
            sb.append("""    <text x="${fmt(x)}" y="${fmt(ly)}" font-family="sans-serif" font-size="${fmt(fontSize)}" fill="${cssHex(color)}"$weight$style$deco>${xmlEscape(line)}</text>""").append('\n')
        }
    }

    private fun appendStroke(
        sb: StringBuilder,
        stroke: Stroke,
        dark: Boolean,
        allTapeRevealed: Boolean,
        hlBlend: HighlighterBlendMode,
        tapePatternIds: Map<Pair<Int, TapePattern>, String>,
        maskId: String? = null
    ) {
        if (stroke.points.isEmpty()) return
        val isTape = stroke.tool == Tool.TAPE
        val isHl = stroke.tool == Tool.HIGHLIGHTER
        val effectiveColor = when {
            !dark -> stroke.color
            isHl -> SmartDarkColors.invertHighlighter(stroke.color)
            isTape || stroke.tool == Tool.LASER -> stroke.color
            else -> SmartDarkColors.invertInk(stroke.color)
        }

        val cap = when {
            isHl || isTape -> if (stroke.roundCap) "round" else "butt"
            else -> "round"
        }
        val revealed = isTape && (stroke.revealed || allTapeRevealed)
        val strokeAttr = if (isTape && !revealed) {
            val patId = tapePatternIds[stroke.color to stroke.tapePattern]
            if (patId != null) "url(#$patId)" else cssHex(effectiveColor)
        } else cssHex(effectiveColor)

        val opacity = when {
            revealed -> 0.22f
            isHl -> (stroke.opacity.coerceIn(0.08f, 1f) * 0.85f).coerceIn(0.12f, 0.85f)
            else -> stroke.opacity.coerceIn(0.08f, 1f)
        }

        val blendStyle = if (isHl) when (hlBlend) {
            HighlighterBlendMode.NORMAL -> ""
            HighlighterBlendMode.MULTIPLY -> """ style="mix-blend-mode:multiply""""
            HighlighterBlendMode.SCREEN -> """ style="mix-blend-mode:screen""""
        } else ""

        val dash = when {
            revealed -> """ stroke-dasharray="10 8""""
            stroke.style == StrokeStyle.DASHED -> """ stroke-dasharray="${fmt(stroke.width * 3.2f)} ${fmt(stroke.width * 2.1f)}""""
            stroke.style == StrokeStyle.DOTTED -> """ stroke-dasharray="0.5 ${fmt(stroke.width * 2.2f)}""""
            else -> ""
        }

        val d = when (stroke.style) {
            StrokeStyle.WAVY, StrokeStyle.ZIGZAG -> buildDecorativePathData(stroke.points, stroke.width, stroke.style == StrokeStyle.ZIGZAG)
            else -> buildSmoothPathData(stroke.points)
        }
        val maskAttr = if (maskId != null) """ mask="url(#$maskId)"""" else ""
        if (isTape && stroke.isRectTape && stroke.points.size >= 4) {
            val tl = stroke.points[0]; val tr = stroke.points[1]; val bl = stroke.points[3]
            val rw = hypot(tr.x - tl.x, tr.y - tl.y).coerceAtLeast(12f)
            val rh = hypot(bl.x - tl.x, bl.y - tl.y).coerceAtLeast(12f)
            val deg = Math.toDegrees(atan2((tr.y - tl.y).toDouble(), (tr.x - tl.x).toDouble())).toFloat()
            val rx = if (stroke.roundCap) (minOf(rw, rh) * 0.16f).coerceIn(6f, 18f) else 0f
            val xform = if (abs(deg) > 0.05f) """ transform="translate(${fmt(tl.x)} ${fmt(tl.y)}) rotate(${fmt(deg)})"""" else """ transform="translate(${fmt(tl.x)} ${fmt(tl.y)})""""
            if (revealed) {
                sb.append("""    <rect x="0" y="0" width="${fmt(rw)}" height="${fmt(rh)}" rx="${fmt(rx)}" fill="${cssHex(effectiveColor)}" fill-opacity="0.18" stroke="${cssHex(effectiveColor)}" stroke-width="2.4" stroke-dasharray="10 8"$xform$maskAttr/>""").append('\n')
            } else {
                sb.append("""    <rect x="0" y="0" width="${fmt(rw)}" height="${fmt(rh)}" rx="${fmt(rx)}" fill="$strokeAttr"$xform$maskAttr/>""").append('\n')
            }
            return
        }
        if (stroke.style == StrokeStyle.DOUBLE && !isTape && stroke.points.size >= 2) {
            val offset = stroke.width * 0.55f
            val leftPts = offsetPolyline(stroke.points, offset)
            val rightPts = offsetPolyline(stroke.points, -offset)
            val subW = fmt((stroke.width * 0.45f).coerceAtLeast(1.2f))
            sb.append("""    <path d="${buildSmoothPathData(leftPts)}" fill="none" stroke="$strokeAttr" stroke-width="$subW" stroke-opacity="${fmt(opacity)}" stroke-linecap="$cap" stroke-linejoin="round"$blendStyle$maskAttr/>""").append('\n')
            sb.append("""    <path d="${buildSmoothPathData(rightPts)}" fill="none" stroke="$strokeAttr" stroke-width="$subW" stroke-opacity="${fmt(opacity)}" stroke-linecap="$cap" stroke-linejoin="round"$blendStyle$maskAttr/>""").append('\n')
            return
        }
        sb.append("""    <path d="$d" fill="none" stroke="$strokeAttr" stroke-width="${fmt(stroke.width)}" stroke-opacity="${fmt(opacity)}" stroke-linecap="$cap" stroke-linejoin="round"$dash$blendStyle$maskAttr/>""").append('\n')
    }

    private fun offsetPolyline(points: List<Point>, offset: Float): List<Point> {
        val out = ArrayList<Point>(points.size)
        for (i in points.indices) {
            val prev = points[(i - 1).coerceAtLeast(0)]
            val next = points[(i + 1).coerceAtMost(points.lastIndex)]
            val dx = next.x - prev.x
            val dy = next.y - prev.y
            val len = hypot(dx, dy).coerceAtLeast(1e-3f)
            val nx = -dy / len
            val ny = dx / len
            out.add(Point(points[i].x + nx * offset, points[i].y + ny * offset, points[i].pressure))
        }
        return out
    }

    private fun buildSmoothPathData(points: List<Point>): String {
        if (points.size == 1) {
            val p = points[0]
            return "M ${fmt(p.x)} ${fmt(p.y)} L ${fmt(p.x + 0.1f)} ${fmt(p.y)}"
        }
        val sb = StringBuilder()
        sb.append("M ${fmt(points[0].x)} ${fmt(points[0].y)}")
        for (i in 1 until points.size) {
            val prev = points[i - 1]; val cur = points[i]
            val mx = (prev.x + cur.x) * 0.5f; val my = (prev.y + cur.y) * 0.5f
            sb.append(" Q ${fmt(prev.x)} ${fmt(prev.y)} ${fmt(mx)} ${fmt(my)}")
        }
        val last = points.last()
        sb.append(" L ${fmt(last.x)} ${fmt(last.y)}")
        return sb.toString()
    }

    private fun buildDecorativePathData(points: List<Point>, width: Float, zigzag: Boolean): String {
        if (points.size < 2) return buildSmoothPathData(points)
        val step = maxOf(3f, width * 0.7f)
        val waveLen = maxOf(16f, width * 4.2f)
        val amp = maxOf(3.2f, width * 0.85f)
        val sb = StringBuilder()
        var acc = 0f; var started = false
        for (i in 1 until points.size) {
            val a = points[i - 1]; val b = points[i]
            val dx = b.x - a.x; val dy = b.y - a.y
            val len = hypot(dx, dy)
            if (len < 0.5f) continue
            val nx = -dy / len; val ny = dx / len
            val steps = ceil((len / step).toDouble()).toInt().coerceAtLeast(1)
            for (s in 0..steps) {
                val t = s.toFloat() / steps
                val bx = a.x + dx * t; val by = a.y + dy * t
                val phase = ((acc + len * t) / waveLen) % 1f
                val off = if (zigzag) {
                    (if (phase < 0.5f) (phase * 4f - 1f) else (3f - phase * 4f)) * amp
                } else {
                    sin(phase * 2.0 * PI).toFloat() * amp
                }
                val px = bx + nx * off; val py = by + ny * off
                if (!started) { sb.append("M ${fmt(px)} ${fmt(py)}"); started = true }
                else sb.append(" L ${fmt(px)} ${fmt(py)}")
            }
            acc += len
        }
        return sb.toString()
    }

    private fun alphaFrac(argb: Int): Float = (((argb ushr 24) and 0xFF) / 255f).coerceIn(0f, 1f)

    private fun cssHex(argb: Int): String = String.format(Locale.US, "#%06X", argb and 0xFFFFFF)

    private fun fmt(v: Float): String = String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')

    private fun xmlEscape(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
