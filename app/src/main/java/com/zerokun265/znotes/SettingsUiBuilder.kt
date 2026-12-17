package com.zerokun265.znotes

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.AppSettings

/**
 * Reusable Material 3 card/row builders for [SettingsActivity].
 */
class SettingsUiBuilder(private val context: Context, private val settings: AppSettings) {

    fun sectionHeader(title: String): TextView = TextView(context).apply {
        text = title
        textSize = 13f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(UiUtils.colorPrimary(context))
        setPadding(UiUtils.dp(context, 4), UiUtils.dp(context, 16), 0, UiUtils.dp(context, 8))
    }

    fun sectionCard(block: LinearLayout.() -> Unit): MaterialCardView {
        val card = MaterialCardView(context).apply {
            radius = UiUtils.dpF(context, 16f)
            strokeWidth = UiUtils.dp(context, 1)
            setStrokeColor(UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.LTGRAY))
            setCardBackgroundColor(ThemeHelper.cardColor(context, settings))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.block()
        card.addView(col)
        return card
    }

    private fun buildLeadingIcon(iconRes: Int): ImageView {
        val tint = UiUtils.colorPrimary(context)
        return ImageView(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, iconRes))
            imageTintList = ColorStateList.valueOf(tint)
            val p = UiUtils.dp(context, 7)
            setPadding(p, p, p, p)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(26, Color.red(tint), Color.green(tint), Color.blue(tint)))
            }
            val sz = UiUtils.dp(context, 34)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                marginEnd = UiUtils.dp(context, 12)
            }
        }
    }

    fun actionRow(title: String, subtitle: String, iconRes: Int? = null, onClick: () -> Unit): LinearLayout {
        val selectable = android.util.TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, selectable, true)
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(selectable.resourceId)
            isClickable = true
            isFocusable = true
            setPadding(UiUtils.dp(context, 14), UiUtils.dp(context, 11), UiUtils.dp(context, 14), UiUtils.dp(context, 11))
            if (iconRes != null) addView(buildLeadingIcon(iconRes))
            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                addView(TextView(context).apply {
                    text = title
                    textSize = 15f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
                })
                addView(TextView(context).apply {
                    text = subtitle
                    textSize = 13f
                    setPadding(0, UiUtils.dp(context, 2), 0, 0)
                    setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
                })
            }
            addView(textCol)
            setOnClickListener { onClick() }
        }
    }

    fun switchRow(title: String, subtitle: String, checked: Boolean, iconRes: Int? = null, onToggle: (Boolean) -> Unit): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiUtils.dp(context, 14), UiUtils.dp(context, 10), UiUtils.dp(context, 14), UiUtils.dp(context, 10))
        }
        if (iconRes != null) row.addView(buildLeadingIcon(iconRes))
        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = UiUtils.dp(context, 12)
            }
        }
        textCol.addView(TextView(context).apply {
            text = title
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
        })
        textCol.addView(TextView(context).apply {
            text = subtitle
            textSize = 13f
            setPadding(0, UiUtils.dp(context, 2), 0, 0)
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
        })
        val sw = MaterialSwitch(context).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        }
        row.addView(textCol)
        row.addView(sw)
        row.setOnClickListener { sw.toggle() }
        return row
    }

    fun divider(): View = View(context).apply {
        setBackgroundColor(UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.LTGRAY))
        alpha = 0.4f
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(context, 1)).apply {
            marginStart = UiUtils.dp(context, 16)
            marginEnd = UiUtils.dp(context, 16)
        }
    }

    fun aboutCard(versionText: String): MaterialCardView = sectionCard {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val p = UiUtils.dp(context, 16)
            setPadding(p, p, p, p)
        }
        row.addView(ImageView(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, AppIconManager.drawableFor(settings.appIcon)))
            layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 56), UiUtils.dp(context, 56)).apply {
                marginEnd = UiUtils.dp(context, 16)
            }
        })
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(context).apply {
            text = "${context.getString(R.string.app_name)} $versionText"
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK))
        })
        col.addView(TextView(context).apply {
            text = context.getString(R.string.about_desc)
            textSize = 13f
            setPadding(0, UiUtils.dp(context, 3), 0, 0)
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
        })
        col.addView(TextView(context).apply {
            text = context.getString(R.string.about_licenses)
            textSize = 12f
            setPadding(0, UiUtils.dp(context, 6), 0, 0)
            setTextColor(UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
        })
        row.addView(col)
        addView(row)
    }
}
