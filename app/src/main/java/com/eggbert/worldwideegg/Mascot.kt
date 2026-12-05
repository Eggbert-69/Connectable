package com.eggbert.worldwideegg

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.sin

/**
 * Connectable's mascot: the end of an ethernet cable with stubby arms, legs and a face.
 * Cute, but kind of ugly on purpose. Bobs, waves and blinks while it's on screen.
 */
class Mascot(c: Context, private val mood: String = "wave") : View(c) {
    private var t = 0f
    private val anim = ValueAnimator.ofFloat(0f, 1000f).apply {
        duration = 1_000_000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    init { contentDescription = "Connectable's cable buddy" }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val u = minOf(w / 100f, h / 120f)          // drawing units: 100 × 120
        cv.save()
        cv.translate((w - 100 * u) / 2f, (h - 120 * u) / 2f)
        cv.scale(u, u)
        val secs = t   // seconds since it appeared
        val bob = sin(secs * 3.2f) * 2.2f
        val outline = Color.parseColor("#2A1E1A")
        line.color = outline

        // the cable trailing off behind, a lazy wiggle
        line.strokeWidth = 7f; line.color = Color.parseColor("#3F6FB0")
        val cable = Path().apply {
            moveTo(50f, 86f + bob); cubicTo(50f, 104f, 78f + sin(secs * 2f) * 4f, 98f, 96f, 116f)
        }
        cv.drawPath(cable, line)
        line.color = outline

        // legs: stubby, a little bowed
        line.strokeWidth = 4.5f
        val step = if (mood == "walk") sin(secs * 9f) * 5f else 0f
        cv.drawLine(40f, 84f + bob, 37f - step, 104f, line)
        cv.drawLine(60f, 84f + bob, 63f + step, 104f, line)
        fill.color = Color.parseColor("#C0504A")              // mismatched shoes
        cv.drawOval(RectF(28f - step, 100f, 41f - step, 108f), fill)
        fill.color = Color.parseColor("#E0A040")
        cv.drawOval(RectF(60f + step, 100f, 74f + step, 108f), fill)

        cv.translate(0f, bob)

        // the plug body: clear-blue plastic, slightly lopsided
        body.color = Color.parseColor("#A8D4F0")
        val plug = Path().apply {
            moveTo(24f, 30f); lineTo(77f, 28f); lineTo(73f, 84f); quadTo(50f, 90f, 28f, 85f); close()
        }
        cv.drawPath(plug, body)
        line.strokeWidth = 3.5f; cv.drawPath(plug, line)
        // the clip on top, bent a little
        val clip = Path().apply { moveTo(40f, 30f); lineTo(42f, 18f); lineTo(60f, 16f); lineTo(61f, 29f) }
        body.color = Color.parseColor("#8CC2E6"); cv.drawPath(clip, body); cv.drawPath(clip, line)
        // gold contacts
        line.strokeWidth = 2.2f; line.color = Color.parseColor("#D9A93A")
        for (i in 0 until 6) { val x = 33f + i * 7f; cv.drawLine(x, 32f, x, 40f, line) }
        line.color = outline

        // arms: one waves, one hangs
        line.strokeWidth = 4f
        val wave = if (mood == "wave") sin(secs * 6f) * 14f else 0f
        cv.drawLine(76f, 56f, 92f, 42f + wave, line)
        cv.drawLine(26f, 58f, 12f, 72f, line)
        fill.color = Color.parseColor("#F2E3D0")
        cv.drawCircle(93f, 40f + wave, 4.5f, fill); cv.drawCircle(11f, 73f, 4.5f, fill)

        // face: googly eyes (one bigger), lopsided grin with one tooth
        val blink = (secs % 4f) > 3.85f
        fill.color = Color.WHITE
        if (!blink) {
            cv.drawCircle(40f, 54f, 8f, fill); cv.drawCircle(61f, 55f, 6f, fill)
            line.strokeWidth = 2f; cv.drawCircle(40f, 54f, 8f, line); cv.drawCircle(61f, 55f, 6f, line)
            fill.color = outline
            val look = sin(secs * 1.3f) * 1.5f
            cv.drawCircle(42f + look, 56f, 3.4f, fill); cv.drawCircle(62f + look, 56.5f, 2.6f, fill)
        } else {
            line.strokeWidth = 2.5f
            cv.drawLine(33f, 55f, 47f, 55f, line); cv.drawLine(56f, 56f, 66f, 56f, line)
        }
        line.strokeWidth = 2.8f
        val grin = Path().apply { moveTo(38f, 68f); quadTo(50f, 79f, 63f, 67f) }
        cv.drawPath(grin, line)
        fill.color = Color.WHITE
        cv.drawRect(47f, 71.5f, 52f, 76f, fill)
        line.strokeWidth = 1.4f; cv.drawRect(47f, 71.5f, 52f, 76f, line)
        // blush
        fill.color = Color.parseColor("#55E07080")
        cv.drawCircle(31f, 66f, 4f, fill); cv.drawCircle(69f, 66f, 3.5f, fill)
        cv.restore()
    }
}
