package com.zerokun265.znotes

import android.os.SystemClock
import android.view.MotionEvent
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.PalmRejectionMode

/**
 * Handles stylus hover tracking, persistent stylus-device detection, and palm
 * rejection. Phones without a stylus always draw cleanly with a finger even
 * under Strict palm rejection (rejecting only genuinely palm-sized touches
 * `> 64dp` or touches during stylus hover), while tablets with a stylus remember
 * stylus presence across launches so fingers pan predictably from touch #1.
 */
class TouchRouter(private val palmSizeStrictPx: Float, private val palmSizeBalancedPx: Float) {

    var settings: AppSettings = AppSettings()
        set(value) {
            field = value
            if (value.hasStylusEverBeenUsed) stylusSeen = true
        }
    var stylusSeen: Boolean = false
        private set
    var onFirstStylusDetected: (() -> Unit)? = null

    private var lastStylusHoverMs: Long = 0L
    private var activeStylusPointerId: Int = -1

    private fun markStylusSeen() {
        if (!stylusSeen) {
            stylusSeen = true
            onFirstStylusDetected?.invoke()
        }
    }

    fun onGenericHover(event: MotionEvent) {
        if (event.pointerCount > 0 && isStylusType(event.getToolType(0))) {
            markStylusSeen()
            lastStylusHoverMs = SystemClock.uptimeMillis()
        }
    }

    /** Returns the pointer index of the active stylus pointer, or -1 if none. */
    fun findStylusPointerIndex(event: MotionEvent): Int {
        if (activeStylusPointerId != -1) {
            val idx = event.findPointerIndex(activeStylusPointerId)
            if (idx >= 0 && isStylusType(event.getToolType(idx))) {
                markStylusSeen()
                return idx
            }
        }
        for (i in 0 until event.pointerCount) {
            if (isStylusType(event.getToolType(i))) {
                markStylusSeen()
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

        // Only reject contacts that are genuinely palm-sized (never reject normal phone fingertips!)
        val threshold = if (settings.palmRejection == PalmRejectionMode.STRICT) palmSizeStrictPx else palmSizeBalancedPx
        for (i in 0 until event.pointerCount) {
            if (!isStylusType(event.getToolType(i))) {
                val major = event.getTouchMajor(i)
                // Ignore bogus/uncalibrated huge sensor values on devices without a stylus unless balanced/strict palm
                if (major > threshold && (stylusSeen || major > threshold * 1.45f)) return true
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

    /** Resolves physical tail erasers (`TOOL_TYPE_ERASER`). Barrel buttons are handled by [StylusInputHandler]. */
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
