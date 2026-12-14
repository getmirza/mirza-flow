package app.getmirza.keyboard.full

import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase

/**
 * Owner, 14 Dec 2026 (screen recording): taps in the strip under the space row typed nothing. With gesture navigation
 * Android draws the keyboard's navigation bar (the keyboard-switch and hide buttons) inside the keyboard's own window:
 * InputMethodService's NavigationBarController adds a NavigationBarFrame to the window's decor view, at the bottom, as
 * tall as the bottom inset, on top of the keys' view. That strip is the keys' view's bottom padding, where a touch goes
 * to the bottom-row key above it (ProximityKeyDetector.mirzaBottomRowKey), but the bar takes the touch first (its
 * DeadZone even swallows a touch at its top edge as an "errant click").
 *
 * Here a touch that goes down in the keys' view below its last row, and not on a button of another view (the bar's
 * buttons), goes to the keys' view, with all its events until the last finger lifts. Every other touch goes on as
 * before. Constant work per event; a short walk of the window's views on a down only.
 */
internal class MirzaNavBarStripTouches(
    private val base: Window.Callback,
    private val keys: () -> View?,
) : Window.Callback by base {
    private var target: View? = null
    private val at = IntArray(2)

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) target = keys()?.takeIf { below(it, event.x, event.y) }
        val view = target ?: return base.dispatchTouchEvent(event)
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) target = null
        view.getLocationInWindow(at)
        val copy = MotionEvent.obtain(event)
        copy.offsetLocation(-at[0].toFloat(), -at[1].toFloat())
        return try { view.dispatchTouchEvent(copy) } finally { copy.recycle() }
    }

    /** Window point (x, y) is in [view], below its last row of keys, and on no button of another view. */
    private fun below(view: View, x: Float, y: Float): Boolean {
        val keyboard = (view as? AnyKeyboardViewBase)?.keyboard ?: return false
        if (!view.isShown) return false
        view.getLocationInWindow(at)
        val lx = x - at[0]
        val ly = y - at[1]
        if (lx < 0 || lx >= view.width || ly >= view.height) return false
        val keysBottom = keyboard.keys.maxOfOrNull { it.y + it.height } ?: return false
        if (ly < view.paddingTop + keysBottom) return false
        return !onButton(view.rootView, view, x, y)
    }

    /** A clickable view that is not a group (a button, as the bar's) of another branch than [keys] is under (x, y). */
    private fun onButton(v: View, keys: View, x: Float, y: Float): Boolean {
        if (v === keys || v.visibility != View.VISIBLE) return false
        v.getLocationInWindow(at)
        if (x < at[0] || x >= at[0] + v.width || y < at[1] || y >= at[1] + v.height) return false
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) if (onButton(v.getChildAt(i), keys, x, y)) return true
            return false
        }
        return v.isClickable || v.isLongClickable
    }
}
