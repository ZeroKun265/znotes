package org.opennote.app

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import org.opennote.core.ColorHex

/**
 * Simple RGB Material 3 color picker dialog for choosing any custom pattern,
 * paper, or pen color.
 */
object ColorPickerDialog {

    fun show(context: Context, title: String, initialColor: Int, onPick: (Int) -> Unit) {
        var r = Color.red(initialColor)
        var g = Color.green(initialColor)
        var b = Color.blue(initialColor)

        val preview = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(context, 48)
            ).apply { bottomMargin = UiUtils.dp(context, 12) }
        }
        val hexLabel = TextView(context).apply {
            textSize = 14f
            typeface = android.graphics.Typeface.MONOSPACE
        }

        fun refresh() {
            val c = Color.rgb(r, g, b)
            preview.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 10f)
                setColor(c)
                setStroke(UiUtils.dp(context, 1), Color.argb(60, 128, 128, 128))
            }
            hexLabel.text = ColorHex.format(c)
        }

        fun channelRow(name: String, initial: Int, onChange: (Int) -> Unit): LinearLayout {
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(context).apply { text = name; textSize = 12f })
            col.addView(Slider(context).apply {
                valueFrom = 0f
                valueTo = 255f
                stepSize = 1f
                value = initial.toFloat()
                addOnChangeListener { _, v, _ ->
                    onChange(v.toInt())
                    refresh()
                }
            })
            return col
        }

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20)
            setPadding(p, UiUtils.dp(context, 12), p, UiUtils.dp(context, 4))
            addView(preview)
            addView(hexLabel)
            addView(channelRow("Red", r) { r = it })
            addView(channelRow("Green", g) { g = it })
            addView(channelRow("Blue", b) { b = it })
        }
        refresh()

        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(body)
            .setPositiveButton("Select") { _, _ -> onPick(Color.rgb(r, g, b)) }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
