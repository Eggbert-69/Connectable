package com.eggbert.worldwideegg

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.TextView

/** Shared liquid-glass look (matches Eggclock / Eggiku). */
object Ui {
    val MONO: Typeface = Typeface.MONOSPACE
    val MONO_BOLD: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    const val TEXT = Color.WHITE
    val SOFT = Color.parseColor("#E6F2E8DA")
    val LABEL = Color.parseColor("#F0C890")
    val bounce = OvershootInterpolator(1.4f)
    val softBounce = OvershootInterpolator(0.8f)

    fun dp(c: Context, v: Float) = (v * c.resources.displayMetrics.density)
    fun dpi(c: Context, v: Int) = dp(c, v.toFloat()).toInt()

    /** Tinted glass: warm amber into deep olive, with a top sheen and a light edge. */
    fun glass(c: Context, radiusDp: Float, alpha: Int = 0xE0): LayerDrawable {
        val r = dp(c, radiusDp)
        fun a(hex: String) = (alpha shl 24) or (Color.parseColor(hex) and 0xFFFFFF)
        val base = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(a("#3A2A1A"), a("#34301E"), a("#20261B"))).apply { cornerRadius = r }
        val sheen = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#26FFF4E0"), Color.parseColor("#00FFF4E0"))).apply { cornerRadius = r }
        val edge = GradientDrawable().apply {
            cornerRadius = r; setColor(Color.TRANSPARENT); setStroke(dpi(c, 1), Color.parseColor("#59FFF1DC"))
        }
        return LayerDrawable(arrayOf(base, sheen, edge)).apply {
            setLayerInsetBottom(1, 0)
        }
    }

    fun chip(c: Context, color: Int = Color.parseColor("#33FFF1DC"), radiusDp: Float = 18f) = GradientDrawable().apply {
        cornerRadius = dp(c, radiusDp); setColor(color)
    }

    fun text(c: Context, s: CharSequence, size: Float, bold: Boolean = false, color: Int = TEXT) = TextView(c).apply {
        text = s; textSize = size; typeface = if (bold) MONO_BOLD else MONO; setTextColor(color)
        setShadowLayer(4f, 0f, 1f, Color.parseColor("#66000000"))
    }

    /** Little coloured letter bubble standing in for a site icon. */
    fun siteBubble(c: Context, url: String, sizeDp: Int): TextView {
        val h = host(url)
        val letter = h.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "•"
        val hues = intArrayOf(0xFFB5643C.toInt(), 0xFF8A6A2E.toInt(), 0xFF5F7A3E.toInt(), 0xFF3E6F6A.toInt(),
            0xFF6A4C7A.toInt(), 0xFF8A3E4E.toInt(), 0xFF73391D.toInt(), 0xFF46607E.toInt())
        val color = hues[(h.hashCode() and 0x7fffffff) % hues.size]
        return TextView(c).apply {
            text = letter; textSize = sizeDp * 0.42f; typeface = MONO_BOLD; setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(color); setStroke(dpi(c, 1), Color.parseColor("#66FFFFFF"))
            }
            val px = dpi(c, sizeDp)
            layoutParams = android.widget.LinearLayout.LayoutParams(px, px)
        }
    }

    /** Pressed-state squish with a little jiggle when it settles. */
    fun squish(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.93f).scaleY(0.93f).setDuration(90).setInterpolator(null).start()
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(bounce).start()
            }
            false
        }
    }
}
