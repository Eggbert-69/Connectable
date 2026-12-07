package com.eggbert.worldwideegg

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.PanZoomController
import kotlin.math.abs

/**
 * GeckoView that notices a pull down from the very top of a page (swipe down to refresh).
 * It only watches: every touch still goes to the page as normal.
 */
class PullGecko(c: Context) : GeckoView(c) {
    /** Is the page scrolled all the way up, with nothing else in the way? */
    var atTop: () -> Boolean = { false }
    /** While pulling: 0 at the start, 1 = far enough to refresh. */
    var onPull: (Float) -> Unit = {}
    /** Finger lifted (or pull cancelled): true means refresh. */
    var onRelease: (Boolean) -> Unit = {}

    private var x0 = 0f; private var y0 = 0f
    private var known = false; private var canPull = false
    private var decided = false; private var pulling = false
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private val full get() = 120 * resources.displayMetrics.density

    init {
        // lets the phone's password manager (Google Password Manager, later Bitwarden) see and fill sign-in boxes
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_YES
        setAutofillEnabled(true)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = e.rawX; y0 = e.rawY
                known = false; canPull = false; decided = false; pulling = false
                val top = atTop()
                // Ask the engine what this touch will scroll. If the thing under the finger
                // (the page, or a box inside it) can still scroll up, it isn't a refresh.
                onTouchEventForDetailResult(e).accept { d ->
                    canPull = top && d != null &&
                        d.handledResult() != PanZoomController.INPUT_RESULT_HANDLED_CONTENT &&
                        (d.scrollableDirections() and PanZoomController.SCROLLABLE_FLAG_TOP) == 0
                    known = true
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - x0; val dy = e.rawY - y0
                if (!decided && known && (abs(dx) > slop || abs(dy) > slop)) {
                    decided = true
                    pulling = canPull && dy > 0 && dy > abs(dx) * 1.5f && e.pointerCount == 1
                }
                if (pulling) onPull((dy - slop).coerceAtLeast(0f) / full)
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (pulling) { pulling = false; onRelease(false) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (pulling) {
                pulling = false
                onRelease(e.actionMasked == MotionEvent.ACTION_UP && (e.rawY - y0 - slop) / full >= 1f)
            }
        }
        return super.onTouchEvent(e)
    }
}
