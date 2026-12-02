package com.eggbert.worldwideegg

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.TextView

/** A colour theme. Most of these come from Eggiku's theme studio so the apps match. */
data class Theme(
    val id: String, val name: String,
    val glassA: Int, val glassB: Int, val glassC: Int,  // glass gradient
    val accent: Int,                                     // buttons, highlights, progress
    val label: Int,                                      // small section labels
    val bg: Int,                                         // app background
)

object Themes {
    private fun c(hex: String) = Color.parseColor("#$hex")
    private fun t(id: String, name: String, a: String, b: String, cc: String, accent: String, label: String, bg: String) =
        Theme(id, name, c(a), c(b), c(cc), c(accent), c(label), c(bg))

    val all = listOf(
        t("garden", "Garden", "3A2A1A", "34301E", "20261B", "F0C890", "F0C890", "141210"),        // the original amber + olive
        t("espresso", "Espresso", "141210", "3A1C0E", "0C0B0A", "C27A4A", "E3B985", "000000"),
        t("mocha", "Mocha", "261E18", "4A2A10", "19120C", "FFB77F", "AED18D", "19120C"),
        t("inkpaper", "Ink & Paper", "201F1D", "3A1418", "121212", "FF5A5F", "D9C27A", "121212"),
        t("matcha", "Matcha Latte", "24291F", "2A3E18", "12150F", "A8D48A", "E8D6A8", "12150F"),
        t("ramen", "Ramen Night", "241C15", "4A2A08", "16120F", "F09A3E", "9CCB9A", "16120F"),
        t("sakura", "Sakura Drift", "302528", "4E2234", "1A1114", "FFB0C8", "B5D3A8", "1A1114"),
        t("aurora", "Aurora", "151C3A", "0A3A2C", "0B1022", "5EE6A8", "7FD4FF", "0B1022"),
        t("campfire", "Campfire", "231D1B", "4A2208", "141110", "FF8A3D", "FFD166", "141110"),
        t("bubbletea", "Bubble Tea", "2B2632", "3A2858", "17131C", "D3B6FF", "F2B8D0", "17131C"),
        t("pocketpixel", "Pocket Pixel", "172617", "254A25", "0F1A0F", "9BBC0F", "CADC9F", "0F1A0F"),
        t("frostbite", "Frostbite", "20282E", "0A3550", "0E1418", "A6D8FF", "C6E8F0", "0E1418"),
        t("thunderstorm", "Thunderstorm", "21262B", "3A3410", "111418", "FFE14D", "9EC9FF", "111418"),
    )

    fun byId(id: String) = all.firstOrNull { it.id == id } ?: all[0]
}

/** Shared liquid-glass look (matches Eggclock / Eggiku). */
object Ui {
    var theme: Theme = Themes.all[0]

    val MONO: Typeface = Typeface.MONOSPACE
    val MONO_BOLD: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    const val TEXT = Color.WHITE
    val SOFT = Color.parseColor("#F2EEE6DC")
    val LABEL get() = theme.label
    val ACCENT get() = theme.accent
    val bounce = OvershootInterpolator(1.4f)
    val softBounce = OvershootInterpolator(0.8f)

    fun dp(c: Context, v: Float) = (v * c.resources.displayMetrics.density)
    fun dpi(c: Context, v: Int) = dp(c, v.toFloat()).toInt()

    private fun withAlpha(color: Int, alpha: Int) = (alpha shl 24) or (color and 0xFFFFFF)

    /** Tinted glass in the current theme, with a top sheen and a light edge. Dark enough to read over white pages. */
    fun glass(c: Context, radiusDp: Float, alpha: Int = 0xEC): LayerDrawable {
        val r = dp(c, radiusDp)
        val th = theme
        val base = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(withAlpha(th.glassA, alpha), withAlpha(th.glassB, alpha), withAlpha(th.glassC, alpha))).apply { cornerRadius = r }
        val sheen = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#22FFF4E0"), Color.parseColor("#00FFF4E0"))).apply { cornerRadius = r }
        val edge = GradientDrawable().apply {
            cornerRadius = r; setColor(Color.TRANSPARENT); setStroke(dpi(c, 1), Color.parseColor("#4DFFF1DC"))
        }
        return LayerDrawable(arrayOf(base, sheen, edge))
    }

    fun chip(c: Context, color: Int = Color.parseColor("#2EFFF1DC"), radiusDp: Float = 18f) = GradientDrawable().apply {
        cornerRadius = dp(c, radiusDp); setColor(color)
    }

    fun selectedChip(c: Context, radiusDp: Float = 18f) = GradientDrawable().apply {
        cornerRadius = dp(c, radiusDp); setColor(withAlpha(theme.accent, 0x55)); setStroke(dpi(c, 1), theme.accent)
    }

    fun text(c: Context, s: CharSequence, size: Float, bold: Boolean = false, color: Int = TEXT) = TextView(c).apply {
        text = s; textSize = size; typeface = if (bold) MONO_BOLD else MONO; setTextColor(color)
        setShadowLayer(5f, 0f, 1f, Color.parseColor("#80000000"))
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
            layoutParams = LinearLayout.LayoutParams(px, px)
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

/** A vertical LinearLayout that never grows taller than [maxHeight] (so sheets stay on screen and scroll). */
class CappedColumn(c: Context) : LinearLayout(c) {
    var maxHeight = Int.MAX_VALUE
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = MeasureSpec.getSize(heightMeasureSpec)
        val mode = MeasureSpec.getMode(heightMeasureSpec)
        val cap = if (mode == MeasureSpec.UNSPECIFIED) maxHeight else minOf(size, maxHeight)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST))
    }
}
