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
                    contentCol.addView(ui.actionRow("Export as PDF", "Share or save multi-page PDF") { dialog.dismiss(); cb.onExportPdf() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow("Export Current Page (PNG)", "Save current page image") { dialog.dismiss(); cb.onExportPng() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow("Export Current Page (SVG)", "Vector SVG with unified background group") { dialog.dismiss(); cb.onExportSvg() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow("Export .onote", "Portable archive with strokes & assets") { dialog.dismiss(); cb.onExportOnote() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow("Add Page to Outline", "Bookmark current page in outlines") { dialog.dismiss(); cb.onAddPageToOutline() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow("Change Template", "Pattern, spacing, paper & line color") { dialog.dismiss(); cb.onChangeTemplate() })
                    if (doc.kind == NoteKind.NOTEBOOK) {
                        val hasCover = doc.pages.firstOrNull()?.isCover == true
                        contentCol.addView(ui.divider())
                        contentCol.addView(ui.actionRow(
                            if (hasCover) "Cover Page (Change / Remove)" else "Add Cover Page",
                            if (hasCover) "Writable first page shown as notebook thumbnail" else "Add a writable cover as the first page"
                        ) { dialog.dismiss(); cb.onManageCover() })
                    }
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow("Audio Notes", "Record & play lecture audio attached to this note") { dialog.dismiss(); cb.onOpenAudio() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow("Show All Study Tape", "Reveal all tape strips (overwrites manual hiding)") { dialog.dismiss(); cb.onShowAllTape() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow("Hide All Study Tape", "Cover all tape strips (overwrites manual reveals)") { dialog.dismiss(); cb.onHideAllTape() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(if (splitActive) "Close Split Screen" else "In-App Split Screen", "View another note side-by-side") {
                        dialog.dismiss(); cb.onToggleSplitScreen()
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow("Reading in Duplicate", "Open this same note in split view") { dialog.dismiss(); cb.onReadingInDuplicate() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow("Study Timer", "Pomodoro & stopwatch while writing") { dialog.dismiss(); cb.onOpenTimer() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow("Study Video Panel", "Watch lectures alongside your notes") { dialog.dismiss(); cb.onOpenVideo() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow("Smart Dark Paper", "Invert light paper & dark ink for night reading", doc.smartDarkInversion) {
                        cb.onToggleSmartDark(it)
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow("Customize Toolbar", "Reorder or toggle editor tools") { dialog.dismiss(); cb.onCustomizeToolbar() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow("Pin Toolbar to Top", "Keep drawing tools visible at the top", settings.pinEditorToolbar) {
                        cb.onTogglePinToolbar(it)
                    })
                }
                EditorSettingsTab.CANVAS -> {
                    if (doc.kind == NoteKind.NOTEBOOK) {
                        contentCol.addView(ui.switchRow("Auto-add New Page", "Create a page when writing on the last page", doc.autoAddPage) {
                            cb.onToggleAutoAddPage(it)
                        })
                        contentCol.addView(ui.divider())
                        contentCol.addView(ui.switchRow("Two-Page Spread", "Display pages in side-by-side pairs like a book", doc.twoPageSpread) {
                            cb.onToggleTwoPageSpread(it)
                        })
                        contentCol.addView(ui.divider())
                        contentCol.addView(ui.switchRow("Horizontal Page Turning", "Lay out pages horizontally instead of vertical", doc.turnHorizontal) {
                            cb.onToggleTurnHorizontal(it)
                        })
                        contentCol.addView(ui.divider())
                        contentCol.addView(ui.actionRow("Copy Page", "Duplicate the current page after itself") { dialog.dismiss(); cb.onCopyCurrentPage() })
                        contentCol.addView(ui.divider())
                    }
                    contentCol.addView(ui.actionRow("Highlighter Blend Mode", settings.highlighterBlendMode.label) {
                        dialog.dismiss(); cb.onPickHighlighterBlendMode()
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow("Expand Page", "Increase current page width or height") { dialog.dismiss(); cb.onExpandCurrentPage() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow("Rotate This Page 90°", "Rotate page dimensions, strokes, and objects") { dialog.dismiss(); cb.onRotateCurrentPage() })
                }
                EditorSettingsTab.WRITING -> {
                    contentCol.addView(ui.switchRow("Shape Recognition", "Hold pen at end of stroke to snap lines, circles & boxes", settings.shapeRecognition) {
                        cb.onToggleShapeRecognition(it)
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow("2-Finger Tap to Undo", "Quickly tap with two fingers to undo", settings.twoFingerTapUndo) {
                        cb.onToggleTwoFingerUndo(it)
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow("3-Finger Tap to Redo", "Quickly tap with three fingers to redo", settings.threeFingerTapRedo) {
                        cb.onToggleThreeFingerRedo(it)
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow("Double-Tap to Zoom", "Double-tap canvas in Hand mode to zoom in/fit", settings.doubleTapZoom) {
                        cb.onToggleDoubleTapZoom(it)
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow("Palm Rejection", SettingsDialogs.palmLabel(settings.palmRejection)) {
                        dialog.dismiss(); cb.onPickPalmRejection()
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow("Stylus Button Mapping", "Configure double-tap, long press, clicks & swipe") {
                        dialog.dismiss(); cb.onOpenAppSettings()
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow("Finger Panning (Stylus Active)", "Use stylus to write and 1 finger to pan", settings.fingerPanWhenStylus) {
                        cb.onToggleFingerPan(it)
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.switchRow("Metric Ruler Units", "Show cm on ruler (off = inches)", settings.rulerMetric) {
                        cb.onToggleRulerUnits(it)
                    })
                }
                EditorSettingsTab.MORE -> {
                    contentCol.addView(ui.actionRow("Basic Information", "Page count, strokes, objects, and format") { dialog.dismiss(); cb.onShowBasicInfo() })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow(if (doc.lockPinHash != null) "Note Lock (Enabled)" else "Add Lock (PIN)", "Require PIN when opening this notebook") {
                        dialog.dismiss(); cb.onConfigureLock()
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow("Save Current Note as History Version", "Create a restorable snapshot") {
                        dialog.dismiss(); cb.onSaveHistoryVersion()
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow("Restore History Version", "Revert to a previously saved snapshot") {
                        dialog.dismiss(); cb.onRestoreHistoryVersion()
                    })
                    contentCol.addView(ui.divider())
                    contentCol.addView(ui.actionRow("All App Settings", "Themes, OLED, backups, stylus buttons, language") {
                        dialog.dismiss(); cb.onOpenAppSettings()
                    })
                }
            }
        }

        listOf(
            EditorSettingsTab.COMMON to "Common",
            EditorSettingsTab.CANVAS to "Canvas",
            EditorSettingsTab.WRITING to "Writing",
            EditorSettingsTab.MORE to "More"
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
