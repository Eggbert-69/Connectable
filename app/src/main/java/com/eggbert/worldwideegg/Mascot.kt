package com.eggbert.worldwideegg

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.abs
import kotlin.math.sin

/**
 * Connectable's mascot: the black ethernet-plug guy with the rainbow wires, peace sign and sneakers.
 * "wave" rocks gently side to side; "walk" hops along while a page loads.
 */
class Mascot(c: Context, private val mood: String = "wave") : View(c) {
    private var t = 0f
    private val anim = ValueAnimator.ofFloat(0f, 1000f).apply {
        duration = 1_000_000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    init { contentDescription = "Connectable's cable buddy" }

    // Only tick while actually on screen. A hidden buddy (e.g. the page-load walker between loads) used to keep
    // the app redrawing every frame, which steals frame time from scrolling and other animations.
    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && isAttachedToWindow) { if (!anim.isStarted) anim.start() else anim.resume() } else anim.pause()
    }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(cv: Canvas) {
        val bmp = art(context)
        val w = width.toFloat(); val h = height.toFloat()
        val scale = minOf(w / bmp.width, h / bmp.height) * 0.94f
        val bw = bmp.width * scale; val bh = bmp.height * scale
        val left = (w - bw) / 2f; val top = (h - bh) / 2f
        val secs = t
        val (lift, tilt) = if (mood == "walk") {
            abs(sin(secs * 7f)) * bh * 0.06f to sin(secs * 7f) * 5f
        } else {
            (sin(secs * 2.4f) + 1f) * bh * 0.015f to sin(secs * 1.6f) * 3.5f
        }
        cv.save()
        cv.rotate(tilt, w / 2f, top + bh)          // rock from his feet
        cv.translate(0f, -lift)
        cv.drawBitmap(bmp, null, RectF(left, top, left + bw, top + bh), paint)
        cv.restore()
    }

    companion object {
        @Volatile private var cached: Bitmap? = null
        private fun art(c: Context): Bitmap = cached ?: BitmapFactory.decodeResource(c.resources, R.drawable.mascot).also { cached = it }
    }
}
