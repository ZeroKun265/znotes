package com.zerokun265.znotes

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zerokun265.znotes.core.AppSettings

/**
 * Embedded study-video / course browser panel allowing users to watch online
 * lectures (YouTube, Coursera, edX, Udemy, custom URLs, favorites) alongside notes.
 */
object VideoStudyDialog {

    @SuppressLint("SetJavaScriptEnabled")
    fun buildPanel(
        context: Context,
        appSettings: AppSettings,
        onSaveFavorite: (String) -> Unit,
        onClose: () -> Unit
    ): LinearLayout {
        val urlInput = EditText(context).apply {
            hint = "https://..."
            setSingleLine(true)
            setText("https://m.youtube.com")
        }
        val web = WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            webViewClient = WebViewClient()
            webChromeClient = WebChromeClient()
            loadUrl("https://m.youtube.com")
        }

        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 4), UiUtils.dp(context, 8), UiUtils.dp(context, 4))
            addView(urlInput.apply { layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) })
            addView(MaterialButton(context).apply {
                text = context.getString(R.string.go)
                setOnClickListener {
                    val raw = urlInput.text.toString().trim()
                    if (raw.isNotEmpty()) web.loadUrl(if (raw.startsWith("http")) raw else "https://$raw")
                }
            })
            addView(MaterialButton(context).apply {
                text = "★"
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 48), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = UiUtils.dp(context, 4)
                }
                setOnClickListener { web.url?.let(onSaveFavorite) }
            })
            addView(MaterialButton(context).apply {
                text = "✕"
                layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 48), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = UiUtils.dp(context, 4)
                }
                setOnClickListener { web.destroy(); onClose() }
            })
        }

        val presets = listOf(
            "YouTube" to "https://m.youtube.com",
            "Coursera" to "https://www.coursera.org",
            "edX" to "https://www.edx.org",
            "Udemy" to "https://www.udemy.com"
        ) + appSettings.videoFavorites.mapIndexed { i, u -> "Fav ${i + 1}" to u }

        val chipsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(UiUtils.dp(context, 8), 0, UiUtils.dp(context, 8), UiUtils.dp(context, 4))
        }
        presets.forEach { (label, url) ->
            chipsRow.addView(Chip(context).apply {
                text = label
                setEnsureMinTouchTargetSize(false)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = UiUtils.dp(context, 6)
                }
                setOnClickListener { urlInput.setText(url); web.loadUrl(url) }
            })
        }

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(topBar)
            addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(chipsRow) })
            addView(web.apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f) })
        }
    }
}
