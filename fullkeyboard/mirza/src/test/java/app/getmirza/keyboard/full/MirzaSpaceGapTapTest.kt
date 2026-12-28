package app.getmirza.keyboard.full

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 14 Dec 2026 (screen recording): touches in the empty strip just under the space row typed no space. A plain
 * tap (down and up, real events on the real view) at every height from the space key's bottom edge to the view's last
 * pixel, in the space bar's column, must type one space.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaSpaceGapTapTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        kb.start()
        runCatching { kb.tap(kb.voiceView, app.getmirza.qalam.tr("صفحه‌کلید", "Keyboard")) }
        kb.attachWindow()
    }

    @After
    fun tearDown() = kb.stop()

    private val view get() = kb.service.inputView as View
    private val space get() = kb.service.keys().keys.first { it.primaryCode == KeyCodes.SPACE }

    /** The room the system's navigation bar takes under the keys, as the engine sets it from the window insets. */
    private fun withNavBar(px: Int) {
        val container = view.parent as com.anysoftkeyboard.keyboards.views.KeyboardViewContainerView
        container.setBottomPadding(px)
        val w = android.view.View.MeasureSpec.makeMeasureSpec(411, android.view.View.MeasureSpec.EXACTLY)
        val h = android.view.View.MeasureSpec.makeMeasureSpec(891, android.view.View.MeasureSpec.AT_MOST)
        container.measure(w, h)
        container.layout(0, 0, container.measuredWidth, container.measuredHeight)
    }

    private fun tapAt(x: Float, y: Float): String {
        kb.field.commitText("", 1)
        val before = kb.field.value
        val t = SystemClock.uptimeMillis()
        view.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0))
        view.dispatchTouchEvent(MotionEvent.obtain(t, t + 60, MotionEvent.ACTION_UP, x, y, 0))
        kb.idle()
        return kb.field.value.removePrefix(before)
    }

    @Test
    fun `a tap under the space row, down to the last pixel of the view, types a space`() = checkGap(0)

    @Test
    fun `the same with 48 px of navigation bar under the keys`() = checkGap(48)

    private fun checkGap(navBar: Int) {
        if (navBar > 0) withNavBar(navBar)
        val s = space
        val x = (Keyboard.Key.getCenterX(s) + view.paddingLeft).toFloat()
        val bottom = s.y + s.height + view.paddingTop
        val failures = ArrayList<String>()
        for (y in (bottom - 2)..(view.height - 1) step 2) {
            val got = tapAt(x, y.toFloat())
            if (got != " ") failures += "navBar=$navBar y=$y (space bottom $bottom, view height ${view.height}, padding ${view.paddingBottom}): «$got»"
            if (got.isNotEmpty()) { kb.backspace(); kb.idle(100) }
        }
        assertTrue("taps under the space row that typed no space:\n" + failures.joinToString("\n"), failures.isEmpty())
    }
}
