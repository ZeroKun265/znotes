package com.zerokun265.znotes

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.ColorHex
import com.zerokun265.znotes.core.CoverStyle
import com.zerokun265.znotes.core.PageOrientation
import com.zerokun265.znotes.core.PageSize
import com.zerokun265.znotes.core.PageTemplate
import com.zerokun265.znotes.core.TemplateSpec

/**
 * Reusable UI panel for picking page size, orientation, cover style, template
 * (Plain/Dots/Grid/Rule/Cornell/Staff/Weekly), pattern spacing, pattern color,
 * and paper color with a live preview.
 */
class TemplatePickerHelper(
    private val context: Context,
    initial: TemplateSpec = TemplateSpec(),
    initialCover: CoverStyle = CoverStyle.NONE,
    private val showSizeAndCover: Boolean = true,
    initialCustomCoverId: String? = null
) {
    var spec: TemplateSpec = initial
        private set
    var cover: CoverStyle = initialCover
        private set
    var customCoverId: String? = initialCustomCoverId
        private set

    val view: LinearLayout = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private val previewRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = UiUtils.dp(context, 10)
        }
    }
    private val coverPreview = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val preview = PaperPreviewView(context)
    private val builtInChips = mutableListOf<Pair<PageTemplate, Chip>>()
    private val customTemplateRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, UiUtils.dp(context, 6), 0, UiUtils.dp(context, 6))
    }
    private val sizeBtn = MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle)
    private val orientBtn = MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle)
    private val spacingValueLabel = TextView(context).apply {
        textSize = 13f
        setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
    }
    private val spacingSlider = Slider(context).apply {
        valueFrom = TemplateSpec.MIN_SPACING
        valueTo = TemplateSpec.MAX_SPACING
        stepSize = 4f
        value = initial.spacing.coerceIn(TemplateSpec.MIN_SPACING, TemplateSpec.MAX_SPACING)
    }

    private val patternSwatchViews = mutableListOf<Pair<Int, View>>()
    private val paperSwatchViews = mutableListOf<Pair<Int, View>>()
    private val coverLabel = TextView(context).apply {
        textSize = 13f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
    }
    private val coverSwatchViews = mutableListOf<Pair<CoverStyle, TextView>>()

    init {
        if (showSizeAndCover) {
            coverPreview.setOnClickListener { openCoverPicker() }
            previewRow.addView(coverPreview, LinearLayout.LayoutParams(UiUtils.dp(context, 76), UiUtils.dp(context, 108)).apply {
                marginEnd = UiUtils.dp(context, 12)
            })
        }
        previewRow.addView(preview, LinearLayout.LayoutParams(UiUtils.dp(context, 92), UiUtils.dp(context, 128)))
        view.addView(previewRow)

        if (showSizeAndCover) {
            val sizeRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiUtils.dp(context, 8)
                }
            }
            sizeBtn.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = UiUtils.dp(context, 8)
                }
                setOnClickListener { pickPageSize() }
            }
            orientBtn.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    val next = if (spec.orientation == PageOrientation.PORTRAIT) PageOrientation.LANDSCAPE else PageOrientation.PORTRAIT
                    spec = spec.copy(orientation = next)
                    refreshState()
                }
            }
            sizeRow.addView(sizeBtn)
            sizeRow.addView(orientBtn)
            view.addView(sizeRow)

            val coverHeader = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            coverLabel.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            coverHeader.addView(coverLabel)
            coverHeader.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                text = context.getString(R.string.choose_cover)
                textSize = 11.5f
                setPadding(UiUtils.dp(context, 10), 0, UiUtils.dp(context, 10), 0)
                setOnClickListener { openCoverPicker() }
            })
            view.addView(coverHeader)
            view.addView(buildCoverRow())
        }

        view.addView(label(context.getString(R.string.template_section_label)))
        val chips = ChipGroup(context).apply {
            isSingleSelection = true
            isSelectionRequired = true
            chipSpacingHorizontal = UiUtils.dp(context, 6)
        }
        val tplMap = PageTemplate.entries.map { it to LocalizedLabels.template(context, it) }
        tplMap.forEach { (tpl, title) ->
            val chip = Chip(context).apply {
                id = View.generateViewId()
                text = title
                isCheckable = true
                isChecked = (spec.customTemplateId == null && tpl == spec.template)
                setOnClickListener { spec = spec.copy(template = tpl, customTemplateId = null); refreshState() }
            }
            builtInChips.add(tpl to chip)
            chips.addView(chip)
        }
        view.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        })

        // Custom Templates strip (image / single-page PDF templates)
        val customTplHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = UiUtils.dp(context, 6)
            }
        }
        customTplHeader.addView(label(context.getString(R.string.custom_templates_label)).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        customTplHeader.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.custom_template_import_btn)
            textSize = 11.5f
            setPadding(UiUtils.dp(context, 10), 0, UiUtils.dp(context, 10), 0)
            setOnClickListener {
                val ok = CustomMediaStore.launchImportPicker(context, CustomMediaKind.TEMPLATE) { imported ->
                    if (imported == null) {
                        Toast.makeText(context, context.getString(R.string.custom_media_import_failed), Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, context.getString(R.string.custom_template_imported, imported.name), Toast.LENGTH_SHORT).show()
                        spec = spec.copy(template = PageTemplate.PLAIN, customTemplateId = imported.id)
                        rebuildCustomTemplateStrip()
                        refreshState()
                    }
                }
                if (!ok) {
                    Toast.makeText(context, context.getString(R.string.custom_media_import_failed), Toast.LENGTH_SHORT).show()
                }
            }
        })
        view.addView(customTplHeader)
        view.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(customTemplateRow)
        })
        rebuildCustomTemplateStrip()

        val spacingHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = UiUtils.dp(context, 8)
            }
        }
        spacingHeader.addView(label(context.getString(R.string.pattern_spacing_label)).apply { layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) })
        spacingHeader.addView(spacingValueLabel)
        view.addView(spacingHeader)
        spacingSlider.addOnChangeListener { _, value, _ -> spec = spec.copy(spacing = value); refreshState() }
        view.addView(spacingSlider)

        view.addView(label(context.getString(R.string.pattern_color_label)))
        view.addView(buildSwatchRow(UiUtils.PATTERN_COLORS, patternSwatchViews, { color ->
            spec = spec.copy(patternColor = color); refreshState()
        }) {
            if (spec.template != PageTemplate.PLAIN) {
                ColorPickerDialog.showWithPalettes(context, context.getString(R.string.pattern_color_label), spec.patternColor) { spec = spec.copy(patternColor = it); refreshState() }
            }
        })

        view.addView(label(context.getString(R.string.paper_color_label)).apply { setPadding(0, UiUtils.dp(context, 6), 0, 0) })
        view.addView(buildSwatchRow(UiUtils.PAPER_COLORS, paperSwatchViews, { color ->
            spec = spec.copy(paperColor = color); refreshState()
        }) {
            ColorPickerDialog.showWithPalettes(context, context.getString(R.string.paper_color_label), spec.paperColor) { spec = spec.copy(paperColor = it); refreshState() }
        })

        refreshState()
    }

    private fun openCoverPicker() {
        CoverPickerDialog.show(
            context = context,
            title = context.getString(R.string.notebook_cover_title),
            current = cover,
            includeNone = true,
            currentCustomCoverId = customCoverId
        ) { chosen, customId ->
            cover = chosen
            customCoverId = customId
            refreshState()
        }
    }

    private fun rebuildCustomTemplateStrip() {
        customTemplateRow.removeAllViews()
        val items = CustomMediaStore.list(context, CustomMediaKind.TEMPLATE)
        if (items.isEmpty()) {
            customTemplateRow.addView(TextView(context).apply {
                text = context.getString(R.string.custom_templates_empty_hint)
                textSize = 11.5f
                setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
            })
            return
        }
        val ring = UiUtils.colorPrimary(context)
        val outline = UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.LTGRAY)
        items.forEach { item ->
            val selected = spec.customTemplateId == item.id
            val card = MaterialCardView(context).apply {
                radius = UiUtils.dpF(context, 8f)
                strokeWidth = UiUtils.dp(context, if (selected) 2 else 1)
                setStrokeColor(if (selected) ring else outline)
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 62), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = UiUtils.dp(context, 8)
                }
            }
            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(UiUtils.dp(context, 4), UiUtils.dp(context, 4), UiUtils.dp(context, 4), UiUtils.dp(context, 4))
            }
            col.addView(ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(CustomMediaStore.loadThumbnail(context, CustomMediaKind.TEMPLATE, item.id, maxPx = 180))
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 50), UiUtils.dp(context, 66))
            })
            col.addView(TextView(context).apply {
                text = item.name
                textSize = 10f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setPadding(0, UiUtils.dp(context, 3), 0, 0)
            })
            card.addView(col)
            card.setOnClickListener {
                spec = spec.copy(template = PageTemplate.PLAIN, customTemplateId = item.id)
                rebuildCustomTemplateStrip()
                refreshState()
            }
            card.setOnLongClickListener {
                MaterialAlertDialogBuilder(context)
                    .setTitle(context.getString(R.string.custom_template_delete_title))
                    .setMessage(context.getString(R.string.custom_media_delete_msg, item.name))
                    .setPositiveButton(context.getString(R.string.action_delete)) { _, _ ->
                        CustomMediaStore.delete(context, CustomMediaKind.TEMPLATE, item.id)
                        if (spec.customTemplateId == item.id) {
                            spec = spec.copy(customTemplateId = null)
                        }
                        rebuildCustomTemplateStrip()
                        refreshState()
                    }
                    .setNegativeButton(context.getString(R.string.cancel), null)
                    .show()
                true
            }
            customTemplateRow.addView(card)
        }
    }

    private fun pickPageSize() {
        val entries = PageSize.entries
        val names = entries.map { it.label }.toTypedArray()
        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.page_size_title))
            .setSingleChoiceItems(names, entries.indexOf(spec.pageSize)) { d, idx ->
                d.dismiss()
                spec = spec.copy(pageSize = entries[idx])
                refreshState()
            }
            .show()
    }

    private fun buildCoverRow(): HorizontalScrollView {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, UiUtils.dp(context, 6), 0, UiUtils.dp(context, 8))
        }
        CoverStyle.entries.forEach { cs ->
            val v = TextView(context).apply {
                text = if (cs == CoverStyle.NONE) context.getString(R.string.none_label) else ""
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, if (cs == CoverStyle.NONE) 46 else 36), UiUtils.dp(context, 44)).apply {
                    marginEnd = UiUtils.dp(context, 8)
                }
                setOnClickListener { cover = cs; customCoverId = null; refreshState() }
            }
            coverSwatchViews.add(cs to v)
            row.addView(v)
        }
        return HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(row) }
    }

    private fun buildSwatchRow(
        colors: List<Int>,
        registry: MutableList<Pair<Int, View>>,
        onPick: (Int) -> Unit,
        onCustom: () -> Unit
    ): HorizontalScrollView {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, UiUtils.dp(context, 6), 0, UiUtils.dp(context, 4))
        }
        val size = UiUtils.dp(context, 32)
        val gap = UiUtils.dp(context, 10)
        colors.forEach { c ->
            val swatch = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = gap }
                setOnClickListener { onPick(c) }
            }
            registry.add(c to swatch)
            row.addView(swatch)
        }
        row.addView(TextView(context).apply {
            text = "+"; textSize = 16f; gravity = Gravity.CENTER
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.LTGRAY))
                setStroke(UiUtils.dp(context, 1), Color.argb(80, 128, 128, 128))
            }
            layoutParams = LinearLayout.LayoutParams(size, size)
            setOnClickListener { onCustom() }
        })
        return HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(row) }
    }

    private fun refreshState() {
        preview.spec = spec
        preview.customBitmap = spec.customTemplateId?.let {
            CustomMediaStore.loadThumbnail(context, CustomMediaKind.TEMPLATE, it, maxPx = 320)
        }
        val isLand = spec.orientation == PageOrientation.LANDSCAPE
        preview.layoutParams = (preview.layoutParams as LinearLayout.LayoutParams).apply {
            width = UiUtils.dp(context, if (isLand) 132 else 92)
            height = UiUtils.dp(context, if (isLand) 92 else 128)
        }
        sizeBtn.text = context.getString(R.string.size_labeled, spec.pageSize.label)
        orientBtn.text = context.getString(if (isLand) R.string.orientation_horizontal else R.string.orientation_vertical)

        val isCustomTpl = spec.customTemplateId != null
        builtInChips.forEach { (tpl, chip) ->
            chip.isChecked = !isCustomTpl && tpl == spec.template
        }
        val hasPattern = !isCustomTpl && spec.template != PageTemplate.PLAIN
        spacingSlider.isEnabled = hasPattern
        spacingValueLabel.text = if (hasPattern) "${spec.spacing.toInt()} pt" else context.getString(R.string.off_label)

        val ring = UiUtils.colorPrimary(context)
        patternSwatchViews.forEach { (c, v) ->
            v.isEnabled = hasPattern
            v.alpha = if (hasPattern) 1f else 0.35f
            styleSwatch(v, c, c == spec.patternColor, ring)
        }
        paperSwatchViews.forEach { (c, v) -> styleSwatch(v, c, c == spec.paperColor, ring) }

        if (showSizeAndCover) {
            val customCovItem = customCoverId?.let { cid -> CustomMediaStore.list(context, CustomMediaKind.COVER).firstOrNull { it.id == cid } }
            val coverName = customCovItem?.name ?: LocalizedLabels.coverStyle(context, cover)
            coverLabel.text = context.getString(R.string.cover_labeled, coverName)

            val customBmp = customCovItem?.let { CustomMediaStore.loadThumbnail(context, CustomMediaKind.COVER, it.id, maxPx = 280) }
            if (customBmp != null) {
                coverPreview.visibility = View.VISIBLE
                coverPreview.setImageBitmap(customBmp)
                coverPreview.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = UiUtils.dpF(context, 8f)
                    setStroke(UiUtils.dp(context, 2), ring)
                }
                coverPreview.clipToOutline = true
            } else {
                coverPreview.setImageDrawable(null)
                val cColor = runCatching { ColorHex.parse(cover.colorHex) }.getOrDefault(Color.TRANSPARENT)
                val aColor = runCatching { ColorHex.parse(cover.accentHex) }.getOrDefault(Color.GRAY)
                coverPreview.visibility = if (cover == CoverStyle.NONE) View.GONE else View.VISIBLE
                coverPreview.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = UiUtils.dpF(context, 8f)
                    setColor(if (cover == CoverStyle.NONE) Color.TRANSPARENT else cColor)
                    setStroke(UiUtils.dp(context, 2), aColor)
                }
            }
            coverSwatchViews.forEach { (cs, v) ->
                val fill = runCatching { ColorHex.parse(cs.colorHex) }.getOrDefault(Color.TRANSPARENT)
                val acc = runCatching { ColorHex.parse(cs.accentHex) }.getOrDefault(Color.GRAY)
                val isSel = customCoverId == null && cs == cover
                v.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = UiUtils.dpF(context, 6f)
                    setColor(if (cs == CoverStyle.NONE) Color.TRANSPARENT else fill)
                    setStroke(UiUtils.dp(context, if (isSel) 3 else 1), if (isSel) ring else acc)
                }
            }
        }
    }

    private fun styleSwatch(view: View, fill: Int, selected: Boolean, ringColor: Int) {
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
            setStroke(UiUtils.dp(context, if (selected) 3 else 1), if (selected) ringColor else Color.argb(60, 128, 128, 128))
        }
    }

    private fun label(text: String) = TextView(context).apply {
        this.text = text
        textSize = 13f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
    }
}
