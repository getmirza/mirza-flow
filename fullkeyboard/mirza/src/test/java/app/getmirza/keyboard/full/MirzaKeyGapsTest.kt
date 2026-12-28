package app.getmirza.keyboard.full

import android.view.View
import android.view.ViewGroup
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.views.KeyboardViewContainerView
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 14 Dec 2026 («قرار بود فاصله های زیر کیبورد را تا حد امکان کمتر کنی و فاصله ی نوار بالا و پایین برابر بشه»):
 * on a 1080x2400 phone the room between the top bar and the first row equals the room between the last row and the
 * system's navigation bar (within 1 px), and neither is more than one row gap (6dp). The navigation bar's own room is
 * kept: no key lies on it. Gesture navigation (24dp), three buttons (48dp) and no bar (0).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h914dp-420dpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaKeyGapsTest {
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
    private val decor get() = kb.service.window.window!!.decorView as ViewGroup

    private class Gaps(val top: Int, val bottom: Int, val keysEnd: Int, val barTop: Int) {
        override fun toString() = "top=$top bottom=$bottom keysEnd=$keysEnd barTop=$barTop"
    }

    /** Gaps in px with [inset] px of navigation bar under the keys, as the engine sets it from the window insets. */
    private fun gaps(inset: Int): Gaps {
        val container = view.parent as KeyboardViewContainerView
        container.setBottomPadding(inset)
        decor.requestLayout()
        kb.settle()
        val at = IntArray(2).also { view.getLocationInWindow(it) }
        val shell = IntArray(2).also { container.getLocationInWindow(it) }
        val stripH = view.resources.getDimensionPixelSize(com.menny.android.anysoftkeyboard.R.dimen.candidate_strip_height)
        val keys = kb.service.keys().keys
        val keysTop = view.paddingTop + keys.minOf { it.y }
        val keysEnd = view.paddingTop + keys.maxOf { it.y + it.height }
        val barTop = view.height - inset
        return Gaps(at[1] + keysTop - (shell[1] + stripH), barTop - keysEnd, keysEnd, barTop)
    }

    @Test
    fun `the room above the first row equals the room above the navigation bar, and both are small`() {
        val d = view.resources.displayMetrics.density
        val rowGap = Math.round(6 * d)
        for (dp in listOf(24, 48, 0)) {
            val g = gaps(Math.round(dp * d))
            println("MirzaKeyGaps nav=${dp}dp: $g (top ${g.top / d}dp, bottom ${g.bottom / d}dp)")
            assertTrue("nav=${dp}dp top equals bottom: $g", Math.abs(g.top - g.bottom) <= 1)
            assertTrue("nav=${dp}dp no key on the navigation bar: $g", g.keysEnd <= g.barTop)
            assertTrue("nav=${dp}dp bottom at most one row gap ($rowGap px): $g", g.bottom in 0..rowGap + 1)
            assertTrue("nav=${dp}dp top at most one row gap ($rowGap px): $g", g.top in 0..rowGap + 1)
        }
    }
}
