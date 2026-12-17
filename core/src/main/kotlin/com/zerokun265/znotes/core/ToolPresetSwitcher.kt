package com.zerokun265.znotes.core

/**
 * Tracks per-tool-type usage history and resolves stylus button/gesture tool
 * switches (`Switch Brush`, `Switch to Last Tool`, `Switch Lasso`, `Switch Eraser`).
 *
 * Whenever multiple presets of the same type exist (e.g. two Erasers or two
 * Lassos), switching to that type always picks the **latest used** preset of
 * that type; triggering the same type again toggles back to the previous tool.
 */
class ToolPresetSwitcher {

    private var currentPresetId: String? = null
    private var previousPresetId: String? = null
    private var lastBrushPresetId: String? = null
    private val lastBySlot = HashMap<EditorToolSlot, String>()

    fun recordActivated(preset: ToolPreset) {
        val prev = currentPresetId
        if (prev != null && prev != preset.id) {
            previousPresetId = prev
        }
        currentPresetId = preset.id
        lastBySlot[preset.slot] = preset.id
        if (preset.slot in BRUSH_SLOTS) {
            lastBrushPresetId = preset.id
        }
    }

    /**
     * Resolves the target [ToolPreset] for a tool-switching [StylusGestureAction],
     * or returns `null` if no switch applies (e.g. `NONE`, `UNDO`, `REDO`, or no matching preset).
     */
    fun resolveTarget(
        action: StylusGestureAction,
        presets: List<ToolPreset>,
        activePreset: ToolPreset
    ): ToolPreset? {
        if (presets.isEmpty()) return null
        if (currentPresetId == null) recordActivated(activePreset)

        return when (action) {
            StylusGestureAction.NONE,
            StylusGestureAction.UNDO,
            StylusGestureAction.REDO -> null

            StylusGestureAction.SWITCH_LAST_TOOL -> {
                presets.firstOrNull { it.id == previousPresetId && it.id != activePreset.id }
                    ?: presets.firstOrNull { it.id == lastBrushPresetId && it.id != activePreset.id }
            }

            StylusGestureAction.SWITCH_ERASER,
            StylusGestureAction.HOLD_ERASER -> resolveSlotToggle(EditorToolSlot.ERASER, presets, activePreset)

            StylusGestureAction.SWITCH_LASSO -> resolveSlotToggle(EditorToolSlot.LASSO, presets, activePreset)

            StylusGestureAction.SWITCH_BRUSH -> {
                val brushes = presets.filter { it.slot in BRUSH_SLOTS }
                if (brushes.isEmpty()) return null
                if (activePreset.slot !in BRUSH_SLOTS) {
                    brushes.firstOrNull { it.id == lastBrushPresetId } ?: brushes.first()
                } else {
                    val idx = brushes.indexOfFirst { it.id == activePreset.id }
                    brushes[(idx + 1) % brushes.size]
                }
            }
        }
    }

    private fun resolveSlotToggle(
        targetSlot: EditorToolSlot,
        presets: List<ToolPreset>,
        activePreset: ToolPreset
    ): ToolPreset? {
        if (activePreset.slot == targetSlot) {
            // Already on this tool type -> toggle back to previous tool (or latest brush)
            return presets.firstOrNull { it.id == previousPresetId && it.slot != targetSlot }
                ?: presets.firstOrNull { it.id == lastBrushPresetId }
                ?: presets.firstOrNull { it.slot in BRUSH_SLOTS }
        }
        val candidates = presets.filter { it.slot == targetSlot }
        if (candidates.isEmpty()) return null
        val latestId = lastBySlot[targetSlot]
        return candidates.firstOrNull { it.id == latestId } ?: candidates.first()
    }

    companion object {
        val BRUSH_SLOTS: Set<EditorToolSlot> = setOf(
            EditorToolSlot.FOUNTAIN,
            EditorToolSlot.BALLPOINT,
            EditorToolSlot.PENCIL,
            EditorToolSlot.HIGHLIGHTER
        )
    }
}
