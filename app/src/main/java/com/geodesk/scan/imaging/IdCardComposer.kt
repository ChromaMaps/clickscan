package com.geodesk.scan.imaging

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF

/** Places the front and back of an ID card at true size on one A4 page (300 dpi). */
object IdCardComposer {
    private const val PAGE_W = 2480 // 210 mm @ 300 dpi
    private const val PAGE_H = 3508 // 297 mm
    private const val CARD_W = 1011f // 85.6 mm (ISO/IEC 7810 ID-1)

    /** Does not recycle the inputs. */
    fun compose(front: Bitmap, back: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(PAGE_W, PAGE_H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        draw(canvas, front, PAGE_H * 0.28f, paint)
        draw(canvas, back, PAGE_H * 0.62f, paint)
        return out
    }

    private fun draw(canvas: Canvas, card: Bitmap, centerY: Float, paint: Paint) {
        // Cards are landscape; turn portrait photos sideways.
        val landscape = if (card.height > card.width) BitmapIO.rotate(card, 90) else card
        val h = CARD_W * landscape.height / landscape.width
        val left = (PAGE_W - CARD_W) / 2f
        canvas.drawBitmap(landscape, null, RectF(left, centerY - h / 2, left + CARD_W, centerY + h / 2), paint)
        if (landscape !== card) landscape.recycle()
    }
}
