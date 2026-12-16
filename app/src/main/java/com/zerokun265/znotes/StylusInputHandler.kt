package com.zerokun265.znotes

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.StylusGestureAction
import kotlin.math.abs

enum class StylusTrigger(val label: String) {
    DOUBLE_TAP("Stylus (Double Tap)"),
    LONG_PRESS("Button (Long Press)"),
    MAIN_CLICK("Main Button (Single Click)"),
    SECONDARY_CLICK("Secondary Button (Single Click)"),
    SWIPE("Up/Down Swipe"),
    CUSTOM("Custom Bound Button")
}

/**
 * Multi-brand Android stylus button & gesture recognizer.
 *
 * Captures stylus events across all Android OEM pathways:
 * - Android 14+ standard `KEYCODE_STYLUS_BUTTON_PRIMARY/SECONDARY/TERTIARY/TAIL`
 * - Huawei M-Pencil / Honor / OPPO / OnePlus / vivo / Xiaomi double-tap (`KEYCODE_F20`/`F19`/`F22`, tail/tertiary, or rapid double-click)
 * - Xiaomi Smart Pen 1/2 & Focus Pen (`KEYCODE_PAGE_DOWN` / `KEYCODE_PAGE_UP` / `KEYCODE_STYLUS_BUTTON_*` from stylus devices)
 * - Xiaomi Focus Pen Pro Up/Down Swipe (`MotionEvent.ACTION_SCROLL` and stylus `DPAD`/`VOLUME` events)
 * - Samsung S-Pen / Lenovo Precision Pen / vivo Gen 1 / Wacom EMR hover & touch barrel buttons (`BUTTON_STYLUS_PRIMARY`, `BUTTON_SECONDARY`, `ACTION_BUTTON_PRESS`, `ACTION_HOVER_MOVE`)
 */
class StylusInputHandler(
    private val onTrigger: (trigger: StylusTrigger, action: StylusGestureAction, debugSource: String) -> Unit
) {
    var settings: AppSettings = AppSettings()
    /** When true (used in Settings live tester), reports every recognized trigger even if mapped to NONE. */
    var captureAllForTesting: Boolean = false
    /** Optional raw-event observer used by Settings to bind proprietary OEM stylus buttons. */
    var onRawEventObserved: ((desc: String, keyCode: Int, scanCode: Int) -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())
    private var primaryHeld = false
    private var secondaryHeld = false
    private var primaryLongPressFired = false
    private var primaryDownSource = ""
    private var lastPrimaryShortClickMs = 0L
    private var lastTriggerMs = HashMap<StylusTrigger, Long>()

    private val longPressRunnable = Runnable {
        if (primaryHeld && !primaryLongPressFired) {
            primaryLongPressFired = true
            dispatch(StylusTrigger.LONG_PRESS, settings.stylusLongPressAction, "$primaryDownSource (long press)")
        }
    }

    fun release() {
        handler.removeCallbacks(longPressRunnable)
        primaryHeld = false
        secondaryHeld = false
        primaryLongPressFired = false
    }

    /**
     * Call from `Activity.dispatchKeyEvent(event)` so Bluetooth & active stylus
     * key events work regardless of which view has focus.
     */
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

        // 0. User-detected custom stylus button binding (works for any OEM/Bluetooth pen)
        val customMatch = (settings.customStylusKeyCode != 0 && code == settings.customStylusKeyCode) ||
            (settings.customStylusScanCode != 0 && scan == settings.customStylusScanCode)
        if (customMatch) {
            val handled = captureAllForTesting || settings.customStylusAction != StylusGestureAction.NONE
            if (action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                dispatch(StylusTrigger.CUSTOM, settings.customStylusAction, "Custom($keyName/$scan)")
            }
            return handled
        }

        // 1. Dedicated Android 14+ & OEM double-tap keycodes
        val isDoubleTapKey = code == KEYCODE_STYLUS_TAIL ||
            code == KEYCODE_STYLUS_TERTIARY ||
            code == KeyEvent.KEYCODE_F20 ||
            code == KEYCODE_F22 ||
            (fromStylus && (code == KeyEvent.KEYCODE_F19 || code == KeyEvent.KEYCODE_F1 ||
                (code == KeyEvent.KEYCODE_UNKNOWN && (scan == SCANCODE_BTN_STYLUS3 || scan == SCANCODE_OPLUS_DOUBLE_TAP))))

        if (isDoubleTapKey) {
            if (action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                return dispatch(StylusTrigger.DOUBLE_TAP, settings.stylusDoubleTapAction, keyName)
            }
            return captureAllForTesting || settings.stylusDoubleTapAction != StylusGestureAction.NONE
        }

        // 2. Main / Primary stylus button (Xiaomi lower button, vivo Pencil 2S, USI 2.0, Lenovo, etc.)
        val isPrimaryKey = code == KEYCODE_STYLUS_PRIMARY ||
            (fromStylus && (code == KeyEvent.KEYCODE_PAGE_DOWN || code == KeyEvent.KEYCODE_BUTTON_1 || code == KeyEvent.KEYCODE_F21 ||
                (code == KeyEvent.KEYCODE_UNKNOWN && scan == SCANCODE_BTN_STYLUS)))

        if (isPrimaryKey) {
            val handled = captureAllForTesting ||
                settings.stylusMainClickAction != StylusGestureAction.NONE ||
                settings.stylusLongPressAction != StylusGestureAction.NONE ||
                settings.stylusDoubleTapAction != StylusGestureAction.NONE
            if (action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                onPrimaryDown(keyName)
            } else if (action == KeyEvent.ACTION_UP) {
                onPrimaryUp(keyName)
            }
            return handled
        }

        // 3. Secondary stylus button (Xiaomi upper button, vivo Pencil 2S)
        val isSecondaryKey = code == KEYCODE_STYLUS_SECONDARY ||
            (fromStylus && (code == KeyEvent.KEYCODE_PAGE_UP || code == KeyEvent.KEYCODE_BUTTON_2 ||
                code == KEYCODE_F23 || code == KEYCODE_F24 ||
                (code == KeyEvent.KEYCODE_UNKNOWN && scan == SCANCODE_BTN_STYLUS2)))

        if (isSecondaryKey) {
            val handled = captureAllForTesting || settings.stylusSecondaryClickAction != StylusGestureAction.NONE
            if (action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                secondaryHeld = true
                dispatch(StylusTrigger.SECONDARY_CLICK, settings.stylusSecondaryClickAction, keyName)
            } else if (action == KeyEvent.ACTION_UP) {
                secondaryHeld = false
            }
            return handled
        }

        // 4. Xiaomi Focus Pen Pro Up/Down Swipe (when reported as stylus key events)
        val isStylusSwipeKey = fromStylus && (
            code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN ||
                code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN
            )
        if (isStylusSwipeKey) {
            val handled = captureAllForTesting || settings.stylusSwipeAction != StylusGestureAction.NONE
            if (action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                dispatch(StylusTrigger.SWIPE, settings.stylusSwipeAction, keyName, debounceMs = 260L)
            }
            return handled
        }

        return false
    }

    /**
     * Call from `View.onGenericMotionEvent` (or `Activity.dispatchGenericMotionEvent`)
     * to capture hover barrel buttons (Samsung S-Pen, Lenovo, vivo Gen 1, Wacom)
     * and stylus scroll swipes (Xiaomi Focus Pen Pro).
     */
    fun onGenericMotionEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val hasStylusButton = (event.buttonState and (PRIMARY_BUTTON_MASK or SECONDARY_BUTTON_MASK)) != 0 ||
            (action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_BUTTON_RELEASE) &&
            (event.actionButton == MotionEvent.BUTTON_STYLUS_PRIMARY || event.actionButton == MotionEvent.BUTTON_STYLUS_SECONDARY)
        val stylusEvent = isStylusMotion(event) || hasStylusButton
        if (!stylusEvent) return false

        if (action == MotionEvent.ACTION_BUTTON_PRESS) {
            onRawEventObserved?.invoke(
                "MotionBtn: actionButton=${event.actionButton}, state=${event.buttonState}, dev=${event.device?.name ?: "unknown"}",
                0,
                0
            )
        }

        if (action == MotionEvent.ACTION_SCROLL) {
            val v = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            val h = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
            if (abs(v) > 0.05f || abs(h) > 0.05f) {
                return dispatch(StylusTrigger.SWIPE, settings.stylusSwipeAction, "ACTION_SCROLL", debounceMs = 260L)
            }
            return false
        }

        if (action == MotionEvent.ACTION_BUTTON_PRESS) {
            val btn = event.actionButton
            if (btn == MotionEvent.BUTTON_STYLUS_PRIMARY || btn == MotionEvent.BUTTON_SECONDARY) {
                onPrimaryDown("BUTTON_STYLUS_PRIMARY")
                return captureAllForTesting || settings.stylusMainClickAction != StylusGestureAction.NONE || settings.stylusLongPressAction != StylusGestureAction.NONE
            }
            if (btn == MotionEvent.BUTTON_STYLUS_SECONDARY || btn == MotionEvent.BUTTON_TERTIARY) {
                secondaryHeld = true
                return dispatch(StylusTrigger.SECONDARY_CLICK, settings.stylusSecondaryClickAction, "BUTTON_STYLUS_SECONDARY")
            }
        } else if (action == MotionEvent.ACTION_BUTTON_RELEASE) {
            val btn = event.actionButton
            if (btn == MotionEvent.BUTTON_STYLUS_PRIMARY || btn == MotionEvent.BUTTON_SECONDARY) {
                onPrimaryUp("BUTTON_STYLUS_PRIMARY")
                return captureAllForTesting || settings.stylusMainClickAction != StylusGestureAction.NONE || settings.stylusLongPressAction != StylusGestureAction.NONE
            }
            if (btn == MotionEvent.BUTTON_STYLUS_SECONDARY || btn == MotionEvent.BUTTON_TERTIARY) {
                secondaryHeld = false
                return captureAllForTesting || settings.stylusSecondaryClickAction != StylusGestureAction.NONE
            }
        }

        // Track buttonState bitmask during hover (classic Samsung S-Pen & Lenovo Pen path)
        if (action == MotionEvent.ACTION_HOVER_MOVE || action == MotionEvent.ACTION_HOVER_ENTER) {
            syncButtonStateMask(event.buttonState, "HOVER_BUTTON", tipTouching = false)
        } else if (action == MotionEvent.ACTION_HOVER_EXIT) {
            if (primaryHeld) onPrimaryUp("HOVER_BUTTON")
            secondaryHeld = false
        }
        return false
    }

    /**
     * Call from `InkView.onTouchEvent` for stylus pointers so holding the barrel
     * button while touching the screen (Samsung S-Pen / Lenovo / Wacom EMR) also
     * triggers button press / long-press reliably.
     */
    fun onStylusTouchEvent(event: MotionEvent) {
        val hasStylusBtn = (event.buttonState and (PRIMARY_BUTTON_MASK or SECONDARY_BUTTON_MASK)) != 0
        if (!isStylusMotion(event) && !hasStylusBtn) return
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_BUTTON_PRESS) {
            val btn = event.actionButton
            if (btn == MotionEvent.BUTTON_STYLUS_PRIMARY || btn == MotionEvent.BUTTON_SECONDARY) {
                onPrimaryDown("TOUCH_BUTTON_PRESS")
                return
            }
            if (btn == MotionEvent.BUTTON_STYLUS_SECONDARY || btn == MotionEvent.BUTTON_TERTIARY) {
                secondaryHeld = true
                dispatch(StylusTrigger.SECONDARY_CLICK, settings.stylusSecondaryClickAction, "TOUCH_BUTTON_PRESS_2")
                return
            }
        } else if (action == MotionEvent.ACTION_BUTTON_RELEASE) {
            val btn = event.actionButton
            if (btn == MotionEvent.BUTTON_STYLUS_PRIMARY || btn == MotionEvent.BUTTON_SECONDARY) {
                onPrimaryUp("TOUCH_BUTTON_RELEASE")
                return
            }
            if (btn == MotionEvent.BUTTON_STYLUS_SECONDARY || btn == MotionEvent.BUTTON_TERTIARY) {
                secondaryHeld = false
                return
            }
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (primaryHeld && (event.buttonState and PRIMARY_BUTTON_MASK) == 0) {
                onPrimaryUp("STYLUS_TOUCH_BUTTON")
            }
            if (secondaryHeld && (event.buttonState and SECONDARY_BUTTON_MASK) == 0) {
                secondaryHeld = false
            }
            return
        }
        syncButtonStateMask(event.buttonState, "STYLUS_TOUCH_BUTTON", tipTouching = true)
    }

    private fun syncButtonStateMask(buttonState: Int, source: String, tipTouching: Boolean) {
        val nowPrimary = (buttonState and PRIMARY_BUTTON_MASK) != 0
        val nowSecondary = (buttonState and SECONDARY_BUTTON_MASK) != 0

        if (nowPrimary && !primaryHeld) {
            onPrimaryDown(source)
            // Classic Samsung S-Pen / Lenovo gesture: holding side button while touching tip triggers Long Press immediately
            if (tipTouching && settings.stylusLongPressAction != StylusGestureAction.NONE && !primaryLongPressFired) {
                handler.removeCallbacks(longPressRunnable)
                primaryLongPressFired = true
                dispatch(StylusTrigger.LONG_PRESS, settings.stylusLongPressAction, "$source (hold+touch)")
            }
        } else if (!nowPrimary && primaryHeld) {
            onPrimaryUp(source)
        }

        if (nowSecondary && !secondaryHeld) {
            secondaryHeld = true
            dispatch(StylusTrigger.SECONDARY_CLICK, settings.stylusSecondaryClickAction, source)
        } else if (!nowSecondary && secondaryHeld) {
            secondaryHeld = false
        }
    }

    private fun onPrimaryDown(source: String) {
        if (primaryHeld) return
        primaryHeld = true
        primaryLongPressFired = false
        primaryDownSource = source
        handler.removeCallbacks(longPressRunnable)
        if (captureAllForTesting || settings.stylusLongPressAction != StylusGestureAction.NONE) {
            handler.postDelayed(longPressRunnable, LONG_PRESS_MS)
        }
    }

    private fun onPrimaryUp(source: String) {
        if (!primaryHeld) return
        handler.removeCallbacks(longPressRunnable)
        val wasLong = primaryLongPressFired
        primaryHeld = false
        primaryLongPressFired = false
        if (wasLong) return

        val now = SystemClock.uptimeMillis()
        if (settings.stylusMainClickAction != StylusGestureAction.NONE || captureAllForTesting) {
            dispatch(StylusTrigger.MAIN_CLICK, settings.stylusMainClickAction, source)
        } else if (settings.stylusDoubleTapAction != StylusGestureAction.NONE) {
            if (now - lastPrimaryShortClickMs <= DOUBLE_TAP_WINDOW_MS) {
                lastPrimaryShortClickMs = 0L
                dispatch(StylusTrigger.DOUBLE_TAP, settings.stylusDoubleTapAction, "$source (double click)")
            } else {
                lastPrimaryShortClickMs = now
            }
        }
    }

    private fun dispatch(
        trigger: StylusTrigger,
        action: StylusGestureAction,
        debugSource: String,
        debounceMs: Long = 130L
    ): Boolean {
        val now = SystemClock.uptimeMillis()
        val prev = lastTriggerMs[trigger] ?: 0L
        if (now - prev < debounceMs) return action != StylusGestureAction.NONE || captureAllForTesting
        lastTriggerMs[trigger] = now

        if (action == StylusGestureAction.NONE && !captureAllForTesting) return false
        onTrigger(trigger, action, debugSource)
        return true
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
        private const val LONG_PRESS_MS = 380L
        private const val DOUBLE_TAP_WINDOW_MS = 380L

        private const val PRIMARY_BUTTON_MASK = MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_SECONDARY
        private const val SECONDARY_BUTTON_MASK = MotionEvent.BUTTON_STYLUS_SECONDARY or MotionEvent.BUTTON_TERTIARY

        // Android 14+ (API 34) stylus keycodes (defined explicitly for safety across all Android versions)
        private const val KEYCODE_STYLUS_PRIMARY = 308
        private const val KEYCODE_STYLUS_SECONDARY = 309
        private const val KEYCODE_STYLUS_TERTIARY = 310
        private const val KEYCODE_STYLUS_TAIL = 311

        // Extended function keys & Linux input scancodes used by OEM styluses
        private const val KEYCODE_F22 = 302
        private const val KEYCODE_F23 = 303
        private const val KEYCODE_F24 = 304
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
                n.contains("spen") || n.contains("focus pen") || n.contains("smart pen") ||
                n.contains("xiaomi pen") || n.contains("lenovo pen") || n.contains("oppo pen") ||
                n.contains("vivo pen") || n.contains("honor pen") || n.contains("wacom") ||
                n.contains(" pen") || n.endsWith("pen")
        }
    }
}
