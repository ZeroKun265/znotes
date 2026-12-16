package com.zerokun265.znotes.core

import java.util.Base64
import java.util.Locale
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Pure-Kotlin SVG exporter. Unifies the entire page background (paper fill,
 * cover art, background image, and template pattern via `<pattern>` or single
 * combined `<path>`) into ONE `<g id="background">` layer so vector editors
 * can toggle, lock, or replace the background cleanly in one click.
 */
object SvgExporter {

    fun exportPage(
        doc: NotebookDoc,
        pageIndex: Int,
        highlighterBlendMode: HighlighterBlendMode = HighlighterBlendMode.NORMAL
    ): String {
        val page = doc.pages.getOrElse(pageIndex) { doc.pages.first() }
        val dark = doc.smartDarkInversion
        val sb = StringBuilder(8192)
        val defs = StringBuilder()

        val w = fmt(page.width)
        val h = fmt(page.height)

        // Build reusable <pattern> for standard dot/grid/rule backgrounds
        val patColor = if (dark) SmartDarkColors.invertInk(page.patternColor) else page.patternColor
        val patHex = cssHex(patColor)
        val step = page.patternSpacing.coerceAtLeast(8f)
        val bgPatternId = if (!page.isCover) buildBgPatternDef(defs, page.template, step, patHex) else null

        // Collect unique Study Tape patterns & Eraser <mask> defs used on this page
        val visibleLayers = page.layers.filter { it.visible }
        val visibleIds = visibleLayers.map { it.id }.toSet()
        val tapePatternIds = LinkedHashMap<Pair<Int, TapePattern>, String>()
        val strokeMaskMap = HashMap<Pair<String, Int>, String>()
        val maskCache = LinkedHashMap<List<EraserMask>, String>()

        visibleLayers.forEach { layer ->
            val layerStrokes = page.strokes.filter { it.layerId == layer.id }
            layerStrokes.forEachIndexed { idx, s ->
                if (s.tool == Tool.TAPE && !(s.revealed || doc.allTapeRevealed)) {
                    val key = s.color to s.tapePattern
                    if (key !in tapePatternIds) {
                        val id = "tape_pat_${tapePatternIds.size}"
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
                        }
                        if (applies) combinedMasks.add(EraserMask(m.points, m.width))
                    }
                    if (combinedMasks.isNotEmpty()) {
                        val maskId = maskCache.getOrPut(combinedMasks) {
                            val id = "erase_mask_${maskCache.size}"
                            defs.append("""    <mask id="$id" maskUnits="userSpaceOnUse">""").append('\n')
                            defs.append("""      <rect x="0" y="0" width="$w" height="$h" fill="white"/>""").append('\n')
                            combinedMasks.forEach { ms ->
                                val md = buildSmoothPathData(ms.points)
                                defs.append("""      <path d="$md" fill="none" stroke="black" stroke-width="${fmt(ms.width)}" stroke-linecap="round" stroke-linejoin="round"/>""").append('\n')
                            }
                            defs.append("    </mask>\n")
                            id
                        }
                        strokeMaskMap[layer.id to idx] = maskId
                    }
                }
            }
        }

        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        sb.append("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 $w $h" width="$w" height="$h">""").append('\n')
        if (defs.isNotEmpty()) {
            sb.append("  <defs>\n").append(defs).append("  </defs>\n")
        }

        // ---- Unified single Background group ----
        sb.append("""  <g id="background">""").append('\n')
        if (page.isCover && page.coverStyle != CoverStyle.NONE) {
            appendCoverBackground(sb, page)
        } else {
            val paperColor = if (dark) SmartDarkColors.invertPaper(page.paperColor) else page.paperColor
            sb.append("""    <rect x="0" y="0" width="$w" height="$h" fill="${cssHex(paperColor)}"/>""").append('\n')
            page.backgroundAsset?.let { asset ->
                doc.assets[asset]?.let { bytes ->
                    val b64 = Base64.getEncoder().encodeToString(bytes)
                    sb.append("""    <image x="0" y="0" width="$w" height="$h" preserveAspectRatio="none" href="data:image/png;base64,$b64"/>""").append('\n')
                }
            }
            appendTemplateBackground(sb, page, bgPatternId, patHex, step)
        }
        sb.append("  </g>\n")

        // ---- Per-layer content groups ----
        visibleLayers.forEach { layer ->
            val lid = xmlEscape(layer.id)
            sb.append("""  <g id="$lid" data-name="${xmlEscape(layer.name)}">""").append('\n')
            page.objects.filter { it.layerId == layer.id }.forEach { obj ->
                appendObject(sb, doc, obj, dark)
            }
            val layerStrokes = page.strokes.filter { it.layerId == layer.id }
            layerStrokes.forEachIndexed { idx, stroke ->
                if (stroke.tool != Tool.ERASER) {
                    val maskId = strokeMaskMap[layer.id to idx]
                    appendStroke(sb, stroke, dark, doc.allTapeRevealed, highlighterBlendMode, tapePatternIds, maskId)
                }
            }
            sb.append("  </g>\n")
        }

        sb.append("</svg>\n")
        return sb.toString()
    }

    private fun buildBgPatternDef(defs: StringBuilder, template: PageTemplate, step: Float, patHex: String): String? {
        val s = fmt(step)
        return when (template) {
            PageTemplate.DOTS -> {
                defs.append("""    <pattern id="bg-pattern" width="$s" height="$s" patternUnits="userSpaceOnUse">""").append('\n')
                defs.append("""      <circle cx="${fmt(step * 0.5f)}" cy="${fmt(step * 0.5f)}" r="1.6" fill="$patHex"/>""").append('\n')
                defs.append("    </pattern>\n")
                "bg-pattern"
            }
            PageTemplate.GRID, PageTemplate.CORNELL_GRID -> {
                defs.append("""    <pattern id="bg-pattern" width="$s" height="$s" patternUnits="userSpaceOnUse">""").append('\n')
                defs.append("""      <path d="M $s 0 L 0 0 0 $s" fill="none" stroke="$patHex" stroke-width="1.1"/>""").append('\n')
                defs.append("    </pattern>\n")
                "bg-pattern"
            }
            PageTemplate.RULE, PageTemplate.CORNELL_RULE, PageTemplate.WEEKLY -> {
                defs.append("""    <pattern id="bg-pattern" width="$s" height="$s" patternUnits="userSpaceOnUse">""").append('\n')
                defs.append("""      <line x1="0" y1="$s" x2="$s" y2="$s" stroke="$patHex" stroke-width="1.1"/>""").append('\n')
                defs.append("    </pattern>\n")
                "bg-pattern"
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

    private fun appendObject(sb: StringBuilder, doc: NotebookDoc, obj: PageObject, dark: Boolean) {
        val ew = obj.effectiveWidth()
        val eh = obj.effectiveHeight()
        val rotated = kotlin.math.abs(obj.rotation) > 0.05f
        if (rotated) {
            val cx = fmt(obj.x + ew * 0.5f)
            val cy = fmt(obj.y + eh * 0.5f)
            sb.append("""    <g transform="rotate(${fmt(obj.rotation)} $cx $cy)">""").append('\n')
        }
        when (obj.kind) {
            PageItemKind.IMAGE -> {
                val bytes = obj.assetPath?.let { doc.assets[it] } ?: return
                val b64 = Base64.getEncoder().encodeToString(bytes)
                sb.append("""    <image x="${fmt(obj.x)}" y="${fmt(obj.y)}" width="${fmt(ew)}" height="${fmt(eh)}" preserveAspectRatio="none" href="data:image/png;base64,$b64"/>""").append('\n')
            }
            PageItemKind.TEXT -> {
                val c = if (dark && obj.bgColor == 0) SmartDarkColors.invertInk(obj.color) else obj.color
                if (obj.bgColor != 0) {
                    sb.append("""    <rect x="${fmt(obj.x)}" y="${fmt(obj.y)}" width="${fmt(ew)}" height="${fmt(eh)}" rx="10" fill="${cssHex(obj.bgColor)}"/>""").append('\n')
                }
                appendSvgText(sb, obj.text, obj.x + 4f, obj.y + obj.fontSize, obj.fontSize, c, obj.bold, obj.italic, obj.underline, obj.strikethrough)
            }
            PageItemKind.STICKY_NOTE -> {
                val bg = if (obj.bgColor != 0) obj.bgColor else 0xFFFFF59D.toInt()
                if (obj.isBookmark) {
                    val tip = (eh * 0.42f).coerceAtMost(ew * 0.32f)
                    val x0 = obj.x; val y0 = obj.y; val x1 = x0 + ew; val y1 = y0 + eh; val midY = (y0 + y1) * 0.5f
                    val pts = "${fmt(x0)},${fmt(y0)} ${fmt(x1 - tip)},${fmt(y0)} ${fmt(x1)},${fmt(midY)} ${fmt(x1 - tip)},${fmt(y1)} ${fmt(x0)},${fmt(y1)}"
                    sb.append("""    <polygon points="$pts" fill="${cssHex(bg)}" stroke="#66000000" stroke-width="1.6"/>""").append('\n')
                    if (!obj.collapsed && obj.text.isNotBlank()) {
                        appendSvgText(sb, obj.text, x0 + 14f, y0 + obj.fontSize + 8f, obj.fontSize.coerceAtLeast(14f), obj.color, obj.bold, obj.italic, obj.underline, obj.strikethrough)
                    }
                } else {
                    sb.append("""    <rect x="${fmt(obj.x)}" y="${fmt(obj.y)}" width="${fmt(ew)}" height="${fmt(eh)}" rx="12" fill="${cssHex(bg)}" stroke="#55000000" stroke-width="1.5"/>""").append('\n')
                    if (!obj.collapsed && obj.text.isNotBlank()) {
                        appendSvgText(sb, obj.text, obj.x + 14f, obj.y + 34f + obj.fontSize, obj.fontSize.coerceAtLeast(14f), obj.color, obj.bold, obj.italic, obj.underline, obj.strikethrough)
                    }
                }
            }
            PageItemKind.LINK -> {
                val accent = if (obj.color != 0) obj.color else 0xFF2563EB.toInt()
                sb.append("""    <rect x="${fmt(obj.x)}" y="${fmt(obj.y)}" width="${fmt(ew)}" height="${fmt(eh)}" rx="14" fill="${cssHex(accent)}" fill-opacity="0.12" stroke="${cssHex(accent)}" stroke-width="2"/>""").append('\n')
                appendSvgText(sb, obj.text.ifBlank { obj.linkUrl ?: "Link" }, obj.x + 12f, obj.y + eh * 0.62f, obj.fontSize.coerceIn(16f, 34f), accent, bold = true, italic = false, underline = true, strike = false)
            }
            PageItemKind.STICKER -> {
                val c = if (dark) SmartDarkColors.invertInk(obj.color) else obj.color
                sb.append("""    <rect x="${fmt(obj.x)}" y="${fmt(obj.y)}" width="${fmt(ew)}" height="${fmt(eh)}" rx="16" fill="${cssHex(c)}" fill-opacity="0.18" stroke="${cssHex(c)}" stroke-width="2"/>""").append('\n')
            }
            PageItemKind.SHAPE -> {
                val fill = if (obj.fillColor != 0) cssHex(obj.fillColor) else "none"
                val stroke = if (obj.strokeWidth > 0.2f) cssHex(if (dark) SmartDarkColors.invertInk(obj.color) else obj.color) else "none"
                val sw = fmt(obj.strokeWidth)
                when ((obj.shapeType ?: "rectangle").lowercase()) {
                    "circle", "ellipse" -> sb.append("""    <ellipse cx="${fmt(obj.x + ew * 0.5f)}" cy="${fmt(obj.y + eh * 0.5f)}" rx="${fmt(ew * 0.5f)}" ry="${fmt(eh * 0.5f)}" fill="$fill" stroke="$stroke" stroke-width="$sw"/>""").append('\n')
                    "rounded_rect" -> sb.append("""    <rect x="${fmt(obj.x)}" y="${fmt(obj.y)}" width="${fmt(ew)}" height="${fmt(eh)}" rx="16" fill="$fill" stroke="$stroke" stroke-width="$sw"/>""").append('\n')
                    else -> sb.append("""    <rect x="${fmt(obj.x)}" y="${fmt(obj.y)}" width="${fmt(ew)}" height="${fmt(eh)}" fill="$fill" stroke="$stroke" stroke-width="$sw"/>""").append('\n')
                }
            }
        }
        if (rotated) {
            sb.append("    </g>\n")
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
            val deg = Math.toDegrees(kotlin.math.atan2((tr.y - tl.y).toDouble(), (tr.x - tl.x).toDouble())).toFloat()
            val rx = if (stroke.roundCap) (minOf(rw, rh) * 0.16f).coerceIn(6f, 18f) else 0f
            val xform = if (kotlin.math.abs(deg) > 0.05f) """ transform="translate(${fmt(tl.x)} ${fmt(tl.y)}) rotate(${fmt(deg)})"""" else """ transform="translate(${fmt(tl.x)} ${fmt(tl.y)})""""
            if (revealed) {
                sb.append("""    <rect x="0" y="0" width="${fmt(rw)}" height="${fmt(rh)}" rx="${fmt(rx)}" fill="${cssHex(effectiveColor)}" fill-opacity="0.18" stroke="${cssHex(effectiveColor)}" stroke-width="2.4" stroke-dasharray="10 8"$xform$maskAttr/>""").append('\n')
            } else {
                sb.append("""    <rect x="0" y="0" width="${fmt(rw)}" height="${fmt(rh)}" rx="${fmt(rx)}" fill="$strokeAttr"$xform$maskAttr/>""").append('\n')
            }
            return
        }
        sb.append("""    <path d="$d" fill="none" stroke="$strokeAttr" stroke-width="${fmt(stroke.width)}" stroke-opacity="${fmt(opacity)}" stroke-linecap="$cap" stroke-linejoin="round"$dash$blendStyle$maskAttr/>""").append('\n')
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

    private fun cssHex(argb: Int): String = String.format(Locale.US, "#%06X", argb and 0xFFFFFF)

    private fun fmt(v: Float): String = String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')

    private fun xmlEscape(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
