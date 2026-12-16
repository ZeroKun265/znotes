package com.zerokun265.znotes.core

import kotlin.test.Test
import kotlin.test.assertEquals

class ToolPresetSwitcherTest {

    @Test
    fun switchesToLatestUsedPresetOfSameTypeAndTogglesBack() {
        val pen1 = DefaultPalettes.defaultPresetFor(EditorToolSlot.FOUNTAIN, "pen_1")
        val pen2 = DefaultPalettes.defaultPresetFor(EditorToolSlot.BALLPOINT, "pen_2")
        val eraser1 = DefaultPalettes.defaultPresetFor(EditorToolSlot.ERASER, "eraser_stroke")
        val eraser2 = DefaultPalettes.defaultPresetFor(EditorToolSlot.ERASER, "eraser_precision").copy(eraserPrecision = true)
        val lasso1 = DefaultPalettes.defaultPresetFor(EditorToolSlot.LASSO, "lasso_free")
        val lasso2 = DefaultPalettes.defaultPresetFor(EditorToolSlot.LASSO, "lasso_box").copy(lassoBoxMode = true)
        val presets = listOf(pen1, pen2, eraser1, eraser2, lasso1, lasso2)

        val switcher = ToolPresetSwitcher()
        switcher.recordActivated(pen1)
        switcher.recordActivated(eraser2)
        switcher.recordActivated(lasso2)
        switcher.recordActivated(pen2)

        // Switching to Eraser picks latest used eraser (eraser2), NOT first (eraser1)
        val pickedEraser = switcher.resolveTarget(StylusGestureAction.SWITCH_ERASER, presets, pen2)
        assertEquals("eraser_precision", pickedEraser?.id)
        switcher.recordActivated(pickedEraser!!)

        // Triggering Switch Eraser again toggles back to previous tool (pen2)
        val backToPen = switcher.resolveTarget(StylusGestureAction.SWITCH_ERASER, presets, eraser2)
        assertEquals("pen_2", backToPen?.id)
        switcher.recordActivated(backToPen!!)

        // Switching to Lasso picks latest used lasso (lasso2), NOT first (lasso1)
        val pickedLasso = switcher.resolveTarget(StylusGestureAction.SWITCH_LASSO, presets, pen2)
        assertEquals("lasso_box", pickedLasso?.id)
        switcher.recordActivated(pickedLasso!!)

        // Switch to Last Tool goes back to pen2
        val lastTool = switcher.resolveTarget(StylusGestureAction.SWITCH_LAST_TOOL, presets, lasso2)
        assertEquals("pen_2", lastTool?.id)
        switcher.recordActivated(lastTool!!)

        // Switch Brush cycles to next brush (pen1)
        val nextBrush = switcher.resolveTarget(StylusGestureAction.SWITCH_BRUSH, presets, pen2)
        assertEquals("pen_1", nextBrush?.id)
    }
}
