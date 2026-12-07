package com.eggbert.worldwideegg

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Marvel: Doomsday Collection — the moving home backgrounds ([MarvelWall], drawn by HeroFx) and the
 * tab-closing effects ([MarvelClose], started by CloseFx) for the 13 Marvel hero themes.
 *
 * Everything is procedural Canvas drawing: no images, no libraries. Geometry is rebuilt only when the
 * size or theme changes, Paints/Paths/Shaders are cached, and circles are sized from min(width, height)
 * so they stay round on the Fold's narrow cover screen and its wide inner screen.
 */

private const val TAU = (2 * PI).toFloat()
private fun ca(a: Float, rgb: Int) = ((a.coerceIn(0f, 1f) * 255).toInt() shl 24) or (rgb and 0xFFFFFF)
private fun ease(x: Float): Float { val p = x.coerceIn(0f, 1f); return p * p * (3 - 2 * p) }
/** How far [f] is through the window [a]..[b], 0..1. */
private fun span(f: Float, a: Float, b: Float) = ((f - a) / (b - a)).coerceIn(0f, 1f)
private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun wave(t: Float, period: Float, phase: Float = 0f) = 0.5f + 0.5f * sin((t / period + phase) * TAU)
private fun mixRgb(a: Int, b: Int, t: Float): Int {
    fun ch(x: Int, s: Int) = (x shr s) and 0xFF
    fun m(s: Int) = (ch(a, s) + (ch(b, s) - ch(a, s)) * t.coerceIn(0f, 1f)).toInt()
    return (m(16) shl 16) or (m(8) shl 8) or m(0)
}

/** Soft round glows, drawn with one cached unit gradient per colour, moved into place with a matrix (no per-frame shaders). */
private class Glows {
    private val cache = HashMap<Int, RadialGradient>()
    private val m = android.graphics.Matrix()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    fun draw(cv: Canvas, x: Float, y: Float, r: Float, rgb: Int, a: Float) {
        if (a <= 0.003f || r <= 0.5f) return
        val sh = cache.getOrPut(rgb and 0xFFFFFF) {
            RadialGradient(0f, 0f, 1f, intArrayOf(ca(1f, rgb), ca(0.45f, rgb), ca(0f, rgb)), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
        }
        m.setScale(r, r); m.postTranslate(x, y); sh.setLocalMatrix(m)
        p.shader = sh; p.alpha = (a.coerceIn(0f, 1f) * 255).toInt()
        cv.drawCircle(x, y, r, p)
    }
}

// ───────────────────────────────────────────── wallpapers ─────────────────────────────────────────────

class MarvelWall(private val d: Float) {
    companion object {
        val kinds = setOf("doom_magic", "web_swing", "elastic", "force_field", "flame_on", "rock_break",
            "timeline", "bifrost", "magnetic", "optic", "vibranium", "incursion", "arc_reactor")
    }

    private var built = ""
    private var W = 0f; private var H = 0f; private var m = 0f
    private val rnd = java.util.Random()
    private val glow = Glows()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val scratch = Path(); private val scratch2 = Path()
    private val pm = PathMeasure()
    private val oval = RectF()
    private val mtx = android.graphics.Matrix()

    // shared per-theme geometry (only the current theme's is built)
    private val paths = ArrayList<Path>()
    private var nums = FloatArray(0)          // particle / point data, layout depends on the theme
    private var nums2 = FloatArray(0)
    private var shaders = ArrayList<Shader>()

    fun draw(cv: Canvas, kind: String, t: Float, w: Int, h: Int) {
        val key = "$kind:$w:$h"
        if (key != built) { build(kind, w.toFloat(), h.toFloat()); built = key }
        when (kind) {
            "doom_magic" -> doom(cv, t)
            "web_swing" -> webs(cv, t)
            "elastic" -> elastic(cv, t)
            "force_field" -> force(cv, t)
            "flame_on" -> flames(cv, t)
            "rock_break" -> rock(cv, t)
            "timeline" -> timeline(cv, t)
            "bifrost" -> storm(cv, t)
            "magnetic" -> magnetic(cv, t)
            "optic" -> optic(cv, t)
            "vibranium" -> vibranium(cv, t)
            "incursion" -> incursion(cv, t)
            "arc_reactor" -> reactor(cv, t)
        }
        fill.shader = null; fill.alpha = 255; line.shader = null; line.alpha = 255
    }

    private fun build(kind: String, w: Float, h: Float) {
        W = w; H = h; m = min(w, h)
        paths.clear(); shaders.clear(); nums = FloatArray(0); nums2 = FloatArray(0)
        rnd.setSeed(kind.hashCode().toLong())
        when (kind) {
            "doom_magic" -> buildDoom()
            "web_swing" -> buildWebs()
            "force_field" -> buildForce()
            "flame_on" -> buildFlames()
            "rock_break" -> buildRock()
            "timeline" -> buildTimeline()
            "bifrost" -> buildStorm()
            "magnetic" -> buildMagnetic()
            "optic" -> buildOptic()
            "vibranium" -> buildVibranium()
            "incursion" -> buildIncursion()
            "arc_reactor" -> buildReactor()
        }
    }

    private fun r01() = rnd.nextFloat()

    // ── Doctor Doom · Latverian Sorcery ──
    private fun buildDoom() {
        val r1 = 0.44f * m; val r2 = 0.32f * m; val r3 = 0.2f * m
        // outer ring of runes (around 0,0)
        val runes = Path()
        for (i in 0 until 28) {
            val a = i * TAU / 28; val c = cos(a); val s = sin(a); val rr = r1 * 0.92f; val k = 5.5f * d
            val x = c * rr; val y = s * rr
            when (i % 4) {
                0 -> { runes.moveTo(c * (rr - k), s * (rr - k)); runes.lineTo(c * (rr + k), s * (rr + k)) }
                1 -> { runes.moveTo(x + c * k, y + s * k); runes.lineTo(x - s * k, y + c * k); runes.lineTo(x + s * k, y - c * k); runes.close() }
                2 -> runes.addCircle(x, y, k * 0.55f, Path.Direction.CW)
                else -> { runes.moveTo(x - s * k, y + c * k); runes.lineTo(x + s * k, y - c * k); runes.moveTo(c * (rr - k), s * (rr - k)); runes.lineTo(x, y) }
            }
        }
        runes.addCircle(0f, 0f, r1, Path.Direction.CW); runes.addCircle(0f, 0f, r1 * 0.84f, Path.Direction.CW)
        val hex = Path()
        for (k in 0..1) for (j in 0..3) {
            val a = (-90f + 180f * k + j * 120f) * TAU / 360f
            if (j == 0) hex.moveTo(cos(a) * r2, sin(a) * r2) else hex.lineTo(cos(a) * r2, sin(a) * r2)
        }
        hex.addCircle(0f, 0f, r2, Path.Direction.CW)
        for (i in 0 until 12) { val a = i * TAU / 12; hex.addCircle(cos(a) * r2 * 1.1f, sin(a) * r2 * 1.1f, 2.2f * d, Path.Direction.CW) }
        val star = Path()
        for (i in 0..8) { val a = (i * 3 % 8) * TAU / 8 - TAU / 4; if (i == 0) star.moveTo(cos(a) * r3, sin(a) * r3) else star.lineTo(cos(a) * r3, sin(a) * r3) }
        star.addCircle(0f, 0f, r3 * 1.08f, Path.Direction.CW); star.addCircle(0f, 0f, r3 * 0.45f, Path.Direction.CW)
        paths += runes; paths += hex; paths += star
    }

    private fun doom(cv: Canvas, t: Float) {
        val cx = W / 2; val cy = H * 0.34f; val r1 = 0.44f * m; val r3 = 0.2f * m
        val b = wave(t, 6f)
        glow.draw(cv, cx, cy, r1 * 1.6f, 0x1E8C55, 0.22f + 0.18f * b)
        line.strokeWidth = 1.5f * d
        cv.save(); cv.translate(cx, cy)
        cv.save(); cv.rotate(t * 7f)
        line.color = ca(0.18f, 0x4FD08A); line.strokeWidth = 5f * d; cv.drawPath(paths[0], line)
        line.color = ca(0.5f + 0.15f * b, 0x6FE0A0); line.strokeWidth = 1.4f * d; cv.drawPath(paths[0], line)
        cv.restore()
        // silver glint running round the outer ring
        oval.set(-r1, -r1, r1, r1)
        line.color = ca(0.32f * wave(t, 4.5f), 0xDDE6E0); line.strokeWidth = 2.4f * d
        cv.drawArc(oval, (t * 38f) % 360f, 34f, false, line)
        cv.save(); cv.rotate(-t * 11f)
        line.color = ca(0.42f + 0.12f * b, 0x5BD496); line.strokeWidth = 1.3f * d; cv.drawPath(paths[1], line)
        cv.restore()
        cv.save(); cv.rotate(t * 19f)
        line.color = ca(0.38f, 0x8FE6AC); line.strokeWidth = 1.2f * d; cv.drawPath(paths[2], line)
        cv.restore()
        cv.restore()
        glow.draw(cv, cx, cy, r3 * 0.7f, 0x7CFFB0, 0.18f + 0.22f * b)
    }

    // ── Spider-Man · Web of the City ──
    private fun buildWebs() {
        // per web: origin x, y, start angle, length; 7 spokes each
        nums = floatArrayOf(0f, 0f, 0f, 0.62f * m, W, H, 180f, 0.66f * m, W, 0f, 90f, 0.4f * m)
        for (wi in 0 until 3) {
            val ox = nums[wi * 4]; val oy = nums[wi * 4 + 1]; val a0 = nums[wi * 4 + 2]; val L = nums[wi * 4 + 3]
            for (k in 1..5) {
                val p = Path(); val rr = L * k / 6f
                for (j in 0 until 6) {
                    val aA = (a0 + j * 15f) * TAU / 360f; val aB = (a0 + (j + 1) * 15f) * TAU / 360f
                    val x1 = ox + cos(aA) * rr; val y1 = oy + sin(aA) * rr; val x2 = ox + cos(aB) * rr; val y2 = oy + sin(aB) * rr
                    val mx = ox + ((x1 + x2) / 2 - ox) * 0.9f; val my = oy + ((y1 + y2) / 2 - oy) * 0.9f
                    if (j == 0) p.moveTo(x1, y1)
                    p.quadTo(mx, my, x2, y2)
                }
                paths += p
            }
        }
    }

    private fun webs(cv: Canvas, t: Float) {
        // red and blue energy trails across the middle
        for (i in 0..1) {
            scratch.reset()
            val y0 = H * (0.56f + 0.1f * i)
            for (s in 0..28) {
                val x = W * s / 28f
                val y = y0 + sin(x / W * 3f * PI.toFloat() + t * 0.55f + i * 2f) * H * 0.035f
                if (s == 0) scratch.moveTo(x, y) else scratch.lineTo(x, y)
            }
            val col = if (i == 0) 0xE8344A else 0x3A7BFF
            val a = 0.5f + 0.5f * wave(t, 7f, i * 0.5f)
            line.color = ca(0.07f * a, col); line.strokeWidth = 14f * d; cv.drawPath(scratch, line)
            line.color = ca(0.22f * a, col); line.strokeWidth = 1.6f * d; cv.drawPath(scratch, line)
        }
        for (wi in 0 until 3) {
            val ox = nums[wi * 4]; val oy = nums[wi * 4 + 1]; val a0 = nums[wi * 4 + 2]; val L = nums[wi * 4 + 3]
            val ph = ((t + wi * 4.3f) % 13f) / 13f
            val fade = 1f - ease(span(ph, 0.8f, 0.96f))
            if (fade <= 0f) continue
            line.strokeWidth = 1.1f * d
            for (j in 0..6) {
                val g = ease(span(ph, j * 0.02f, 0.18f + j * 0.02f))
                if (g <= 0f) continue
                val a = (a0 + j * 15f) * TAU / 360f
                line.color = ca(0.34f * fade, 0xD6DCE6)
                cv.drawLine(ox, oy, ox + cos(a) * L * g, oy + sin(a) * L * g, line)
            }
            for (k in 0 until 5) {
                val a = span(ph, 0.2f + k * 0.045f, 0.27f + k * 0.045f) * fade
                if (a <= 0f) continue
                line.color = ca(0.28f * a, 0xD6DCE6); cv.drawPath(paths[wi * 5 + k], line)
            }
            // a glint travelling out along one strand
            if (ph in 0.3f..0.8f) {
                val q = ((ph - 0.3f) / 0.5f * 2f) % 1f
                val a = (a0 + (2 + wi * 2) * 15f) * TAU / 360f
                glow.draw(cv, ox + cos(a) * L * q, oy + sin(a) * L * q, 9f * d, if (wi == 1) 0xFF5A6A else 0x8FC2FF, 0.7f * sin(q * PI.toFloat()) * fade)
            }
        }
    }

    // ── Mister Fantastic · Elastic Dimension ──
    private fun elastic(cv: Canvas, t: Float) {
        val px = W * (0.5f + 0.32f * sin(t * 0.23f)); val py = H * (0.45f + 0.3f * sin(t * 0.17f + 1f))
        val amp = 30f * d * (0.6f + 0.4f * sin(t * 0.5f)); val sig2 = (0.3f * m) * (0.3f * m)
        glow.draw(cv, px, py, 0.4f * m, 0x2F6FD0, 0.16f)
        line.strokeWidth = 1f * d; line.color = ca(0.11f, 0xB9E4FF)
        val rows = 12; val cols = 7
        for (i in 0..rows) {
            scratch.reset(); val y = H * i / rows
            for (s in 0..24) {
                val x = W * s / 24f
                val dx = x - px; val dy = y - py; val f = amp * exp(-(dx * dx + dy * dy) / sig2)
                val r = sqrt(dx * dx + dy * dy) + 1f
                val nx = x - dx / r * f + sin(t * 0.4f + y / H * 3.1f) * 5f * d; val ny = y - dy / r * f
                if (s == 0) scratch.moveTo(nx, ny) else scratch.lineTo(nx, ny)
            }
            cv.drawPath(scratch, line)
        }
        for (j in 0..cols) {
            scratch.reset(); val x = W * j / cols
            for (s in 0..36) {
                val y = H * s / 36f
                val dx = x - px; val dy = y - py; val f = amp * exp(-(dx * dx + dy * dy) / sig2)
                val r = sqrt(dx * dx + dy * dy) + 1f
                val nx = x - dx / r * f + sin(t * 0.4f + y / H * 3.1f) * 5f * d; val ny = y - dy / r * f
                if (s == 0) scratch.moveTo(nx, ny) else scratch.lineTo(nx, ny)
            }
            cv.drawPath(scratch, line)
        }
        for (k in 0..2) {
            scratch.reset()
            val y0 = H * (0.76f + 0.05f * k); val a = 16f * d * (1f + 0.3f * sin(t * 0.3f + k))
            for (s in 0..40) {
                val x = W * s / 40f
                val y = y0 + sin(x / W * (5f + k * 2f) * PI.toFloat() + t * (0.6f - 0.15f * k)) * a
                if (s == 0) scratch.moveTo(x, y) else scratch.lineTo(x, y)
            }
            line.color = ca(0.06f, 0x4A90E2); line.strokeWidth = 9f * d; cv.drawPath(scratch, line)
            line.color = ca(0.26f, 0x7DB8F5); line.strokeWidth = 1.6f * d; cv.drawPath(scratch, line)
        }
    }

    // ── Invisible Woman · Invisible Force ──
    private fun buildForce() {
        nums = FloatArray(6 * 5)
        for (i in 0 until 6) {
            nums[i * 5] = 0.15f + 0.7f * r01(); nums[i * 5 + 1] = 0.1f + 0.8f * r01()
            nums[i * 5 + 2] = (0.22f + 0.22f * r01()) * m; nums[i * 5 + 3] = 9f + 5f * r01(); nums[i * 5 + 4] = r01() * 14f
        }
    }

    private fun force(cv: Canvas, t: Float) {
        for (i in 0 until 6) {
            val x = nums[i * 5] * W; val y = nums[i * 5 + 1] * H; val maxR = nums[i * 5 + 2]; val per = nums[i * 5 + 3]
            val ph = ((t + nums[i * 5 + 4]) % per) / per
            val r = maxR * (0.15f + 0.85f * ph); val a = sin(ph * PI.toFloat()) * 0.55f
            glow.draw(cv, x, y, r, 0x3FC7D9, a * 0.16f)
            line.strokeWidth = 1.4f * d
            line.color = ca(a * 0.55f, 0xA5F3FC); cv.drawCircle(x, y, r, line)
            line.strokeWidth = 1f * d
            line.color = ca(a * 0.25f, 0xA5F3FC); cv.drawCircle(x, y, r * 0.78f, line)
            line.color = ca(a * 0.14f, 0xC7E8FF); cv.drawCircle(x, y, r * 0.58f, line)
            oval.set(x - r * 0.84f, y - r * 0.84f, x + r * 0.84f, y + r * 0.84f)
            line.color = ca(a * 0.5f, 0xFFFFFF); line.strokeWidth = 2.4f * d
            cv.drawArc(oval, 200f, 48f, false, line)
        }
    }

    // ── Human Torch · Flame On ──
    private fun buildFlames() {
        val cols = intArrayOf(0xC0261A, 0xFF5A1A, 0xFFA040, 0xFFE29A)
        val hs = floatArrayOf(0.27f, 0.22f, 0.16f, 0.1f)
        nums2 = hs
        for (k in 0..3) shaders += LinearGradient(0f, H, 0f, H - H * hs[k] * 1.1f,
            intArrayOf(ca(0.85f, cols[k]), ca(0.55f, cols[k]), ca(0f, cols[k])), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        nums = FloatArray(28 * 4)
        for (i in 0 until 28) { nums[i * 4] = r01(); nums[i * 4 + 1] = r01() * 7f; nums[i * 4 + 2] = 3.8f + 3f * r01(); nums[i * 4 + 3] = 1.2f + 1.4f * r01() }
    }

    private fun flames(cv: Canvas, t: Float) {
        val inten = 0.82f + 0.18f * sin(t * 0.8f) * sin(t * 0.33f + 1f)
        glow.draw(cv, W / 2, H * 1.04f, W * 0.95f, 0xFF4A12, 0.32f * inten)
        for (k in 0..3) {
            val hMax = H * nums2[k] * inten
            scratch.reset(); scratch.moveTo(0f, H)
            for (s in 0..36) {
                val x = W * s / 36f; val u = x / W
                val n = 0.5f + 0.5f * (sin(u * 7f + t * (1.5f + k * 0.4f) + k) * 0.5f + sin(u * 13f - t * (2.2f + k * 0.3f) + k * 2f) * 0.3f + sin(u * 23f + t * 3.4f + k) * 0.2f)
                scratch.lineTo(x, H - hMax * (0.3f + 0.7f * n * n))
            }
            scratch.lineTo(W, H); scratch.close()
            cv.save(); cv.translate(sin(t * 2.1f + k) * 3f * d, 0f)
            fill.shader = shaders[k]; cv.drawPath(scratch, fill)
            cv.restore()
        }
        fill.shader = null
        for (i in 0 until 28) {
            val per = nums[i * 4 + 2]; val ph = ((t + nums[i * 4 + 1]) % per) / per
            val a = if (ph < 0.1f) ph / 0.1f else (1f - ph) / 0.9f
            val y = H + 8 * d - ph * H * 0.7f
            val x = nums[i * 4] * W + sin(t * 1.7f + i) * 10 * d + 30 * d * ph
            val r = nums[i * 4 + 3] * d * (1f - 0.6f * ph)
            fill.color = ca(a * 0.28f, 0xFF7A1A); cv.drawCircle(x, y, r * 3f, fill)
            fill.color = ca(a, mixRgb(0xFFE29A, 0xFF6A1A, ph)); cv.drawCircle(x, y, r, fill)
        }
    }

    // ── The Thing · Clobberin' Time ──
    private fun buildRock() {
        val s = 74f * d
        val cols = ceil(W / s).toInt() + 1; val rows = ceil(H / s).toInt() + 1
        val px = Array(rows + 1) { FloatArray(cols + 1) }; val py = Array(rows + 1) { FloatArray(cols + 1) }
        for (i in 0..rows) for (j in 0..cols) {
            px[i][j] = j * s + (if (j in 1 until cols) (r01() - 0.5f) * 0.7f * s else 0f)
            py[i][j] = i * s + (if (i in 1 until rows) (r01() - 0.5f) * 0.7f * s else 0f)
        }
        val tones = List(4) { Path() }; val edges = Path()
        for (i in 0 until rows) for (j in 0 until cols) {
            val flip = r01() < 0.5f
            val a = intArrayOf(i, j); val b = intArrayOf(i, j + 1); val c = intArrayOf(i + 1, j + 1); val e = intArrayOf(i + 1, j)
            val tris = if (flip) arrayOf(arrayOf(a, b, c), arrayOf(a, c, e)) else arrayOf(arrayOf(a, b, e), arrayOf(b, c, e))
            for (tr in tris) {
                val p = tones[rnd.nextInt(4)]
                p.moveTo(px[tr[0][0]][tr[0][1]], py[tr[0][0]][tr[0][1]])
                p.lineTo(px[tr[1][0]][tr[1][1]], py[tr[1][0]][tr[1][1]]); p.lineTo(px[tr[2][0]][tr[2][1]], py[tr[2][0]][tr[2][1]]); p.close()
                edges.moveTo(px[tr[0][0]][tr[0][1]], py[tr[0][0]][tr[0][1]])
                edges.lineTo(px[tr[1][0]][tr[1][1]], py[tr[1][0]][tr[1][1]]); edges.lineTo(px[tr[2][0]][tr[2][1]], py[tr[2][0]][tr[2][1]]); edges.close()
            }
        }
        paths.addAll(tones); paths += edges
        // five glowing fissures: random walks along the grid, 8 points each
        nums = FloatArray(5 * 16)
        for (k in 0 until 5) {
            var i = 1 + rnd.nextInt(max(1, rows - 1)); var j = 1 + rnd.nextInt(max(1, cols - 1))
            val crack = Path()
            for (st in 0 until 8) {
                nums[k * 16 + st * 2] = px[i][j]; nums[k * 16 + st * 2 + 1] = py[i][j]
                if (st == 0) crack.moveTo(px[i][j], py[i][j]) else crack.lineTo(px[i][j], py[i][j])
                when (rnd.nextInt(3)) { 0 -> j = (j + 1).coerceAtMost(cols); 1 -> i = (i + 1).coerceAtMost(rows); else -> { i = (i + 1).coerceAtMost(rows); j = (j - 1).coerceAtLeast(0) } }
            }
            paths += crack
        }
        nums2 = FloatArray(20 * 4)
        for (q in 0 until 20) { nums2[q * 4] = r01(); nums2[q * 4 + 1] = r01(); nums2[q * 4 + 2] = 0.5f + r01(); nums2[q * 4 + 3] = r01() * 10f }
    }

    private fun rock(cv: Canvas, t: Float) {
        val tones = intArrayOf(0x2C2016, 0x36271A, 0x40301F, 0x241A11)
        for (k in 0..3) { fill.color = ca(0.6f, tones[k]); cv.drawPath(paths[k], fill) }
        line.strokeWidth = 1f * d; line.color = ca(0.55f, 0x0E0905); cv.drawPath(paths[4], line)
        glow.draw(cv, W * 0.85f, 0f, 0.6f * m, 0x3D6FB8, 0.14f)
        for (k in 0 until 5) {
            val b = wave(t, 5f + k, k * 0.2f)
            line.color = ca(0.1f + 0.1f * b, 0xFF8A2C); line.strokeWidth = 7f * d; cv.drawPath(paths[5 + k], line)
            line.color = ca(0.45f + 0.3f * b, 0xFFB45E); line.strokeWidth = 1.6f * d; cv.drawPath(paths[5 + k], line)
            // energy pulse travelling the fissure
            val u = ((t * 0.11f + k * 0.21f) % 1f) * 7f; val sI = u.toInt().coerceAtMost(6); val fr = u - sI
            val x = lerp(nums[k * 16 + sI * 2], nums[k * 16 + sI * 2 + 2], fr); val y = lerp(nums[k * 16 + sI * 2 + 1], nums[k * 16 + sI * 2 + 3], fr)
            glow.draw(cv, x, y, 16f * d, if (k == 2) 0x7FB4FF else 0xFFC46B, 0.65f)
        }
        for (q in 0 until 20) {
            val x = ((nums2[q * 4] + t * 0.006f * nums2[q * 4 + 2]) % 1f) * W
            val y = ((nums2[q * 4 + 1] + t * 0.004f) % 1f) * H
            fill.color = ca(0.22f * wave(t, 6f, nums2[q * 4 + 3]), 0xF5C997); cv.drawCircle(x, y, 1.4f * d * nums2[q * 4 + 2], fill)
        }
    }

    // ── Loki · God of Stories ──
    // branch: sx, sy, cx, cy, ex, ey, depth, phase, length  (9 floats)
    private fun buildTimeline() {
        val out = ArrayList<Float>()
        fun grow(sx: Float, sy: Float, ang: Float, len: Float, depth: Int, phase: Float) {
            val ex = sx + cos(ang) * len; val ey = sy + sin(ang) * len
            val bend = (r01() - 0.5f) * 0.5f
            val cx = (sx + ex) / 2 - sin(ang) * len * bend; val cy = (sy + ey) / 2 + cos(ang) * len * bend
            val ph = if (depth == 3) r01() else phase
            out.addAll(listOf(sx, sy, cx, cy, ex, ey, depth.toFloat(), ph, len))
            if (depth >= 5) return
            val n = if (depth == 0) 3 else 2
            for (c in 0 until n) {
                val spread = (18f + 22f * r01()) * TAU / 360f
                val a = ang + if (n == 3) (c - 1) * spread * 1.2f else (if (c == 0) -spread else spread)
                grow(ex, ey, a, len * (0.68f + 0.1f * r01()), depth + 1, ph)
            }
        }
        grow(W * 0.5f, H * 1.02f, -TAU / 4, H * 0.26f, 0, 0f)
        nums = out.toFloatArray()
    }

    private fun timeline(cv: Canvas, t: Float) {
        glow.draw(cv, W / 2, H, W * 0.7f, 0x4F8F2A, 0.22f)
        glow.draw(cv, W / 2, H * 0.3f, m * 0.6f, 0xB59A3A, 0.1f + 0.06f * wave(t, 9f))
        val n = nums.size / 9
        for (i in 0 until n) {
            val o = i * 9; val depth = nums[o + 6].toInt(); val ph0 = nums[o + 7]; val len = nums[o + 8]
            val g = if (depth < 3) 1f else {
                val ph = ((t / 16f) + ph0) % 1f
                val grow = ease(span(ph, (depth - 3) * 0.13f, 0.25f + (depth - 3) * 0.13f))
                grow * (1f - ease(span(ph, 0.78f, 1f)))
            }
            if (g <= 0.01f) continue
            val sway = sin(t * 0.3f + i) * len * 0.07f
            val sx = nums[o]; val sy = nums[o + 1]; val cx = nums[o + 2] + sway; val cy = nums[o + 3]; val ex = nums[o + 4]; val ey = nums[o + 5]
            scratch.reset(); scratch.moveTo(sx, sy)
            for (s in 1..10) {
                val u = g * s / 10f; val v = 1 - u
                scratch.lineTo(v * v * sx + 2 * v * u * cx + u * u * ex, v * v * sy + 2 * v * u * cy + u * u * ey)
            }
            val col = if (i % 2 == 0) 0xEAD078 else 0x86D86A
            val wdt = max(0.8f, 3.2f - depth * 0.48f) * d
            if (depth <= 1) { line.color = ca(0.08f, col); line.strokeWidth = wdt * 4f; cv.drawPath(scratch, line) }
            line.color = ca(0.6f - depth * 0.06f, col); line.strokeWidth = wdt; cv.drawPath(scratch, line)
            if (depth in 1..3 && i % 3 == 0) {
                val u = ((t * 0.14f + i * 0.13f) % 1f) * g; val v = 1 - u
                glow.draw(cv, v * v * sx + 2 * v * u * cx + u * u * ex, v * v * sy + 2 * v * u * cy + u * u * ey, 8f * d, 0xFFE9A0, 0.75f)
            }
        }
    }

    // ── Thor · God of Thunder ──
    private fun buildStorm() {
        for (k in 0 until 4) {
            val p = Path()
            var x = W * (0.15f + 0.7f * r01()); var y = -4f * d
            val endY = H * (0.3f + 0.25f * r01()); val steps = 11
            p.moveTo(x, y)
            var bx = 0f; var by = 0f
            for (s in 1..steps) {
                x += (r01() - 0.5f) * 0.12f * W; y = endY * s / steps
                p.lineTo(x, y)
                if (s == 5) { bx = x; by = y }
            }
            var x2 = bx; var y2 = by; p.moveTo(bx, by)
            for (s in 0 until 4) { x2 += (if (k % 2 == 0) 1 else -1) * (0.02f + 0.04f * r01()) * W; y2 += 0.03f * H; p.lineTo(x2, y2) }
            paths += p
        }
        nums = FloatArray(5 * 4)
        for (i in 0 until 5) { nums[i * 4] = r01(); nums[i * 4 + 1] = 0.05f + 0.5f * r01(); nums[i * 4 + 2] = (0.35f + 0.35f * r01()) * m; nums[i * 4 + 3] = 0.6f + r01() }
        nums2 = FloatArray(5 * 3)
        for (i in 0 until 5) { nums2[i * 3] = r01(); nums2[i * 3 + 1] = 0.1f + 0.8f * r01(); nums2[i * 3 + 2] = 0.5f + r01() }
    }

    private fun storm(cv: Canvas, t: Float) {
        for (i in 0 until 5) {
            val x = (((nums[i * 4] + t * 0.006f * nums[i * 4 + 3]) % 1.3f) - 0.15f) * W
            glow.draw(cv, x, nums[i * 4 + 1] * H, nums[i * 4 + 2], 0x2C3F6E, 0.38f)
        }
        glow.draw(cv, W * 0.5f, H * 0.06f, m * 0.95f, 0x5C8FE0, 0.1f + 0.1f * wave(t, 7f))
        for (k in 0 until 4) {
            val ph = ((t + k * 2.35f) % 9.4f) / 9.4f
            if (ph > 0.16f) continue
            // slow in (180 ms), hold, long fade: never a hard flash
            val a = when { ph < 0.02f -> ph / 0.02f; ph < 0.05f -> 1f; else -> 1f - (ph - 0.05f) / 0.11f } * 0.55f
            line.color = ca(a * 0.22f, 0x7FB8FF); line.strokeWidth = 7f * d; cv.drawPath(paths[k], line)
            line.color = ca(a, 0xCFE6FF); line.strokeWidth = 1.5f * d; cv.drawPath(paths[k], line)
        }
        line.strokeWidth = 1f * d
        for (i in 0 until 5) {
            val y = nums2[i * 3 + 1] * H; val x = ((nums2[i * 3] + t * 0.015f * nums2[i * 3 + 2]) % 1.4f - 0.2f) * W
            line.color = ca(0.13f * wave(t, 8f, nums2[i * 3]), 0xE0E6F2); cv.drawLine(x, y, x + W * 0.22f, y, line)
        }
    }

    // ── Magneto · Magnetic Field ──
    private fun buildMagnetic() {
        val wide = W > H * 0.9f
        val nx = if (wide) W * 0.3f else W / 2; val ny = if (wide) H * 0.5f else H * 0.3f
        val sx = if (wide) W * 0.7f else W / 2; val sy = if (wide) H * 0.5f else H * 0.72f
        val ax = sx - nx; val ay = sy - ny; val al = hypot(ax, ay); val qx = -ay / al; val qy = ax / al
        nums2 = floatArrayOf(nx, ny, sx, sy)
        val lines = 13; nums = FloatArray(lines * 32 * 2)
        for (k in -6..6) {
            val off = (if (k < 0) -1 else 1) * abs(k).toFloat().pow(1.25f) * 0.075f * m
            val c1x = nx + ax * 0.08f + qx * off * 1.4f; val c1y = ny + ay * 0.08f + qy * off * 1.4f
            val c2x = sx - ax * 0.08f + qx * off * 1.4f; val c2y = sy - ay * 0.08f + qy * off * 1.4f
            val p = Path(); p.moveTo(nx, ny); p.cubicTo(c1x, c1y, c2x, c2y, sx, sy); paths += p
            val li = k + 6
            for (s in 0 until 32) {
                val u = s / 31f; val v = 1 - u
                nums[(li * 32 + s) * 2] = v * v * v * nx + 3 * v * v * u * c1x + 3 * v * u * u * c2x + u * u * u * sx
                nums[(li * 32 + s) * 2 + 1] = v * v * v * ny + 3 * v * v * u * c1y + 3 * v * u * u * c2y + u * u * u * sy
            }
        }
    }

    private fun magnetic(cv: Canvas, t: Float) {
        val nx = nums2[0]; val ny = nums2[1]; val sx = nums2[2]; val sy = nums2[3]
        cv.save(); cv.rotate(sin(t * 0.1f) * 3f, (nx + sx) / 2, (ny + sy) / 2)
        glow.draw(cv, nx, ny, 0.2f * m, 0xFF5FA8, 0.22f + 0.15f * wave(t, 4f))
        glow.draw(cv, sx, sy, 0.2f * m, 0x9B6BFF, 0.22f + 0.15f * wave(t, 4f, 0.5f))
        line.strokeWidth = 1.2f * d; line.color = ca(0.15f, 0xB07CE0)
        for (p in paths) cv.drawPath(p, line)
        for (i in paths.indices) {
            pm.setPath(paths[i], false); val len = pm.length
            val pos = ((t * 0.16f + i * 0.137f) % 1f) * len
            scratch.reset(); pm.getSegment(max(0f, pos - len * 0.09f), pos, scratch, true)
            line.color = ca(0.12f, 0xB27CFF); line.strokeWidth = 7f * d; cv.drawPath(scratch, line)
            line.color = ca(0.6f, 0xD8ADFF); line.strokeWidth = 2.2f * d; cv.drawPath(scratch, line)
        }
        for (q in 0 until 30) {
            val li = q % paths.size; val u = ((t * (0.05f + (q % 5) * 0.012f) + q * 0.173f) % 1f) * 31f
            val s0 = u.toInt().coerceAtMost(30); val fr = u - s0; val o = (li * 32 + s0) * 2
            val x = lerp(nums[o], nums[o + 2], fr); val y = lerp(nums[o + 1], nums[o + 3], fr)
            fill.color = ca(0.65f * sin(u / 31f * PI.toFloat()), 0xE6DAF5); cv.drawCircle(x, y, 1.7f * d, fill)
        }
        fill.color = ca(0.8f, 0xFFD0E4); cv.drawCircle(nx, ny, 4f * d, fill)
        fill.color = ca(0.8f, 0xD9C6FF); cv.drawCircle(sx, sy, 4f * d, fill)
        cv.restore()
    }

    // ── Cyclops · Optic Energy ──
    private fun buildOptic() {
        val by = H * 0.36f; val band = 44f * d
        shaders += LinearGradient(0f, by - band, 0f, by + band, intArrayOf(0x00FF3B4A, ca(0.5f, 0xFF3B4A), 0x00FF3B4A), null, Shader.TileMode.CLAMP)
        shaders += LinearGradient(0f, 0f, 1f, 0f, intArrayOf(0x00FF6A6A, ca(0.9f, 0xFF7A7A), ca(1f, 0xFFD6D6)), floatArrayOf(0f, 0.85f, 1f), Shader.TileMode.CLAMP)
        val v = Path(); val g = 26f * d
        v.moveTo(W * 0.02f, by); v.lineTo(W * 0.1f, by - g); v.lineTo(W * 0.9f, by - g); v.lineTo(W * 0.98f, by)
        v.lineTo(W * 0.9f, by + g); v.lineTo(W * 0.1f, by + g); v.close()
        for (side in 0..1) {
            val x = if (side == 0) W * 0.14f else W * 0.86f; val dir = if (side == 0) 1f else -1f
            v.moveTo(x, by - g * 1.6f); v.lineTo(x + dir * 14f * d, by - g * 2.1f); v.lineTo(x + dir * 60f * d, by - g * 2.1f)
            v.moveTo(x, by + g * 1.6f); v.lineTo(x + dir * 14f * d, by + g * 2.1f); v.lineTo(x + dir * 60f * d, by + g * 2.1f)
        }
        paths += v
        nums = FloatArray(8 * 3)
        for (i in 0 until 8) { nums[i * 3] = (r01() - 0.5f) * 0.55f; nums[i * 3 + 1] = 0.04f + 0.06f * r01(); nums[i * 3 + 2] = r01() }
    }

    private fun optic(cv: Canvas, t: Float) {
        val by = H * 0.36f; val band = 44f * d; val inten = 0.65f + 0.35f * wave(t, 4.2f)
        glow.draw(cv, W / 2, by, W * 0.55f, 0xFF2D3D, 0.13f * inten)
        fill.shader = shaders[0]; fill.alpha = (inten * 255).toInt(); cv.drawRect(0f, by - band, W, by + band, fill); fill.shader = null; fill.alpha = 255
        line.color = ca(0.85f * inten, 0xFF5A64); line.strokeWidth = 2.2f * d; cv.drawLine(0f, by, W, by, line)
        line.color = ca(0.55f * inten, 0xFFD0D3); line.strokeWidth = 0.8f * d; cv.drawLine(0f, by, W, by, line)
        line.color = ca(0.2f, 0xF9D875); line.strokeWidth = 1.2f * d; cv.drawPath(paths[0], line)
        val sh = shaders[1]
        for (i in 0 until 8) {
            val y = by + nums[i * 3] * H; val len = W * 0.22f
            val x = ((nums[i * 3 + 2] + t * nums[i * 3 + 1]) % 1.4f - 0.25f) * W
            mtx.setScale(len, 1f); mtx.postTranslate(x, 0f); sh.setLocalMatrix(mtx)
            line.shader = sh; line.alpha = 70; line.strokeWidth = 1.2f * d
            cv.drawLine(x, y, x + len, y, line)
        }
        line.shader = null; line.alpha = 255
    }

    // ── Black Panther · Vibranium Pulse ──
    private fun buildVibranium() {
        val s = 66f * d; val hh = s * sqrt(3f) / 2f
        val rows = ceil(H / hh).toInt() + 1; val cols = ceil(W / s).toInt() + 2
        val lat = Path(); val picks = ArrayList<Float>()
        for (r in 0..rows) for (c in -1..cols) {
            val ox = c * s + (if (r % 2 == 1) s / 2 else 0f); val oy = r * hh
            lat.moveTo(ox, oy); lat.lineTo(ox + s, oy); lat.lineTo(ox + s / 2, oy + hh); lat.close()
            if (r01() < 0.035f && picks.size < 16 * 3) { picks.add(ox); picks.add(oy); picks.add(r01() * 6f) }
        }
        paths += lat
        nums = picks.toFloatArray(); nums2 = floatArrayOf(s, hh)
        shaders += RadialGradient(0f, 0f, 1f, intArrayOf(0x00C9A1FF, 0x00C9A1FF, ca(0.9f, 0xC9A1FF), 0x00C9A1FF), floatArrayOf(0f, 0.8f, 0.92f, 1f), Shader.TileMode.CLAMP)
    }

    private fun vibranium(cv: Canvas, t: Float) {
        line.strokeWidth = 1f * d; line.color = ca(0.09f, 0x8F7AB8); cv.drawPath(paths[0], line)
        val diag = hypot(W, H); val sh = shaders[0]
        for (k in 0..1) {
            val ph = ((t + k * 3.5f) % 7f) / 7f
            val sxp = if (k == 0) W * 0.3f else W * 0.7f; val syp = if (k == 0) H * 0.25f else H * 0.75f
            val r = max(1f, ph * diag * 1.05f)
            mtx.setScale(r, r); mtx.postTranslate(sxp, syp); sh.setLocalMatrix(mtx)
            line.shader = sh; line.strokeWidth = 1.8f * d; line.alpha = ((1f - ph) * 230).toInt()
            cv.drawPath(paths[0], line)
            glow.draw(cv, sxp, syp, 0.25f * m, 0x7B4FD0, 0.16f * (1f - ph))
        }
        line.shader = null; line.alpha = 255
        val s = nums2[0]; val hh = nums2[1]
        for (i in 0 until nums.size / 3) {
            val ph = ((t + nums[i * 3 + 2]) % 6f) / 6f
            if (ph > 0.4f) continue
            val a = sin(ph / 0.4f * PI.toFloat()).let { it * it }
            val ox = nums[i * 3]; val oy = nums[i * 3 + 1]
            scratch.reset(); scratch.moveTo(ox, oy); scratch.lineTo(ox + s, oy); scratch.lineTo(ox + s / 2, oy + hh); scratch.close()
            fill.color = ca(a * 0.1f, 0xC9A1FF); cv.drawPath(scratch, fill)
            line.color = ca(a * 0.7f, 0xD9BBFF); line.strokeWidth = 1.6f * d; cv.drawPath(scratch, line)
        }
    }

    // ── Doomsday · Multiversal Incursion (flagship) ──
    private fun buildIncursion() {
        shaders += SweepGradient(0f, 0f, intArrayOf(ca(1f, 0x7BE58F), ca(0.1f, 0x2E6B3A), ca(0.9f, 0xB4E7A0), ca(0.05f, 0x2E6B3A), ca(1f, 0x7BE58F)), null)
        shaders += SweepGradient(0f, 0f, intArrayOf(ca(1f, 0xE5D18A), ca(0.08f, 0x6B5A22), ca(0.9f, 0xFFE9A8), ca(0.05f, 0x6B5A22), ca(1f, 0xE5D18A)), null)
        val R = 0.3f * m
        val ticks = Path()
        for (i in 0 until 48) {
            val a = i * TAU / 48; val l = if (i % 4 == 0) 9f * d else 4.5f * d
            ticks.moveTo(cos(a) * R * 1.07f, sin(a) * R * 1.07f); ticks.lineTo(cos(a) * (R * 1.07f + l), sin(a) * (R * 1.07f + l))
        }
        paths += ticks
        nums = FloatArray(44 * 4)
        for (i in 0 until 44) { nums[i * 4] = r01() * TAU; nums[i * 4 + 1] = r01(); nums[i * 4 + 2] = 0.05f + 0.12f * r01(); nums[i * 4 + 3] = r01() }
    }

    private fun incursion(cv: Canvas, t: Float) {
        val cx = W / 2; val cy = H * 0.36f; val R = 0.3f * m
        val conv = 0.5f - 0.5f * cos(t / 24f * TAU)       // 0 → 1 → 0, loops cleanly
        val sep = R * (1.2f - 0.8f * conv)
        val x1 = cx - sep / 2; val x2 = cx + sep / 2
        glow.draw(cv, cx, cy, R * 2.3f, 0x2E4A1E, 0.22f + 0.25f * conv)
        // the overlap: a distorted pocket where both realities press together
        cv.save()
        scratch.reset(); scratch.addCircle(x1, cy, R, Path.Direction.CW); cv.clipPath(scratch)
        scratch2.reset(); scratch2.addCircle(x2, cy, R, Path.Direction.CW); cv.clipPath(scratch2)
        glow.draw(cv, cx, cy, R * 0.9f, 0xB4E7A0, 0.1f + 0.22f * conv)
        line.strokeWidth = 1.2f * d
        for (k in 0 until 6) {
            val fr = ((t * 0.22f + k / 6f) % 1f)
            line.color = ca((1f - fr) * 0.4f * (0.4f + 0.6f * conv), if (k % 2 == 0) 0xE5D18A else 0x8FE6AC)
            oval.set(cx - R * fr * 0.55f, cy - R * fr, cx + R * fr * 0.55f, cy + R * fr)
            cv.drawOval(oval, line)
        }
        cv.restore()
        for (ring in 0..1) {
            val x = if (ring == 0) x1 else x2
            cv.save(); cv.translate(x, cy); cv.rotate(if (ring == 0) t * 9f else -t * 14f)
            line.shader = shaders[ring]; line.alpha = 200; line.strokeWidth = R * 0.055f; cv.drawCircle(0f, 0f, R, line)
            line.shader = null
            val col = if (ring == 0) 0x8FE6AC else 0xE5D18A
            line.color = ca(0.35f, col); line.strokeWidth = 1.1f * d; cv.drawCircle(0f, 0f, R * 0.9f, line)
            line.color = ca(0.4f, col); cv.drawPath(paths[0], line)
            cv.restore()
        }
        for (i in 0 until 44) {
            val ang = nums[i * 4] + t * nums[i * 4 + 2] * (if (i % 2 == 0) 1 else -1)
            val rad = R * (0.25f + 1.15f * nums[i * 4 + 1])
            val x = cx + cos(ang) * rad * 1.35f; val y = cy + sin(ang) * rad * 0.7f + sin(t * 0.5f + i) * 6f * d
            fill.color = ca((0.3f + 0.4f * conv) * wave(t, 3f + nums[i * 4 + 3] * 3f, nums[i * 4 + 3]), if (i % 3 == 0) 0xE5D18A else 0xB4E7A0)
            cv.drawCircle(x, y, 1.5f * d, fill)
        }
    }

    // ── Iron Man · Arc Reactor ──
    private fun buildReactor() {
        val cx = W / 2; val cy = H * 0.34f; val R = 0.26f * m
        val tri = Path()
        for (k in 0 until 2) {
            val rr = R * if (k == 0) 0.44f else 0.3f
            for (j in 0..3) { val a = (90f + j * 120f) * TAU / 360f; if (j == 0) tri.moveTo(cos(a) * rr, sin(a) * rr) else tri.lineTo(cos(a) * rr, sin(a) * rr) }
        }
        paths += tri
        // circuit traces: from the ring, out, then straight to an edge (4 points each)
        nums = FloatArray(8 * 8)
        val traces = Path()
        for (k in 0 until 8) {
            val a = (22.5f + k * 45f) * TAU / 360f
            val x0 = cx + cos(a) * R * 1.18f; val y0 = cy + sin(a) * R * 1.18f
            val x1 = cx + cos(a) * R * 1.55f; val y1 = cy + sin(a) * R * 1.55f
            val horiz = k % 2 == 0
            val x2 = if (horiz) (if (cos(a) > 0) W + 4 else -4f) else x1; val y2 = if (horiz) y1 else (if (sin(a) > 0) H + 4 else -4f)
            val xm = if (horiz) lerp(x1, x2, 0.4f) else x1; val ym = if (horiz) y1 else lerp(y1, y2, 0.4f)
            floatArrayOf(x0, y0, x1, y1, xm, ym, x2, y2).copyInto(nums, k * 8)
            traces.moveTo(x0, y0); traces.lineTo(x1, y1); traces.lineTo(xm, ym); traces.lineTo(x2, y2)
        }
        paths += traces
        nums2 = FloatArray(32 * 3)
        for (i in 0 until 32) { nums2[i * 3] = r01(); nums2[i * 3 + 1] = r01(); nums2[i * 3 + 2] = r01() }
        shaders += LinearGradient(0f, 0f, 1f, 0f, intArrayOf(0x00FFFFFF, ca(0.1f, 0xFFFFFF), ca(0.06f, 0xF4CA78), 0x00F4CA78), floatArrayOf(0f, 0.45f, 0.6f, 1f), Shader.TileMode.CLAMP)
    }

    private fun reactor(cv: Canvas, t: Float) {
        val cx = W / 2; val cy = H * 0.34f; val R = 0.26f * m
        val pulse = wave(t, 3f)
        // metallic reflection sweeping across
        val ph = (t % 9f) / 9f
        if (ph < 0.5f) {
            val bw = W * 0.6f; val x = lerp(-bw, W + bw, ph / 0.5f)
            mtx.setScale(bw, 1f); mtx.postTranslate(x - bw / 2, 0f); mtx.postRotate(20f, x, H / 2); shaders[0].setLocalMatrix(mtx)
            fill.shader = shaders[0]; cv.drawRect(0f, 0f, W, H, fill); fill.shader = null
        }
        glow.draw(cv, cx, cy, R * 1.7f, 0x3FD4FF, 0.16f + 0.12f * pulse)
        line.strokeWidth = 1f * d; line.color = ca(0.15f, 0x6FC8E6); cv.drawPath(paths[1], line)
        for (k in 0 until 8) {
            val u = ((t * 0.12f + k * 0.17f) % 1f) * 3f; val sI = u.toInt().coerceAtMost(2); val fr = u - sI; val o = k * 8 + sI * 2
            glow.draw(cv, lerp(nums[o], nums[o + 2], fr), lerp(nums[o + 1], nums[o + 3], fr), 7f * d, 0x9BEAFF, 0.7f)
        }
        cv.save(); cv.translate(cx, cy)
        oval.set(-R, -R, R, R)
        cv.save(); cv.rotate(t * 10f)
        line.color = ca(0.5f, 0xF4CA78); line.strokeWidth = 3f * d
        for (i in 0 until 24) cv.drawArc(oval, i * 15f + 2f, 10f, false, line)
        cv.restore()
        oval.set(-R * 0.78f, -R * 0.78f, R * 0.78f, R * 0.78f)
        cv.save(); cv.rotate(-t * 16f)
        line.color = ca(0.55f, 0x9BEAFF); line.strokeWidth = 2f * d
        for (i in 0 until 6) cv.drawArc(oval, i * 60f, 40f, false, line)
        cv.restore()
        line.color = ca(0.2f, 0x9BEAFF); line.strokeWidth = 1f * d; cv.drawCircle(0f, 0f, R * 0.88f, line)
        line.color = ca(0.15f * (0.6f + 0.4f * pulse), 0x9BEAFF); line.strokeWidth = 9f * d; cv.drawPath(paths[0], line)
        line.color = ca(0.55f + 0.3f * pulse, 0xBFF3FF); line.strokeWidth = 2.4f * d; cv.drawPath(paths[0], line)
        cv.restore()
        glow.draw(cv, cx, cy, R * 0.32f, 0xDFFAFF, 0.5f + 0.3f * pulse)
        // golden nanotech particles assemble into a ring, then scatter again
        val cyc = (t % 10f) / 10f
        for (i in 0 until 32) {
            val sx = nums2[i * 3] * W; val sy = nums2[i * 3 + 1] * H
            val a = i * TAU / 32 + t * 0.2f; val rx = cx + cos(a) * R * 1.32f; val ry = cy + sin(a) * R * 1.32f
            val ex = W - sx; val ey = H - sy
            val x: Float; val y: Float
            when {
                cyc < 0.35f -> { val q = ease(cyc / 0.35f); x = lerp(sx, rx, q); y = lerp(sy, ry, q) }
                cyc < 0.6f -> { x = rx; y = ry }
                else -> { val q = ease((cyc - 0.6f) / 0.35f); x = lerp(rx, ex, q); y = lerp(ry, ey, q) }
            }
            val al = sin(cyc * PI.toFloat()) * 0.7f
            fill.color = ca(al, 0xF4CA78); cv.drawRect(x - 1.4f * d, y - 1.4f * d, x + 1.4f * d, y + 1.4f * d, fill)
        }
    }

}

// ───────────────────────────────────────────── tab closing ─────────────────────────────────────────────

/** A picture of the closing tab: a scaled software bitmap, or (if the view can't be drawn in software) its display list. */
private class Snap(val w: Float, val h: Float, private val bmp: Bitmap?, private val node: RenderNode?) {
    private val dst = RectF(0f, 0f, w, h)
    private val layer = Paint()
    private val tint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP) }
    private val bp = Paint(Paint.FILTER_BITMAP_FLAG)

    /** Draws the tab at 0,0..w,h with [alpha], optionally washed with [tintRgb] at [tintA]. */
    fun draw(cv: Canvas, alpha: Float, tintRgb: Int = 0, tintA: Float = 0f) {
        if (alpha <= 0.003f) return
        val a = (alpha.coerceIn(0f, 1f) * 255).toInt()
        val tinted = tintA > 0.003f
        if (tinted || node != null) { layer.alpha = a; cv.saveLayer(dst, layer) }
        if (bmp != null) { bp.alpha = if (tinted || node != null) 255 else a; cv.drawBitmap(bmp, null, dst, bp) }
        else if (node != null && cv.isHardwareAccelerated) cv.drawRenderNode(node)
        if (tinted) { tint.color = ca(tintA, tintRgb); cv.drawRect(dst, tint) }
        if (tinted || node != null) cv.restore()
    }

    fun release() { bmp?.recycle(); node?.discardDisplayList() }

    companion object {
        fun of(v: View): Snap? {
            val w = v.width; val h = v.height
            if (w <= 0 || h <= 0) return null
            val dp = v.resources.displayMetrics.density
            val r = 20f * dp
            try {
                // capped at 1280 px so a full-screen tab on the Fold stays a few MB
                val s = min(1f, 1280f / max(w, h))
                val b = Bitmap.createBitmap(max(1, (w * s).toInt()), max(1, (h * s).toInt()), Bitmap.Config.ARGB_8888)
                val c = Canvas(b); c.scale(s, s)
                val clip = Path().apply { addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), r, r, Path.Direction.CW) }
                c.clipPath(clip)
                v.draw(c)
                return Snap(w.toFloat(), h.toFloat(), b, null)
            } catch (_: Throwable) { }
            return try {
                val n = RenderNode("close-snap"); n.setPosition(0, 0, w, h)
                val rc = n.beginRecording(w, h); v.draw(rc); n.endRecording()
                Snap(w.toFloat(), h.toFloat(), null, n)
            } catch (_: Throwable) { null }
        }
    }
}

/** One effect: [draw] is called every frame with the progress 0..1; x/y/w/h are where the tab is in the window. */
private abstract class Closer(val s: Snap, val d: Float) {
    var x = 0f; var y = 0f; val w = s.w; val h = s.h; var hostW = 0f; var hostH = 0f
    val cx get() = x + w / 2
    val cy get() = y + h / 2
    val diag get() = hypot(w, h)
    val glow = Glows()
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    val path = Path(); val path2 = Path()
    val rect = RectF()
    val pm = PathMeasure()
    val rnd = java.util.Random(7)
    fun r01() = rnd.nextFloat()

    /** The tab, centred at its own centre plus (dx, dy), scaled, rotated (degrees). */
    fun tab(cv: Canvas, sx: Float, sy: Float, rot: Float, dx: Float, dy: Float, alpha: Float, tint: Int = 0, tintA: Float = 0f) {
        if (alpha <= 0.003f || abs(sx) < 0.001f || abs(sy) < 0.001f) return
        cv.save(); cv.translate(cx + dx, cy + dy); cv.rotate(rot); cv.scale(sx, sy); cv.translate(-w / 2, -h / 2)
        s.draw(cv, alpha, tint, tintA)
        cv.restore()
    }

    fun tabRect(inset: Float = 0f): RectF { rect.set(x + inset, y + inset, x + w - inset, y + h - inset); return rect }

    abstract fun draw(cv: Canvas, f: Float)
}

private class CloseDrawable(val c: Closer) : Drawable() {
    var f = 0f
    override fun draw(canvas: Canvas) { c.hostW = bounds.width().toFloat(); c.hostH = bounds.height().toFloat(); c.draw(canvas, f) }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

object MarvelClose {
    private val ms = mapOf("doom_magic" to 650L, "web_swing" to 480L, "elastic" to 420L, "force_field" to 550L, "flame_on" to 600L,
        "rock_break" to 620L, "timeline" to 600L, "bifrost" to 500L, "magnetic" to 500L, "optic" to 380L, "vibranium" to 480L,
        "incursion" to 700L, "arc_reactor" to 600L)

    fun handles(effect: String) = ms.containsKey(effect)

    /** Plays the effect over the whole window (so it can leave the tab's bounds), then calls [end] once. */
    fun run(v: View, effect: String, end: () -> Unit) {
        val host = v.rootView as? ViewGroup
        val snap = if (host != null && v.isAttachedToWindow) Snap.of(v) else null
        if (host == null || snap == null) { Ui.tvOff(v, end = end); return }
        val d = v.resources.displayMetrics.density
        val closer: Closer = when (effect) {
            "doom_magic" -> DoomJudgment(snap, d)
            "web_swing" -> WebSwing(snap, d)
            "elastic" -> ElasticSnap(snap, d)
            "force_field" -> PhaseOut(snap, d)
            "flame_on" -> Supernova(snap, d)
            "rock_break" -> RockBreak(snap, d)
            "timeline" -> TimelinePrune(snap, d)
            "bifrost" -> Bifrost(snap, d)
            "magnetic" -> MagneticCrush(snap, d)
            "optic" -> OpticBlast(snap, d)
            "vibranium" -> KineticRelease(snap, d)
            "incursion" -> RealityCollapse(snap, d)
            else -> RepulsorBlast(snap, d)
        }
        val at = IntArray(2); val hostAt = IntArray(2)
        fun locate() {
            if (!v.isAttachedToWindow) return   // keep the last place if the view went away mid-effect
            v.getLocationInWindow(at); host.getLocationInWindow(hostAt)
            closer.x = (at[0] - hostAt[0]).toFloat(); closer.y = (at[1] - hostAt[1]).toFloat()
        }
        locate()
        val dr = CloseDrawable(closer).apply { setBounds(0, 0, host.width, host.height) }
        v.animate().cancel(); v.isEnabled = false
        host.overlay.add(dr)
        v.alpha = 0f   // the overlay draws it from here on
        var finished = false
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms[effect] ?: 600L; interpolator = LinearInterpolator()
            addUpdateListener {
                locate()
                dr.setBounds(0, 0, host.width, host.height)   // the window can resize mid-effect (folding)
                dr.f = it.animatedValue as Float; dr.invalidateSelf()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) {
                    if (finished) return
                    finished = true
                    host.overlay.remove(dr); snap.release(); end()
                }
            })
            start()
        }
    }
}

// ── the 13 closing effects ──

private class DoomJudgment(s: Snap, d: Float) : Closer(s, d) {
    private val motes = FloatArray(12 * 2).also { for (i in 0 until 12) { it[i * 2] = r01() * TAU; it[i * 2 + 1] = 0.5f + r01() } }
    override fun draw(cv: Canvas, f: Float) {
        val e = ease(span(f, 0.3f, 0.85f))
        tab(cv, 1f - e, 1f - e, 25f * e, 0f, 0f, 1f, 0xC9D3CF, ease(span(f, 0f, 0.35f)) * 0.55f)
        val sa = ease(span(f, 0.05f, 0.3f)) * (1f - span(f, 0.85f, 1f))
        if (sa > 0f) {
            val rs = diag / 2 * 1.05f * (1f - 0.94f * e)
            cv.save(); cv.translate(cx, cy); cv.rotate(f * 240f)
            rect.set(-rs, -rs, rs, rs)
            val sweep = 360f * ease(span(f, 0.05f, 0.35f))
            line.color = ca(0.22f * sa, 0x4FE08F); line.strokeWidth = 7f * d; cv.drawArc(rect, 0f, sweep, false, line)
            line.color = ca(0.9f * sa, 0x6CFFA8); line.strokeWidth = 2f * d; cv.drawArc(rect, 0f, sweep, false, line)
            rect.set(-rs * 0.86f, -rs * 0.86f, rs * 0.86f, rs * 0.86f); line.strokeWidth = 1.3f * d; cv.drawArc(rect, 180f, sweep, false, line)
            val ha = span(f, 0.2f, 0.4f) * sa
            if (ha > 0f) {
                path.reset(); val r2 = rs * 0.8f
                for (k in 0..1) for (j in 0..3) { val a = (-90f + 180f * k + j * 120f) * TAU / 360f; if (j == 0) path.moveTo(cos(a) * r2, sin(a) * r2) else path.lineTo(cos(a) * r2, sin(a) * r2) }
                for (i in 0 until 12) { val a = i * TAU / 12; path.moveTo(cos(a) * rs * 0.88f, sin(a) * rs * 0.88f); path.lineTo(cos(a) * rs * 0.97f, sin(a) * rs * 0.97f) }
                line.color = ca(0.75f * ha, 0x8FE6AC); line.strokeWidth = 1.4f * d; cv.drawPath(path, line)
            }
            cv.restore()
        }
        val pa = ease(span(f, 0.7f, 0.82f)) * (1f - span(f, 0.86f, 1f))
        glow.draw(cv, cx, cy, 34f * d, 0x6CFFA8, pa)
        fill.color = ca(pa, 0xE8FFF0); cv.drawCircle(cx, cy, 3f * d, fill)
        val ma = span(f, 0.8f, 1f)
        if (ma > 0f) for (i in 0 until 12) {
            val r = 10f * d + 40f * d * ma * motes[i * 2 + 1]
            fill.color = ca((1f - ma) * 0.7f, 0x8FE6AC); cv.drawCircle(cx + cos(motes[i * 2]) * r, cy + sin(motes[i * 2]) * r, 1.6f * d, fill)
        }
    }
}

private class WebSwing(s: Snap, d: Float) : Closer(s, d) {
    private var ax = Float.NaN; private var ay = 0f; private var th0 = 0f; private var l0 = 0f
    private var lastX = 0f; private var lastY = 0f
    override fun draw(cv: Canvas, f: Float) {
        if (ax.isNaN()) {
            ax = if (cx < hostW / 2) hostW * 0.95f else hostW * 0.05f; ay = hostH * 0.02f
            th0 = atan2(cx - ax, cy - ay); l0 = hypot(cx - ax, cy - ay)
        }
        line.strokeWidth = 1.6f * d
        if (f < 0.18f) {
            val q = ease(f / 0.18f)
            val tx = x + w / 2; val ty = y
            tab(cv, 1f, 1f - 0.03f * q, 0f, 0f, 0f, 1f)
            line.color = ca(0.9f, 0xE6EAF0); cv.drawLine(tx, ty, lerp(tx, ax, q), lerp(ty, ay, q), line)
            return
        }
        val q = span(f, 0.18f, 0.88f); val e = q * q
        // ghost trail: red, then blue, a moment behind
        for (g in 2 downTo 0) {
            val eg = ((q - g * 0.07f).coerceAtLeast(0f)).let { it * it }
            val th = th0 * (1f - 1.6f * eg); val l = l0 * (1f - 0.55f * eg)
            val px = ax + sin(th) * l; val py = ay + cos(th) * l
            val sc = 1f - 0.85f * eg; val rot = (th0 - th) * 57.3f * 0.3f
            val al = (1f - ease(span(f, 0.7f, 0.88f))) * (if (g == 0) 1f else 0.18f / g)
            if (g == 0) { lastX = px - sin(th) * h * sc / 2; lastY = py - cos(th) * h * sc / 2 }
            tab(cv, sc, sc, rot, px - cx, py - cy, al, if (g == 1) 0xE8344A else 0x3A7BFF, if (g == 0) 0f else 0.6f)
        }
        val ra = 1f - span(f, 0.88f, 1f)
        val tx = if (f <= 0.88f) lastX else lerp(lastX, ax, ease(span(f, 0.88f, 1f)))
        val ty = if (f <= 0.88f) lastY else lerp(lastY, ay, ease(span(f, 0.88f, 1f)))
        line.color = ca(0.15f * ra, 0xFFFFFF); line.strokeWidth = 5f * d; cv.drawLine(ax, ay, tx, ty, line)
        line.color = ca(0.9f * ra, 0xE6EAF0); line.strokeWidth = 1.6f * d; cv.drawLine(ax, ay, tx, ty, line)
    }
}

private class ElasticSnap(s: Snap, d: Float) : Closer(s, d) {
    override fun draw(cv: Canvas, f: Float) {
        var sx: Float; var sy: Float
        when {
            f < 0.3f -> { val q = ease(f / 0.3f); sx = 1f + 0.4f * q; sy = 1f - 0.18f * q }
            f < 0.55f -> { val q = span(f, 0.3f, 0.55f); val o = 1f - (1f - q) * (1f - q); sx = lerp(1.4f, 0.8f, o); sy = lerp(0.82f, 1.12f, o) }
            else -> { val q = span(f, 0.55f, 0.88f); val e = q * q; sx = 0.8f * (1f - e); sy = 1.12f * (1f - e) }
        }
        val rim = 0.3f * sin(PI.toFloat() * span(f, 0f, 0.6f))
        tab(cv, sx, sy, 0f, 0f, 0f, 1f, 0x6FB4FF, rim)
        if (f < 0.55f) {
            // the rubbery edges
            val ew = w * sx / 2; val a = sin(PI.toFloat() * span(f, 0f, 0.55f))
            line.color = ca(0.6f * a, 0xB9E4FF); line.strokeWidth = 2f * d
            for (sgn in intArrayOf(-1, 1)) {
                path.reset(); path.moveTo(cx + sgn * ew, cy - h * sy / 2)
                path.quadTo(cx + sgn * (ew + 14f * d * a), cy, cx + sgn * ew, cy + h * sy / 2); cv.drawPath(path, line)
            }
        }
        val pa = ease(span(f, 0.7f, 0.82f)) * (1f - span(f, 0.84f, 1f))
        glow.draw(cv, cx, cy, 28f * d, 0x8FCBFF, pa)
        fill.color = ca(pa, 0xE8F5FF); cv.drawCircle(cx, cy, 2.6f * d, fill)
    }
}

private class PhaseOut(s: Snap, d: Float) : Closer(s, d) {
    private val band = LinearGradient(0f, 0f, 1f, 0f, intArrayOf(0x00A5F3FC, ca(0.6f, 0xA5F3FC), ca(0.85f, 0xE6FCFF), 0x00A5F3FC), floatArrayOf(0f, 0.45f, 0.55f, 1f), Shader.TileMode.CLAMP)
    private val m = android.graphics.Matrix()
    override fun draw(cv: Canvas, f: Float) {
        val bx = x - 0.3f * w + 1.6f * w * ease(span(f, 0f, 0.6f))
        val fadeAll = 1f - ease(span(f, 0.5f, 0.75f))
        cv.save(); cv.clipRect(max(x, bx), y, x + w, y + h); tab(cv, 1f, 1f, 0f, 0f, 0f, fadeAll); cv.restore()
        cv.save(); cv.clipRect(x, y, min(x + w, bx), y + h); tab(cv, 1f, 1f, 0f, 0f, 0f, 0.1f * fadeAll, 0xA5F3FC, 0.4f); cv.restore()
        val ba = 1f - span(f, 0.55f, 0.68f)
        if (ba > 0f) {
            val bw = w * 0.28f; m.setScale(bw, 1f); m.postTranslate(bx - bw / 2, 0f); band.setLocalMatrix(m)
            fill.shader = band; fill.alpha = (ba * 255).toInt()
            cv.save(); path.reset(); path.addRoundRect(tabRect(), 20f * d, 20f * d, Path.Direction.CW); cv.clipPath(path)
            cv.drawRect(bx - bw / 2, y, bx + bw / 2, y + h, fill); cv.restore()
            fill.shader = null; fill.alpha = 255
        }
        val oa = ease(span(f, 0.15f, 0.4f)) * (1f - ease(span(f, 0.6f, 0.85f)))
        line.color = ca(0.8f * oa, 0xA5F3FC); line.strokeWidth = 1.6f * d
        cv.drawRoundRect(tabRect(), 20f * d, 20f * d, line)
        for (k in 0..1) {
            val p = span(f, 0.6f + k * 0.08f, 1f)
            if (p <= 0f || p >= 1f) continue
            line.color = ca((1f - p) * 0.6f, 0xA5F3FC); line.strokeWidth = (1f + 2f * (1f - p)) * d
            cv.drawCircle(cx, cy, diag * 0.5f * (0.3f + 0.9f * ease(p)), line)
        }
    }
}

private class Supernova(s: Snap, d: Float) : Closer(s, d) {
    private val n = 36
    private val sp = FloatArray(n * 6).also { for (i in 0 until n) {
        it[i * 6] = r01(); it[i * 6 + 1] = r01(); it[i * 6 + 2] = 0.35f + 0.4f * r01()
        it[i * 6 + 3] = (r01() - 0.5f) * 120f * d; it[i * 6 + 4] = -(140f + 220f * r01()) * d; it[i * 6 + 5] = 1.4f + 1.4f * r01()
    } }
    override fun draw(cv: Canvas, f: Float) {
        val heat = span(f, 0f, 0.4f)
        val e = ease(span(f, 0.35f, 0.75f))
        glow.draw(cv, cx, cy - h * 0.1f * e, max(w, h) * 0.75f * (1f - 0.6f * e), 0xFFB45E, ease(span(f, 0.15f, 0.45f)) * 0.42f * (1f - span(f, 0.7f, 0.95f)))
        tab(cv, 1f - e, 1f - e, 0f, 0f, -h * 0.12f * e, 1f - span(f, 0.6f, 0.78f), mixRgb(0xE0301E, 0xFF8A2A, heat), 0.25f + 0.35f * heat)
        for (i in 0 until n) {
            val ts = sp[i * 6 + 2]; if (f < ts) continue
            val sc = 1f - ease(span(ts, 0.35f, 0.75f))
            val ox = cx + (sp[i * 6] - 0.5f) * w * sc; val oy = cy - h * 0.12f * (1f - sc) + (sp[i * 6 + 1] - 0.5f) * h * sc
            val age = (f - ts) * 0.6f; val life = ((f - ts) / (1f - ts)).coerceIn(0f, 1f)
            val px = ox + sp[i * 6 + 3] * age; val py = oy + sp[i * 6 + 4] * age - 180f * d * age * age
            val col = if (life < 0.4f) mixRgb(0xFFE29A, 0xFF9A3C, life / 0.4f) else mixRgb(0xFF9A3C, 0xB8281A, (life - 0.4f) / 0.6f)
            val a = 1f - life; val r = sp[i * 6 + 5] * d * (1f - 0.5f * life)
            fill.color = ca(a * 0.3f, col); cv.drawCircle(px, py, r * 2.6f, fill)
            fill.color = ca(a, col); cv.drawCircle(px, py, r, fill)
        }
    }
}

private class RockBreak(s: Snap, d: Float) : Closer(s, d) {
    private val frags = ArrayList<Path>()
    private val fd = FloatArray(9 * 5)        // centroid x, y, vx, vy, spin
    private val cracks = Path()
    private val dust = FloatArray(18 * 4)
    init {
        val gx = Array(4) { FloatArray(4) }; val gy = Array(4) { FloatArray(4) }
        for (i in 0..3) for (j in 0..3) {
            gx[i][j] = w * j / 3f + (if (j in 1..2) (r01() - 0.5f) * 0.3f * w / 3f else 0f)
            gy[i][j] = h * i / 3f + (if (i in 1..2) (r01() - 0.5f) * 0.3f * h / 3f else 0f)
        }
        for (i in 0..2) for (j in 0..2) {
            val p = Path(); p.moveTo(gx[i][j], gy[i][j]); p.lineTo(gx[i][j + 1], gy[i][j + 1]); p.lineTo(gx[i + 1][j + 1], gy[i + 1][j + 1]); p.lineTo(gx[i + 1][j], gy[i + 1][j]); p.close()
            frags += p
            val k = (i * 3 + j) * 5
            val mx = (gx[i][j] + gx[i][j + 1] + gx[i + 1][j + 1] + gx[i + 1][j]) / 4; val my = (gy[i][j] + gy[i][j + 1] + gy[i + 1][j + 1] + gy[i + 1][j]) / 4
            fd[k] = mx; fd[k + 1] = my
            fd[k + 2] = (mx - w / 2) / w * 320f * d * (0.7f + 0.6f * r01()); fd[k + 3] = -(40f + 110f * r01()) * d
            fd[k + 4] = (if (r01() < 0.5f) -1 else 1) * (60f + 160f * r01())
        }
        for (i in 1..2) { cracks.moveTo(gx[i][0], gy[i][0]); for (j in 1..3) cracks.lineTo(gx[i][j], gy[i][j]) }
        for (j in 1..2) { cracks.moveTo(gx[0][j], gy[0][j]); for (i in 1..3) cracks.lineTo(gx[i][j], gy[i][j]) }
        for (q in 0 until 18) { dust[q * 4] = gx[1 + q % 2][rnd.nextInt(4)]; dust[q * 4 + 1] = gy[1 + (q / 2) % 2][rnd.nextInt(4)]; dust[q * 4 + 2] = (r01() - 0.5f) * 50f * d; dust[q * 4 + 3] = 1.2f + 1.8f * r01() }
    }
    override fun draw(cv: Canvas, f: Float) {
        if (f < 0.28f) {
            val q = f / 0.28f; val shake = sin(f * 90f) * 2.2f * d * q
            tab(cv, 1f, 1f, 0f, shake, 0f, 1f)
            cv.save(); cv.translate(x + shake, y)
            path.reset(); path.addCircle(w / 2, h / 2, diag * 0.55f * ease(q), Path.Direction.CW); cv.clipPath(path)
            line.color = ca(0.35f, 0xFFB45E); line.strokeWidth = 4f * d; cv.drawPath(cracks, line)
            line.color = ca(0.9f, 0x1A120B); line.strokeWidth = 1.6f * d; cv.drawPath(cracks, line)
            cv.restore()
            return
        }
        val age = (f - 0.28f) * 0.62f; val g = 2400f * d
        val fa = 1f - ease(span(f, 0.68f, 1f))
        for (i in 0 until 9) {
            val k = i * 5
            val dx = fd[k + 2] * age; val dy = fd[k + 3] * age + 0.5f * g * age * age
            cv.save(); cv.translate(x + dx, y + dy); cv.rotate(fd[k + 4] * age, fd[k], fd[k + 1])
            cv.clipPath(frags[i]); s.draw(cv, fa)
            line.color = ca(0.6f * fa, 0x2A1A10); line.strokeWidth = 2f * d; cv.drawPath(frags[i], line)
            cv.restore()
        }
        val da = 1f - span(f, 0.3f, 0.95f)
        for (q in 0 until 18) {
            val px = x + dust[q * 4] + dust[q * 4 + 2] * age; val py = y + dust[q * 4 + 1] + 30f * d * age
            fill.color = ca(0.55f * da, 0xF5C997); cv.drawCircle(px, py, dust[q * 4 + 3] * d, fill)
        }
    }
}

private class TimelinePrune(s: Snap, d: Float) : Closer(s, d) {
    private val bits = FloatArray(40 * 5).also { for (i in 0 until 40) { it[i * 5] = r01(); it[i * 5 + 1] = r01() * 4f; it[i * 5 + 2] = 0.3f + 0.7f * r01(); it[i * 5 + 3] = r01(); it[i * 5 + 4] = (r01() - 0.5f) * 720f } }
    private val strands = FloatArray(6 * 3).also { for (i in 0 until 6) { it[i * 3] = r01(); it[i * 3 + 1] = (r01() - 0.5f); it[i * 3 + 2] = 60f + 70f * r01() } }
    private fun edgePoint(u: Float, side: Int, ix: Float, iy: Float, out: FloatArray) {
        val l = x + ix; val t = y + iy; val r = x + w - ix; val b = y + h - iy
        when (side) { 0 -> { out[0] = lerp(l, r, u); out[1] = t; out[2] = 0f; out[3] = -1f }
            1 -> { out[0] = r; out[1] = lerp(t, b, u); out[2] = 1f; out[3] = 0f }
            2 -> { out[0] = lerp(l, r, u); out[1] = b; out[2] = 0f; out[3] = 1f }
            else -> { out[0] = l; out[1] = lerp(t, b, u); out[2] = -1f; out[3] = 0f } }
    }
    private val pt = FloatArray(4)
    override fun draw(cv: Canvas, f: Float) {
        val q = ease(span(f, 0.25f, 0.85f)); val ix = w / 2 * q; val iy = h / 2 * q
        if (q < 1f) {
            cv.save(); path.reset(); path.addRoundRect(x + ix, y + iy, x + w - ix, y + h - iy, 18f * d, 18f * d, Path.Direction.CW); cv.clipPath(path)
            tab(cv, 1f, 1f, 0f, 0f, 0f, 1f); cv.restore()
            val ba = if (f < 0.25f) 0f else 0.8f * (1f - span(f, 0.75f, 0.9f))
            line.color = ca(ba * 0.3f, 0xEAD078); line.strokeWidth = 7f * d; cv.drawPath(path, line)
            line.color = ca(ba, 0xF5DE8A); line.strokeWidth = 1.8f * d; cv.drawPath(path, line)
        }
        val tr = ease(span(f, 0f, 0.3f)) * (1f - span(f, 0.25f, 0.4f))
        if (tr > 0f) {
            path2.reset(); path2.addRoundRect(tabRect(), 20f * d, 20f * d, Path.Direction.CW)
            pm.setPath(path2, true); val len = pm.length; path.reset(); pm.getSegment(0f, len * ease(span(f, 0f, 0.3f)), path, true)
            line.color = ca(0.3f * tr, 0xEAD078); line.strokeWidth = 7f * d; cv.drawPath(path, line)
            line.color = ca(tr, 0xFFE9A0); line.strokeWidth = 2.2f * d; cv.drawPath(path, line)
        }
        for (i in 0 until 40) {
            val born = 0.25f + 0.55f * bits[i * 5 + 2] * bits[i * 5]
            val life = span(f, born, born + 0.3f); if (life <= 0f || life >= 1f) continue
            val qb = ease(span(born, 0.25f, 0.85f))
            edgePoint(bits[i * 5 + 3], bits[i * 5 + 1].toInt().coerceIn(0, 3), w / 2 * qb, h / 2 * qb, pt)
            val dist = 50f * d * life * (0.5f + bits[i * 5 + 2])
            val px = pt[0] + pt[2] * dist; val py = pt[1] + pt[3] * dist - 10f * d * life
            cv.save(); cv.translate(px, py); cv.rotate(bits[i * 5 + 4] * life)
            fill.color = ca(1f - life, if (i % 3 == 0) 0x86D86A else 0xEAD078); cv.drawRect(-1.8f * d, -1.8f * d, 1.8f * d, 1.8f * d, fill)
            cv.restore()
        }
        val sa = span(f, 0.3f, 0.6f) * (1f - ease(span(f, 0.72f, 1f)))
        if (sa > 0f) for (i in 0 until 6) {
            edgePoint(strands[i * 3], i % 4, w / 2 * q, h / 2 * q, pt)
            val len = strands[i * 3 + 2] * d; val g = ease(span(f, 0.3f, 0.7f))
            val ex = pt[0] + pt[2] * len - pt[3] * len * strands[i * 3 + 1]; val ey = pt[1] + pt[3] * len + pt[2] * len * strands[i * 3 + 1]
            val cxp = (pt[0] + ex) / 2 + pt[3] * 20f * d; val cyp = (pt[1] + ey) / 2 - pt[2] * 20f * d
            path.reset(); path.moveTo(pt[0], pt[1])
            for (st in 1..8) { val u = g * st / 8f; val v = 1 - u; path.lineTo(v * v * pt[0] + 2 * v * u * cxp + u * u * ex, v * v * pt[1] + 2 * v * u * cyp + u * u * ey) }
            line.color = ca(0.75f * sa, if (i % 2 == 0) 0xEAD078 else 0x8FE07A); line.strokeWidth = 1.4f * d; cv.drawPath(path, line)
        }
    }
}

private class Bifrost(s: Snap, d: Float) : Closer(s, d) {
    private val rainbow = LinearGradient(0f, 0f, 1f, 0f,
        intArrayOf(0x00EF4444, ca(0.8f, 0xEF4444), ca(0.8f, 0xF97316), ca(0.8f, 0xEAB308), ca(0.85f, 0xFFFFFF), ca(0.8f, 0x22C55E), ca(0.8f, 0x3B82F6), ca(0.8f, 0xA855F7), 0x00A855F7),
        null, Shader.TileMode.CLAMP)
    private val m = android.graphics.Matrix()
    private val motes = FloatArray(14 * 2).also { for (i in 0 until 14) { it[i * 2] = r01() - 0.5f; it[i * 2 + 1] = r01() } }
    override fun draw(cv: Canvas, f: Float) {
        val bw = w * 0.55f * ease(span(f, 0f, 0.25f)) * (1f - ease(span(f, 0.65f, 1f)))
        val bottom = y + h * 1.05f
        if (bw > 0.5f) {
            m.setScale(bw, 1f); m.postTranslate(cx - bw / 2, 0f); rainbow.setLocalMatrix(m)
            fill.shader = rainbow; fill.alpha = (0.55f * 255).toInt(); cv.drawRect(cx - bw / 2, 0f, cx + bw / 2, bottom, fill)
            fill.shader = null; fill.alpha = 255
            fill.color = ca(0.3f, 0xF2F7FF); cv.drawRect(cx - bw * 0.09f, 0f, cx + bw * 0.09f, bottom, fill)
            for (i in 0 until 14) {
                val yy = bottom - ((motes[i * 2 + 1] + f * 1.6f) % 1f) * bottom
                fill.color = ca(0.6f, 0xFFFFFF); cv.drawCircle(cx + motes[i * 2] * bw * 0.8f, yy, 1.5f * d, fill)
            }
        }
        val e = ease(span(f, 0.15f, 0.7f))
        tab(cv, lerp(1f, 0.12f, e), lerp(1f, 0.7f, e), 0f, 0f, -h * 0.7f * e, 1f - ease(span(f, 0.45f, 0.72f)), 0xDDEBFF, 0.45f * e)
    }
}

private class MagneticCrush(s: Snap, d: Float) : Closer(s, d) {
    override fun draw(cv: Canvas, f: Float) {
        val e = ease(span(f, 0.2f, 0.7f)); val g = ease(span(f, 0.65f, 0.85f))
        var sx = 1f - 0.9f * e; var sy = 1f - 0.1f * e + 0.06f * sin(e * PI.toFloat() * 3f) * (1f - e)
        sx *= 1f - 0.5f * g; sy *= 1f - g
        val ga = ease(span(f, 0f, 0.3f)) * (1f - span(f, 0.75f, 0.9f))
        if (ga > 0f) for (sgn in intArrayOf(-1, 1)) {
            val ex = cx + sgn * w * sx / 2
            for (k in 1..4) {
                path.reset(); path.moveTo(ex, cy - h * 0.12f * k * sy)
                path.quadTo(ex + sgn * 16f * d * k * (0.6f + 0.4f * ga), cy, ex, cy + h * 0.12f * k * sy)
                line.color = ca(ga * (0.7f - k * 0.12f), if (k % 2 == 0) 0xFFA8C8 else 0xB27CFF); line.strokeWidth = 1.6f * d; cv.drawPath(path, line)
            }
            glow.draw(cv, ex, cy, 30f * d, 0xB27CFF, 0.5f * ga)
        }
        cv.save(); cv.translate(cx, cy); cv.skew(0.12f * sin(f * PI.toFloat() * 6f) * (1f - e) * e, 0f); cv.translate(-cx, -cy)
        tab(cv, sx, sy, 0f, 0f, 0f, 1f - g, 0x9B5BFF, 0.4f * e)
        cv.restore()
        val c = ease(span(f, 0.6f, 0.8f)) * (1f - ease(span(f, 0.85f, 1f)))
        glow.draw(cv, cx, cy, 36f * d * (0.4f + 0.6f * c), 0xC07CFF, c)
        fill.color = ca(c, 0xF1E6FF); cv.drawCircle(cx, cy, 3.5f * d, fill)
    }
}

private class OpticBlast(s: Snap, d: Float) : Closer(s, d) {
    private val band = LinearGradient(0f, 0f, 1f, 0f, intArrayOf(0x00FF3B4A, ca(0.75f, 0xFF3B4A), ca(0.9f, 0xFFB2B7), 0x00FF3B4A), floatArrayOf(0f, 0.5f, 0.6f, 1f), Shader.TileMode.CLAMP)
    private val m = android.graphics.Matrix()
    override fun draw(cv: Canvas, f: Float) {
        val e = ease(span(f, 0.25f, 0.62f)); val minY = (2.5f * d / h).coerceAtMost(0.05f)
        if (f < 0.62f) {
            tab(cv, 1f + 0.04f * e, 1f - e * (1f - minY), 0f, 0f, 0f, 1f, 0xFF3B4A, 0.5f * e)
            val sw = ease(span(f, 0f, 0.35f))
            if (sw < 1f && f < 0.4f) {
                val bx = x + w * sw; val bw = w * 0.22f
                cv.save(); cv.clipRect(x, y, x + w, y + h)
                fill.color = ca(0.18f, 0xFF3B4A); cv.drawRect(x, y, bx, y + h, fill)
                m.setScale(bw, 1f); m.postTranslate(bx - bw / 2, 0f); band.setLocalMatrix(m)
                fill.shader = band; cv.drawRect(bx - bw / 2, y, bx + bw / 2, y + h, fill); fill.shader = null
                cv.restore()
            }
        }
        val l = span(f, 0.55f, 1f)
        if (l > 0f) {
            val lw = w * 1.04f * (1f - ease(span(f, 0.62f, 0.95f))); val a = 1f - span(f, 0.8f, 1f)
            glow.draw(cv, cx, cy, max(lw * 0.45f, 8f * d), 0xFF4D5A, 0.35f * a)
            line.color = ca(0.3f * a, 0xFF3B4A); line.strokeWidth = 7f * d; cv.drawLine(cx - lw / 2, cy, cx + lw / 2, cy, line)
            line.color = ca(a, 0xFFD0D3); line.strokeWidth = 2f * d; cv.drawLine(cx - lw / 2, cy, cx + lw / 2, cy, line)
        }
    }
}

private class KineticRelease(s: Snap, d: Float) : Closer(s, d) {
    private val pos = FloatArray(2)
    override fun draw(cv: Canvas, f: Float) {
        val q = ease(span(f, 0f, 0.45f)); val vanish = ease(span(f, 0.42f, 0.62f))
        val sc = 1f - 0.06f * q
        tab(cv, sc, sc, 0f, 0f, 0f, 1f - vanish, 0x8B5CF6, 0.25f * q)
        val ea = q * (1f - vanish)
        if (ea > 0f) {
            val iw = w * (1f - sc) / 2; val ih = h * (1f - sc) / 2
            rect.set(x + iw, y + ih, x + w - iw, y + h - ih)
            line.color = ca(0.18f * ea, 0x8B5CF6); line.strokeWidth = 10f * d; cv.drawRoundRect(rect, 20f * d, 20f * d, line)
            line.color = ca((0.3f + 0.5f * q) * (1f - vanish), 0xC9A1FF); line.strokeWidth = (1.5f + 2.5f * q) * d; cv.drawRoundRect(rect, 20f * d, 20f * d, line)
            path2.reset(); path2.addRoundRect(rect, 20f * d, 20f * d, Path.Direction.CW); pm.setPath(path2, true); val len = pm.length
            for (i in 0 until 12) {
                pm.getPosTan(((i / 12f + f * 0.8f) % 1f) * len, pos, null)
                path.reset(); path.moveTo(pos[0], pos[1] - 4f * d); path.lineTo(pos[0] + 3.5f * d, pos[1] + 2.5f * d); path.lineTo(pos[0] - 3.5f * d, pos[1] + 2.5f * d); path.close()
                fill.color = ca(ea, 0xE0C9FF); cv.drawPath(path, fill)
            }
        }
        for (k in 0..1) {
            val p = span(f, 0.42f + k * 0.12f, 1f); if (p <= 0f || p >= 1f) continue
            val r = diag / 2 * (0.4f + 1.2f * ease(p))
            glow.draw(cv, cx, cy, r, 0x8B5CF6, 0.16f * (1f - p))
            line.color = ca(0.7f * (1f - p), 0xC9A1FF); line.strokeWidth = (6f * (1f - p) + 1f) * d; cv.drawCircle(cx, cy, r, line)
        }
    }
}

private class RealityCollapse(s: Snap, d: Float) : Closer(s, d) {
    private val parts = FloatArray(24 * 3).also { for (i in 0 until 24) { it[i * 3] = r01() * TAU; it[i * 3 + 1] = 0.5f + 0.6f * r01(); it[i * 3 + 2] = r01() } }
    override fun draw(cv: Canvas, f: Float) {
        val e = ease(span(f, 0.15f, 0.82f)); val r0 = diag / 2; val n = 7
        val ta = 1f - ease(span(f, 0.7f, 0.85f))
        if (ta > 0f) for (k in 0 until n) {
            val rin = r0 * k / n; val rout = r0 * (k + 1) / n + 1f; val fr = (k + 0.5f) / n
            val sc = (1f - e).pow(1f + fr); if (sc < 0.002f) continue
            cv.save(); cv.translate(cx, cy); cv.rotate(e * (120f * (1f - fr) + 12f)); cv.scale(sc, sc)
            path.reset(); path.fillType = Path.FillType.EVEN_ODD
            path.addCircle(0f, 0f, rout, Path.Direction.CW); if (rin > 0f) path.addCircle(0f, 0f, rin, Path.Direction.CW)
            cv.clipPath(path); cv.translate(-w / 2, -h / 2); s.draw(cv, ta, 0x2E4A1E, 0.35f * e)
            cv.restore()
        }
        // the rift itself
        val open = ease(span(f, 0f, 0.25f)) * (1f - ease(span(f, 0.8f, 0.95f)))
        if (open > 0f) {
            val hr = h * 0.75f * open; val wr = (8f * d + 0.16f * w * ease(span(f, 0.15f, 0.6f))) * open
            path2.reset(); path2.fillType = Path.FillType.WINDING
            path2.moveTo(cx, cy - hr / 2); path2.quadTo(cx + wr, cy, cx, cy + hr / 2); path2.quadTo(cx - wr, cy, cx, cy - hr / 2); path2.close()
            glow.draw(cv, cx, cy, hr * 0.6f, 0x8FE6AC, 0.35f * open)
            fill.color = ca(0.95f * open, 0x050804); cv.drawPath(path2, fill)
            line.color = ca(0.35f * open, 0xE5D18A); line.strokeWidth = 6f * d; cv.drawPath(path2, line)
            line.color = ca(0.95f * open, 0xB4E7A0); line.strokeWidth = 1.6f * d; cv.drawPath(path2, line)
        }
        val pa = sin(PI.toFloat() * span(f, 0.1f, 0.9f))
        if (pa > 0f) for (i in 0 until 24) {
            val rr = r0 * parts[i * 3 + 1] * (1f - 0.92f * e); val ang = parts[i * 3] + f * 7f
            fill.color = ca(pa * 0.85f, if (i % 2 == 0) 0xE5D18A else 0x8FE6AC)
            cv.drawCircle(cx + cos(ang) * rr, cy + sin(ang) * rr * 0.8f, 1.8f * d, fill)
        }
        val p = span(f, 0.82f, 1f)
        if (p > 0f && p < 1f) { line.color = ca((1f - p) * 0.5f, 0xB4E7A0); line.strokeWidth = 1.5f * d; cv.drawCircle(cx, cy, 10f * d + r0 * 0.5f * ease(p), line) }
    }
}

private class RepulsorBlast(s: Snap, d: Float) : Closer(s, d) {
    private val nano = FloatArray(30 * 4).also { for (i in 0 until 30) { it[i * 4] = r01() * TAU; it[i * 4 + 1] = (60f + 140f * r01()); it[i * 4 + 2] = (r01() - 0.5f) * 0.8f; it[i * 4 + 3] = r01() * 360f } }
    private var lx = Float.NaN; private var ly = 0f
    override fun draw(cv: Canvas, f: Float) {
        val q = ease(span(f, 0f, 0.25f)); val ig = span(f, 0.25f, 0.42f)
        val e = span(f, 0.42f, 0.75f).let { it * it }
        val ty = -h * 1.2f * e; val sc = 1f - 0.6f * e
        tab(cv, sc, sc, -10f * e, 0f, ty, 1f - ease(span(f, 0.6f, 0.78f)), 0xCFF6FF, 0.35f * sin(PI.toFloat() * span(f, 0.2f, 0.5f)))
        if (f < 0.42f) {
            glow.draw(cv, cx, cy, 52f * d * q, 0x9BEAFF, 0.6f * q * (1f - ig))
            if (q > 0f) {
                cv.save(); cv.translate(cx, cy); cv.rotate(f * 300f)
                path.reset(); val r = 14f * d * q
                for (j in 0..3) { val a = (90f + j * 120f) * TAU / 360f; if (j == 0) path.moveTo(cos(a) * r, sin(a) * r) else path.lineTo(cos(a) * r, sin(a) * r) }
                line.color = ca(0.9f * (1f - ig), 0xDFFAFF); line.strokeWidth = 2f * d; cv.drawPath(path, line)
                cv.restore()
            }
        }
        if (ig > 0f && ig < 1f) glow.draw(cv, cx, cy, 50f * d + max(w, h) * 0.45f * ease(ig), 0x9BEAFF, 0.42f * (1f - ig))
        if (f >= 0.42f && f < 0.8f) glow.draw(cv, cx, cy + ty + h * sc / 2, 30f * d, 0x7FE4FF, 0.5f * (1f - span(f, 0.6f, 0.8f)))
        if (f >= 0.6f) {
            if (lx.isNaN()) { lx = cx; ly = cy + ty }
            val p = span(f, 0.6f, 1f)
            for (i in 0 until 30) {
                val dist = nano[i * 4 + 1] * d * ease(p)
                val px = lx + cos(nano[i * 4]) * dist; val py = ly + sin(nano[i * 4]) * dist + nano[i * 4 + 2] * 40f * d * p
                cv.save(); cv.translate(px, py); cv.rotate(nano[i * 4 + 3] + p * 180f)
                fill.color = ca(1f - p, if (i % 3 == 0) 0x9BEAFF else 0xF4CA78); cv.drawRect(-1.6f * d, -1.6f * d, 1.6f * d, 1.6f * d, fill)
                cv.restore()
            }
        }
    }
}
