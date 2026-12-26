package com.zerokun265.znotes

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.Page
import com.zerokun265.znotes.core.PageLayer
import java.util.UUID

/**
 * Bottom sheet for managing layers on the current page: add layer, select active
 * layer, toggle visibility, lock/unlock, rename, merge down, or delete.
 */
object LayerSheet {

    fun show(context: Context, page: Page, onUpdatePage: (Page) -> Unit) {
        var cur = page
        val dialog = BottomSheetDialog(context)
        val listCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        fun rebuild() {
            listCol.removeAllViews()
            cur.layers.forEachIndexed { idx, layer ->
                val isActive = layer.id == cur.activeLayerId
                val card = MaterialCardView(context).apply {
                    radius = UiUtils.dpF(context, 12f)
                    strokeWidth = UiUtils.dp(context, if (isActive) 2 else 1)
                    setStrokeColor(if (isActive) UiUtils.colorPrimary(context) else UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.LTGRAY))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiUtils.dp(context, 8)
                    }
                    setOnClickListener {
                        cur = cur.copy(activeLayerId = layer.id)
                        onUpdatePage(cur)
                        rebuild()
                    }
                }
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(UiUtils.dp(context, 12), UiUtils.dp(context, 10), UiUtils.dp(context, 8), UiUtils.dp(context, 10))
                }
                row.addView(TextView(context).apply {
                    text = if (isActive) context.getString(R.string.layer_active_suffix, layer.name) else layer.name
                    textSize = 14f
                    setTypeface(typeface, if (isActive) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(chipAction(context, context.getString(if (layer.visible) R.string.layer_hide else R.string.layer_show)) {
                    val updated = cur.layers.map { if (it.id == layer.id) it.copy(visible = !it.visible) else it }
                    cur = cur.copy(layers = updated)
                    onUpdatePage(cur)
                    rebuild()
                })
                row.addView(chipAction(context, context.getString(if (layer.locked) R.string.unlock else R.string.layer_lock)) {
                    val updated = cur.layers.map { if (it.id == layer.id) it.copy(locked = !it.locked) else it }
                    cur = cur.copy(layers = updated)
                    onUpdatePage(cur)
                    rebuild()
                })
                row.addView(chipAction(context, "•••") {
                    val renameLbl = context.getString(R.string.rename)
                    val mergeLbl = context.getString(R.string.layer_merge_down)
                    val delLbl = context.getString(R.string.action_delete)
                    val items = mutableListOf(renameLbl)
                    if (idx > 0) items.add(mergeLbl)
                    if (cur.layers.size > 1) items.add(delLbl)
                    MaterialAlertDialogBuilder(context)
                        .setTitle(layer.name)
                        .setItems(items.toTypedArray()) { _, which ->
                            when (items[which]) {
                                renameLbl -> NotebookDialogs.showRenameDialog(context, context.getString(R.string.rename_layer_title), layer.name) { newName ->
                                    cur = cur.copy(layers = cur.layers.map { if (it.id == layer.id) it.copy(name = newName) else it })
                                    onUpdatePage(cur); rebuild()
                                }
                                mergeLbl -> {
                                    val belowId = cur.layers[idx - 1].id
                                    val movedStrokes = cur.strokes.map { if (it.layerId == layer.id) it.copy(layerId = belowId) else it }
                                    val movedObjects = cur.objects.map { if (it.layerId == layer.id) it.copy(layerId = belowId) else it }
                                    val remLayers = cur.layers.filterNot { it.id == layer.id }
                                    cur = cur.copy(
                                        strokes = movedStrokes,
                                        objects = movedObjects,
                                        layers = remLayers,
                                        activeLayerId = if (cur.activeLayerId == layer.id) belowId else cur.activeLayerId
                                    )
                                    onUpdatePage(cur); rebuild()
                                }
                                delLbl -> {
                                    val remLayers = cur.layers.filterNot { it.id == layer.id }
                                    cur = cur.copy(
                                        strokes = cur.strokes.filterNot { it.layerId == layer.id },
                                        objects = cur.objects.filterNot { it.layerId == layer.id },
                                        layers = remLayers,
                                        activeLayerId = if (cur.activeLayerId == layer.id) remLayers.first().id else cur.activeLayerId
                                    )
                                    onUpdatePage(cur); rebuild()
                                }
                            }
                        }.show()
                })
                card.addView(row)
                listCol.addView(card)
            }
        }
        rebuild()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 14)
            setPadding(p, UiUtils.dp(context, 12), p, UiUtils.dp(context, 18))
        }
        val handle = UiUtils.sheetDragHandle(context)
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiUtils.dp(context, 10)
            }
        }
        header.addView(TextView(context).apply {
            text = context.getString(R.string.layers_title)
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(MaterialButton(context).apply {
            text = context.getString(R.string.add_layer_btn)
            setOnClickListener {
                val nextNum = cur.layers.size + 1
                val added = PageLayer(id = "layer_${UUID.randomUUID().toString().take(6)}", name = context.getString(R.string.layer_default_name, nextNum))
                cur = cur.copy(layers = cur.layers + added, activeLayerId = added.id)
                onUpdatePage(cur)
                rebuild()
            }
        })
        val scroller = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiUtils.responsiveHeightPx(context, 0.56f, 180, 420)
            )
            addView(listCol)
        }
        UiUtils.attachSheetScrollGuard(dialog, scroller, handle, header)
        root.addView(handle)
        root.addView(header)
        root.addView(scroller)
        dialog.setContentView(root)
        UiUtils.configureBottomSheet(dialog, context)
        dialog.show()
    }

    private fun chipAction(context: Context, label: String, onClick: () -> Unit) = TextView(context).apply {
        text = label
        textSize = 12f
        setTextColor(UiUtils.colorPrimary(context))
        setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 4), UiUtils.dp(context, 8), UiUtils.dp(context, 4))
        setOnClickListener { onClick() }
    }
}
