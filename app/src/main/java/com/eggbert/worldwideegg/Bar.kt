package com.eggbert.worldwideegg

import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.hypot

/** Where the bar sits: its centre, as a share of the screen, so the spot survives folding and rotating. y: 0 = top, 1 = bottom. */
data class BarSpot(val x: Float = 0.5f, val y: Float = 1f) {
    /** In the lower half, menus and lists open upwards from it; in the upper half, downwards. */
    val low get() = y >= 0.5f
}

/** The space the bar can use, in pixels. [ime] is how far the keyboard reaches up from the bottom edge. */
class BarRoom(val w: Int, val h: Int, val top: Int, val bottom: Int, val ime: Int, val edge: Int, val gap: Int)

/** Turns a [BarSpot] into real positions and back. No Android views here, so it can be tested on its own. */
object BarMath {
    private fun minCy(r: BarRoom, barH: Int) = r.top + r.gap + barH / 2f
    private fun maxCy(r: BarRoom, barH: Int) = (r.h - r.bottom - r.gap - barH / 2f).coerceAtLeast(minCy(r, barH))

    /** Left edge for something [vw] wide centred on the spot, kept on the screen. */
    fun left(s: BarSpot, r: BarRoom, vw: Int): Float {
        val room = r.w - vw - r.edge
        return if (room <= r.edge) (r.w - vw) / 2f else (s.x * r.w - vw / 2f).coerceIn(r.edge.toFloat(), room.toFloat())
    }

    /** Top edge of the full bar. An open keyboard pushes it up, never down. */
    fun top(s: BarSpot, r: BarRoom, barH: Int): Float {
        val lo = minCy(r, barH); val hi = maxCy(r, barH)
        val cy = lo + (hi - lo) * s.y
        val overKeyboard = if (r.ime > r.bottom) r.h - r.ime - r.gap - barH / 2f else Float.MAX_VALUE
        return minOf(cy, overKeyboard).coerceAtLeast(lo) - barH / 2f
    }

    /** Top edge of the small one, [miniH] tall: it hugs whichever edge of the full bar is nearest the screen's edge. */
    fun miniTop(s: BarSpot, r: BarRoom, barH: Int, miniH: Int) = top(s, r, barH) + (barH - miniH) * s.y

    /**
     * The spot for a view [viewH] tall dropped with its middle at [cx] and its top at [top].
     * Close to the middle, or to the very top or bottom, it's pulled there.
     */
    fun spot(cx: Float, top: Float, viewH: Int, r: BarRoom, snapX: Float, snapY: Float): BarSpot {
        val lo = (r.top + r.gap).toFloat(); val hi = (r.h - r.bottom - r.gap - viewH).toFloat()
        val x = if (abs(cx - r.w / 2f) < snapX) 0.5f else (cx / r.w).coerceIn(0f, 1f)
        val y = when { hi <= lo || hi - top < snapY -> 1f; top - lo < snapY -> 0f; else -> (top - lo) / (hi - lo) }
        return BarSpot(x, y)
    }

    /** Which way a scroll should send the bar: true = shrink, false = bring it back, null = leave it. */
    class Scroll(private val hideAfter: Int, private val showAfter: Int, private val topZone: Int) {
        private var last = 0
        private var run = 0
        fun reset(y: Int = 0) { last = y; run = 0 }
        fun on(y: Int): Boolean? {
            val dy = y - last; last = y
            if (y <= topZone) { run = 0; return false }
            // add up movement in one direction; a wobble the other way starts the count again
            run = if ((dy > 0) == (run > 0) || run == 0) run + dy else dy
            return when { run > hideAfter -> { run = hideAfter; true }; run < -showAfter -> { run = -showAfter; false }; else -> null }
        }
    }
}

/** Remembers the bar's spot, separately for folded and unfolded. */
class BarSpots(c: Context) {
    private val p = c.getSharedPreferences("bar", Context.MODE_PRIVATE)
    fun get(wide: Boolean): BarSpot { val k = if (wide) "open" else "fold"; return BarSpot(p.getFloat("x_$k", 0.5f), p.getFloat("y_$k", 1f)) }
    fun set(wide: Boolean, s: BarSpot) { val k = if (wide) "open" else "fold"; p.edit().putFloat("x_$k", s.x).putFloat("y_$k", s.y).apply() }
    var hinted: Boolean
        get() = p.getBoolean("hinted", false)
        set(v) = p.edit().putBoolean("hinted", v).apply()
}

/**
 * Holds the bar (or its small version) and reads gestures on it. Taps and typing go straight through.
 * Hold = pick it up and move it. Swipe into the page = tabs. Swipe to the screen's edge = tuck it away. Swipe sideways = next or previous tab.
 */
class BarFrame(c: Context, private val host: Host) : FrameLayout(c) {
    interface Host {
        /** Can a hold that starts here move the bar? (Not while typing, or on a button with its own hold.) */
        fun canHold(rawX: Float, rawY: Float): Boolean
        fun canTuck(): Boolean
        fun canFlip(): Boolean
        /** True when the bar is in the lower half of the screen. */
        fun low(): Boolean
        fun onTabs()
        fun onTuck()
        fun onPickUp()
        fun onMove(dx: Float, dy: Float)
        fun onDrop()
        /** While swiping sideways: how far, in pixels. */
        fun onFlipMove(dx: Float)
        /** +1 = next tab, -1 = previous, 0 = let go too early. */
        fun onFlip(dir: Int)
    }

    companion object { const val HOLD_MS = 320L }

    private enum class Mode { NONE, HELD, VERTICAL, FLIP, DONE }
    private var mode = Mode.NONE
    private var x0 = 0f; private var y0 = 0f
    private var cancelling = false
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private val flipDist = 56 * c.resources.displayMetrics.density

    private val hold = Runnable {
        mode = Mode.HELD
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        parent?.requestDisallowInterceptTouchEvent(true)
        // let go of whatever button is under the finger, so it doesn't also get tapped
        cancelling = true
        val now = android.os.SystemClock.uptimeMillis()
        val e = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        super.dispatchTouchEvent(e); e.recycle()
        cancelling = false
        host.onPickUp()
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (cancelling) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = e.rawX; y0 = e.rawY; mode = Mode.NONE
                removeCallbacks(hold)
                if (host.canHold(e.rawX, e.rawY)) postDelayed(hold, HOLD_MS)
            }
            MotionEvent.ACTION_MOVE -> { decide(e); return mode != Mode.NONE }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> removeCallbacks(hold)
        }
        return false
    }

    private fun decide(e: MotionEvent) {
        if (mode != Mode.NONE) return
        val dx = e.rawX - x0; val dy = e.rawY - y0
        if (hypot(dx, dy) > slop) removeCallbacks(hold)
        when {
            abs(dy) > slop * 2f && abs(dy) > abs(dx) * 1.3f && ((dy < 0) == host.low() || host.canTuck()) -> mode = Mode.VERTICAL
            abs(dx) > slop * 2f && abs(dx) > abs(dy) * 1.5f && host.canFlip() -> mode = Mode.FLIP
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (cancelling) return true
        val dx = e.rawX - x0; val dy = e.rawY - y0
        when (e.actionMasked) {
            // nothing under the finger wanted it: it belongs to the page
            MotionEvent.ACTION_DOWN -> { removeCallbacks(hold); return false }
            MotionEvent.ACTION_MOVE -> when (mode) {
                Mode.HELD -> host.onMove(dx, dy)
                Mode.FLIP -> host.onFlipMove(dx)
                Mode.VERTICAL -> if (abs(dy) > slop * 2.5f) vertical(dy)
                else -> decide(e)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hold)
                val up = e.actionMasked == MotionEvent.ACTION_UP
                when (mode) {
                    Mode.HELD -> host.onDrop()
                    Mode.FLIP -> host.onFlip(if (!up || abs(dx) < flipDist) 0 else if (dx < 0) 1 else -1)
                    Mode.VERTICAL -> if (up && abs(dy) > slop * 2.5f) vertical(dy)
                    else -> {}
                }
                mode = Mode.NONE
            }
        }
        return true
    }

    private fun vertical(dy: Float) {
        val intoPage = (dy < 0) == host.low()
        if (!intoPage && !host.canTuck()) return
        mode = Mode.DONE
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        if (intoPage) host.onTabs() else host.onTuck()
    }

    override fun onDetachedFromWindow() { removeCallbacks(hold); super.onDetachedFromWindow() }
}
