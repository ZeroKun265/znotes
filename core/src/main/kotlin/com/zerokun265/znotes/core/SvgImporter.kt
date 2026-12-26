package com.zerokun265.znotes.core

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.util.Base64
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin SVG importer supporting ZNotes SVGs, FreeNotes exported SVGs
 * (including `<mask>` precision eraser cutouts!), and standard vector SVGs.
 * Imports paths, shapes, text, base64 images, and background paper color into
 * an editable [NotebookDoc].
 */
object SvgImporter {

    fun importSvg(svgText: String): NotebookDoc {
        val (page, assets) = parsePage(svgText, assetPrefix = "assets/svg")
        return NotebookDoc(
            kind = NoteKind.NOTEBOOK,
            defaultTemplate = page.templateSpec(),
            pages = listOf(page),
            assets = assets
        )
    }

    fun parsePage(svgText: String, assetPrefix: String = "assets/svg"): Pair<Page, Map<String, ByteArray>> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        }
        val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(svgText.toByteArray(Charsets.UTF_8)))
        val root = doc.documentElement

        val (pageW, pageH) = parseDimensions(root)
        val masks = HashMap<String, List<Stroke>>()
        val assets = LinkedHashMap<String, ByteArray>()
        val strokes = mutableListOf<Stroke>()
        val objects = mutableListOf<PageObject>()
        var paperColor = TemplateSpec.DEFAULT_PAPER_COLOR

        // Pass 1: Collect <mask id="..."> cutout strokes from <defs> or anywhere in the tree
        val maskNodes = root.getElementsByTagName("mask")
        for (i in 0 until maskNodes.length) {
            val el = maskNodes.item(i) as? Element ?: continue
            val id = el.getAttribute("id").trim()
            if (id.isEmpty()) continue
            val maskStrokes = mutableListOf<Stroke>()
            collectMaskCutouts(el, maskStrokes)
            if (maskStrokes.isNotEmpty()) masks[id] = maskStrokes
        }

        // Pass 2: Walk visible content nodes in document order
        fun applyTransform(pts: List<Point>, tx: Float, ty: Float, rotDeg: Float, rotCx: Float?, rotCy: Float?): List<Point> {
            val hasRot = abs(rotDeg) > 0.05f
            val hasTrans = abs(tx) > 0.01f || abs(ty) > 0.01f
            if (!hasRot && !hasTrans) return pts
            val rad = Math.toRadians(rotDeg.toDouble())
            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()
            val cx = rotCx ?: 0f
            val cy = rotCy ?: 0f
            return pts.map { p ->
                var px = p.x
                var py = p.y
                if (hasRot) {
                    val dx = px - cx
                    val dy = py - cy
                    px = cx + dx * c - dy * s
                    py = cy + dx * s + dy * c
                }
                Point(px + tx, py + ty, p.pressure)
            }
        }

        fun walk(
            node: Node,
            inheritedOpacity: Float = 1f,
            inheritedRotation: Float = 0f,
            inheritedTx: Float = 0f,
            inheritedTy: Float = 0f
        ) {
            val children = node.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i) as? Element ?: continue
                val tag = child.tagName.lowercase().substringAfter(':')
                if (tag == "defs" || tag == "mask" || tag == "style" || tag == "title" || tag == "desc" || tag == "metadata") {
                    continue
                }
                val idAttr = child.getAttribute("id")
                if (tag == "g" && (idAttr.equals("background", ignoreCase = true) || Regex("^p\\d+_background$", RegexOption.IGNORE_CASE).matches(idAttr))) {
                    // Extract paper fill color from unified background group without importing pattern grid as strokes
                    val rects = child.getElementsByTagName("rect")
                    for (r in 0 until rects.length) {
                        val rectEl = rects.item(r) as? Element ?: continue
                        val fill = styleOrAttr(rectEl, "fill")
                        if (!fill.startsWith("url(")) {
                            parseCssColor(fill)?.let { paperColor = it; break }
                        }
                    }
                    continue
                }

                val elemOpacity = (styleOrAttr(child, "opacity").toFloatOrNull() ?: 1f) * inheritedOpacity
                val tfAttr = child.getAttribute("transform")
                val (localTx, localTy) = parseTranslate(tfAttr)
                val (localRot, localRotCx, localRotCy) = parseRotate(tfAttr)
                val elemTx = inheritedTx + localTx
                val elemTy = inheritedTy + localTy
                val elemRotation = inheritedRotation + localRot
                val maskId = extractUrlId(styleOrAttr(child, "mask"))
                val startStrokeIdx = strokes.size

                when (tag) {
                    "g", "svg" -> walk(child, elemOpacity, elemRotation, elemTx, elemTy)
                    "path" -> {
                        val subPaths = parsePathData(child.getAttribute("d"))
                        subPaths.forEach { pts ->
                            val xformed = applyTransform(pts, elemTx, elemTy, elemRotation, localRotCx, localRotCy)
                            strokeFromElement(child, xformed, elemOpacity)?.let { strokes.add(it) }
                        }
                    }
                    "polyline", "polygon" -> {
                        val pts = parsePointsAttr(child.getAttribute("points"), close = (tag == "polygon"))
                        if (pts.size >= 2) {
                            val xformed = applyTransform(pts, elemTx, elemTy, elemRotation, localRotCx, localRotCy)
                            strokeFromElement(child, xformed, elemOpacity)?.let { strokes.add(it) }
                        }
                    }
                    "line" -> {
                        val x1 = attrFloat(child, "x1"); val y1 = attrFloat(child, "y1")
                        val x2 = attrFloat(child, "x2"); val y2 = attrFloat(child, "y2")
                        val xformed = applyTransform(listOf(Point(x1, y1), Point(x2, y2)), elemTx, elemTy, elemRotation, localRotCx, localRotCy)
                        strokeFromElement(child, xformed, elemOpacity)?.let { strokes.add(it) }
                    }
                    "rect" -> {
                        val x = attrFloat(child, "x"); val y = attrFloat(child, "y")
                        val rw = attrFloat(child, "width"); val rh = attrFloat(child, "height")
                        if (rw > 0f && rh > 0f) {
                            // Full-page background rect outside <g id="background">
                            if (strokes.isEmpty() && rw >= pageW * 0.92f && rh >= pageH * 0.92f && styleOrAttr(child, "stroke").isBlank()) {
                                parseCssColor(styleOrAttr(child, "fill"))?.let { paperColor = it }
                            } else {
                                val pts = listOf(Point(x, y), Point(x + rw, y), Point(x + rw, y + rh), Point(x, y + rh), Point(x, y))
                                val xformed = applyTransform(pts, elemTx, elemTy, elemRotation, localRotCx, localRotCy)
                                strokeFromElement(child, xformed, elemOpacity)?.let { strokes.add(it) }
                            }
                        }
                    }
                    "circle" -> {
                        val cx = attrFloat(child, "cx"); val cy = attrFloat(child, "cy"); val r = attrFloat(child, "r")
                        if (r > 0f) {
                            val pts = (0..36).map { k ->
                                val a = (k / 36.0) * 2.0 * PI
                                Point(cx + (r * cos(a)).toFloat(), cy + (r * sin(a)).toFloat())
                            }
                            val xformed = applyTransform(pts, elemTx, elemTy, elemRotation, localRotCx, localRotCy)
                            strokeFromElement(child, xformed, elemOpacity)?.let { strokes.add(it) }
                        }
                    }
                    "ellipse" -> {
                        val cx = attrFloat(child, "cx"); val cy = attrFloat(child, "cy")
                        val rx = attrFloat(child, "rx"); val ry = attrFloat(child, "ry")
                        if (rx > 0f && ry > 0f) {
                            val pts = (0..36).map { k ->
                                val a = (k / 36.0) * 2.0 * PI
                                Point(cx + (rx * cos(a)).toFloat(), cy + (ry * sin(a)).toFloat())
                            }
                            val xformed = applyTransform(pts, elemTx, elemTy, elemRotation, localRotCx, localRotCy)
                            strokeFromElement(child, xformed, elemOpacity)?.let { strokes.add(it) }
                        }
                    }
                    "text" -> {
                        val txt = child.textContent.orEmpty().trim()
                        if (txt.isNotEmpty()) {
                            val fontSize = styleOrAttr(child, "font-size").removeSuffix("px").removeSuffix("pt").toFloatOrNull() ?: 28f
                            val x = attrFloat(child, "x") + elemTx
                            val y = (attrFloat(child, "y") + elemTy - fontSize).coerceAtLeast(0f)
                            val color = parseCssColor(styleOrAttr(child, "fill")) ?: 0xFF111827.toInt()
                            val bold = styleOrAttr(child, "font-weight").contains("bold", true)
                            val italic = styleOrAttr(child, "font-style").contains("italic", true)
                            val deco = styleOrAttr(child, "text-decoration")
                            objects.add(
                                PageObject(
                                    id = UUID.randomUUID().toString(),
                                    kind = PageItemKind.TEXT,
                                    x = x, y = y,
                                    width = maxOf(180f, txt.length * fontSize * 0.62f),
                                    height = fontSize * 1.6f,
                                    text = txt, color = color, fontSize = fontSize,
                                    bold = bold, italic = italic,
                                    underline = deco.contains("underline", true),
                                    strikethrough = deco.contains("line-through", true),
                                    rotation = elemRotation
                                )
                            )
                        }
                    }
                    "image" -> {
                        val href = child.getAttribute("href").ifBlank { child.getAttribute("xlink:href") }
                        if (href.startsWith("data:image/") && href.contains("base64,")) {
                            val b64 = href.substringAfter("base64,").replace(Regex("\\s+"), "")
                            val bytes = runCatching { Base64.getDecoder().decode(b64) }.getOrNull()
                            if (bytes != null && bytes.isNotEmpty()) {
                                val path = "${assetPrefix}_${assets.size + 1}.png"
                                assets[path] = bytes
                                objects.add(
                                    PageObject(
                                        id = UUID.randomUUID().toString(),
                                        kind = PageItemKind.IMAGE,
                                        x = attrFloat(child, "x") + elemTx,
                                        y = attrFloat(child, "y") + elemTy,
                                        width = attrFloat(child, "width").takeIf { it > 0f } ?: 320f,
                                        height = attrFloat(child, "height").takeIf { it > 0f } ?: 240f,
                                        assetPath = path,
                                        rotation = elemRotation
                                    )
                                )
                            }
                        }
                    }
                }

                // If this group/element had a mask="url(#...)", attach its precision eraser cutouts directly to those strokes!
                if (maskId != null && strokes.size > startStrokeIdx) {
                    val cutouts = masks[maskId]
                    if (!cutouts.isNullOrEmpty()) {
                        val attachedMasks = cutouts.map { EraserMask(it.points, it.width) }
                        for (k in startStrokeIdx until strokes.size) {
                            strokes[k] = strokes[k].copy(masks = strokes[k].masks + attachedMasks)
                        }
                    }
                }
            }
        }

        walk(root)

        val page = Page(
            strokes = strokes,
            width = pageW,
            height = pageH,
            template = PageTemplate.PLAIN,
            paperColor = paperColor,
            objects = objects
        )
        return page to assets
    }

    private fun parseTranslate(transform: String): Pair<Float, Float> {
        if (transform.isBlank()) return 0f to 0f
        val m = Regex("""translate\(\s*([-+]?\d*\.?\d+)(?:[\s,]+([-+]?\d*\.?\d+))?""").find(transform) ?: return 0f to 0f
        val tx = m.groupValues[1].toFloatOrNull() ?: 0f
        val ty = m.groupValues.getOrNull(2)?.toFloatOrNull() ?: 0f
        return tx to ty
    }

    private fun parseRotate(transform: String): Triple<Float, Float?, Float?> {
        if (transform.isBlank()) return Triple(0f, null, null)
        val m = Regex("""rotate\(\s*([-+]?\d*\.?\d+)(?:[\s,]+([-+]?\d*\.?\d+)[\s,]+([-+]?\d*\.?\d+))?""").find(transform)
            ?: return Triple(0f, null, null)
        val deg = m.groupValues[1].toFloatOrNull() ?: 0f
        val cx = m.groupValues.getOrNull(2)?.toFloatOrNull()
        val cy = m.groupValues.getOrNull(3)?.toFloatOrNull()
        return Triple(deg, cx, cy)
    }

    private fun collectMaskCutouts(maskEl: Element, out: MutableList<Stroke>) {
        val nodes = maskEl.childNodes
        for (i in 0 until nodes.length) {
            val child = nodes.item(i) as? Element ?: continue
            val tag = child.tagName.lowercase().substringAfter(':')
            if (tag == "g") { collectMaskCutouts(child, out); continue }
            val strokeAttr = styleOrAttr(child, "stroke")
            val fillAttr = styleOrAttr(child, "fill")
            // In SVG masks, white = visible, black/dark = erased cutout
            val isCutout = isDarkMaskColor(strokeAttr) || (tag != "rect" && isDarkMaskColor(fillAttr))
            if (!isCutout) continue
            val width = (styleOrAttr(child, "stroke-width").removeSuffix("px").toFloatOrNull() ?: 24f).coerceAtLeast(4f)
            when (tag) {
                "path" -> parsePathData(child.getAttribute("d")).forEach { pts ->
                    if (pts.isNotEmpty()) out.add(Stroke(pts, 0, width, Tool.ERASER))
                }
                "polyline", "polygon" -> {
                    val pts = parsePointsAttr(child.getAttribute("points"), tag == "polygon")
                    if (pts.isNotEmpty()) out.add(Stroke(pts, 0, width, Tool.ERASER))
                }
                "line" -> {
                    val pts = listOf(Point(attrFloat(child, "x1"), attrFloat(child, "y1")), Point(attrFloat(child, "x2"), attrFloat(child, "y2")))
                    out.add(Stroke(pts, 0, width, Tool.ERASER))
                }
                "circle" -> {
                    val cx = attrFloat(child, "cx"); val cy = attrFloat(child, "cy"); val r = attrFloat(child, "r")
                    if (r > 0f) out.add(Stroke(listOf(Point(cx, cy)), 0, r * 2f, Tool.ERASER))
                }
            }
        }
    }

    private fun isDarkMaskColor(raw: String): Boolean {
        val v = raw.trim().lowercase()
        if (v.isEmpty() || v == "none" || v == "transparent") return false
        if (v == "black" || v == "#000" || v == "#000000") return true
        val c = parseCssColor(v) ?: return false
        val lum = (((c ushr 16) and 0xFF) * 299 + ((c ushr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
        return lum < 80
    }

    private fun strokeFromElement(el: Element, pts: List<Point>, inheritedOpacity: Float): Stroke? {
        if (pts.isEmpty()) return null
        val strokeStr = styleOrAttr(el, "stroke")
        val fillStr = styleOrAttr(el, "fill")
        val color = parseCssColor(strokeStr) ?: parseCssColor(fillStr) ?: return null
        val width = (styleOrAttr(el, "stroke-width").removeSuffix("px").toFloatOrNull() ?: 4f).coerceIn(1f, 96f)
        val strokeOp = (styleOrAttr(el, "stroke-opacity").toFloatOrNull() ?: styleOrAttr(el, "fill-opacity").toFloatOrNull() ?: 1f) * inheritedOpacity
        val blend = styleOrAttr(el, "mix-blend-mode").lowercase()
        val cap = styleOrAttr(el, "stroke-linecap").lowercase()
        val dash = styleOrAttr(el, "stroke-dasharray")

        val isHighlighter = blend == "multiply" || blend == "screen" || (strokeOp < 0.85f && width >= 10f)
        val tool = if (isHighlighter) Tool.HIGHLIGHTER else Tool.PEN
        val style = when {
            dash.isBlank() || dash == "none" -> StrokeStyle.SOLID
            dash.trim().startsWith("0.") || dash.trim().startsWith("1 ") -> StrokeStyle.DOTTED
            else -> StrokeStyle.DASHED
        }
        return Stroke(
            points = pts,
            color = color,
            width = width,
            tool = tool,
            style = style,
            opacity = strokeOp.coerceIn(0.1f, 1f),
            roundCap = cap != "butt" && cap != "square"
        )
    }

    private fun parseDimensions(root: Element): Pair<Float, Float> {
        val vb = root.getAttribute("viewBox").trim()
        if (vb.isNotEmpty()) {
            val nums = vb.split(Regex("[\\s,]+")).mapNotNull { it.toFloatOrNull() }
            if (nums.size == 4 && nums[2] > 10f && nums[3] > 10f) return nums[2] to nums[3]
        }
        val w = root.getAttribute("width").replace(Regex("[^0-9.]"), "").toFloatOrNull() ?: Page.WIDTH
        val h = root.getAttribute("height").replace(Regex("[^0-9.]"), "").toFloatOrNull() ?: Page.HEIGHT
        return w.coerceAtLeast(100f) to h.coerceAtLeast(100f)
    }

    /** Full SVG path data parser supporting M/L/H/V/Q/T/C/S/A/Z (absolute & relative). */
    fun parsePathData(d: String): List<List<Point>> {
        if (d.isBlank()) return emptyList()
        val tokens = Regex("[MmLlHhVvQqTtCcSsAaZz]|[-+]?(?:\\d*\\.\\d+|\\d+)(?:[eE][-+]?\\d+)?")
            .findAll(d).map { it.value }.toList()
        val result = mutableListOf<List<Point>>()
        var cur = mutableListOf<Point>()
        var cx = 0f; var cy = 0f
        var sx = 0f; var sy = 0f
        var lastCtrlX = 0f; var lastCtrlY = 0f
        var lastCmd = ' '
        var idx = 0

        fun nextF(): Float? = tokens.getOrNull(idx)?.toFloatOrNull()?.also { idx++ }

        while (idx < tokens.size) {
            val startIdx = idx
            val tok = tokens[idx]
            val isExplicitCmd = tok.length == 1 && tok[0].isLetter()
            val cmd = if (isExplicitCmd) {
                idx++; tok[0]
            } else {
                when (lastCmd) {
                    'M' -> 'L'
                    'm' -> 'l'
                    'Z', 'z', ' ' -> {
                        // Unexpected leading/post-Z numeric token: skip safely to prevent infinite loop
                        idx++
                        continue
                    }
                    else -> lastCmd
                }
            }
            when (cmd) {
                'M', 'm' -> {
                    if (cur.isNotEmpty()) { result.add(cur); cur = mutableListOf() }
                    val x = nextF() ?: break; val y = nextF() ?: break
                    cx = if (cmd == 'm') cx + x else x
                    cy = if (cmd == 'm') cy + y else y
                    sx = cx; sy = cy
                    cur.add(Point(cx, cy))
                }
                'L', 'l' -> {
                    val x = nextF() ?: break; val y = nextF() ?: break
                    cx = if (cmd == 'l') cx + x else x
                    cy = if (cmd == 'l') cy + y else y
                    cur.add(Point(cx, cy))
                }
                'H', 'h' -> {
                    val x = nextF() ?: break
                    cx = if (cmd == 'h') cx + x else x
                    cur.add(Point(cx, cy))
                }
                'V', 'v' -> {
                    val y = nextF() ?: break
                    cy = if (cmd == 'v') cy + y else y
                    cur.add(Point(cx, cy))
                }
                'Q', 'q' -> {
                    val x1 = nextF() ?: break; val y1 = nextF() ?: break
                    val x = nextF() ?: break; val y = nextF() ?: break
                    val ax1 = if (cmd == 'q') cx + x1 else x1
                    val ay1 = if (cmd == 'q') cy + y1 else y1
                    val ax = if (cmd == 'q') cx + x else x
                    val ay = if (cmd == 'q') cy + y else y
                    sampleQuad(cx, cy, ax1, ay1, ax, ay, cur)
                    lastCtrlX = ax1; lastCtrlY = ay1
                    cx = ax; cy = ay
                }
                'T', 't' -> {
                    val x = nextF() ?: break; val y = nextF() ?: break
                    val ax1 = if (lastCmd in listOf('Q', 'q', 'T', 't')) 2f * cx - lastCtrlX else cx
                    val ay1 = if (lastCmd in listOf('Q', 'q', 'T', 't')) 2f * cy - lastCtrlY else cy
                    val ax = if (cmd == 't') cx + x else x
                    val ay = if (cmd == 't') cy + y else y
                    sampleQuad(cx, cy, ax1, ay1, ax, ay, cur)
                    lastCtrlX = ax1; lastCtrlY = ay1
                    cx = ax; cy = ay
                }
                'C', 'c' -> {
                    val x1 = nextF() ?: break; val y1 = nextF() ?: break
                    val x2 = nextF() ?: break; val y2 = nextF() ?: break
                    val x = nextF() ?: break; val y = nextF() ?: break
                    val ax1 = if (cmd == 'c') cx + x1 else x1; val ay1 = if (cmd == 'c') cy + y1 else y1
                    val ax2 = if (cmd == 'c') cx + x2 else x2; val ay2 = if (cmd == 'c') cy + y2 else y2
                    val ax = if (cmd == 'c') cx + x else x; val ay = if (cmd == 'c') cy + y else y
                    sampleCubic(cx, cy, ax1, ay1, ax2, ay2, ax, ay, cur)
                    lastCtrlX = ax2; lastCtrlY = ay2
                    cx = ax; cy = ay
                }
                'S', 's' -> {
                    val x2 = nextF() ?: break; val y2 = nextF() ?: break
                    val x = nextF() ?: break; val y = nextF() ?: break
                    val ax1 = if (lastCmd in listOf('C', 'c', 'S', 's')) 2f * cx - lastCtrlX else cx
                    val ay1 = if (lastCmd in listOf('C', 'c', 'S', 's')) 2f * cy - lastCtrlY else cy
                    val ax2 = if (cmd == 's') cx + x2 else x2; val ay2 = if (cmd == 's') cy + y2 else y2
                    val ax = if (cmd == 's') cx + x else x; val ay = if (cmd == 's') cy + y else y
                    sampleCubic(cx, cy, ax1, ay1, ax2, ay2, ax, ay, cur)
                    lastCtrlX = ax2; lastCtrlY = ay2
                    cx = ax; cy = ay
                }
                'A', 'a' -> {
                    val rx = nextF() ?: break; val ry = nextF() ?: break
                    val xAxisRot = nextF() ?: break
                    val largeArc = (nextF() ?: break) != 0f
                    val sweep = (nextF() ?: break) != 0f
                    val x = nextF() ?: break; val y = nextF() ?: break
                    val ax = if (cmd == 'a') cx + x else x
                    val ay = if (cmd == 'a') cy + y else y
                    sampleArc(cx, cy, rx, ry, xAxisRot, largeArc, sweep, ax, ay, cur)
                    cx = ax; cy = ay
                }
                'Z', 'z' -> {
                    if (cur.isNotEmpty()) { cur.add(Point(sx, sy)); cx = sx; cy = sy }
                }
                else -> if (idx == startIdx) idx++
            }
            if (idx == startIdx) idx++
            lastCmd = cmd
        }
        if (cur.isNotEmpty()) result.add(cur)
        return result
    }

    /** Standard SVG F.6.5 endpoint-to-center elliptical arc parameterization. */
    private fun sampleArc(
        x1: Float, y1: Float,
        rawRx: Float, rawRy: Float,
        phiDeg: Float,
        largeArc: Boolean, sweep: Boolean,
        x2: Float, y2: Float,
        out: MutableList<Point>
    ) {
        var rx = abs(rawRx).toDouble()
        var ry = abs(rawRy).toDouble()
        if (rx < 1e-4 || ry < 1e-4 || (abs(x1 - x2) < 1e-4f && abs(y1 - y2) < 1e-4f)) {
            out.add(Point(x2, y2))
            return
        }
        val phi = Math.toRadians(phiDeg.toDouble())
        val cosP = cos(phi); val sinP = sin(phi)
        val dx2 = (x1 - x2) * 0.5
        val dy2 = (y1 - y2) * 0.5
        val x1p = cosP * dx2 + sinP * dy2
        val y1p = -sinP * dx2 + cosP * dy2

        val lambda = (x1p * x1p) / (rx * rx) + (y1p * y1p) / (ry * ry)
        if (lambda > 1.0) {
            val scale = sqrt(lambda)
            rx *= scale
            ry *= scale
        }

        val rxSq = rx * rx; val rySq = ry * ry
        val x1pSq = x1p * x1p; val y1pSq = y1p * y1p
        val num = (rxSq * rySq - rxSq * y1pSq - rySq * x1pSq).coerceAtLeast(0.0)
        val den = (rxSq * y1pSq + rySq * x1pSq).coerceAtLeast(1e-12)
        val coef = (if (largeArc == sweep) -1.0 else 1.0) * sqrt(num / den)
        val cxp = coef * (rx * y1p / ry)
        val cyp = coef * (-ry * x1p / rx)

        val cx = cosP * cxp - sinP * cyp + (x1 + x2) * 0.5
        val cy = sinP * cxp + cosP * cyp + (y1 + y2) * 0.5

        fun vecAngle(ux: Double, uy: Double, vx: Double, vy: Double): Double {
            val dot = ux * vx + uy * vy
            val len = (sqrt(ux * ux + uy * uy) * sqrt(vx * vx + vy * vy)).coerceAtLeast(1e-12)
            val ang = acos((dot / len).coerceIn(-1.0, 1.0))
            return if (ux * vy - uy * vx < 0.0) -ang else ang
        }

        val ux = (x1p - cxp) / rx; val uy = (y1p - cyp) / ry
        val vx = (-x1p - cxp) / rx; val vy = (-y1p - cyp) / ry
        val theta1 = vecAngle(1.0, 0.0, ux, uy)
        var dTheta = vecAngle(ux, uy, vx, vy)
        if (!sweep && dTheta > 0.0) dTheta -= 2.0 * PI
        else if (sweep && dTheta < 0.0) dTheta += 2.0 * PI

        val steps = ceil(abs(dTheta) / (PI / 18.0)).toInt().coerceIn(4, 72)
        for (i in 1..steps) {
            val t = theta1 + dTheta * (i.toDouble() / steps)
            val ct = cos(t); val st = sin(t)
            val px = cx + cosP * (rx * ct) - sinP * (ry * st)
            val py = cy + sinP * (rx * ct) + cosP * (ry * st)
            out.add(Point(px.toFloat(), py.toFloat()))
        }
    }

    private fun sampleQuad(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, out: MutableList<Point>) {
        val steps = 4
        for (s in 1..steps) {
            val t = s.toFloat() / steps
            val u = 1f - t
            val x = u * u * x0 + 2f * u * t * x1 + t * t * x2
            val y = u * u * y0 + 2f * u * t * y1 + t * t * y2
            out.add(Point(x, y))
        }
    }

    private fun sampleCubic(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float, out: MutableList<Point>) {
        val steps = 6
        for (s in 1..steps) {
            val t = s.toFloat() / steps
            val u = 1f - t
            val x = u * u * u * x0 + 3f * u * u * t * x1 + 3f * u * t * t * x2 + t * t * t * x3
            val y = u * u * u * y0 + 3f * u * u * t * y1 + 3f * u * t * t * y2 + t * t * t * y3
            out.add(Point(x, y))
        }
    }

    private fun parsePointsAttr(raw: String, close: Boolean): List<Point> {
        val nums = raw.trim().split(Regex("[\\s,]+")).mapNotNull { it.toFloatOrNull() }
        val pts = mutableListOf<Point>()
        var i = 0
        while (i + 1 < nums.size) {
            pts.add(Point(nums[i], nums[i + 1]))
            i += 2
        }
        if (close && pts.size >= 2) pts.add(pts.first())
        return pts
    }

    private fun styleOrAttr(el: Element, name: String): String {
        val direct = el.getAttribute(name).trim()
        if (direct.isNotEmpty()) return direct
        val style = el.getAttribute("style")
        if (style.isNotBlank()) {
            style.split(';').forEach { part ->
                val kv = part.split(':', limit = 2)
                if (kv.size == 2 && kv[0].trim().equals(name, ignoreCase = true)) {
                    return kv[1].trim()
                }
            }
        }
        return ""
    }

    private fun extractUrlId(raw: String): String? {
        val m = Regex("url\\(#([^)]+)\\)").find(raw) ?: return null
        return m.groupValues[1].trim().takeIf { it.isNotEmpty() }
    }

    private fun attrFloat(el: Element, name: String): Float =
        el.getAttribute(name).replace(Regex("[^0-9.+-]"), "").toFloatOrNull() ?: 0f

    private fun parseCssColor(raw: String): Int? {
        val v = raw.trim().lowercase()
        if (v.isEmpty() || v == "none" || v == "transparent" || v.startsWith("url(")) return null
        if (v.startsWith("#")) {
            val hex = v.removePrefix("#")
            return when (hex.length) {
                3 -> {
                    val r = hex[0].toString().repeat(2)
                    val g = hex[1].toString().repeat(2)
                    val b = hex[2].toString().repeat(2)
                    runCatching { ColorHex.parse("#FF$r$g$b") }.getOrNull()
                }
                6 -> runCatching { ColorHex.parse("#$hex") }.getOrNull()
                // CSS 8-digit hex is #RRGGBBAA -> convert to Android/ColorHex #AARRGGBB
                8 -> runCatching { ColorHex.parse("#${hex.substring(6, 8)}${hex.substring(0, 6)}") }.getOrNull()
                else -> null
            }
        }
        val rgbMatch = Regex("rgba?\\(([^)]+)\\)").find(v)
        if (rgbMatch != null) {
            val parts = rgbMatch.groupValues[1].split(',').map { it.trim() }
            if (parts.size >= 3) {
                val r = parts[0].toFloatOrNull()?.toInt()?.coerceIn(0, 255) ?: return null
                val g = parts[1].toFloatOrNull()?.toInt()?.coerceIn(0, 255) ?: return null
                val b = parts[2].toFloatOrNull()?.toInt()?.coerceIn(0, 255) ?: return null
                val a = if (parts.size >= 4) ((parts[3].toFloatOrNull() ?: 1f) * 255f).toInt().coerceIn(0, 255) else 255
                return (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return when (v) {
            "black" -> 0xFF000000.toInt()
            "white" -> 0xFFFFFFFF.toInt()
            "red" -> 0xFFDC2626.toInt()
            "blue" -> 0xFF2563EB.toInt()
            "green" -> 0xFF16A34A.toInt()
            "yellow" -> 0xFFEAB308.toInt()
            "orange" -> 0xFFEA580C.toInt()
            "purple" -> 0xFF7C3AED.toInt()
            "pink" -> 0xFFEC4899.toInt()
            "gray", "grey" -> 0xFF64748B.toInt()
            else -> null
        }
    }
}
