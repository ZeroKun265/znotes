package com.zerokun265.znotes

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.NoteKind
import com.zerokun265.znotes.core.NotebookDoc

private enum class EditorSettingsTab { COMMON, CANVAS, WRITING, MORE }

interface EditorSettingsCallbacks {
    fun onExportPdf()
    fun onExportPng()
    fun onExportSvg()
    fun onExportNotebookSvg()
    fun onExportOnote()
    fun onAddPageToOutline()
    fun onChangeTemplate()
    fun onManageCover()
    fun onToggleSplitScreen()
    fun onReadingInDuplicate()
    fun onToggleSmartDark(enabled: Boolean)
    fun onTogglePinToolbar(enabled: Boolean)
    fun onCustomizeToolbar()
    fun onOpenAudio()
    fun onShowAllTape()
    fun onHideAllTape()
    fun onOpenTimer()
    fun onOpenVideo()
    fun onToggleAutoAddPage(enabled: Boolean)
    fun onToggleTurnHorizontal(horizontal: Boolean)
    fun onToggleTwoPageSpread(enabled: Boolean)
    fun onToggleHideBackgroundPattern(enabled: Boolean)
    fun onPickHighlighterBlendMode()
    fun onCopyCurrentPage()
    fun onExpandCurrentPage()
    fun onRotateCurrentPage()
    fun onToggleShapeRecognition(enabled: Boolean)
    fun onToggleHoldSpotForEraser(enabled: Boolean)
    fun onToggleTwoFingerUndo(enabled: Boolean)
    fun onToggleThreeFingerRedo(enabled: Boolean)
    fun onToggleDoubleTapZoom(enabled: Boolean)
    fun onToggleRulerUnits(metric: Boolean)
    fun onPickPalmRejection()
    fun onToggleFingerPan(enabled: Boolean)
    fun onShowBasicInfo()
    fun onConfigureLock()
    fun onSaveHistoryVersion()
    fun onRestoreHistoryVersion()
    fun onOpenAppSettings()
}

/**
 * 4-tab in-editor settings bottom sheet (Common, Canvas, Writing, More)
 * with icons on every setting, full-height landscape expansion, and global
 * editor-wide preferences.
 */
object EditorSettingsSheet {

    fun show(
        context: Context,
        doc: NotebookDoc,
        settings: AppSettings,
        splitActive: Boolean,
        cb: EditorSettingsCallbacks,
        onTabSelected: (Int) -> Unit = {}
    ) {
        val dialog = BottomSheetDialog(context)
        val allTabs = EditorSettingsTab.entries
        var tab = allTabs[settings.lastEditorSettingsTab.coerceIn(0, allTabs.lastIndex)]
        val ui = SettingsUiBuilder(context, settings)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 14)
            setPadding(p, p, p, UiUtils.dp(context, 18))
        }

        val tabs = ChipGroup(context).apply {
            isSingleSelection = true
            isSelectionRequired = true
            chipSpacingHorizontal = UiUtils.dp(context, 6)
        }
        val contentCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        fun rebuild() {
            contentCol.removeAllViews()
            when (tab) {
                EditorSettingsTab.COMMON -> {
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_export_pdf), context.getString(R.string.es_export_pdf_sub), R.drawable.ic_document) { dialog.dismiss(); cb.onExportPdf() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_export_png), context.getString(R.string.es_export_png_sub), R.drawable.ic_image) { dialog.dismiss(); cb.onExportPng() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_export_svg), context.getString(R.string.es_export_svg_sub), R.drawable.ic_export) { dialog.dismiss(); cb.onExportSvg() })
                    if (doc.kind == NoteKind.NOTEBOOK) {
                        contentCol.addView(ui.divider())
                        contentCol.addView(ui.actionRow(context.getString(R.string.es_export_notebook_svg), context.getString(R.string.es_export_notebook_svg_sub), R.drawable.ic_notebook) { dialog.dismiss(); cb.onExportNotebookSvg() })
                    }
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_export_onote), context.getString(R.string.es_export_onote_sub), R.drawable.ic_export) { dialog.dismiss(); cb.onExportOnote() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_add_outline), context.getString(R.string.es_add_outline_sub), R.drawable.ic_star) { dialog.dismiss(); cb.onAddPageToOutline() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_change_template), context.getString(R.string.es_change_template_sub), R.drawable.ic_grid_view) { dialog.dismiss(); cb.onChangeTemplate() })
                    if (doc.kind == NoteKind.NOTEBOOK) {
                        val hasCover = doc.pages.firstOrNull()?.isCover == true
                        contentCol.addView(ui.divider())
                        contentCol.addView(ui.actionRow(
                            context.getString(if (hasCover) R.string.es_cover_manage else R.string.es_cover_add),
                            context.getString(if (hasCover) R.string.es_cover_manage_sub else R.string.es_cover_add_sub),
                            R.drawable.ic_notebook
                        ) { dialog.dismiss(); cb.onManageCover() })
                    }
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_audio_notes), context.getString(R.string.es_audio_notes_sub), R.drawable.ic_mic) { dialog.dismiss(); cb.onOpenAudio() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_study_timer), context.getString(R.string.es_study_timer_sub), R.drawable.ic_timer) { dialog.dismiss(); cb.onOpenTimer() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_show_tape), context.getString(R.string.es_show_tape_sub), R.drawable.ic_tape) { dialog.dismiss(); cb.onShowAllTape() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_hide_tape), context.getString(R.string.es_hide_tape_sub), R.drawable.ic_tape) { dialog.dismiss(); cb.onHideAllTape() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(if (splitActive) R.string.es_split_close else R.string.es_split_open), context.getString(R.string.es_split_sub), R.drawable.ic_split_screen) {
                        dialog.dismiss(); cb.onToggleSplitScreen()
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_duplicate_view), context.getString(R.string.es_duplicate_view_sub), R.drawable.ic_copy) { dialog.dismiss(); cb.onReadingInDuplicate() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_study_video), context.getString(R.string.es_study_video_sub), R.drawable.ic_read_mode) { dialog.dismiss(); cb.onOpenVideo() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow(context.getString(R.string.es_smart_dark), context.getString(R.string.es_smart_dark_sub), settings.smartDarkPaper, R.drawable.ic_dark_mode) {
                        cb.onToggleSmartDark(it)
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_customize_toolbar), context.getString(R.string.es_customize_toolbar_sub), R.drawable.ic_sort) { dialog.dismiss(); cb.onCustomizeToolbar() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow(context.getString(R.string.es_pin_toolbar), context.getString(R.string.es_pin_toolbar_sub), settings.pinEditorToolbar, R.drawable.ic_select) {
                        cb.onTogglePinToolbar(it)
                    })
                }
                EditorSettingsTab.CANVAS -> {
                    contentCol.addView(ui.switchRow(context.getString(R.string.es_hide_pattern), context.getString(R.string.es_hide_pattern_sub), settings.hideBackgroundPattern, R.drawable.ic_pattern_on) {
                        cb.onToggleHideBackgroundPattern(it)
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.highlighter_blend_mode), SettingsDialogs.highlighterBlendLabel(context, settings.highlighterBlendMode), R.drawable.ic_highlighter) {
                        dialog.dismiss(); cb.onPickHighlighterBlendMode()
                    })
                    if (doc.kind == NoteKind.NOTEBOOK) {
                        contentCol.addView(ui.divider())
                        contentCol.addView(ui.switchRow(context.getString(R.string.es_auto_add_page), context.getString(R.string.es_auto_add_page_sub), settings.autoAddPage, R.drawable.ic_add) {
                            cb.onToggleAutoAddPage(it)
                        })
                        contentCol.addView(ui.divider())
                        contentCol.addView(ui.switchRow(context.getString(R.string.es_two_page_spread), context.getString(R.string.es_two_page_spread_sub), settings.twoPageSpread, R.drawable.ic_split_screen) {
                            cb.onToggleTwoPageSpread(it)
                        })
                        contentCol.addView(ui.divider())
                        contentCol.addView(ui.switchRow(context.getString(R.string.es_horizontal_turning), context.getString(R.string.es_horizontal_turning_sub), settings.turnHorizontal, R.drawable.ic_pages) {
                            cb.onToggleTurnHorizontal(it)
                        })
                        contentCol.addView(ui.divider())
                        contentCol.addView(ui.actionRow(context.getString(R.string.es_copy_page), context.getString(R.string.es_copy_page_sub), R.drawable.ic_copy) { dialog.dismiss(); cb.onCopyCurrentPage() })
                    }
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_expand_page), context.getString(R.string.es_expand_page_sub), R.drawable.ic_whiteboard) { dialog.dismiss(); cb.onExpandCurrentPage() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_rotate_page), context.getString(R.string.es_rotate_page_sub), R.drawable.ic_rotate) { dialog.dismiss(); cb.onRotateCurrentPage() })
                }
                EditorSettingsTab.WRITING -> {
                    contentCol.addView(ui.switchRow(context.getString(R.string.es_shape_recognition), context.getString(R.string.es_shape_recognition_sub), settings.shapeRecognition, R.drawable.ic_shapes) {
                        cb.onToggleShapeRecognition(it)
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow(context.getString(R.string.es_hold_spot_eraser), context.getString(R.string.es_hold_spot_eraser_sub), settings.holdSpotForEraser, R.drawable.ic_eraser) {
                        cb.onToggleHoldSpotForEraser(it)
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow(context.getString(R.string.es_two_finger_undo), context.getString(R.string.es_two_finger_undo_sub), settings.twoFingerTapUndo, R.drawable.ic_undo) {
                        cb.onToggleTwoFingerUndo(it)
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow(context.getString(R.string.es_three_finger_redo), context.getString(R.string.es_three_finger_redo_sub), settings.threeFingerTapRedo, R.drawable.ic_redo) {
                        cb.onToggleThreeFingerRedo(it)
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow(context.getString(R.string.es_double_tap_zoom), context.getString(R.string.es_double_tap_zoom_sub), settings.doubleTapZoom, R.drawable.ic_pan) {
                        cb.onToggleDoubleTapZoom(it)
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.palm_rejection), SettingsDialogs.palmLabel(context, settings.palmRejection), R.drawable.ic_pan) {
                        dialog.dismiss(); cb.onPickPalmRejection()
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_stylus_mapping), context.getString(R.string.es_stylus_mapping_sub), R.drawable.ic_fountain) {
                        dialog.dismiss(); cb.onOpenAppSettings()
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow(context.getString(R.string.finger_pan), context.getString(R.string.finger_pan_sub), settings.fingerPanWhenStylus, R.drawable.ic_pan) {
                        cb.onToggleFingerPan(it)
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow(context.getString(R.string.es_ruler_metric), context.getString(R.string.es_ruler_metric_sub), settings.rulerMetric, R.drawable.ic_ruler) {
                        cb.onToggleRulerUnits(it)
                    })
                }
                EditorSettingsTab.MORE -> {
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_basic_info), context.getString(R.string.es_basic_info_sub), R.drawable.ic_document) { dialog.dismiss(); cb.onShowBasicInfo() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(if (doc.lockPinHash != null) R.string.es_lock_enabled else R.string.es_lock_add), context.getString(R.string.es_lock_sub), R.drawable.ic_lock) {
                        dialog.dismiss(); cb.onConfigureLock()
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_save_history), context.getString(R.string.es_save_history_sub), R.drawable.ic_copy) {
                        dialog.dismiss(); cb.onSaveHistoryVersion()
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_restore_history), context.getString(R.string.es_restore_history_sub), R.drawable.ic_restore) {
                        dialog.dismiss(); cb.onRestoreHistoryVersion()
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_all_app_settings), context.getString(R.string.es_all_app_settings_sub), R.drawable.ic_settings) {
                        dialog.dismiss(); cb.onOpenAppSettings()
                    })
                }
            }
        }

        listOf(
            EditorSettingsTab.COMMON to context.getString(R.string.tab_common),
            EditorSettingsTab.CANVAS to context.getString(R.string.tab_canvas),
            EditorSettingsTab.WRITING to context.getString(R.string.tab_writing),
            EditorSettingsTab.MORE to context.getString(R.string.tab_more)
        ).forEachIndexed { idx, (et, label) ->
            tabs.addView(Chip(context).apply {
                id = View.generateViewId(); text = label; isCheckable = true; isChecked = et == tab
                setOnClickListener {
                    tab = et
                    onTabSelected(idx)
                    rebuild()
                }
            })
        }

        val dm = context.resources.displayMetrics
        // Generous responsive height so landscape mode opens tall and easy to scroll!
        val scrollH = (dm.heightPixels * 0.72f).toInt().coerceIn(UiUtils.dp(context, 280), UiUtils.dp(context, 560))

        // Top drag handle outside the scrollable settings list (drag here or tap outside to close)
        val handle = View(context).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 2f)
                setColor(UiUtils.themeColor(context, com.google.android.material.R.attr.colorOutlineVariant, android.graphics.Color.GRAY))
            }
            layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 38), UiUtils.dp(context, 4)).apply {
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                bottomMargin = UiUtils.dp(context, 10)
            }
        }
        val headerDragTouch = View.OnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                dialog.behavior.isDraggable = true
            }
            false
        }
        handle.setOnTouchListener(headerDragTouch)
        tabs.setOnTouchListener(headerDragTouch)

        val scroller = object : NestedScrollView(context) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                        dialog.behavior.isDraggable = false
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        parent?.requestDisallowInterceptTouchEvent(false)
                        dialog.behavior.isDraggable = true
                    }
                }
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, scrollH).apply {
                topMargin = UiUtils.dp(context, 8)
            }
            isFillViewport = false
            isNestedScrollingEnabled = false
            addView(contentCol)
        }

        root.addView(handle)
        root.addView(tabs)
        root.addView(scroller)
        rebuild()
        dialog.setContentView(root)
        dialog.setCanceledOnTouchOutside(true)
        dialog.behavior.apply {
            skipCollapsed = true
            peekHeight = dm.heightPixels
            state = BottomSheetBehavior.STATE_EXPANDED
        }
        dialog.show()
    }
}
