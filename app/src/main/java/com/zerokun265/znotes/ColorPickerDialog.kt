package com.zerokun265.znotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.roundToInt
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.ColorHex
import com.zerokun265.znotes.core.ColorPalette
import com.zerokun265.znotes.core.DefaultPalettes

/**
 * HSV square + Hue slider + Hex input custom color picker dialog.
 */
object ColorPickerDialog {

    /**
     * Global-palette-first color picker: shows all colors from the user's global
     * [palettes] first for one-tap selection, with a "Custom Color..." button
     * that opens the full HSV/RGB picker.
     */
    fun showWithPalettes(
        context: Context,
        title: String,
        initialColor: Int,
        palettes: List<ColorPalette> = DefaultPalettes.ALL_BUILT_IN,
        allowNone: Boolean = false,
        allowAlpha: Boolean = false,
        onPick: (Int) -> Unit
    ) {
        val allPalettes = palettes.ifEmpty { DefaultPalettes.ALL_BUILT_IN }
        val primary = UiUtils.colorPrimary(context)
        val muted = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
        lateinit var dialog: androidx.appcompat.app.AlertDialog
        var alphaByte = if (allowAlpha && initialColor != 0) Color.alpha(initialColor) else 255

        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 18)
            setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 8))
        }

        if (allowAlpha) {
            val pct = ((alphaByte / 255f) * 100f).roundToInt()
            val alphaLabel = TextView(context).apply {
                text = context.getString(R.string.opacity_pct, pct)
                textSize = 12.5f
                setTextColor(muted)
            }
            col.addView(alphaLabel)
            col.addView(SeekBar(context).apply {
                max = 255
                progress = alphaByte
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiUtils.dp(context, 8)
                }
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        alphaByte = p
                        alphaLabel.text = context.getString(R.string.opacity_pct, ((p / 255f) * 100f).roundToInt())
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                    override fun onStopTrackingTouch(sb: SeekBar?) = Unit
                })
            })
        }

        if (allowNone) {
            col.addView(TextView(context).apply {
                text = context.getString(R.string.color_none_transparent)
                textSize = 13f
                setPadding(UiUtils.dp(context, 12), UiUtils.dp(context, 8), UiUtils.dp(context, 12), UiUtils.dp(context, 8))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = UiUtils.dpF(context, 10f)
                    setColor(UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.LTGRAY))
                    if (initialColor == 0) setStroke(UiUtils.dp(context, 2), primary)
                }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiUtils.dp(context, 10)
                }
                setOnClickListener {
                    dialog.dismiss()
                    onPick(0)
                }
            })
        }

        val swatchSz = UiUtils.dp(context, 34)
        allPalettes.forEach { pal ->
            col.addView(TextView(context).apply {
                text = pal.name
                textSize = 12f
                setTextColor(muted)
                setPadding(0, UiUtils.dp(context, 4), 0, UiUtils.dp(context, 4))
            })
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            pal.colors.forEach { c ->
                val isSel = (c and 0xFFFFFF) == (initialColor and 0xFFFFFF) && initialColor != 0
                row.addView(View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(swatchSz, swatchSz).apply {
                        marginEnd = UiUtils.dp(context, 8)
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(c)
                        setStroke(UiUtils.dp(context, if (isSel) 3 else 1), if (isSel) primary else Color.argb(90, 128, 128, 128))
                    }
                    setOnClickListener {
                        dialog.dismiss()
                        if (allowAlpha) {
                            val combined = Color.argb(alphaByte, Color.red(c), Color.green(c), Color.blue(c))
                            // Keep 0%-opacity active color distinct from 0 ("None/Disabled") so fading gradients work even with black!
                            onPick(if (combined == 0) 0x00010101 else combined)
                        } else {
                            onPick(c)
                        }
                    }
                })
            }
            col.addView(HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiUtils.dp(context, 8)
                }
                addView(row)
            })
        }

        val scroll = ScrollView(context).apply {
            addView(col)
        }
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(scroll)
            .setNeutralButton(context.getString(R.string.custom_color)) { _, _ ->
                val base = if (initialColor != 0) initialColor else Color.parseColor("#FF2563EB")
                val initWithAlpha = if (allowAlpha) Color.argb(alphaByte, Color.red(base), Color.green(base), Color.blue(base)) else base
                show(context, title, initWithAlpha, allowAlpha = allowAlpha, onPick = onPick)
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    fun show(context: Context, title: String, initialColor: Int, allowAlpha: Boolean = false, onPick: (Int) -> Unit) {
        val hsv = FloatArray(3)
        Color.colorToHSV(initialColor, hsv)
        var hue = hsv[0]
        var sat = hsv[1]
        var value = hsv[2]
        var alpha = if (allowAlpha) Color.alpha(initialColor) else 255
        var updatingText = false

        val preview = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(context, 42)
            ).apply { bottomMargin = UiUtils.dp(context, 10) }
        }
        val hexInput = EditText(context).apply {
            setSingleLine(true)
            typeface = android.graphics.Typeface.MONOSPACE
            hint = if (allowAlpha) context.getString(R.string.hex_alpha_hint) else "#RRGGBB"
        }

        lateinit var svBox: SvBoxView
        lateinit var hueBar: HueBarView
        var alphaLabel: TextView? = null
        var alphaSeek: SeekBar? = null

        fun currentColor(): Int = Color.HSVToColor(if (allowAlpha) alpha else 255, floatArrayOf(hue, sat, value))

        fun refresh(updateHex: Boolean = true) {
            val c = currentColor()
            preview.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 10f)
                setColor(c)
                setStroke(UiUtils.dp(context, 1), Color.argb(70, 128, 128, 128))
            }
            svBox.setHsv(hue, sat, value)
            hueBar.hue = hue
            alphaLabel?.text = context.getString(R.string.opacity_pct, ((alpha / 255f) * 100f).roundToInt())
            if (updateHex) {
                updatingText = true
                val formatted = if (allowAlpha) String.format("#%08X", c) else String.format("#%06X", c and 0xFFFFFF)
                hexInput.setText(formatted)
                hexInput.setSelection(hexInput.text.length)
                updatingText = false
            }
        }

        svBox = SvBoxView(context) { s, v ->
            sat = s; value = v; refresh()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(context, 165)).apply {
                bottomMargin = UiUtils.dp(context, 10)
            }
        }
        hueBar = HueBarView(context) { h ->
            hue = h; refresh()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(context, 28)).apply {
                bottomMargin = UiUtils.dp(context, 10)
            }
        }

        hexInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (updatingText) return
                val text = s?.toString()?.trim().orEmpty()
                val rawLen = text.removePrefix("#").length
                if (rawLen == 6 || (allowAlpha && rawLen == 8)) {
                    runCatching { ColorHex.parse(text) }.onSuccess { parsed ->
                        Color.colorToHSV(parsed, hsv)
                        hue = hsv[0]; sat = hsv[1]; value = hsv[2]
                        if (allowAlpha) {
                            alpha = if (rawLen == 8) Color.alpha(parsed) else 255
                            alphaSeek?.progress = alpha
                        }
                        refresh(updateHex = false)
                    }
                }
            }
        })

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 20)
            setPadding(p, UiUtils.dp(context, 12), p, UiUtils.dp(context, 6))
            addView(preview)
            addView(svBox)
            addView(hueBar)
            if (allowAlpha) {
                alphaLabel = TextView(context).apply {
                    text = context.getString(R.string.opacity_pct, ((alpha / 255f) * 100f).roundToInt())
                    textSize = 12.5f
                }
                alphaSeek = SeekBar(context).apply {
                    max = 255
                    progress = alpha
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = UiUtils.dp(context, 8)
                    }
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, prog: Int, fromUser: Boolean) {
                            if (fromUser) {
                                alpha = prog
                                refresh()
                            }
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                        override fun onStopTrackingTouch(sb: SeekBar?) = Unit
                    })
                }
                addView(alphaLabel)
                addView(alphaSeek)
            }
            addView(hexInput)
        }
        refresh()

        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(body)
            .setPositiveButton(context.getString(R.string.select)) { _, _ ->
                val picked = currentColor()
                onPick(if (allowAlpha && picked == 0) 0x00010101 else picked)
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    private class SvBoxView(context: Context, private val onChange: (Float, Float) -> Unit) : View(context) {
        private var hue = 0f; private var sat = 1f; private var value = 1f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f }

        init { setLayerType(LAYER_TYPE_SOFTWARE, null) }

        fun setHsv(h: Float, s: Float, v: Float) { hue = h; sat = s; value = v; invalidate() }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val satShader = LinearGradient(0f, 0f, w, 0f, Color.WHITE, Color.HSVToColor(floatArrayOf(hue, 1f, 1f)), Shader.TileMode.CLAMP)
            val valShader = LinearGradient(0f, 0f, 0f, h, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP)
            paint.shader = ComposeShader(satShader, valShader, PorterDuff.Mode.SRC_OVER)
            canvas.drawRoundRect(0f, 0f, w, h, 16f, 16f, paint)
            ringPaint.color = if (value > 0.5f) Color.BLACK else Color.WHITE
            canvas.drawCircle(sat * w, (1f - value) * h, 14f, ringPaint)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (width <= 0 || height <= 0) return false
            parent?.requestDisallowInterceptTouchEvent(true)
            onChange((event.x / width).coerceIn(0f, 1f), (1f - event.y / height).coerceIn(0f, 1f))
            return true
        }
    }

    private class HueBarView(context: Context, private val onChange: (Float) -> Unit) : View(context) {
        var hue = 0f; set(v) { field = v; invalidate() }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 6f; color = Color.WHITE }
        private val spectrum = intArrayOf(Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED)

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            paint.shader = LinearGradient(0f, 0f, w, 0f, spectrum, null, Shader.TileMode.CLAMP)
            canvas.drawRoundRect(0f, 0f, w, h, h * 0.5f, h * 0.5f, paint)
            canvas.drawCircle((hue / 360f) * w, h * 0.5f, h * 0.45f, thumbPaint)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (width <= 0) return false
            parent?.requestDisallowInterceptTouchEvent(true)
            onChange(((event.x / width).coerceIn(0f, 1f)) * 360f)
            return true
        }
    }
}
