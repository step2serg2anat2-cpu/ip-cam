package com.example.ipcamtv.render

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * Закрашивает чёрным всё вне видимой области изображения, чтобы вторая половина
 * кадра не просвечивала в чёрных полосах при вписывании.
 */
class ViewportMaskDrawable : Drawable() {
    private val paint = Paint().apply { color = Color.BLACK }
    private var hole: RectF? = null

    fun setHole(left: Float, top: Float, right: Float, bottom: Float) {
        hole = RectF(left, top, right, bottom)
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val h = hole ?: return
        val b = bounds
        val l = b.left.toFloat()
        val t = b.top.toFloat()
        val r = b.right.toFloat()
        val bt = b.bottom.toFloat()
        canvas.drawRect(l, t, r, h.top, paint)
        canvas.drawRect(l, h.bottom, r, bt, paint)
        canvas.drawRect(l, h.top, h.left, h.bottom, paint)
        canvas.drawRect(h.right, h.top, r, h.bottom, paint)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
