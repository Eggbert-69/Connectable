package com.eggbert.worldwideegg

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import kotlin.math.min

private fun withA(a: Float, c: Int) = ((a.coerceIn(0f, 1f) * 255).toInt() shl 24) or (c and 0xFFFFFF)

/**
 * A big theme card for the Look sheet: a tiny home screen (clock, "Jump back in", glass tiles and the bar)
 * in that theme's colours, drawn as one view so a row of 80+ cards stays light.
 */
class ThemeCard(c: Context, private val th: Theme, private val selected: Boolean, private val clock: String) : View(c) {
    private val d = c.resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val clip = Path()
    private val bolt = Path()
    private var glowA: Shader? = null
    private var glowB: Shader? = null
    private val mono = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    private val sans = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)

    init {
        isClickable = true; isFocusable = true
        contentDescription = th.name + (if (th.effect.isNotEmpty()) ", moving theme" else "") + (if (selected) ", selected" else "")
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val W = w.toFloat(); val H = h.toFloat()
        clip.reset(); clip.addRoundRect(0f, 0f, W, H, 22 * d, 22 * d, Path.Direction.CW)
        glowA = RadialGradient(W * 0.85f, 0f, W * 1.2f, intArrayOf(withA(0.95f, th.glassB), withA(0f, th.glassB)), floatArrayOf(0f, 0.6f), Shader.TileMode.CLAMP)
        glowB = RadialGradient(0f, H * 0.4f, W * 0.9f, intArrayOf(withA(0.16f, th.accent), withA(0f, th.accent)), null, Shader.TileMode.CLAMP)
        val s = 10 * d / 24f; val ox = 0f; val oy = 0f
        bolt.reset()
        bolt.moveTo(ox + 13 * s, oy + 2 * s); bolt.lineTo(ox + 4 * s, oy + 14 * s); bolt.lineTo(ox + 11 * s, oy + 14 * s)
        bolt.lineTo(ox + 10 * s, oy + 22 * s); bolt.lineTo(ox + 19 * s, oy + 10 * s); bolt.lineTo(ox + 12 * s, oy + 10 * s); bolt.close()
    }

    override fun onDraw(cv: Canvas) {
        val W = width.toFloat(); val H = height.toFloat()
        if (W <= 0f) return
        cv.save(); cv.clipPath(clip)
        cv.drawColor(th.bg or 0xFF000000.toInt())
        p.style = Paint.Style.FILL
        p.shader = glowA; cv.drawRect(0f, 0f, W, H, p)
        p.shader = glowB; cv.drawRect(0f, 0f, W, H, p); p.shader = null

        t.typeface = mono; t.color = Color.WHITE; t.textSize = 20 * d; t.letterSpacing = 0f
        cv.drawText(clock, 12 * d, 34 * d, t)
        t.textSize = 7 * d; t.letterSpacing = 0.2f; t.color = th.label or 0xFF000000.toInt()
        cv.drawText("JUMP BACK IN", 12 * d, 52 * d, t)

        val gw = (W - 30 * d) / 2
        p.color = withA(0.6f, th.glassB)
        r.set(12 * d, 58 * d, 12 * d + gw, 88 * d); cv.drawRoundRect(r, 9 * d, 9 * d, p)
        r.set(W - 12 * d - gw, 58 * d, W - 12 * d, 88 * d); cv.drawRoundRect(r, 9 * d, 9 * d, p)
        r.set(12 * d, H - 40 * d, W - 12 * d, H - 12 * d); cv.drawRoundRect(r, 14 * d, 14 * d, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = 0x24FFFFFF
        cv.drawRoundRect(r, 14 * d, 14 * d, p); p.style = Paint.Style.FILL
        p.color = th.accent or 0xFF000000.toInt(); cv.drawCircle(W - 26 * d, H - 26 * d, 9 * d, p)

        if (th.effect.isNotEmpty()) {
            // "Moves" badge for themes with their own animation
            t.typeface = sans; t.textSize = 10 * d; t.letterSpacing = 0f; t.color = th.accent or 0xFF000000.toInt()
            val tw = t.measureText("Moves")
            val bw = tw + 22 * d; val bx = W - 8 * d - bw; val by = 8 * d
            p.color = 0x73000000; r.set(bx, by, bx + bw, by + 20 * d); cv.drawRoundRect(r, 10 * d, 10 * d, p)
            cv.save(); cv.translate(bx + 6 * d, by + 5 * d); p.color = th.accent or 0xFF000000.toInt(); cv.drawPath(bolt, p); cv.restore()
            cv.drawText("Moves", bx + 17 * d, by + 14 * d, t)
        }
        cv.restore()

        p.style = Paint.Style.STROKE
        val sw = if (selected) 3 * d else d
        p.strokeWidth = sw; p.color = if (selected) th.accent or 0xFF000000.toInt() else 0x1FFFFFFF
        r.set(sw / 2, sw / 2, W - sw / 2, H - sw / 2); cv.drawRoundRect(r, 22 * d, 22 * d, p)
        p.style = Paint.Style.FILL
    }
}

/** A small line drawing for the Look sheet's picture tiles, drawn on a [vw] x [vh] grid scaled to fit. */
class Sketch(c: Context, private val vw: Float, private val vh: Float, private val art: (Canvas, Paint) -> Unit) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(cv: Canvas) {
        if (width == 0) return
        val s = min(width / vw, height / vh)
        cv.save(); cv.translate((width - vw * s) / 2, (height - vh * s) / 2); cv.scale(s, s)
        p.shader = null; p.pathEffect = null; p.alpha = 255
        art(cv, p)
        cv.restore()
    }

    companion object {
        fun stroke(p: Paint, color: Int, w: Float = 1.5f) { p.style = Paint.Style.STROKE; p.strokeWidth = w; p.color = color }
        fun fill(p: Paint, color: Int) { p.style = Paint.Style.FILL; p.color = color }
    }
}
