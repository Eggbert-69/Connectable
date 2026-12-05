package com.eggbert.worldwideegg

import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs

/** Swipe a row sideways to act on it (park / delete). Taps still go through. */
class Swipe(private val row: View, private val onSwiped: () -> Unit) : View.OnTouchListener {
    private var downX = 0f; private var downY = 0f
    private var dragging = false
    private val slop = ViewConfiguration.get(row.context).scaledTouchSlop

    override fun onTouch(v: View, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; dragging = false }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - downX; val dy = e.rawY - downY
                if (!dragging && abs(dx) > slop * 1.5f && abs(dx) > abs(dy) * 1.4f) {
                    dragging = true
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    v.isPressed = false
                    v.cancelLongPress()
                }
                if (dragging) {
                    v.translationX = dx
                    v.alpha = 1f - (abs(dx) / v.width).coerceIn(0f, 0.8f)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    val dx = e.rawX - downX
                    if (abs(dx) > v.width * 0.33f && e.actionMasked == MotionEvent.ACTION_UP) {
                        v.animate().translationX(if (dx > 0) v.width.toFloat() else -v.width.toFloat()).alpha(0f)
                            .setDuration(160).withEndAction { onSwiped() }.start()
                    } else {
                        v.animate().translationX(0f).alpha(1f).setDuration(260).setInterpolator(Ui.bounce).start()
                    }
                    dragging = false
                    return true
                }
            }
        }
        return false
    }
}

/** Holds the search bar: a quick swipe up opens the tab list, a swipe down tucks the bar away. Taps and typing pass through. */
class SwipeUpFrame(
    c: android.content.Context,
    private val onSwipeUp: () -> Unit,
    private val canSwipeDown: () -> Boolean = { false },
    private val onSwipeDown: () -> Unit = {},
) : android.widget.FrameLayout(c) {
    private var downX = 0f; private var downY = 0f
    private var fired = false
    private val slop = ViewConfiguration.get(c).scaledTouchSlop

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; fired = false }
            MotionEvent.ACTION_MOVE -> {
                val dy = e.rawY - downY; val dx = e.rawX - downX
                if (!fired && abs(dy) > slop * 2.5f && abs(dy) > abs(dx) * 1.3f && (dy < 0 || canSwipeDown())) return true
            }
        }
        return false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        // Only a real up/down swipe that started on the bar gets here (via onInterceptTouchEvent).
        // Plain taps on the empty space around the bar fall through to the web page.
        if (e.actionMasked == MotionEvent.ACTION_DOWN) return false
        if (!fired && (e.actionMasked == MotionEvent.ACTION_MOVE || e.actionMasked == MotionEvent.ACTION_UP)) {
            val dy = e.rawY - downY
            if (dy < -slop * 2.5f) {
                fired = true
                performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                animate().translationY(-dp(14f)).setDuration(90).withEndAction {
                    animate().translationY(0f).setDuration(260).setInterpolator(Ui.bounce).start()
                }.start()
                onSwipeUp()
            } else if (dy > slop * 2.5f && canSwipeDown()) {
                fired = true
                performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                onSwipeDown()
            }
        }
        return true
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density
}

/** Watches touches (without taking them) for a sideways swipe across the home screen. */
class HSwipe(private val c: android.content.Context, private val excluded: () -> View?, private val onSwipe: (left: Boolean) -> Unit) {
    private var x0 = 0f; private var y0 = 0f; private var skip = false
    private val min get() = 90 * c.resources.displayMetrics.density

    fun feed(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = e.rawX; y0 = e.rawY
                skip = excluded()?.let { v ->
                    if (!v.isShown) false else {
                        val r = android.graphics.Rect(); v.getGlobalVisibleRect(r); r.contains(x0.toInt(), y0.toInt())
                    }
                } ?: false
            }
            MotionEvent.ACTION_UP -> {
                if (skip) return
                val dx = e.rawX - x0; val dy = e.rawY - y0
                if (abs(dx) > min && abs(dx) > abs(dy) * 1.6f) onSwipe(dx < 0)
            }
        }
    }
}
