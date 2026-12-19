package com.zerokun265.znotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.R as MaterialR
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import kotlin.math.hypot

object UiUtils {
    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun dpF(context: Context, value: Float): Float =
        value * context.resources.displayMetrics.density

    fun themeColor(view: View, attr: Int, fallback: Int = Color.BLACK): Int =
        MaterialColors.getColor(view, attr, fallback)

    fun themeColor(context: Context, attr: Int, fallback: Int = Color.BLACK): Int =
        MaterialColors.getColor(context, attr, fallback)

    fun colorPrimary(context: Context): Int =
        MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, Color.parseColor("#FF2563EB"))

    fun isDarkTheme(context: Context): Boolean {
        val mode = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        return mode == android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    /**
     * Returns Triple(pillFillColor, borderColor, textColor) with guaranteed contrast
     * even for pure black tags on dark/OLED themes or white tags on light themes.
     */
    fun contrastingTagColors(context: Context, tagColor: Int): Triple<Int, Int, Int> {
        val dark = isDarkTheme(context)
        val r = Color.red(tagColor); val g = Color.green(tagColor); val b = Color.blue(tagColor)
        val lum = (r * 299 + g * 587 + b * 114) / 1000
        return if (dark) {
            if (lum < 70) {
                // Dark/black tag on dark theme -> lifted slate pill, crisp light border, white text
                Triple(Color.argb(220, 42, 47, 56), Color.parseColor("#FFCBD5E1"), Color.parseColor("#FFF8FAFC"))
            } else {
                val fill = Color.argb(56, r, g, b)
                val border = Color.rgb((r + 90).coerceAtMost(255), (g + 90).coerceAtMost(255), (b + 90).coerceAtMost(255))
                val text = Color.rgb((r + 120).coerceAtMost(255), (g + 120).coerceAtMost(255), (b + 120).coerceAtMost(255))
                Triple(fill, border, text)
            }
        } else {
            if (lum > 205) {
                // Very light/white tag on light theme -> soft grey pill, dark border, dark text
                Triple(Color.parseColor("#FFF1F5F9"), Color.parseColor("#FF475569"), Color.parseColor("#FF0F172A"))
            } else {
                val fill = Color.argb(38, r, g, b)
                val border = Color.argb(210, r, g, b)
                val text = Color.rgb((r * 0.72f).toInt(), (g * 0.72f).toInt(), (b * 0.72f).toInt())
                Triple(fill, border, text)
            }
        }
    }

    fun applyBottomInsets(view: View, baseBottomPx: Int = 0) {
        val baseLeft = view.paddingLeft
        val baseTop = view.paddingTop
        val baseRight = view.paddingRight
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(baseLeft + bars.left, baseTop, baseRight + bars.right, baseBottomPx + bars.bottom)
            insets
        }
    }

    /**
     * Responsive height for scrollable lists/containers inside dialogs and bottom sheets,
     * adapting gracefully to both tall portrait screens and short landscape viewports.
     */
    fun responsiveHeightPx(
        context: Context,
        fraction: Float = 0.64f,
        minDp: Int = 180,
        maxDp: Int = 540
    ): Int {
        val dm = context.resources.displayMetrics
        val hardCap = (dm.heightPixels * 0.74f).toInt().coerceAtLeast(dp(context, 140))
        val preferred = (dm.heightPixels * fraction).toInt()
        val lo = dp(context, minDp).coerceAtMost(hardCap)
        val hi = dp(context, maxDp).coerceAtMost(hardCap).coerceAtLeast(lo)
        return preferred.coerceIn(lo, hi)
    }

    /**
     * Configures a [BottomSheetDialog] so it always opens fully expanded (including in
     * landscape and split-screen) instead of popping up collapsed near the bottom edge.
     */
    fun configureBottomSheet(dialog: BottomSheetDialog, context: Context) {
        val fullH = context.resources.displayMetrics.heightPixels
        dialog.setCanceledOnTouchOutside(true)
        dialog.behavior.apply {
            skipCollapsed = true
            peekHeight = fullH
            state = BottomSheetBehavior.STATE_EXPANDED
        }
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(MaterialR.id.design_bottom_sheet)
            if (sheet != null) {
                BottomSheetBehavior.from(sheet).apply {
                    skipCollapsed = true
                    peekHeight = fullH
                    state = BottomSheetBehavior.STATE_EXPANDED
                }
            }
        }
    }

    /** Standard rounded pill drag handle for Material 3 bottom sheets. */
    fun sheetDragHandle(context: Context): View = View(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(context, 2f)
            setColor(themeColor(context, MaterialR.attr.colorOutlineVariant, Color.GRAY))
        }
        layoutParams = LinearLayout.LayoutParams(dp(context, 38), dp(context, 4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(context, 10)
        }
    }

    /**
     * Prevents touch scrolling inside [scrollable] from accidentally dragging/dismissing
     * [dialog], while keeping [dragHandles] (handle pill, header bar, tabs) draggable.
     */
    @SuppressLint("ClickableViewAccessibility")
    fun attachSheetScrollGuard(dialog: BottomSheetDialog, scrollable: View, vararg dragHandles: View) {
        val enableDrag = View.OnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                dialog.behavior.isDraggable = true
            }
            false
        }
        dragHandles.forEach { it.setOnTouchListener(enableDrag) }
        scrollable.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    dialog.behavior.isDraggable = false
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    dialog.behavior.isDraggable = true
                }
            }
            false
        }
    }

    /** Lets users drag a floating overlay widget smoothly anywhere inside its parent container. */
    @SuppressLint("ClickableViewAccessibility")
    fun attachDragToMove(handle: View, target: View) {
        var downRawX = 0f
        var downRawY = 0f
        var startTx = 0f
        var startTy = 0f
        var dragging = false
        val slop = dpF(handle.context, 6f)
        handle.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startTx = target.translationX
                    startTy = target.translationY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (!dragging && hypot(dx.toDouble(), dy.toDouble()) > slop) {
                        dragging = true
                    }
                    if (dragging) {
                        val parent = target.parent as? View
                        var nextTx = startTx + dx
                        var nextTy = startTy + dy
                        if (parent != null && parent.width > 0 && parent.height > 0) {
                            val minTx = -target.left.toFloat() + dpF(handle.context, 4f)
                            val maxTx = (parent.width - target.right).toFloat() - dpF(handle.context, 4f)
                            val minTy = -target.top.toFloat() + dpF(handle.context, 4f)
                            val maxTy = (parent.height - target.bottom).toFloat() - dpF(handle.context, 4f)
                            if (minTx <= maxTx) nextTx = nextTx.coerceIn(minTx, maxTx)
                            if (minTy <= maxTy) nextTy = nextTy.coerceIn(minTy, maxTy)
                        }
                        target.translationX = nextTx
                        target.translationY = nextTy
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val wasDrag = dragging
                    dragging = false
                    wasDrag
                }
                else -> false
            }
        }
    }

    val FOLDER_COLORS = listOf(
        "#FF3B82F6", // Blue
        "#FF6366F1", // Indigo
        "#FF10B981", // Emerald
        "#FFF59E0B", // Amber
        "#FFEF4444", // Rose
        "#FFEC4899", // Pink
        "#FF8B5CF6", // Violet
        "#FF64748B"  // Slate
    )

    // Mid grey (#FF808080) is first and default as requested.
    val PATTERN_COLORS = listOf(
        0xFF808080.toInt(), // Mid Grey (default)
        0xFFB0B8C4.toInt(), // Light Cool Grey
        0xFF4B5563.toInt(), // Dark Grey
        0xFF60A5FA.toInt(), // Soft Blue
        0xFF34D399.toInt(), // Soft Green
        0xFFF87171.toInt(), // Soft Red
        0xFFA78BFA.toInt(), // Soft Purple
        0xFFD97706.toInt()  // Warm Ochre
    )

    val PAPER_COLORS = listOf(
        0xFFFFFFFF.toInt(), // Pure White (default)
        0xFFFFFBF0.toInt(), // Warm Cream
        0xFFF3F6FA.toInt(), // Cool Mist
        0xFFF2FBF5.toInt(), // Mint Paper
        0xFF1E222A.toInt()  // Dark Slate
    )

    val PEN_COLORS = listOf(
        0xFF111827.toInt(), // Ink Black
        0xFF2563EB.toInt(), // Royal Blue
        0xFFDC2626.toInt(), // Crimson
        0xFF059669.toInt(), // Forest Green
        0xFF7C3AED.toInt(), // Purple
        0xFFD97706.toInt(), // Orange
        0xFFFFFFFF.toInt()  // White (for dark paper)
    )
}
