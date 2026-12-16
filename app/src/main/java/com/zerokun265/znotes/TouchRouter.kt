package com.zerokun265.znotes

import android.os.SystemClock
import android.view.MotionEvent
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.PalmRejectionMode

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
     * Resolves the effective [EditorTool] for a stylus touch, supporting physical
     * tail erasers (`TOOL_TYPE_ERASER`). Barrel button clicks, double-taps, long
     * presses, and swipes are handled uniformly by [StylusInputHandler].
     */
    fun resolveStylusTool(
        event: MotionEvent,
        stylusIndex: Int,
        baseTool: EditorTool,
        @Suppress("UNUSED_PARAMETER") onUndo: () -> Unit
    ): EditorTool {
        if (event.getToolType(stylusIndex) == MotionEvent.TOOL_TYPE_ERASER) {
            return EditorTool.ERASER
        }
        return baseTool
    }

    private fun isStylusType(toolType: Int): Boolean =
        toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER

    companion object {
        private const val HOVER_GRACE_MS = 450L
    }
}
