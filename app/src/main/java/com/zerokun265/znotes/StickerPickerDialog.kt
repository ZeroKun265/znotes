package com.zerokun265.znotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zerokun265.znotes.core.StickerSection

/**
 * Multi-tab sticker picker dialog:
 * - **Icons**: built-in FOSS procedural vector icons ([StickerRenderer.CATALOG]).
 * - **User sections/tabs**: custom tabs created via the `+` button, holding both
 *   imported SVG/image stickers and lossless copy-paste vector selection stickers.
 * - **`+ Import SVG / Image`** button available across all tabs.
 */
object StickerPickerDialog {

    private const val TAB_ICONS = "__icons__"

    fun show(
        context: Context,
        initialSectionId: String? = null,
        onPickBuiltIn: (StickerDef) -> Unit,
        onPickCustom: (CustomSticker) -> Unit,
        onImportCustom: (targetSectionId: String?) -> Unit
    ) {
        lateinit var dialog: androidx.appcompat.app.AlertDialog
        var sections = CustomStickerStore.listSections(context)
        var activeTabId: String = if (initialSectionId != null && sections.any { it.id == initialSectionId }) {
            initialSectionId
        } else {
            TAB_ICONS
        }
        var currentItems: List<CustomSticker> = emptyList()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = UiUtils.dp(context, 14)
            setPadding(pad, UiUtils.dp(context, 8), pad, UiUtils.dp(context, 4))
        }

        val tabsGroup = ChipGroup(context).apply {
            isSingleSelection = true
            isSelectionRequired = true
            isSingleLine = true
            chipSpacingHorizontal = UiUtils.dp(context, 6)
        }
        val tabsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(tabsGroup)
        }
        val tabsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(tabsRow)
        }
        root.addView(tabsScroll)

        // Import SVG/Image bar is shown in ALL tabs
        val importBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiUtils.dp(context, 6), 0, UiUtils.dp(context, 6))
        }
        val importBtn = MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.stickers_import_btn)
            textSize = 12f
            setOnClickListener {
                dialog.dismiss()
                val targetSec = if (activeTabId == TAB_ICONS) sections.firstOrNull()?.id else activeTabId
                onImportCustom(targetSec)
            }
        }
        val hintText = TextView(context).apply {
            text = context.getString(R.string.stickers_custom_longpress_hint)
            textSize = 11f
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
            setPadding(UiUtils.dp(context, 10), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        importBar.addView(importBtn)
        importBar.addView(hintText)
        root.addView(importBar)

        val emptyLabel = TextView(context).apply {
            text = context.getString(R.string.stickers_custom_empty)
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
            setPadding(UiUtils.dp(context, 12), UiUtils.dp(context, 36), UiUtils.dp(context, 12), UiUtils.dp(context, 36))
        }
        root.addView(emptyLabel)

        val widthDp = context.resources.displayMetrics.widthPixels / context.resources.displayMetrics.density
        val cols = (widthDp / 95f).toInt().coerceIn(4, 6)
        val recycler = RecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, cols)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiUtils.responsiveHeightPx(context, 0.48f, 180, 340)
            )
            setPadding(0, UiUtils.dp(context, 4), 0, UiUtils.dp(context, 4))
        }
        root.addView(recycler)

        val builtInAdapter = object : RecyclerView.Adapter<BuiltInHolder>() {
            override fun getItemCount(): Int = StickerRenderer.CATALOG.size
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): BuiltInHolder {
                val card = makeCard(parent.context)
                val col = makeCol(parent.context)
                val preview = StickerPreview(parent.context).apply {
                    layoutParams = LinearLayout.LayoutParams(UiUtils.dp(parent.context, 44), UiUtils.dp(parent.context, 44))
                }
                val label = makeLabel(parent.context)
                col.addView(preview); col.addView(label); card.addView(col)
                return BuiltInHolder(card, preview, label)
            }

            override fun onBindViewHolder(holder: BuiltInHolder, position: Int) {
                val def = StickerRenderer.CATALOG[position]
                holder.preview.def = def
                holder.label.text = LocalizedLabels.stickerLabel(holder.label.context, def.id, def.label)
                holder.card.setOnClickListener {
                    dialog.dismiss()
                    onPickBuiltIn(def)
                }
            }
        }

        lateinit var rebuildTabs: () -> Unit
        lateinit var refreshView: () -> Unit

        val customAdapter = object : RecyclerView.Adapter<CustomHolder>() {
            override fun getItemCount(): Int = currentItems.size
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CustomHolder {
                val card = makeCard(parent.context)
                val col = makeCol(parent.context)
                val preview = ImageView(parent.context).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(UiUtils.dp(parent.context, 48), UiUtils.dp(parent.context, 48))
                }
                val label = makeLabel(parent.context)
                col.addView(preview); col.addView(label); card.addView(col)
                return CustomHolder(card, preview, label)
            }

            override fun onBindViewHolder(holder: CustomHolder, position: Int) {
                val item = currentItems[position]
                val bmp: Bitmap? = CustomStickerStore.loadBitmap(item)
                holder.preview.setImageBitmap(bmp)
                holder.label.text = item.label
                holder.card.setOnClickListener {
                    dialog.dismiss()
                    onPickCustom(item)
                }
                holder.card.setOnLongClickListener {
                    MaterialAlertDialogBuilder(context)
                        .setTitle(context.getString(R.string.stickers_delete_title))
                        .setMessage(context.getString(R.string.stickers_delete_msg, item.label))
                        .setPositiveButton(R.string.action_delete) { _, _ ->
                            CustomStickerStore.delete(context, item)
                            refreshView()
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .show()
                    true
                }
            }
        }

        fun promptNewSection(onCreated: (StickerSection) -> Unit) {
            val input = EditText(context).apply {
                hint = context.getString(R.string.stickers_new_section_hint)
                setSingleLine(true)
            }
            val wrap = LinearLayout(context).apply {
                val p = UiUtils.dp(context, 20)
                setPadding(p, UiUtils.dp(context, 8), p, 0)
                addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }
            MaterialAlertDialogBuilder(context)
                .setTitle(context.getString(R.string.stickers_new_section_title))
                .setView(wrap)
                .setPositiveButton(context.getString(R.string.create)) { _, _ ->
                    val name = input.text.toString().trim()
                    if (name.isNotEmpty()) {
                        val sec = CustomStickerStore.createSection(context, name)
                        onCreated(sec)
                    }
                }
                .setNegativeButton(context.getString(R.string.cancel), null)
                .show()
        }

        fun promptSectionMenu(sec: StickerSection) {
            MaterialAlertDialogBuilder(context)
                .setTitle(sec.name)
                .setItems(
                    arrayOf(
                        context.getString(R.string.rename),
                        context.getString(R.string.action_delete)
                    )
                ) { _, which ->
                    if (which == 0) {
                        NotebookDialogs.showRenameDialog(context, context.getString(R.string.stickers_rename_section), sec.name) { newName ->
                            CustomStickerStore.renameSection(context, sec.id, newName)
                            sections = CustomStickerStore.listSections(context)
                            rebuildTabs()
                        }
                    } else {
                        MaterialAlertDialogBuilder(context)
                            .setTitle(context.getString(R.string.stickers_delete_section_title))
                            .setMessage(context.getString(R.string.stickers_delete_section_msg, sec.name))
                            .setPositiveButton(context.getString(R.string.action_delete)) { _, _ ->
                                CustomStickerStore.deleteSection(context, sec.id)
                                sections = CustomStickerStore.listSections(context)
                                if (activeTabId == sec.id) activeTabId = TAB_ICONS
                                rebuildTabs()
                                refreshView()
                            }
                            .setNegativeButton(context.getString(R.string.cancel), null)
                            .show()
                    }
                }
                .show()
        }

        rebuildTabs = {
            tabsGroup.removeAllViews()
            // Remove any old "+" add button
            while (tabsRow.childCount > 1) tabsRow.removeViewAt(1)

            val iconsChip = Chip(context).apply {
                id = View.generateViewId()
                text = context.getString(R.string.stickers_icons_tab)
                isCheckable = true
                isChecked = activeTabId == TAB_ICONS
                setOnClickListener { activeTabId = TAB_ICONS; refreshView() }
            }
            tabsGroup.addView(iconsChip)

            for (sec in sections) {
                val chip = Chip(context).apply {
                    id = View.generateViewId()
                    text = sec.name
                    isCheckable = true
                    isChecked = activeTabId == sec.id
                    setOnClickListener { activeTabId = sec.id; refreshView() }
                    setOnLongClickListener { promptSectionMenu(sec); true }
                }
                tabsGroup.addView(chip)
            }

            val addSectionBtn = MaterialButton(context, null, MaterialR.attr.materialButtonTonalStyle).apply {
                text = "+"
                contentDescription = context.getString(R.string.stickers_new_section_title)
                minWidth = 0; minimumWidth = 0
                setPadding(UiUtils.dp(context, 12), 0, UiUtils.dp(context, 12), 0)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = UiUtils.dp(context, 6)
                }
                setOnClickListener {
                    promptNewSection { created ->
                        sections = CustomStickerStore.listSections(context)
                        activeTabId = created.id
                        rebuildTabs()
                        refreshView()
                    }
                }
            }
            tabsRow.addView(addSectionBtn)
        }

        refreshView = {
            val isIcons = activeTabId == TAB_ICONS
            hintText.visibility = if (isIcons) View.GONE else View.VISIBLE
            if (isIcons) {
                emptyLabel.visibility = View.GONE
                recycler.visibility = View.VISIBLE
                recycler.adapter = builtInAdapter
            } else {
                currentItems = CustomStickerStore.listInSection(context, activeTabId)
                emptyLabel.visibility = if (currentItems.isEmpty()) View.VISIBLE else View.GONE
                recycler.visibility = if (currentItems.isEmpty()) View.GONE else View.VISIBLE
                recycler.adapter = customAdapter
                customAdapter.notifyDataSetChanged()
            }
        }

        rebuildTabs()
        refreshView()

        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.stickers_dialog_title))
            .setView(root)
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /**
     * Dialog shown when tapping **Save to Stickers** on a canvas selection:
     * lets the user name the sticker, choose an existing section tab, or create a new tab on the fly.
     */
    fun showSaveToStickerDialog(
        context: Context,
        onConfirm: (label: String, sectionId: String) -> Unit
    ) {
        var sections = CustomStickerStore.listSections(context)
        if (sections.isEmpty()) {
            sections = listOf(CustomStickerStore.ensureDefaultSection(context))
        }
        var chosenSectionId = sections.first().id

        val nameInput = EditText(context).apply {
            hint = context.getString(R.string.stickers_save_name_hint)
            setSingleLine(true)
            setText(context.getString(R.string.stickers_default_name))
            selectAll()
        }

        val chips = ChipGroup(context).apply {
            isSingleSelection = true
            isSelectionRequired = true
            chipSpacingHorizontal = UiUtils.dp(context, 6)
        }
        lateinit var populateChips: () -> Unit
        populateChips = {
            chips.removeAllViews()
            sections.forEach { sec ->
                chips.addView(Chip(context).apply {
                    id = View.generateViewId()
                    text = sec.name
                    isCheckable = true
                    isChecked = sec.id == chosenSectionId
                    setOnClickListener { chosenSectionId = sec.id }
                })
            }
        }
        populateChips()

        val newTabBtn = MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.stickers_new_section_btn)
            textSize = 12f
            setOnClickListener {
                val secInput = EditText(context).apply {
                    hint = context.getString(R.string.stickers_new_section_hint)
                    setSingleLine(true)
                }
                val wrap = LinearLayout(context).apply {
                    val p = UiUtils.dp(context, 20)
                    setPadding(p, UiUtils.dp(context, 8), p, 0)
                    addView(secInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                }
                MaterialAlertDialogBuilder(context)
                    .setTitle(context.getString(R.string.stickers_new_section_title))
                    .setView(wrap)
                    .setPositiveButton(context.getString(R.string.create)) { _, _ ->
                        val n = secInput.text.toString().trim()
                        if (n.isNotEmpty()) {
                            val created = CustomStickerStore.createSection(context, n)
                            sections = CustomStickerStore.listSections(context)
                            chosenSectionId = created.id
                            populateChips()
                        }
                    }
                    .setNegativeButton(context.getString(R.string.cancel), null)
                    .show()
            }
        }

        val form = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20)
            setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 6))
            addView(TextView(context).apply { text = context.getString(R.string.stickers_save_name_label); textSize = 12f })
            addView(nameInput)
            addView(TextView(context).apply {
                text = context.getString(R.string.stickers_save_section_label)
                textSize = 12f
                setPadding(0, UiUtils.dp(context, 10), 0, UiUtils.dp(context, 4))
            })
            addView(chips)
            addView(newTabBtn.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = UiUtils.dp(context, 6)
                }
            })
        }

        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.action_save_to_stickers))
            .setView(form)
            .setPositiveButton(context.getString(R.string.save)) { _, _ ->
                val label = nameInput.text.toString().trim().ifEmpty { context.getString(R.string.stickers_default_name) }
                onConfirm(label, chosenSectionId)
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    private fun makeCard(ctx: Context) = MaterialCardView(ctx).apply {
        radius = UiUtils.dpF(ctx, 12f)
        strokeWidth = UiUtils.dp(ctx, 1)
        setStrokeColor(UiUtils.themeColor(ctx, MaterialR.attr.colorOutlineVariant, Color.LTGRAY))
        layoutParams = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            val m = UiUtils.dp(ctx, 4)
            setMargins(m, m, m, m)
        }
    }

    private fun makeCol(ctx: Context) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        val p = UiUtils.dp(ctx, 8)
        setPadding(p, p, p, p)
    }

    private fun makeLabel(ctx: Context) = TextView(ctx).apply {
        textSize = 11f
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setPadding(0, UiUtils.dp(ctx, 4), 0, 0)
    }

    private class BuiltInHolder(val card: MaterialCardView, val preview: StickerPreview, val label: TextView) :
        RecyclerView.ViewHolder(card)

    private class CustomHolder(val card: MaterialCardView, val preview: ImageView, val label: TextView) :
        RecyclerView.ViewHolder(card)

    private class StickerPreview(context: Context) : View(context) {
        var def: StickerDef? = null; set(v) { field = v; invalidate() }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            val d = def ?: return
            val pad = width * 0.12f
            StickerRenderer.drawSticker(canvas, d.id, RectF(pad, pad, width - pad, height - pad), d.defaultColor, paint)
        }
    }
}
