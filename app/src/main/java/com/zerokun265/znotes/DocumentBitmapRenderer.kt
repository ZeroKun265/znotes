package com.zerokun265.znotes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.zerokun265.znotes.core.ExtractedPage
import java.io.ByteArrayOutputStream

/**
 * Renders extracted PPTX slides and DOCX/EPUB pages onto crisp page-sized PNG bitmaps
 * so users can handwrite, highlight, and annotate directly over imported documents.
 */
object DocumentBitmapRenderer {

    fun renderSlidePng(page: ExtractedPage, slideIndex: Int, totalSlides: Int): ByteArray {
        val w = 1600
        val h = 900
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)

        // Subtle accent header bar
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF1E3A8A") }
        c.drawRect(0f, 0f, w.toFloat(), 14f, accentPaint)

        var y = 64f
        val margin = 80f
        val contentW = (w - margin * 2).toInt()

        val title = page.title
        if (!title.isNullOrBlank()) {
            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FF0F172A")
                textSize = 46f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val layout = StaticLayout.Builder.obtain(title, 0, title.length, tp, contentW).build()
            c.save()
            c.translate(margin, y)
            layout.draw(c)
            c.restore()
            y += layout.height + 28f

            val divPaint = Paint().apply { color = Color.parseColor("#FFE2E8F0"); strokeWidth = 3f }
            c.drawLine(margin, y, w - margin, y, divPaint)
            y += 32f
        }

        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF1E293B")
            textSize = 30f
        }
        for (block in page.blocks) {
            if (y > h - 80f) break
            bodyPaint.typeface = Typeface.create(Typeface.DEFAULT, if (block.isHeading) Typeface.BOLD else Typeface.NORMAL)
            val text = if (block.isHeading) block.text else "• ${block.text}"
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, bodyPaint, contentW)
                .setLineSpacing(6f, 1.15f)
                .build()
            c.save()
            c.translate(margin, y)
            layout.draw(c)
            c.restore()
            y += layout.height + 16f
        }

        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF94A3B8")
            textSize = 22f
            textAlign = Paint.Align.RIGHT
        }
        c.drawText("$slideIndex / $totalSlides", w - margin, h - 32f, footerPaint)
        return toPng(bmp)
    }

    fun renderDocumentPagePng(page: ExtractedPage, pageIndex: Int, totalPages: Int, serif: Boolean = false): ByteArray {
        val w = 1100
        val h = 1555
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)

        val margin = 88f
        val contentW = (w - margin * 2).toInt()
        var y = 90f
        val family = if (serif) Typeface.SERIF else Typeface.SANS_SERIF

        val title = page.title
        if (!title.isNullOrBlank()) {
            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FF0F172A")
                textSize = 36f
                typeface = Typeface.create(family, Typeface.BOLD)
            }
            val layout = StaticLayout.Builder.obtain(title, 0, title.length, tp, contentW).build()
            c.save()
            c.translate(margin, y)
            layout.draw(c)
            c.restore()
            y += layout.height + 28f
        }

        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        for (block in page.blocks) {
            if (y > h - 90f) break
            bodyPaint.color = Color.parseColor(if (block.isHeading) "#FF0F172A" else "#FF1F2937")
            bodyPaint.textSize = if (block.isHeading) 30f else 25f
            bodyPaint.typeface = Typeface.create(family, if (block.isHeading) Typeface.BOLD else Typeface.NORMAL)

            val layout = StaticLayout.Builder.obtain(block.text, 0, block.text.length, bodyPaint, contentW)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(6f, 1.25f)
                .build()
            c.save()
            c.translate(margin, y)
            layout.draw(c)
            c.restore()
            y += layout.height + if (block.isHeading) 18f else 14f
        }

        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF94A3B8")
            textSize = 20f
            textAlign = Paint.Align.CENTER
        }
        c.drawText("$pageIndex / $totalPages", w * 0.5f, h - 38f, footerPaint)
        return toPng(bmp)
    }

    fun toPng(bmp: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 92, out)
        bmp.recycle()
        return out.toByteArray()
    }
}
