package com.zerokun265.znotes

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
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
    fun onPickHighlighterBlendMode()
    fun onCopyCurrentPage()
    fun onExpandCurrentPage()
    fun onRotateCurrentPage()
    fun onToggleShapeRecognition(enabled: Boolean)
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
 * mirroring FreeNotes' quick-settings workflow in Material 3 style.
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
            val p = UiUtils.dp(context, 16)
            setPadding(p, p, p, UiUtils.dp(context, 24))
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
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_export_pdf), context.getString(R.string.es_export_pdf_sub)) { dialog.dismiss(); cb.onExportPdf() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_export_png), context.getString(R.string.es_export_png_sub)) { dialog.dismiss(); cb.onExportPng() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_export_svg), context.getString(R.string.es_export_svg_sub)) { dialog.dismiss(); cb.onExportSvg() })
                    if (doc.kind == NoteKind.NOTEBOOK) {
                        contentCol.addView(ui.divider())
                        contentCol.addView(ui.actionRow(context.getString(R.string.es_export_notebook_svg), context.getString(R.string.es_export_notebook_svg_sub)) { dialog.dismiss(); cb.onExportNotebookSvg() })
                    }
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_export_onote), context.getString(R.string.es_export_onote_sub)) { dialog.dismiss(); cb.onExportOnote() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_add_outline), context.getString(R.string.es_add_outline_sub)) { dialog.dismiss(); cb.onAddPageToOutline() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_change_template), context.getString(R.string.es_change_template_sub)) { dialog.dismiss(); cb.onChangeTemplate() })
                    if (doc.kind == NoteKind.NOTEBOOK) {
                        val hasCover = doc.pages.firstOrNull()?.isCover == true
                        contentCol.addView(ui.divider())
                        contentCol.addView(ui.actionRow(
                            context.getString(if (hasCover) R.string.es_cover_manage else R.string.es_cover_add),
                            context.getString(if (hasCover) R.string.es_cover_manage_sub else R.string.es_cover_add_sub)
                        ) { dialog.dismiss(); cb.onManageCover() })
                    }
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_audio_notes), context.getString(R.string.es_audio_notes_sub)) { dialog.dismiss(); cb.onOpenAudio() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_show_tape), context.getString(R.string.es_show_tape_sub)) { dialog.dismiss(); cb.onShowAllTape() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_hide_tape), context.getString(R.string.es_hide_tape_sub)) { dialog.dismiss(); cb.onHideAllTape() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(if (splitActive) R.string.es_split_close else R.string.es_split_open), context.getString(R.string.es_split_sub)) {
                        dialog.dismiss(); cb.onToggleSplitScreen()
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_duplicate_view), context.getString(R.string.es_duplicate_view_sub)) { dialog.dismiss(); cb.onReadingInDuplicate() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_study_timer), context.getString(R.string.es_study_timer_sub)) { dialog.dismiss(); cb.onOpenTimer() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_study_video), context.getString(R.string.es_study_video_sub)) { dialog.dismiss(); cb.onOpenVideo() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow(context.getString(R.string.es_smart_dark), context.getString(R.string.es_smart_dark_sub), doc.smartDarkInversion) {
                        cb.onToggleSmartDark(it)
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_customize_toolbar), context.getString(R.string.es_customize_toolbar_sub)) { dialog.dismiss(); cb.onCustomizeToolbar() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow(context.getString(R.string.es_pin_toolbar), context.getString(R.string.es_pin_toolbar_sub), settings.pinEditorToolbar) {
                        cb.onTogglePinToolbar(it)
                    })
                }
                EditorSettingsTab.CANVAS -> {
                    if (doc.kind == NoteKind.NOTEBOOK) {
                        contentCol.addView(ui.switchRow(context.getString(R.string.es_auto_add_page), context.getString(R.string.es_auto_add_page_sub), doc.autoAddPage) {
                            cb.onToggleAutoAddPage(it)
                        })
                        contentCol.addView(ui.divider())
                        contentCol.addView(ui.switchRow(context.getString(R.string.es_two_page_spread), context.getString(R.string.es_two_page_spread_sub), doc.twoPageSpread) {
                            cb.onToggleTwoPageSpread(it)
                        })
                        contentCol.addView(ui.divider())
                        contentCol.addView(ui.switchRow(context.getString(R.string.es_horizontal_turning), context.getString(R.string.es_horizontal_turning_sub), doc.turnHorizontal) {
                            cb.onToggleTurnHorizontal(it)
                        })
                        contentCol.addView(ui.divider())
                        contentCol.addView(ui.actionRow(context.getString(R.string.es_copy_page), context.getString(R.string.es_copy_page_sub)) { dialog.dismiss(); cb.onCopyCurrentPage() })
                        contentCol.addView(ui.divider())
                    }
                    contentCol.addView(ui.actionRow(context.getString(R.string.highlighter_blend_mode), settings.highlighterBlendMode.label) {
                        dialog.dismiss(); cb.onPickHighlighterBlendMode()
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_expand_page), context.getString(R.string.es_expand_page_sub)) { dialog.dismiss(); cb.onExpandCurrentPage() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_rotate_page), context.getString(R.string.es_rotate_page_sub)) { dialog.dismiss(); cb.onRotateCurrentPage() })
                }
                EditorSettingsTab.WRITING -> {
                    contentCol.addView(ui.switchRow(context.getString(R.string.es_shape_recognition), context.getString(R.string.es_shape_recognition_sub), settings.shapeRecognition) {
                        cb.onToggleShapeRecognition(it)
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow(context.getString(R.string.es_two_finger_undo), context.getString(R.string.es_two_finger_undo_sub), settings.twoFingerTapUndo) {
                        cb.onToggleTwoFingerUndo(it)
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow(context.getString(R.string.es_three_finger_redo), context.getString(R.string.es_three_finger_redo_sub), settings.threeFingerTapRedo) {
                        cb.onToggleThreeFingerRedo(it)
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow(context.getString(R.string.es_double_tap_zoom), context.getString(R.string.es_double_tap_zoom_sub), settings.doubleTapZoom) {
                        cb.onToggleDoubleTapZoom(it)
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.palm_rejection), SettingsDialogs.palmLabel(settings.palmRejection)) {
                        dialog.dismiss(); cb.onPickPalmRejection()
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_stylus_mapping), context.getString(R.string.es_stylus_mapping_sub)) {
                        dialog.dismiss(); cb.onOpenAppSettings()
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow(context.getString(R.string.finger_pan), context.getString(R.string.finger_pan_sub), settings.fingerPanWhenStylus) {
                        cb.onToggleFingerPan(it)
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow(context.getString(R.string.es_ruler_metric), context.getString(R.string.es_ruler_metric_sub), settings.rulerMetric) {
                        cb.onToggleRulerUnits(it)
                    })
                }
                EditorSettingsTab.MORE -> {
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_basic_info), context.getString(R.string.es_basic_info_sub)) { dialog.dismiss(); cb.onShowBasicInfo() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(if (doc.lockPinHash != null) R.string.es_lock_enabled else R.string.es_lock_add), context.getString(R.string.es_lock_sub)) {
                        dialog.dismiss(); cb.onConfigureLock()
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_save_history), context.getString(R.string.es_save_history_sub)) {
                        dialog.dismiss(); cb.onSaveHistoryVersion()
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_restore_history), context.getString(R.string.es_restore_history_sub)) {
                        dialog.dismiss(); cb.onRestoreHistoryVersion()
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(context.getString(R.string.es_all_app_settings), context.getString(R.string.es_all_app_settings_sub)) {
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

        root.addView(tabs)
        root.addView(ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(context, 360)).apply {
                topMargin = UiUtils.dp(context, 8)
            }
            addView(contentCol)
        })
        rebuild()
        dialog.setContentView(root)
        dialog.show()
    }
}
