package org.opennote.app

import android.content.Context
import android.graphics.Color
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.color.MaterialColors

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
