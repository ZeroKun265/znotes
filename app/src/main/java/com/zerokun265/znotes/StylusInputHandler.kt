package com.zerokun265.znotes

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.StylusGestureAction

enum class StylusTrigger(val label: String) {
    BUTTON("Stylus Button"),
    CUSTOM("Detected Stylus Button")
}

/**
 * Brand-agnostic Android stylus button recognizer.
 *
 * Supports:
 * - User-detected custom hardware keyCode / scanCode (works for any Bluetooth/OEM pen)
 * - Standard Android stylus buttons (`KEYCODE_STYLUS_BUTTON_*`, `BUTTON_STYLUS_PRIMARY`, `ACTION_BUTTON_PRESS`, hover & touch `buttonState`)
 * - **Hold to Erase** (`StylusGestureAction.HOLD_ERASER`): activates eraser while held and returns to the previous tool on release
 * - **Require Double-Click to Trigger**: requires two clicks within 440 ms to overcome OS-level single-click shortcut interceptions.
 */
class StylusInputHandler(
    private val onTrigger: (trigger: StylusTrigger, action: StylusGestureAction, debugSource: String) -> Unit,
    private val onHoldEraseChanged: ((holding: Boolean) -> Unit)? = null
) {
    var settings: AppSettings = AppSettings()
    /** When true (used in Settings live tester), reports every recognized press even if mapped to NONE. */
    var captureAllForTesting: Boolean = false
    /** Optional raw-event observer used by Settings to auto-detect & bind any stylus button. */
    var onRawEventObserved: ((desc: String, keyCode: Int, scanCode: Int) -> Unit)? = null

    private var buttonHeld = false
    private var holdEraseActive = false
    private var lastClickDownMs = 0L
    private var lastTriggerMs = 0L

    fun release() {
        if (holdEraseActive) {
            holdEraseActive = false
            onHoldEraseChanged?.invoke(false)
        }
        buttonHeld = false
        lastClickDownMs = 0L
    }

    fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val scan = event.scanCode
        val action = event.action
        val fromStylus = isStylusDevice(event.device)
        val keyName = KeyEvent.keyCodeToString(code)

        if (action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            onRawEventObserved?.invoke(
                "Key: $keyName (code=$code, scan=$scan, dev=${event.device?.name ?: "unknown"})",
                code,
                scan
            )
        }

        val customMatch = (settings.customStylusKeyCode != 0 && code == settings.customStylusKeyCode) ||
            (settings.customStylusScanCode != 0 && scan == settings.customStylusScanCode)

        val standardStylusKey = code == KEYCODE_STYLUS_PRIMARY ||
            code == KEYCODE_STYLUS_SECONDARY ||
            code == KEYCODE_STYLUS_TERTIARY ||
            code == KEYCODE_STYLUS_TAIL ||
            code == KeyEvent.KEYCODE_F20 ||
            code == KEYCODE_F22 ||
            (fromStylus && (code == KeyEvent.KEYCODE_F19 || code == KeyEvent.KEYCODE_F21 ||
                code == KeyEvent.KEYCODE_PAGE_DOWN || code == KeyEvent.KEYCODE_PAGE_UP ||
                code == KeyEvent.KEYCODE_BUTTON_1 || code == KeyEvent.KEYCODE_BUTTON_2 ||
                (code == KeyEvent.KEYCODE_UNKNOWN && (scan == SCANCODE_BTN_STYLUS || scan == SCANCODE_BTN_STYLUS2 || scan == SCANCODE_BTN_STYLUS3 || scan == SCANCODE_OPLUS_DOUBLE_TAP))))

        if (!customMatch && !standardStylusKey) return false

        val trigger = if (customMatch) StylusTrigger.CUSTOM else StylusTrigger.BUTTON
        val handled = captureAllForTesting || settings.customStylusAction != StylusGestureAction.NONE
        if (action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            handleButtonDown(trigger, keyName)
        } else if (action == KeyEvent.ACTION_UP) {
            handleButtonUp()
        }
        return handled
    }

    fun onGenericMotionEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val hasStylusBtn = (event.buttonState and ANY_STYLUS_BUTTON_MASK) != 0 ||
            ((action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_BUTTON_RELEASE) &&
                (event.actionButton == MotionEvent.BUTTON_STYLUS_PRIMARY || event.actionButton == MotionEvent.BUTTON_STYLUS_SECONDARY))
        if (!isStylusMotion(event) && !hasStylusBtn) return false

        if (action == MotionEvent.ACTION_BUTTON_PRESS) {
            onRawEventObserved?.invoke(
                "StylusBtn: actionButton=${event.actionButton}, state=${event.buttonState}, dev=${event.device?.name ?: "unknown"}",
                0,
                0
            )
            handleButtonDown(StylusTrigger.BUTTON, "ACTION_BUTTON_PRESS")
            return captureAllForTesting || settings.customStylusAction != StylusGestureAction.NONE
        } else if (action == MotionEvent.ACTION_BUTTON_RELEASE) {
            handleButtonUp()
            return captureAllForTesting || settings.customStylusAction != StylusGestureAction.NONE
        }

        if (action == MotionEvent.ACTION_HOVER_MOVE || action == MotionEvent.ACTION_HOVER_ENTER) {
            syncButtonMask(event.buttonState, "HOVER_BUTTON")
        } else if (action == MotionEvent.ACTION_HOVER_EXIT) {
            if (buttonHeld) handleButtonUp()
        }
        return false
    }

    fun onStylusTouchEvent(event: MotionEvent) {
        val hasStylusBtn = (event.buttonState and ANY_STYLUS_BUTTON_MASK) != 0
        if (!isStylusMotion(event) && !hasStylusBtn) return
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_BUTTON_PRESS) {
            handleButtonDown(StylusTrigger.BUTTON, "TOUCH_BUTTON_PRESS")
            return
        } else if (action == MotionEvent.ACTION_BUTTON_RELEASE) {
            handleButtonUp()
            return
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (buttonHeld && !hasStylusBtn) handleButtonUp()
            return
        }
        syncButtonMask(event.buttonState, "STYLUS_TOUCH_BUTTON")
    }

    private fun syncButtonMask(buttonState: Int, source: String) {
        val pressed = (buttonState and ANY_STYLUS_BUTTON_MASK) != 0
        if (pressed && !buttonHeld) {
            handleButtonDown(StylusTrigger.BUTTON, source)
        } else if (!pressed && buttonHeld) {
            handleButtonUp()
        }
    }

    private fun handleButtonDown(trigger: StylusTrigger, source: String) {
        if (buttonHeld) return
        buttonHeld = true

        val now = SystemClock.uptimeMillis()
        if (settings.customStylusRequireDoubleClick) {
            if (now - lastClickDownMs > DOUBLE_CLICK_WINDOW_MS) {
                // First click of required double-click pair — arm window and wait for 2nd press!
                lastClickDownMs = now
                return
            }
            lastClickDownMs = 0L
        }

        val act = settings.customStylusAction
        if (act == StylusGestureAction.HOLD_ERASER) {
            holdEraseActive = true
            onHoldEraseChanged?.invoke(true)
            if (captureAllForTesting) {
                onTrigger(trigger, act, "$source (hold start)")
            }
            return
        }

        if (now - lastTriggerMs < DEBOUNCE_MS) return
        lastTriggerMs = now
        if (act != StylusGestureAction.NONE || captureAllForTesting) {
            onTrigger(trigger, act, source)
        }
    }

    private fun handleButtonUp() {
        if (!buttonHeld) return
        buttonHeld = false
        if (holdEraseActive) {
            holdEraseActive = false
            onHoldEraseChanged?.invoke(false)
        }
    }

    private fun isStylusMotion(event: MotionEvent): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_STYLUS) || event.isFromSource(InputDevice.SOURCE_BLUETOOTH_STYLUS)) {
            return true
        }
        for (i in 0 until event.pointerCount) {
            val tt = event.getToolType(i)
            if (tt == MotionEvent.TOOL_TYPE_STYLUS || tt == MotionEvent.TOOL_TYPE_ERASER) return true
        }
        return isStylusDevice(event.device)
    }

    companion object {
        private const val DOUBLE_CLICK_WINDOW_MS = 440L
        private const val DEBOUNCE_MS = 120L

        private const val ANY_STYLUS_BUTTON_MASK =
            MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_STYLUS_SECONDARY or
                MotionEvent.BUTTON_SECONDARY or MotionEvent.BUTTON_TERTIARY

        private const val KEYCODE_STYLUS_PRIMARY = 308
        private const val KEYCODE_STYLUS_SECONDARY = 309
        private const val KEYCODE_STYLUS_TERTIARY = 310
        private const val KEYCODE_STYLUS_TAIL = 311
        private const val KEYCODE_F22 = 302
        private const val SCANCODE_BTN_STYLUS = 331
        private const val SCANCODE_BTN_STYLUS2 = 332
        private const val SCANCODE_BTN_STYLUS3 = 329
        private const val SCANCODE_OPLUS_DOUBLE_TAP = 333

        fun isStylusDevice(device: InputDevice?): Boolean {
            if (device == null) return false
            if (device.supportsSource(InputDevice.SOURCE_STYLUS) ||
                device.supportsSource(InputDevice.SOURCE_BLUETOOTH_STYLUS)
            ) {
                return true
            }
            val n = device.name?.lowercase().orEmpty()
            return n.contains("stylus") || n.contains("stylo") || n.contains("pencil") ||
                n.contains("oneplus") || n.contains("oplus") || n.contains("heytap") ||
                n.contains("goodix") || n.contains("s-pen") || n.contains("s pen") ||
                n.contains("spen") || n.contains("wacom") || n.contains(" pen") || n.endsWith("pen")
        }
    }
}
