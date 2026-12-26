package com.zerokun265.znotes

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.card.MaterialCardView
import com.google.android.material.R as MaterialR
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.ColorHex
import com.zerokun265.znotes.core.CoverStyle
import com.zerokun265.znotes.core.Folder
import com.zerokun265.znotes.core.LibraryViewStyle
import com.zerokun265.znotes.core.Note
import com.zerokun265.znotes.core.NoteKind
import com.zerokun265.znotes.core.Tag
import com.zerokun265.znotes.core.TemplateSpec

/**
 * Material 3 card tile for the home library: supports both Grid card and List row
 * layouts, batch-selection visual states, drag handles for custom sorting, and
 * async first-page thumbnails.
 */
class HomeItemView(context: Context, private val settings: AppSettings = AppSettings()) : MaterialCardView(context) {

    var onCardClick: (() -> Unit)? = null
    var onCardLongClick: ((View) -> Unit)? = null
    var onMoreClick: ((View) -> Unit)? = null
    var onStartDrag: (() -> Unit)? = null
    var onStartBatchMoveDrag: ((View) -> Unit)? = null

    private var lastIsSelected: Boolean = false
    private var lastInSelectionMode: Boolean = false

    private val rootContainer = LinearLayout(context)
    private val previewBox = FrameLayout(context)
    private val paperPreview = PaperPreviewView(context).apply { showSampleDoodle = true }
    private val previewImage = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE }
    private val folderIconWrap = FrameLayout(context)
    private val folderIcon = ImageView(context).apply {
        setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_folder))
    }
    private val badge = TextView(context)
    private val coverSpine = View(context)
    private val tagRow = TagWrapLayout(context, UiUtils.dp(context, 4), UiUtils.dp(context, 4))
    private val checkBadge = TextView(context)
    private val footer = LinearLayout(context)
    private val titleView = TextView(context)
    private val subtitleView = TextView(context)
    private val dragHandle = ImageView(context)
    private val moreBtn = ImageButton(context)

    private var currentStyle: LibraryViewStyle? = null

    init {
        radius = UiUtils.dpF(context, 14f)
        cardElevation = UiUtils.dpF(context, 1f)
        isClickable = true
        isFocusable = true
        layoutParams = MarginLayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)

        previewBox.addView(paperPreview, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        previewBox.addView(previewImage, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        folderIconWrap.addView(folderIcon)
        previewBox.addView(folderIconWrap, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        previewBox.addView(coverSpine, FrameLayout.LayoutParams(UiUtils.dp(context, 7), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.START))

        badge.apply {
            textSize = 10f
            setPadding(UiUtils.dp(context, 7), UiUtils.dp(context, 2), UiUtils.dp(context, 7), UiUtils.dp(context, 2))
        }
        previewBox.addView(badge, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
            setMargins(UiUtils.dp(context, 6), 0, 0, UiUtils.dp(context, 6))
        })

        checkBadge.apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            visibility = View.GONE
        }
        previewBox.addView(checkBadge, FrameLayout.LayoutParams(UiUtils.dp(context, 22), UiUtils.dp(context, 22), Gravity.TOP or Gravity.END).apply {
            setMargins(0, UiUtils.dp(context, 6), UiUtils.dp(context, 6), 0)
        })

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleView.apply {
            textSize = 14f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(UiUtils.themeColor(this@HomeItemView, MaterialR.attr.colorOnSurface, Color.BLACK))
        }
        subtitleView.apply {
            textSize = 11f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(UiUtils.themeColor(this@HomeItemView, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
        }
        textCol.addView(titleView)
        textCol.addView(subtitleView)
        textCol.addView(tagRow)

        dragHandle.apply {
            setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_drag))
            visibility = View.GONE
            setPadding(UiUtils.dp(context, 4), UiUtils.dp(context, 4), UiUtils.dp(context, 4), UiUtils.dp(context, 4))
            @SuppressLint("ClickableViewAccessibility")
            setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                    if (lastInSelectionMode) {
                        onStartBatchMoveDrag?.invoke(this@HomeItemView)
                        return@setOnTouchListener true
                    } else {
                        onStartDrag?.invoke()
                    }
                }
                false
            }
        }
        moreBtn.apply {
            setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_more_vert))
            imageTintList = ColorStateList.valueOf(UiUtils.themeColor(this@HomeItemView, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY))
            background = null
            contentDescription = context.getString(R.string.options)
            setPadding(UiUtils.dp(context, 4), UiUtils.dp(context, 4), 0, UiUtils.dp(context, 4))
            setOnClickListener { onMoreClick?.invoke(it) }
        }

        footer.orientation = LinearLayout.HORIZONTAL
        footer.gravity = Gravity.CENTER_VERTICAL
        footer.addView(textCol)
        footer.addView(dragHandle, LinearLayout.LayoutParams(UiUtils.dp(context, 28), UiUtils.dp(context, 28)))
        footer.addView(moreBtn, LinearLayout.LayoutParams(UiUtils.dp(context, 30), UiUtils.dp(context, 32)))

        rootContainer.addView(previewBox)
        rootContainer.addView(footer)
        addView(rootContainer)

        applyLayoutStyle(LibraryViewStyle.GRID)
        setOnClickListener { onCardClick?.invoke() }
        setOnLongClickListener { onCardLongClick?.invoke(this); true }
    }

    fun applyLayoutStyle(style: LibraryViewStyle) {
        if (currentStyle == style && rootContainer.childCount > 0) return
        currentStyle = style
        val pad = UiUtils.dp(context, if (style == LibraryViewStyle.GRID) 10 else 8)
        rootContainer.setPadding(pad, pad, pad, pad)
        if (style == LibraryViewStyle.GRID) {
            rootContainer.orientation = LinearLayout.VERTICAL
            rootContainer.gravity = Gravity.NO_GRAVITY
            previewBox.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(context, 112))
            folderIcon.layoutParams = FrameLayout.LayoutParams(UiUtils.dp(context, 54), UiUtils.dp(context, 54), Gravity.CENTER)
            footer.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = UiUtils.dp(context, 8)
            }
            badge.visibility = View.VISIBLE
        } else {
            rootContainer.orientation = LinearLayout.HORIZONTAL
            rootContainer.gravity = Gravity.CENTER_VERTICAL
            previewBox.layoutParams = LinearLayout.LayoutParams(UiUtils.dp(context, 52), UiUtils.dp(context, 56)).apply {
                marginEnd = UiUtils.dp(context, 12)
            }
            folderIcon.layoutParams = FrameLayout.LayoutParams(UiUtils.dp(context, 30), UiUtils.dp(context, 30), Gravity.CENTER)
            footer.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            badge.visibility = View.GONE
        }
    }

    fun applyState(selectionMode: Boolean, isSelected: Boolean, showDrag: Boolean, showBatchDrag: Boolean = false) {
        lastInSelectionMode = selectionMode
        lastIsSelected = isSelected
        val showHandle = if (selectionMode) (isSelected && showBatchDrag) else showDrag
        dragHandle.visibility = if (showHandle) View.VISIBLE else View.GONE
        dragHandle.imageTintList = ColorStateList.valueOf(
            if (selectionMode && isSelected) UiUtils.colorPrimary(context)
            else UiUtils.themeColor(this, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
        )
        moreBtn.visibility = if (selectionMode) View.GONE else View.VISIBLE

        applyCardHighlight(isHighlighted = isSelected, thickBorder = false)
        scaleX = 1f
        scaleY = 1f

        checkBadge.visibility = if (selectionMode) View.VISIBLE else View.GONE
        checkBadge.text = if (isSelected) "✓" else ""
        checkBadge.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (isSelected) UiUtils.colorPrimary(context) else Color.argb(110, 0, 0, 0))
            setStroke(UiUtils.dp(context, 1), Color.WHITE)
        }
    }

    /** Highlights a folder card while dragged items hover over it. */
    fun setDropTargetHighlight(active: Boolean) {
        if (active) {
            applyCardHighlight(isHighlighted = true, thickBorder = true)
            animate().scaleX(1.04f).scaleY(1.04f).setDuration(110L).start()
        } else {
            applyCardHighlight(isHighlighted = lastIsSelected, thickBorder = false)
            animate().scaleX(1f).scaleY(1f).setDuration(110L).start()
        }
    }

    private fun applyCardHighlight(isHighlighted: Boolean, thickBorder: Boolean) {
        val primary = UiUtils.colorPrimary(context)
        strokeWidth = UiUtils.dp(context, when {
            thickBorder -> 3
            isHighlighted -> 2
            else -> 1
        })
        setStrokeColor(if (isHighlighted) primary else UiUtils.themeColor(this, MaterialR.attr.colorOutlineVariant, Color.LTGRAY))
        setCardBackgroundColor(
            if (isHighlighted) UiUtils.themeColor(this, MaterialR.attr.colorPrimaryContainer, Color.LTGRAY)
            else ThemeHelper.cardColor(context, settings)
        )
    }

    fun bindFolder(folder: Folder, itemCount: Int) {
        val tint = runCatching { ColorHex.parse(folder.color) }.getOrDefault(Color.parseColor("#FF3B82F6"))
        tagRow.visibility = View.GONE
        coverSpine.visibility = View.GONE
        paperPreview.visibility = View.GONE
        previewImage.visibility = View.GONE
        previewImage.tag = null
        folderIconWrap.visibility = View.VISIBLE
        folderIconWrap.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = UiUtils.dpF(context, 12f)
            setColor(Color.argb(30, Color.red(tint), Color.green(tint), Color.blue(tint)))
        }
        folderIcon.imageTintList = ColorStateList.valueOf(tint)

        if (currentStyle == LibraryViewStyle.GRID) {
            badge.visibility = View.VISIBLE
            badge.text = if (itemCount == 1) context.getString(R.string.folder_item_count_one) else context.getString(R.string.folder_item_count_many, itemCount)
            styleBadge(tint, Color.WHITE)
        }
        titleView.text = folder.name
        val delAt = folder.deletedAt
        subtitleView.text = when {
            delAt != null -> context.getString(R.string.deleted_relative, DateUtils.getRelativeTimeSpanString(delAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS))
            currentStyle == LibraryViewStyle.LIST -> if (itemCount == 1) context.getString(R.string.folder_list_sub_one) else context.getString(R.string.folder_list_sub_many, itemCount)
            else -> context.getString(R.string.folder_label)
        }
    }

    fun bindNote(note: Note, store: LibraryStore, tagsById: Map<String, Tag>) {
        folderIconWrap.visibility = View.GONE
        paperPreview.visibility = View.VISIBLE
        if (note.cover != CoverStyle.NONE) {
            coverSpine.visibility = View.VISIBLE
            coverSpine.setBackgroundColor(runCatching { ColorHex.parse(note.cover.accentHex) }.getOrDefault(Color.DKGRAY))
        } else {
            coverSpine.visibility = View.GONE
        }
        val patColor = runCatching { ColorHex.parse(note.patternColor) }.getOrDefault(TemplateSpec.DEFAULT_PATTERN_COLOR)
        val papColor = runCatching { ColorHex.parse(note.paperColor) }.getOrDefault(TemplateSpec.DEFAULT_PAPER_COLOR)
        paperPreview.spec = TemplateSpec(note.template, note.patternSpacing, patColor, papColor)

        previewImage.tag = note.id
        val cached = ThumbnailCache.getCached(context, note.id)
        if (cached != null && !cached.isRecycled) {
            previewImage.setImageBitmap(cached)
            previewImage.visibility = View.VISIBLE
            coverSpine.visibility = View.GONE
        } else {
            previewImage.setImageDrawable(null)
            previewImage.visibility = View.GONE
            Thread {
                val bmp = ThumbnailCache.loadOrGenerate(context, store, note.id)
                if (bmp != null) {
                    post {
                        if (previewImage.tag == note.id && !bmp.isRecycled) {
                            previewImage.setImageBitmap(bmp)
                            previewImage.visibility = View.VISIBLE
                            coverSpine.visibility = View.GONE
                        }
                    }
                }
            }.start()
        }

        if (currentStyle == LibraryViewStyle.GRID) {
            badge.visibility = View.VISIBLE
            if (note.kind == NoteKind.WHITEBOARD) {
                badge.text = "∞ ${context.getString(R.string.kind_whiteboard)}"
                styleBadge(
                    UiUtils.themeColor(this, MaterialR.attr.colorPrimaryContainer, Color.DKGRAY),
                    UiUtils.themeColor(this, MaterialR.attr.colorOnPrimaryContainer, Color.WHITE)
                )
            } else {
                badge.text = if (note.pageCount == 1) context.getString(R.string.page_count_one) else context.getString(R.string.page_count_many, note.pageCount)
                styleBadge(Color.argb(180, 30, 41, 59), Color.WHITE)
            }
        }
        val prefix = buildString {
            if (note.favorite) append("★ ")
            if (note.locked) append("🔒 ")
        }
        titleView.text = prefix + note.title
        val tplName = LocalizedLabels.template(context, note.template)
        val delAt = note.deletedAt
        val whenText = if (delAt != null) {
            context.getString(R.string.deleted_relative, DateUtils.getRelativeTimeSpanString(delAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS))
        } else if (note.modified > 0L) {
            DateUtils.getRelativeTimeSpanString(note.modified, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
        } else context.getString(R.string.badge_new)
        subtitleView.text = if (delAt != null) {
            whenText
        } else if (currentStyle == LibraryViewStyle.LIST) {
            val pages = if (note.kind == NoteKind.WHITEBOARD) "∞" else "${note.pageCount}p"
            "$tplName · $pages · $whenText"
        } else "$tplName · $whenText"

        renderTags(note.tagIds.mapNotNull { tagsById[it] })
    }

    private fun renderTags(tags: List<Tag>) {
        tagRow.removeAllViews()
        if (tags.isEmpty()) {
            tagRow.visibility = View.GONE
            return
        }
        tagRow.visibility = View.VISIBLE
        tags.forEach { tag ->
            val c = runCatching { ColorHex.parse(tag.color) }.getOrDefault(Color.BLUE)
            val (fill, border, txt) = UiUtils.contrastingTagColors(context, c)
            tagRow.addView(TextView(context).apply {
                text = tag.name
                textSize = 9.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(txt)
                setPadding(UiUtils.dp(context, 6), UiUtils.dp(context, 2), UiUtils.dp(context, 6), UiUtils.dp(context, 2))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = UiUtils.dpF(context, 8f)
                    setColor(fill)
                    setStroke(UiUtils.dp(context, 1), border)
                }
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            })
        }
    }

    private fun styleBadge(bgColor: Int, textColor: Int) {
        badge.setTextColor(textColor)
        badge.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = UiUtils.dpF(context, 8f)
            setColor(bgColor)
        }
    }

    /** Lightweight wrapping flow layout so many tags carry over cleanly onto multiple lines. */
    private class TagWrapLayout(
        context: Context,
        private val hGap: Int,
        private val vGap: Int
    ) : ViewGroup(context) {
        init {
            setPadding(0, UiUtils.dp(context, 4), 0, 0)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val maxW = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                Int.MAX_VALUE
            } else {
                MeasureSpec.getSize(widthMeasureSpec)
            }
            val availW = (maxW - paddingLeft - paddingRight).coerceAtLeast(0)
            var lineW = 0
            var lineH = 0
            var totalH = paddingTop + paddingBottom
            var maxLineW = 0

            val childWSpec = MeasureSpec.makeMeasureSpec(availW, MeasureSpec.AT_MOST)
            val childHSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)

            for (i in 0 until childCount) {
                val child = getChildAt(i)
                if (child.visibility == View.GONE) continue
                child.measure(childWSpec, childHSpec)
                val cw = child.measuredWidth
                val ch = child.measuredHeight
                if (lineW > 0 && lineW + hGap + cw > availW) {
                    totalH += lineH + vGap
                    maxLineW = maxOf(maxLineW, lineW)
                    lineW = cw
                    lineH = ch
                } else {
                    lineW = if (lineW == 0) cw else lineW + hGap + cw
                    lineH = maxOf(lineH, ch)
                }
            }
            if (lineH > 0) {
                totalH += lineH
                maxLineW = maxOf(maxLineW, lineW)
            }
            val finalW = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) {
                maxW
            } else {
                (maxLineW + paddingLeft + paddingRight).coerceAtMost(maxW)
            }
            setMeasuredDimension(finalW, resolveSize(totalH, heightMeasureSpec))
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val availW = (r - l - paddingLeft - paddingRight).coerceAtLeast(0)
            var x = paddingLeft
            var y = paddingTop
            var lineH = 0
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                if (child.visibility == View.GONE) continue
                val cw = child.measuredWidth
                val ch = child.measuredHeight
                if (x > paddingLeft && (x - paddingLeft) + cw > availW) {
                    x = paddingLeft
                    y += lineH + vGap
                    lineH = 0
                }
                child.layout(x, y, x + cw, y + ch)
                x += cw + hGap
                lineH = maxOf(lineH, ch)
            }
        }
    }
}
