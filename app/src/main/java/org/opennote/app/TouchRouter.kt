package org.opennote.app

import android.os.SystemClock
import android.view.MotionEvent
import org.opennote.core.AppSettings
import org.opennote.core.PalmRejectionMode
import org.opennote.core.StylusButtonAction

/**
 * Handles stylus hover tracking, palm rejection (ignoring large palm contacts and
 * finger touches during stylus hover or simultaneous stylus+palm contact), and
 * stylus barrel/tail button remapping to prevent writing jitter.
 */
class TouchRouter(private val palmSizeStrictPx: Float, private val palmSizeBalancedPx: Float) {

    var settings: AppSettings = AppSettings()
    var stylusSeen: Boolean = false
        private set

    private var lastStylusHoverMs: Long = 0L
    private var activeStylusPointerId: Int = -1
    private var toggleEraserActive: Boolean = false
    private var lastButtonState: Int = 0

    fun onGenericHover(event: MotionEvent) {
        if (event.pointerCount > 0 && isStylusType(event.getToolType(0))) {
            stylusSeen = true
            lastStylusHoverMs = SystemClock.uptimeMillis()
        }
    }

    /** Returns the pointer index of the active stylus pointer, or -1 if none. */
    fun findStylusPointerIndex(event: MotionEvent): Int {
        if (activeStylusPointerId != -1) {
            val idx = event.findPointerIndex(activeStylusPointerId)
            if (idx >= 0 && isStylusType(event.getToolType(idx))) {
                stylusSeen = true
                return idx
            }
        }
        for (i in 0 until event.pointerCount) {
            if (isStylusType(event.getToolType(i))) {
                stylusSeen = true
                activeStylusPointerId = event.getPointerId(i)
                return i
            }
        }
        return -1
    }

    fun clearStylusPointerIfEnded(event: MotionEvent) {
        val idx = event.actionIndex
        if (idx in 0 until event.pointerCount && event.getPointerId(idx) == activeStylusPointerId) {
            if (event.actionMasked == MotionEvent.ACTION_UP ||
                event.actionMasked == MotionEvent.ACTION_POINTER_UP ||
                event.actionMasked == MotionEvent.ACTION_CANCEL
            ) {
                activeStylusPointerId = -1
            }
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            activeStylusPointerId = -1
        }
    }

    /** True when a non-stylus touch should be rejected as an unintended palm contact. */
    fun shouldRejectFingerTouch(event: MotionEvent): Boolean {
        if (settings.palmRejection == PalmRejectionMode.OFF) return false

        val now = SystemClock.uptimeMillis()
        if (settings.rejectTouchDuringHover && (now - lastStylusHoverMs) < HOVER_GRACE_MS) {
            return true
        }

        val threshold = if (settings.palmRejection == PalmRejectionMode.STRICT) palmSizeStrictPx else palmSizeBalancedPx
        for (i in 0 until event.pointerCount) {
            if (!isStylusType(event.getToolType(i))) {
                val major = event.getTouchMajor(i)
                if (major > threshold) return true
            }
        }

        if (settings.palmRejection == PalmRejectionMode.STRICT &&
            stylusSeen &&
            !settings.fingerPanWhenStylus &&
            event.pointerCount == 1
        ) {
            return true
        }
        return false
    }

    /**
     * Resolves the effective [EditorTool] for a stylus touch, taking into account
     * tail eraser (`TOOL_TYPE_ERASER`) and configured button remapping.
     */
    fun resolveStylusTool(
        event: MotionEvent,
        stylusIndex: Int,
        baseTool: EditorTool,
        onUndo: () -> Unit
    ): EditorTool {
        val buttons = event.buttonState
        val primaryPressed = (buttons and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
        val primaryEdge = primaryPressed && (lastButtonState and MotionEvent.BUTTON_STYLUS_PRIMARY) == 0
        val secondaryPressed = (buttons and MotionEvent.BUTTON_STYLUS_SECONDARY) != 0
        val secondaryEdge = secondaryPressed && (lastButtonState and MotionEvent.BUTTON_STYLUS_SECONDARY) == 0
        lastButtonState = buttons

        val isTailEraser = event.getToolType(stylusIndex) == MotionEvent.TOOL_TYPE_ERASER

        if (primaryEdge && settings.stylusPrimaryAction == StylusButtonAction.TOGGLE_PEN_ERASER) {
            toggleEraserActive = !toggleEraserActive
        } else if (primaryEdge && settings.stylusPrimaryAction == StylusButtonAction.UNDO) {
            onUndo()
        }
        if (secondaryEdge && settings.stylusSecondaryAction == StylusButtonAction.TOGGLE_PEN_ERASER) {
            toggleEraserActive = !toggleEraserActive
        } else if (secondaryEdge && settings.stylusSecondaryAction == StylusButtonAction.UNDO) {
            onUndo()
        }

        if (primaryPressed) {
            when (settings.stylusPrimaryAction) {
                StylusButtonAction.ERASER_HOLD -> return EditorTool.ERASER
                StylusButtonAction.HIGHLIGHTER_HOLD -> return EditorTool.HIGHLIGHTER
                StylusButtonAction.PAN_HOLD -> return EditorTool.HAND
                else -> Unit
            }
        }
        if (secondaryPressed || isTailEraser) {
            when (settings.stylusSecondaryAction) {
                StylusButtonAction.ERASER_HOLD -> return EditorTool.ERASER
                StylusButtonAction.HIGHLIGHTER_HOLD -> return EditorTool.HIGHLIGHTER
                StylusButtonAction.PAN_HOLD -> return EditorTool.HAND
                else -> if (isTailEraser) return EditorTool.ERASER
            }
        }
        if (toggleEraserActive) return EditorTool.ERASER
        return baseTool
    }

    private fun isStylusType(toolType: Int): Boolean =
        toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER

    companion object {
        private const val HOVER_GRACE_MS = 450L
    }
}
