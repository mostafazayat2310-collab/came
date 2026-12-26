package com.studiocam.pro.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint

/**
 * Renders crisp RTL Arabic captions onto a transparent Bitmap for OpenGL texture upload
 * so live subtitles can be burned directly into recorded videos.
 */
object CaptionOverlayRenderer {

    fun render(text: String, width: Int = 1080, height: Int = 1920): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        if (text.isBlank()) return bmp

        val canvas = Canvas(bmp)
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = width * 0.048f
            isFakeBoldText = true
            setShadowLayer(6f, 0f, 3f, Color.BLACK)
        }

        val maxTextWidth = (width * 0.84f).toInt()
        val layout = StaticLayout.Builder
            .obtain(text.trim(), 0, text.trim().length, textPaint, maxTextWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(6f, 1.0f)
            .setMaxLines(3)
            .build()

        val padH = width * 0.045f
        val padV = height * 0.015f
        val boxWidth = maxTextWidth + padH * 2f
        val boxHeight = layout.height + padV * 2f

        val left = (width - boxWidth) / 2f
        val bottom = height * 0.86f
        val top = bottom - boxHeight

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(175, 10, 12, 16)
        }
        canvas.drawRoundRect(RectF(left, top, left + boxWidth, bottom), 28f, 28f, bgPaint)

        canvas.save()
        canvas.translate((width - maxTextWidth) / 2f, top + padV)
        layout.draw(canvas)
        canvas.restore()

        return bmp
    }
}
