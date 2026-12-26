package com.zerokun265.znotes

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.TooltipCompat
import androidx.core.content.ContextCompat
import com.google.android.material.R as MaterialR
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.VideoSiteControls
import com.zerokun265.znotes.core.VideoSiteId
import com.zerokun265.znotes.core.VideoSiteProfile
import kotlin.math.abs

/**
 * Floating, movable, resizable study-video / course browser panel allowing users
 * to watch online lectures (YouTube, Coursera, edX, Udemy, custom URLs, and saved
 * favorites) alongside their notes.
 */
object VideoStudyDialog {

    private val BUILTIN_PRESETS = listOf(
        "YouTube" to "https://m.youtube.com",
        "Coursera" to "https://www.coursera.org",
        "edX" to "https://www.edx.org",
        "Udemy" to "https://www.udemy.com"
    )

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    fun buildPanel(
        context: Context,
        hostContainer: FrameLayout,
        appSettings: AppSettings,
        onFavoritesChanged: (List<String>) -> Unit,
        onClose: () -> Unit
    ): LinearLayout {
        val surface = UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainerHigh, Color.DKGRAY)
        val surfaceVariant = UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainer, Color.LTGRAY)
        val onSurface = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
        val muted = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
        val primary = UiUtils.colorPrimary(context)
        val outline = UiUtils.themeColor(context, MaterialR.attr.colorOutlineVariant, Color.GRAY)
        val starGold = Color.parseColor("#FFF59E0B")

        val favorites = appSettings.videoFavorites.toMutableList()
        var currentUrl = "https://m.youtube.com"
        var lastPlaybackSpeed = 1.0f
        var minimized = false
        var expandedHeightPx = 0

        // Style hostContainer as a floating Material 3 card
        hostContainer.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = UiUtils.dpF(context, 16f)
            setColor(surface)
            setStroke(UiUtils.dp(context, 1), outline)
        }
        hostContainer.elevation = UiUtils.dpF(context, 10f)
        hostContainer.clipToOutline = true

        val titleView = TextView(context).apply {
            text = context.getString(R.string.video_panel_title)
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(onSurface)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val urlInput = EditText(context).apply {
            hint = "https://…"
            textSize = 12.5f
            setTextColor(onSurface)
            setHintTextColor(muted)
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_GO
            setText(currentUrl)
            setPadding(UiUtils.dp(context, 10), UiUtils.dp(context, 5), UiUtils.dp(context, 10), UiUtils.dp(context, 5))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 10f)
                setColor(surfaceVariant)
                setStroke(UiUtils.dp(context, 1), Color.argb(60, Color.red(outline), Color.green(outline), Color.blue(outline)))
            }
        }

        fun iconBtn(iconRes: Int, desc: String, tint: Int = onSurface, onClick: () -> Unit): ImageButton =
            ImageButton(context).apply {
                setImageDrawable(ContextCompat.getDrawable(context, iconRes))
                imageTintList = ColorStateList.valueOf(tint)
                scaleType = ImageView.ScaleType.FIT_CENTER
                val pad = UiUtils.dp(context, 6)
                setPadding(pad, pad, pad, pad)
                val out = android.util.TypedValue()
                context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, out, true)
                setBackgroundResource(out.resourceId)
                contentDescription = desc
                TooltipCompat.setTooltipText(this, desc)
                val sz = UiUtils.dp(context, 32)
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginStart = UiUtils.dp(context, 2) }
                setOnClickListener { onClick() }
            }

        lateinit var backBtn: ImageButton
        lateinit var siteControlsBtn: ImageButton
        lateinit var starBtn: ImageButton
        lateinit var minBtn: TextView
        lateinit var bodyCol: LinearLayout
        lateinit var resizeBar: FrameLayout
        val chipsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 2), UiUtils.dp(context, 8), UiUtils.dp(context, 4))
        }

        lateinit var web: WebView

        fun normalizeUrl(raw: String): String {
            val t = raw.trim()
            if (t.isEmpty()) return ""
            return if (t.startsWith("http://") || t.startsWith("https://")) t else "https://$t"
        }

        fun updateStarState() {
            val active = currentUrl.trim()
            val isFav = active.isNotEmpty() && favorites.contains(active)
            starBtn.setImageDrawable(
                ContextCompat.getDrawable(context, if (isFav) R.drawable.ic_star else R.drawable.ic_star_outline)
            )
            starBtn.imageTintList = ColorStateList.valueOf(if (isFav) starGold else onSurface)
        }

        fun updateBackState() {
            val canBack = web.canGoBack()
            backBtn.isEnabled = canBack
            backBtn.alpha = if (canBack) 1f else 0.35f
        }

        fun updateSiteControlsState() {
            val activeUrl = web.url?.takeIf { it.isNotBlank() } ?: currentUrl
            val detected = VideoSiteControls.detectSite(activeUrl)
            if (detected != null) {
                siteControlsBtn.imageTintList = ColorStateList.valueOf(primary)
                siteControlsBtn.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(UiUtils.themeColor(context, MaterialR.attr.colorPrimaryContainer, Color.LTGRAY))
                }
                val label = context.getString(R.string.video_site_controls_for, detected.displayName)
                siteControlsBtn.contentDescription = label
                TooltipCompat.setTooltipText(siteControlsBtn, label)
            } else {
                siteControlsBtn.imageTintList = ColorStateList.valueOf(muted)
                val out = android.util.TypedValue()
                context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, out, true)
                siteControlsBtn.setBackgroundResource(out.resourceId)
                val label = context.getString(R.string.video_site_controls)
                siteControlsBtn.contentDescription = label
                TooltipCompat.setTooltipText(siteControlsBtn, label)
            }
        }

        fun loadAddress(url: String) {
            val clean = normalizeUrl(url)
            if (clean.isEmpty()) return
            currentUrl = clean
            urlInput.setText(clean)
            web.loadUrl(clean)
            updateStarState()
            updateSiteControlsState()
        }

        var webDestroyed = false
        var activeSiteSheet: BottomSheetDialog? = null

        fun showSiteControlsSheet() {
            if (webDestroyed) return
            val activeUrl = web.url?.takeIf { it.isNotBlank() } ?: currentUrl
            val host = VideoSiteControls.extractHost(activeUrl)
            val site: VideoSiteProfile? = VideoSiteControls.detectSite(activeUrl)

            activeSiteSheet?.dismiss()
            val sheet = BottomSheetDialog(context)
            activeSiteSheet = sheet
            sheet.setOnDismissListener { if (activeSiteSheet === sheet) activeSiteSheet = null }
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                val p = UiUtils.dp(context, 16)
                setPadding(p, UiUtils.dp(context, 12), p, UiUtils.dp(context, 20))
            }
            val handle = UiUtils.sheetDragHandle(context)
            root.addView(handle)

            val titleBar = TextView(context).apply {
                text = if (site != null) {
                    context.getString(R.string.video_site_controls_for, site.displayName)
                } else {
                    context.getString(R.string.video_site_controls)
                }
                textSize = 18f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(onSurface)
                setPadding(0, 0, 0, UiUtils.dp(context, 4))
            }
            root.addView(titleBar)

            if (!host.isNullOrBlank()) {
                root.addView(TextView(context).apply {
                    text = context.getString(R.string.video_site_detected_host, host)
                    textSize = 12.5f
                    setTextColor(muted)
                    setPadding(0, 0, 0, UiUtils.dp(context, 12))
                })
            }

            val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

            if (site == null) {
                body.addView(TextView(context).apply {
                    text = context.getString(R.string.video_site_none_detected)
                    textSize = 14f
                    setTextColor(onSurface)
                    setPadding(0, UiUtils.dp(context, 4), 0, UiUtils.dp(context, 8))
                })
                val supported = VideoSiteControls.SUPPORTED_SITES.joinToString(", ") { "${it.displayName} (${it.hostPattern})" }
                body.addView(TextView(context).apply {
                    text = context.getString(R.string.video_site_supported_hint, supported)
                    textSize = 12.5f
                    setTextColor(muted)
                })
            } else {
                when (site.id) {
                    VideoSiteId.WEBEX -> {
                        fun snapSpeed(rate: Float): Float {
                            val steps = kotlin.math.round((rate - VideoSiteControls.MIN_SPEED) / 0.05f).toInt()
                            return (VideoSiteControls.MIN_SPEED + steps * 0.05f)
                                .coerceIn(VideoSiteControls.MIN_SPEED, VideoSiteControls.MAX_SPEED)
                        }

                        var currentSpeed = VideoSiteControls.clampSpeed(lastPlaybackSpeed)
                        val speedValueView = TextView(context).apply {
                            text = VideoSiteControls.formatSpeed(currentSpeed)
                            textSize = 16f
                            setTypeface(typeface, Typeface.BOLD)
                            setTextColor(primary)
                        }
                        val statusView = TextView(context).apply {
                            textSize = 12f
                            setTextColor(muted)
                            setPadding(0, UiUtils.dp(context, 8), 0, 0)
                        }
                        val presetChips = mutableListOf<Pair<Float, Chip>>()
                        var suppressSlider = false
                        val slider = Slider(context).apply {
                            valueFrom = VideoSiteControls.MIN_SPEED
                            valueTo = VideoSiteControls.MAX_SPEED
                            stepSize = 0.05f
                            value = snapSpeed(currentSpeed)
                        }

                        fun syncUi(rate: Float) {
                            currentSpeed = VideoSiteControls.clampSpeed(rate)
                            speedValueView.text = VideoSiteControls.formatSpeed(currentSpeed)
                            suppressSlider = true
                            slider.value = snapSpeed(currentSpeed)
                            suppressSlider = false
                            presetChips.forEach { (presetVal, chip) ->
                                chip.isChecked = abs(presetVal - currentSpeed) < 0.02f
                            }
                        }

                        fun applySpeedToWebEx(rate: Float) {
                            if (webDestroyed) return
                            val clean = VideoSiteControls.clampSpeed(rate)
                            lastPlaybackSpeed = clean
                            syncUi(clean)
                            val js = VideoSiteControls.buildSetPlaybackRateJs(clean)
                            web.evaluateJavascript(js) { raw ->
                                if (webDestroyed) return@evaluateJavascript
                                val count = raw?.trim()?.trim('"')?.toIntOrNull() ?: 0
                                if (count > 0) {
                                    statusView.setTextColor(primary)
                                    statusView.text = context.getString(R.string.video_speed_applied, VideoSiteControls.formatSpeed(clean))
                                } else {
                                    statusView.setTextColor(muted)
                                    statusView.text = context.getString(R.string.video_no_video_found)
                                }
                            }
                        }

                        val speedHeader = LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(0, UiUtils.dp(context, 4), 0, UiUtils.dp(context, 6))
                            addView(TextView(context).apply {
                                text = context.getString(R.string.video_playback_speed)
                                textSize = 14.5f
                                setTypeface(typeface, Typeface.BOLD)
                                setTextColor(onSurface)
                                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                            })
                            addView(speedValueView)
                        }
                        body.addView(speedHeader)

                        val presetsRow = LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            setPadding(0, UiUtils.dp(context, 2), 0, UiUtils.dp(context, 8))
                        }
                        site.speedPresets.forEach { preset ->
                            val chip = Chip(context).apply {
                                text = VideoSiteControls.formatSpeed(preset)
                                isCheckable = true
                                isChecked = abs(preset - currentSpeed) < 0.02f
                                setEnsureMinTouchTargetSize(false)
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply { marginEnd = UiUtils.dp(context, 6) }
                                setOnClickListener { applySpeedToWebEx(preset) }
                            }
                            presetChips.add(preset to chip)
                            presetsRow.addView(chip)
                        }
                        body.addView(HorizontalScrollView(context).apply {
                            isHorizontalScrollBarEnabled = false
                            addView(presetsRow)
                        })

                        slider.addOnChangeListener { _, value, fromUser ->
                            if (fromUser && !suppressSlider) {
                                applySpeedToWebEx(value)
                            }
                        }
                        body.addView(slider)

                        val nudgeRow = LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(0, UiUtils.dp(context, 4), 0, 0)
                        }
                        fun nudgeBtn(label: String, onClick: () -> Unit) =
                            MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                                text = label
                                textSize = 12f
                                setPadding(UiUtils.dp(context, 10), 0, UiUtils.dp(context, 10), 0)
                                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                    marginEnd = UiUtils.dp(context, 6)
                                }
                                setOnClickListener { onClick() }
                            }
                        nudgeRow.addView(nudgeBtn("-0.25×") { applySpeedToWebEx(currentSpeed - 0.25f) })
                        nudgeRow.addView(nudgeBtn("1×") { applySpeedToWebEx(1.0f) })
                        nudgeRow.addView(nudgeBtn("+0.25×") { applySpeedToWebEx(currentSpeed + 0.25f) })
                        nudgeRow.addView(MaterialButton(context).apply {
                            text = context.getString(R.string.video_apply_speed)
                            textSize = 12f
                            setPadding(UiUtils.dp(context, 10), 0, UiUtils.dp(context, 10), 0)
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                            setOnClickListener { applySpeedToWebEx(currentSpeed) }
                        })
                        body.addView(nudgeRow)
                        body.addView(statusView)

                        // Query live playbackRate from the active WebEx video when sheet opens
                        web.evaluateJavascript(VideoSiteControls.buildGetPlaybackRateJs()) { raw ->
                            val parsed = raw?.trim()?.trim('"')?.toFloatOrNull()
                            if (parsed != null && parsed.isFinite()) {
                                lastPlaybackSpeed = VideoSiteControls.clampSpeed(parsed)
                                syncUi(lastPlaybackSpeed)
                            }
                        }
                    }
                }
            }

            val scroller = ScrollView(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                addView(body)
            }
            UiUtils.attachSheetScrollGuard(sheet, scroller, handle, titleBar)
            root.addView(scroller)
            sheet.setContentView(root)
            UiUtils.configureBottomSheet(sheet, context)
            sheet.show()
        }

        fun rebuildChips() {
            chipsRow.removeAllViews()
            // Saved favorites first so they are immediately visible and one tap away!
            favorites.forEach { favUrl ->
                val chip = Chip(context).apply {
                    text = "★ ${shortLabelForUrl(favUrl)}"
                    textSize = 11.5f
                    setEnsureMinTouchTargetSize(false)
                    chipMinHeight = UiUtils.dpF(context, 28f)
                    chipBackgroundColor = ColorStateList.valueOf(Color.argb(38, 245, 158, 11))
                    chipStrokeColor = ColorStateList.valueOf(Color.argb(120, 245, 158, 11))
                    chipStrokeWidth = UiUtils.dpF(context, 1f)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = UiUtils.dp(context, 6) }
                    setOnClickListener { loadAddress(favUrl) }
                    setOnLongClickListener {
                        favorites.remove(favUrl)
                        onFavoritesChanged(favorites.toList())
                        rebuildChips()
                        updateStarState()
                        Toast.makeText(context, context.getString(R.string.video_removed_favorite), Toast.LENGTH_SHORT).show()
                        true
                    }
                }
                chipsRow.addView(chip)
            }
            // Built-in study site presets
            BUILTIN_PRESETS.forEach { (label, url) ->
                chipsRow.addView(Chip(context).apply {
                    text = label
                    textSize = 11.5f
                    setEnsureMinTouchTargetSize(false)
                    chipMinHeight = UiUtils.dpF(context, 28f)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = UiUtils.dp(context, 6) }
                    setOnClickListener { loadAddress(url) }
                })
            }
        }

        fun showFavoritesDialog() {
            val container = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                val p = UiUtils.dp(context, 16)
                setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 6))
            }
            lateinit var dlg: androidx.appcompat.app.AlertDialog

            fun populate() {
                container.removeAllViews()
                if (favorites.isEmpty()) {
                    container.addView(TextView(context).apply {
                        text = context.getString(R.string.video_favorites_empty)
                        textSize = 13.5f
                        setTextColor(muted)
                        setPadding(UiUtils.dp(context, 4), UiUtils.dp(context, 8), UiUtils.dp(context, 4), UiUtils.dp(context, 8))
                    })
                    return
                }
                favorites.toList().forEach { favUrl ->
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 8), UiUtils.dp(context, 4), UiUtils.dp(context, 8))
                        val selectable = android.util.TypedValue()
                        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, selectable, true)
                        setBackgroundResource(selectable.resourceId)
                    }
                    row.addView(ImageView(context).apply {
                        setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_star))
                        imageTintList = ColorStateList.valueOf(starGold)
                        val s = UiUtils.dp(context, 18)
                        layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = UiUtils.dp(context, 10) }
                    })
                    val textCol = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        addView(TextView(context).apply {
                            text = shortLabelForUrl(favUrl)
                            textSize = 14f
                            setTypeface(typeface, Typeface.BOLD)
                            setTextColor(onSurface)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        })
                        addView(TextView(context).apply {
                            text = favUrl
                            textSize = 11.5f
                            setTextColor(muted)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        })
                    }
                    row.addView(textCol)
                    row.addView(iconBtn(R.drawable.ic_delete, context.getString(R.string.action_delete), Color.parseColor("#FFDC2626")) {
                        favorites.remove(favUrl)
                        onFavoritesChanged(favorites.toList())
                        rebuildChips()
                        updateStarState()
                        populate()
                    })
                    row.setOnClickListener {
                        dlg.dismiss()
                        loadAddress(favUrl)
                    }
                    container.addView(row)
                }
            }

            populate()
            dlg = MaterialAlertDialogBuilder(context)
                .setTitle(context.getString(R.string.video_manage_favorites))
                .setView(ScrollView(context).apply { addView(container) })
                .setNegativeButton(context.getString(R.string.close), null)
                .show()
        }

        web = WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (!url.isNullOrBlank()) {
                        currentUrl = url
                        urlInput.setText(url)
                    }
                    updateStarState()
                    updateBackState()
                    updateSiteControlsState()
                }

                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    super.doUpdateVisitedHistory(view, url, isReload)
                    if (!url.isNullOrBlank()) {
                        currentUrl = url
                        urlInput.setText(url)
                    }
                    updateStarState()
                    updateBackState()
                    updateSiteControlsState()
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onReceivedTitle(view: WebView?, title: String?) {
                    super.onReceivedTitle(view, title)
                    titleView.text = title?.takeIf { it.isNotBlank() } ?: context.getString(R.string.video_panel_title)
                }
            }
            loadUrl(currentUrl)
        }

        // ---- Draggable Header Bar (Move Handle + Title + Icons) ----
        val dragGrip = ImageView(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_drag))
            imageTintList = ColorStateList.valueOf(muted)
            val s = UiUtils.dp(context, 18)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = UiUtils.dp(context, 6) }
        }

        backBtn = iconBtn(R.drawable.ic_arrow_back, context.getString(R.string.video_back)) {
            if (web.canGoBack()) web.goBack()
        }

        siteControlsBtn = iconBtn(R.drawable.ic_site_controls, context.getString(R.string.video_site_controls), muted) {
            showSiteControlsSheet()
        }

        starBtn = iconBtn(R.drawable.ic_star_outline, context.getString(R.string.video_toggle_favorite)) {
            val active = (web.url ?: urlInput.text.toString()).trim()
            if (active.isEmpty()) return@iconBtn
            currentUrl = active
            if (favorites.contains(active)) {
                favorites.remove(active)
                Toast.makeText(context, context.getString(R.string.video_removed_favorite), Toast.LENGTH_SHORT).show()
            } else {
                favorites.add(0, active)
                Toast.makeText(context, context.getString(R.string.saved_favorite), Toast.LENGTH_SHORT).show()
            }
            onFavoritesChanged(favorites.toList())
            rebuildChips()
            updateStarState()
        }

        val favListBtn = iconBtn(R.drawable.ic_bookmarks, context.getString(R.string.video_manage_favorites)) {
            showFavoritesDialog()
        }

        minBtn = TextView(context).apply {
            text = "—"
            textSize = 14f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(onSurface)
            contentDescription = context.getString(R.string.video_minimize)
            TooltipCompat.setTooltipText(this, context.getString(R.string.video_minimize))
            val sz = UiUtils.dp(context, 30)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginStart = UiUtils.dp(context, 2) }
            setOnClickListener {
                minimized = !minimized
                bodyCol.visibility = if (minimized) View.GONE else View.VISIBLE
                resizeBar.visibility = if (minimized) View.GONE else View.VISIBLE
                text = if (minimized) "▢" else "—"
                val lp = hostContainer.layoutParams
                if (minimized) {
                    if (hostContainer.height > 0) expandedHeightPx = hostContainer.height
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                } else {
                    val targetH = if (expandedHeightPx > 0) expandedHeightPx else UiUtils.dp(context, 340)
                    lp.height = targetH
                    val parent = hostContainer.parent as? View
                    if (parent != null && parent.height > 0) {
                        val maxTy = (parent.height - targetH).coerceAtLeast(0).toFloat()
                        hostContainer.translationY = hostContainer.translationY.coerceIn(0f, maxTy)
                    }
                }
                hostContainer.layoutParams = lp
            }
        }

        val closeBtn = iconBtn(R.drawable.ic_close, context.getString(R.string.video_close)) {
            webDestroyed = true
            activeSiteSheet?.dismiss()
            activeSiteSheet = null
            onClose()
            // Detach WebView from its parent BEFORE destroy() to avoid Chromium attached-destroy crash
            (web.parent as? ViewGroup)?.removeView(web)
            runCatching {
                web.onPause()
                web.stopLoading()
                web.loadUrl("about:blank")
                web.destroy()
            }
        }

        val headerBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(surfaceVariant)
            setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 4), UiUtils.dp(context, 4), UiUtils.dp(context, 4))
            addView(dragGrip)
            addView(titleView)
            addView(backBtn)
            addView(siteControlsBtn)
            addView(starBtn)
            addView(favListBtn)
            addView(minBtn)
            addView(closeBtn)
        }

        // Dragging on the header bar moves the floating panel anywhere inside its parent workArea
        UiUtils.attachDragToMove(headerBar, hostContainer)

        // ---- URL Bar ----
        val goBtn = TextView(context).apply {
            text = context.getString(R.string.go)
            textSize = 12f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(UiUtils.dp(context, 12), UiUtils.dp(context, 6), UiUtils.dp(context, 12), UiUtils.dp(context, 6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 10f)
                setColor(primary)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = UiUtils.dp(context, 6) }
            setOnClickListener { loadAddress(urlInput.text.toString()) }
        }
        urlInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                loadAddress(urlInput.text.toString())
                true
            } else false
        }

        val urlBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 5), UiUtils.dp(context, 8), UiUtils.dp(context, 3))
            addView(urlInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(goBtn)
        }

        val chipsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipsRow)
        }

        bodyCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(urlBar)
            addView(chipsScroll)
            addView(web, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }

        // ---- Bottom Resize Bar (Bottom-Left Corner, Bottom Edge, Bottom-Right Corner) ----
        val minW = UiUtils.dp(context, 260)
        val minH = UiUtils.dp(context, 200)

        fun attachResizeTouch(target: View, modeX: Int, modeY: Int) {
            // modeX: -1 = left edge, 0 = none, +1 = right edge; modeY: +1 = bottom edge
            var downRawX = 0f
            var downRawY = 0f
            var startW = 0
            var startH = 0
            var startTx = 0f
            target.setOnTouchListener { v, ev ->
                val parent = hostContainer.parent as? View ?: return@setOnTouchListener false
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        downRawX = ev.rawX
                        downRawY = ev.rawY
                        startW = hostContainer.width.coerceAtLeast(minW)
                        startH = hostContainer.height.coerceAtLeast(minH)
                        startTx = hostContainer.translationX
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = ev.rawX - downRawX
                        val dy = ev.rawY - downRawY
                        val lp = hostContainer.layoutParams
                        val maxParentW = parent.width.coerceAtLeast(minW)
                        val maxParentH = parent.height.coerceAtLeast(minH)

                        if (modeX > 0) {
                            val maxW = (maxParentW - hostContainer.translationX.toInt()).coerceAtLeast(minW)
                            lp.width = (startW + dx.toInt()).coerceIn(minW, maxW)
                        } else if (modeX < 0) {
                            val rightEdge = startTx + startW
                            val newTx = (startTx + dx).coerceIn(0f, (rightEdge - minW).coerceAtLeast(0f))
                            hostContainer.translationX = newTx
                            lp.width = (rightEdge - newTx).toInt().coerceIn(minW, maxParentW)
                        }
                        if (modeY > 0) {
                            val maxH = (maxParentH - hostContainer.translationY.toInt()).coerceAtLeast(minH)
                            lp.height = (startH + dy.toInt()).coerceIn(minH, maxH)
                            expandedHeightPx = lp.height
                        }
                        hostContainer.layoutParams = lp
                        true
                    }
                    else -> false
                }
            }
        }

        val leftCornerGrip = CornerResizeGripView(context, isRight = false, color = muted).apply {
            layoutParams = FrameLayout.LayoutParams(UiUtils.dp(context, 36), UiUtils.dp(context, 22), Gravity.START or Gravity.CENTER_VERTICAL)
        }
        val rightCornerGrip = CornerResizeGripView(context, isRight = true, color = muted).apply {
            layoutParams = FrameLayout.LayoutParams(UiUtils.dp(context, 36), UiUtils.dp(context, 22), Gravity.END or Gravity.CENTER_VERTICAL)
        }
        val bottomPill = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 2f)
                setColor(Color.argb(120, Color.red(muted), Color.green(muted), Color.blue(muted)))
            }
            layoutParams = FrameLayout.LayoutParams(UiUtils.dp(context, 42), UiUtils.dp(context, 4), Gravity.CENTER)
        }

        resizeBar = FrameLayout(context).apply {
            setBackgroundColor(surfaceVariant)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(context, 22))
            addView(bottomPill)
            addView(leftCornerGrip)
            addView(rightCornerGrip)
        }
        attachResizeTouch(resizeBar, modeX = 0, modeY = 1)
        attachResizeTouch(leftCornerGrip, modeX = -1, modeY = 1)
        attachResizeTouch(rightCornerGrip, modeX = 1, modeY = 1)

        rebuildChips()
        updateStarState()
        updateBackState()
        updateSiteControlsState()

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            tag = web // allows host activity to destroy WebView cleanly on teardown
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            addView(headerBar)
            addView(bodyCol)
            addView(resizeBar)
        }
    }

    /** Pauses any active WebView inside [hostContainer] (call from Activity.onPause). */
    fun pauseInside(hostContainer: FrameLayout) {
        for (i in 0 until hostContainer.childCount) {
            (hostContainer.getChildAt(i).tag as? WebView)?.let { w ->
                runCatching { w.onPause() }
            }
        }
    }

    /** Resumes any active WebView inside [hostContainer] (call from Activity.onResume). */
    fun resumeInside(hostContainer: FrameLayout) {
        for (i in 0 until hostContainer.childCount) {
            (hostContainer.getChildAt(i).tag as? WebView)?.let { w ->
                runCatching { w.onResume() }
            }
        }
    }

    /** Cleanly destroys any active WebView inside [hostContainer] (e.g. on Activity destroy). */
    fun destroyInside(hostContainer: FrameLayout) {
        val webs = ArrayList<WebView>()
        for (i in 0 until hostContainer.childCount) {
            (hostContainer.getChildAt(i).tag as? WebView)?.let { webs.add(it) }
        }
        // Detach WebViews from window hierarchy BEFORE destroy()
        hostContainer.removeAllViews()
        webs.forEach { w ->
            (w.parent as? ViewGroup)?.removeView(w)
            runCatching {
                w.onPause()
                w.stopLoading()
                w.loadUrl("about:blank")
                w.destroy()
            }
        }
    }

    private fun shortLabelForUrl(url: String): String {
        val uri = runCatching { Uri.parse(url) }.getOrNull()
        val host = uri?.host?.removePrefix("www.")?.removePrefix("m.") ?: return url.take(22)
        val path = uri.path?.trim('/')?.takeIf { it.isNotEmpty() }
        val combined = if (path != null) "$host/${path.take(14)}" else host
        return if (combined.length > 26) combined.take(25) + "…" else combined
    }

    private class CornerResizeGripView(
        context: Context,
        private val isRight: Boolean,
        color: Int
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = Color.argb(165, Color.red(color), Color.green(color), Color.blue(color))
            strokeWidth = UiUtils.dpF(context, 1.8f)
            strokeCap = Paint.Cap.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val pad = UiUtils.dpF(context, 6f)
            val step = UiUtils.dpF(context, 4.5f)
            val b = height - pad
            if (isRight) {
                val r = width - pad
                canvas.drawLine(r - step * 2.4f, b, r, b - step * 2.4f, paint)
                canvas.drawLine(r - step * 1.2f, b, r, b - step * 1.2f, paint)
            } else {
                val l = pad
                canvas.drawLine(l + step * 2.4f, b, l, b - step * 2.4f, paint)
                canvas.drawLine(l + step * 1.2f, b, l, b - step * 1.2f, paint)
            }
        }
    }
}
