package com.eggbert.worldwideegg

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.SystemClock
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

private fun argb(a: Float, rgb: Int) = ((a.coerceIn(0f, 1f) * 255).toInt() shl 24) or (rgb and 0xFFFFFF)
private fun smooth(x: Float): Float { val p = x.coerceIn(0f, 1f); return p * p * (3 - 2 * p) }

/**
 * Moving backgrounds for the hero themes (Voltline, Ember Forge, Eclipse, Halftone Hero), drawn behind the home screen.
 * Everything is drawn straight to the canvas each frame (no layouts, no allocations), and it only animates while it's on screen.
 */
class HeroFx(c: Context) : View(c) {
    var kind: String = ""
        set(v) {
            if (field == v) return
            field = v; start = SystemClock.uptimeMillis()
            visibility = if (v.isEmpty()) GONE else VISIBLE
            invalidate()
        }

    private var start = SystemClock.uptimeMillis()
    private val d = c.resources.displayMetrics.density
    private val marvel = MarvelWall(d)
    // ambient backgrounds run at ~30 fps (26 ms lands on every 2nd frame at 60 Hz and every 4th at 120 Hz), which saves battery on the Fold
    private val tick = Runnable { invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND
    }
    private val pm = PathMeasure()
    private val seg = Path()

    // built when the size is known
    private val boltA = Path(); private val boltB = Path(); private val burst = Path()
    private var voltGlow: Shader? = null; private var emberHeat: Shader? = null
    private var halo: Shader? = null; private var corona: Shader? = null; private var shine: Shader? = null
    private var dots: BitmapShader? = null
    private val dotMatrix = Matrix()

    // Ember Forge sparks: x, delay, duration, size
    private val sparks = java.util.Random(7).let { r -> List(16) { floatArrayOf(r.nextFloat(), r.nextFloat() * 6f, 4.4f + r.nextFloat() * 2.6f, 1.4f + r.nextFloat()) } }

    init {
        isClickable = false; isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        // also called when the app goes to the background or comes back
        if (isVisible) invalidate() else removeCallbacks(tick)
    }

    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val W = w.toFloat(); val H = h.toFloat()
        fun poly(p: Path, pts: FloatArray, sx: Float, sy: Float, ox: Float = 0f, oy: Float = 0f) {
            p.reset()
            for (i in pts.indices step 2) {
                val x = ox + pts[i] * sx; val y = oy + pts[i + 1] * sy
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
        }
        // two lightning bolts, laid out on a 390 x 844 phone and stretched to fit
        poly(boltA, floatArrayOf(390f, 70f, 300f, 110f, 322f, 132f, 220f, 180f, 246f, 200f, 120f, 270f, 150f, 286f, 40f, 340f), W / 390f, H / 844f)
        poly(boltB, floatArrayOf(0f, 240f, 90f, 280f, 70f, 300f, 180f, 350f, 156f, 370f, 280f, 420f, 252f, 440f, 390f, 490f), W / 390f, H / 844f)
        voltGlow = RadialGradient(W * 0.2f, H * 0.25f, W * 0.8f, intArrayOf(0x553FE0FF, 0x003FE0FF), null, Shader.TileMode.CLAMP)
        emberHeat = RadialGradient(W / 2, H * 1.05f, W * 1.0f, intArrayOf(0x80FF7A1A.toInt(), 0x00FF7A1A), null, Shader.TileMode.CLAMP)

        val cx = W / 2; val cy = H * 0.24f; val r = min(W, H) * 0.34f
        halo = RadialGradient(cx, cy, r * 1.5f, intArrayOf(0x66E5304B, 0x66E5304B, 0x00E5304B), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        corona = SweepGradient(cx, cy, intArrayOf(0xFFE5304B.toInt(), 0x1AE5304B, 0xFFFF6B7F.toInt(), 0x0DE5304B, 0xFFE5304B.toInt(), 0x1AE5304B, 0xFFE5304B.toInt()),
            floatArrayOf(0f, 0.17f, 0.3f, 0.47f, 0.64f, 0.83f, 1f))
        shine = SweepGradient(cx, cy, intArrayOf(0x00F2E9E4, 0xB3F2E9E4.toInt(), 0x00F2E9E4, 0x00F2E9E4, 0x80F2E9E4.toInt(), 0x00F2E9E4),
            floatArrayOf(0f, 0.06f, 0.14f, 0.55f, 0.6f, 0.67f))

        // halftone tile: one dot per 12dp square, repeated across the screen
        val tile = (12 * d).toInt().coerceAtLeast(4)
        val bmp = Bitmap.createBitmap(tile, tile, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawCircle(tile / 2f, tile / 2f, 2.5f * d, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x47E6007E })
        dots = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)

        val star = floatArrayOf(50f, 2f, 56f, 30f, 74f, 8f, 66f, 36f, 94f, 22f, 72f, 44f, 98f, 50f, 72f, 56f, 94f, 78f, 66f, 64f, 74f, 92f, 56f, 70f,
            50f, 98f, 44f, 70f, 26f, 92f, 34f, 64f, 6f, 78f, 28f, 56f, 2f, 50f, 28f, 44f, 6f, 22f, 34f, 36f, 26f, 8f, 44f, 30f)
        val s = W * 0.62f / 100f
        poly(burst, star, s, s, -50f * s, -50f * s); burst.close()
    }

    override fun onDraw(cv: Canvas) {
        if (kind.isEmpty() || width == 0) return
        // with animations turned off (Developer options or Remove animations), show one still frame
        val moving = ValueAnimator.areAnimatorsEnabled()
        val t = if (moving) (SystemClock.uptimeMillis() - start) / 1000f else 8f
        when (kind) {
            "volt" -> volt(cv, t)
            "ember" -> ember(cv, t)
            "eclipse" -> eclipse(cv, t)
            "halftone" -> halftone(cv, t)
            else -> if (kind in MarvelWall.kinds) marvel.draw(cv, kind, t, width, height)
        }
        removeCallbacks(tick)
        if (moving && isShown) postDelayed(tick, 26)
    }

    private fun wave(t: Float, period: Float) = 0.5f + 0.5f * sin(t * 2f * PI.toFloat() / period)

    private fun volt(cv: Canvas, t: Float) {
        paint.shader = voltGlow; paint.alpha = (110 + 145 * wave(t, 2.6f)).toInt()
        cv.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null; paint.alpha = 255
        bolt(cv, boltA, t, 0f, 0x3FE0FF, 2f)
        bolt(cv, boltB, t, 2.3f, 0xFFE14D, 1.5f)
    }

    /** Draws itself in, flickers like a bad wire, then fades. */
    private fun bolt(cv: Canvas, p: Path, t: Float, offset: Float, rgb: Int, widthDp: Float) {
        val ph = ((t + offset) % 4.6f) / 4.6f
        val a = when {
            ph < 0.06f -> ph / 0.06f
            ph < 0.38f -> 1f
            ph < 0.46f -> 1f - (ph - 0.38f) / 0.08f * 0.85f
            ph < 0.50f -> 0.15f + (ph - 0.46f) / 0.04f * 0.85f
            ph < 0.54f -> 1f - (ph - 0.50f) / 0.04f * 0.7f
            ph < 0.70f -> 0.3f + (ph - 0.54f) / 0.16f * 0.4f
            ph < 0.80f -> 0.7f * (1f - (ph - 0.70f) / 0.10f)
            else -> 0f
        }
        if (a <= 0f) return
        pm.setPath(p, false); seg.reset()
        pm.getSegment(0f, pm.length * smooth(ph / 0.38f), seg, true)
        line.color = argb(a * 0.3f, rgb); line.strokeWidth = widthDp * 4f * d
        cv.drawPath(seg, line)
        line.color = argb(a, rgb); line.strokeWidth = widthDp * d
        cv.drawPath(seg, line)
    }

    private fun ember(cv: Canvas, t: Float) {
        val w = width.toFloat(); val h = height.toFloat()
        paint.shader = emberHeat; paint.alpha = (115 + 140 * wave(t, 3f)).toInt()
        cv.drawRect(0f, 0f, w, h, paint)
        paint.shader = null; paint.alpha = 255
        sparks.forEachIndexed { i, s ->
            val ph = ((t + s[1]) % s[2]) / s[2]
            val a = if (ph < 0.1f) ph / 0.1f else (1f - ph) / 0.9f
            val y = h + 10 * d - ph * h * 0.9f
            val x = s[0] * w + 24 * d * ph + sin(t * 1.3f + i) * 6 * d
            val r = s[3] * d * (1f - 0.7f * ph)
            paint.color = argb(a * 0.3f, 0xFF7A1A); cv.drawCircle(x, y, r * 2.8f, paint)
            paint.color = argb(a, 0xFFB547); cv.drawCircle(x, y, r, paint)
        }
    }

    private fun eclipse(cv: Canvas, t: Float) {
        val cx = width / 2f; val cy = height * 0.24f; val r = min(width, height) * 0.34f
        val b = wave(t, 5f)
        cv.save(); cv.scale(1f + 0.08f * b, 1f + 0.08f * b, cx, cy)
        paint.shader = halo; paint.alpha = (140 + 115 * b).toInt()
        cv.drawCircle(cx, cy, r * 1.5f, paint)
        cv.restore()
        paint.shader = null; paint.alpha = 255

        cv.save(); cv.rotate(t * 360f / 14f, cx, cy)
        line.shader = corona
        line.alpha = 90; line.strokeWidth = r * 0.3f; cv.drawCircle(cx, cy, r, line)
        line.alpha = 255; line.strokeWidth = r * 0.09f; cv.drawCircle(cx, cy, r * 0.97f, line)
        cv.restore()
        cv.save(); cv.rotate(-t * 360f / 22f, cx, cy)
        line.shader = shine; line.strokeWidth = r * 0.05f; cv.drawCircle(cx, cy, r * 0.93f, line)
        cv.restore()
        line.shader = null

        paint.color = 0xFF07060A.toInt(); cv.drawCircle(cx, cy, r * 0.9f, paint)
    }

    private fun halftone(cv: Canvas, t: Float) {
        val off = -((t % 3f) / 3f) * 24f * d
        dotMatrix.setTranslate(off, off)
        dots?.setLocalMatrix(dotMatrix)
        paint.shader = dots; cv.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint); paint.shader = null

        val cx = width * 0.8f; val cy = height * 0.2f
        cv.save(); cv.translate(cx, cy); cv.rotate(t * 12f)
        paint.color = 0x3300A3E0; cv.drawPath(burst, paint)
        line.color = 0x66FFD400; line.strokeWidth = 1.5f * d; cv.drawPath(burst, line)
        cv.restore()
    }
}

/** How a closing tab leaves the screen. Each hero theme has its own; everything else switches off like an old TV. */
object CloseFx {
    /** Views that are already on their way out, so a second tap on × doesn't close a second tab. */
    private val closing = java.util.Collections.newSetFromMap(java.util.WeakHashMap<View, Boolean>())

    fun run(v: View, end: () -> Unit) {
        if (!closing.add(v)) return
        var done = false
        // [end] runs exactly once, whatever happens to the animation
        val once = { if (!done) { done = true; closing.remove(v); end() } }
        if (!ValueAnimator.areAnimatorsEnabled()) { v.alpha = 0f; once(); return }
        try {
            when (val fx = if (Ui.style.close == "theme") Ui.theme.effect else "") {
                "volt" -> Ui.tvOff(v, 0xFFD8FAFF.toInt(), once)
                "ember" -> ash(v, once)
                "eclipse" -> swallow(v, once)
                "halftone" -> zip(v, once)
                else -> when {
                    MarvelClose.handles(fx) -> MarvelClose.run(v, fx, once)
                    Ui.style.close == "fade" -> fade(v, once)
                    else -> Ui.tvOff(v, end = once)
                }
            }
        } catch (_: Throwable) { v.alpha = 0f; once() }
    }

    private fun play(ms: Long, step: (Float) -> Unit, end: () -> Unit) {
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms; interpolator = LinearInterpolator()
            addUpdateListener { step(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(a: Animator) { end() } })
            start()
        }
    }

    /** "Soft fade" in Look › Shape: the tab eases back a touch and fades out. */
    private fun fade(v: View, end: () -> Unit) {
        v.animate().cancel(); v.isEnabled = false
        v.pivotX = v.width / 2f; v.pivotY = v.height / 2f
        play(240, { f -> val e = smooth(f); v.alpha = 1f - e; v.scaleX = 1f - 0.04f * e; v.scaleY = 1f - 0.04f * e }) { end() }
    }

    /** Ember Forge: the card cools to grey ash, then crumbles down and away. */
    private fun ash(v: View, end: () -> Unit) {
        v.animate().cancel(); v.isEnabled = false
        val p = Paint(); val cm = ColorMatrix(); val dim = ColorMatrix()
        v.setLayerType(View.LAYER_TYPE_HARDWARE, p)
        val drop = Ui.dp(v.context, 60f)
        play(820, { f ->
            val q = smooth(f / 0.35f)
            cm.setSaturation(1f - q)
            val b = 1f - 0.35f * q
            dim.setScale(b, b, b, 1f); cm.postConcat(dim)
            p.colorFilter = ColorMatrixColorFilter(cm); v.setLayerPaint(p)
            if (f > 0.35f) {
                val e = ((f - 0.35f) / 0.65f).let { it * it }
                v.translationY = drop * e
                v.scaleX = 1f - 0.1f * e; v.scaleY = 1f - 0.1f * e
                v.alpha = 1f - e
            }
        }) { v.setLayerType(View.LAYER_TYPE_NONE, null); end() }
    }

    /** Eclipse: the card darkens red and is swallowed by a shrinking circle. */
    private fun swallow(v: View, end: () -> Unit) {
        v.animate().cancel(); v.isEnabled = false
        v.pivotX = v.width / 2f; v.pivotY = v.height / 2f
        val full = hypot(v.width.toDouble(), v.height.toDouble()).toFloat() / 2f
        var r = full
        val tint = android.graphics.drawable.ColorDrawable(0xFFE5304B.toInt()).apply { alpha = 0 }
        v.foreground = tint
        v.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, o: Outline) {
                val cx = view.width / 2f; val cy = view.height / 2f
                o.setOval((cx - r).toInt(), (cy - r).toInt(), (cx + r).toInt(), (cy + r).toInt())
            }
        }
        v.clipToOutline = true
        play(780, { f ->
            val e = smooth(f)
            r = (full * (1f - e)).coerceAtLeast(1f)
            v.invalidateOutline()
            v.scaleX = 1f - 0.15f * e; v.scaleY = 1f - 0.15f * e
            v.rotation = -8f * e
            tint.alpha = (90 * e).toInt()
        }) {
            v.clipToOutline = false; v.outlineProvider = ViewOutlineProvider.BACKGROUND
            v.alpha = 0f; end()
        }
    }

    /** Halftone Hero: a yellow flash, a little wind-up, then it zips off to the right. */
    private fun zip(v: View, end: () -> Unit) {
        v.animate().cancel(); v.isEnabled = false
        v.pivotX = 0f; v.pivotY = v.height / 2f
        val back = Ui.dp(v.context, 14f)
        val away = v.width * 1.4f + back
        val flash = android.graphics.drawable.ColorDrawable(0xFFFFD400.toInt()).apply { alpha = 0 }
        v.foreground = flash
        play(560, { f ->
            flash.alpha = when { f < 0.12f -> (f / 0.12f * 130).toInt(); f < 0.3f -> ((0.3f - f) / 0.18f * 130).toInt(); else -> 0 }
            if (f < 0.2f) {
                val q = smooth(f / 0.2f)
                v.translationX = -back * q; v.rotation = 3f * q
            } else {
                val q = (f - 0.2f) / 0.8f; val e = q * q
                v.translationX = -back + away * e
                v.rotation = 3f - 9f * e
                v.scaleY = 1f - 0.15f * e
                v.alpha = if (q < 0.8f) 1f else 1f - (q - 0.8f) / 0.2f
            }
        }) { end() }
    }
}
