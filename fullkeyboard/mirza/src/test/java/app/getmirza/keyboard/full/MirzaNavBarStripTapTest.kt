package app.getmirza.keyboard.full

import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.KeyboardViewContainerView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 14 Dec 2026 (screen recording, gesture navigation with the keyboard-switch and hide buttons under the keys):
 * taps in the strip under the space row typed nothing, not even a key press. On such a phone Android adds its
 * navigation bar to the keyboard's own window, on top of the keys' view, as tall as the bottom inset
 * (InputMethodService's NavigationBarController installs a NavigationBarFrame in the window's decor view), and that bar
 * takes the touches there. The keys' view never sees them, so its bottom-row reach (MirzaBottomRowHitboxTest) cannot
 * help. Here a bar like it covers the bottom padding of the keys' view, and taps go in through the window, as on a phone.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaNavBarStripTapTest {
    private val kb = KeyboardHarness()
    private val navBar = 48
    private lateinit var bar: FrameLayout
    private lateinit var button: View
    private var buttonClicks = 0

    @Before
    fun setUp() {
        kb.start()
        runCatching { kb.tap(kb.voiceView, app.getmirza.qalam.tr("صفحه‌کلید", "Keyboard")) }
        kb.attachWindow()
        val container = view.parent as KeyboardViewContainerView
        container.setBottomPadding(navBar)
        decor.requestLayout()
        kb.settle()
        // The system's bar: it takes every touch on it (clickable), with a button at its start (the right end in a Persian layout).
        bar = FrameLayout(view.context).apply { isClickable = true }
        button = View(view.context).apply { setOnClickListener { buttonClicks++ } }
        bar.addView(button, FrameLayout.LayoutParams(40, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START))
        decor.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, navBar, Gravity.BOTTOM))
        placeBar()
    }

    @After
    fun tearDown() = kb.stop()

    private val view get() = kb.service.inputView as View
    private val decor get() = kb.service.window.window!!.decorView as ViewGroup
    private fun key(code: Int) = kb.service.keys().keys.first { it.primaryCode == code }

    private fun viewInWindow(): IntArray = IntArray(2).also { view.getLocationInWindow(it) }

    /** The bar lies over the last [navBar] pixels of the keys' view, as the system's bar lies over its bottom padding. */
    private fun placeBar() {
        val at = viewInWindow()
        val bottom = at[1] + view.height
        bar.measure(
            View.MeasureSpec.makeMeasureSpec(decor.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(navBar, View.MeasureSpec.EXACTLY),
        )
        bar.layout(0, bottom - navBar, decor.width, bottom)
    }

    /** A plain tap at keys'-view coordinates (x, y), sent to the keyboard's window as Android sends it. */
    private fun tapAt(x: Int, y: Int): String {
        placeBar()
        kb.field.commitText("", 1)
        val before = kb.field.value
        val at = viewInWindow()
        val wx = (x + at[0]).toFloat()
        val wy = (y + at[1]).toFloat()
        val callback = kb.service.window.window!!.callback
        val t = SystemClock.uptimeMillis()
        callback.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, wx, wy, 0))
        callback.dispatchTouchEvent(MotionEvent.obtain(t, t + 60, MotionEvent.ACTION_UP, wx, wy, 0))
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        kb.idle()
        val got = kb.field.value.removePrefix(before)
        if (got.isNotEmpty()) { kb.backspace(); kb.idle(100) }
        return got
    }

    private fun keysBottom() = kb.service.keys().keys.maxOf { it.y + it.height } + view.paddingTop

    @Test
    fun `the bar lies on the bottom padding of the keys' view`() {
        assertTrue("padding ${view.paddingBottom} >= $navBar", view.paddingBottom >= navBar)
        assertTrue("view bottom ${view.height} - $navBar >= keys bottom ${keysBottom()}", view.height - navBar >= keysBottom())
    }

    @Test
    fun `a tap on the bar under the space key types a space`() {
        val space = key(KeyCodes.SPACE)
        val failures = ArrayList<String>()
        for (x in listOf(space.x + 4, Keyboard.Key.getCenterX(space), space.x + space.width - 4)) {
            for (y in (keysBottom() + 1) until view.height step 6) {
                val got = tapAt(x + view.paddingLeft, y)
                if (got != " ") failures += "x=$x y=$y (keys end at ${keysBottom()}, view height ${view.height}): «$got»"
            }
        }
        assertTrue("taps on the bar under space that typed no space:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `a tap on the bar's own button still presses the button and types nothing`() {
        placeBar()
        val b = IntArray(2).also { button.getLocationInWindow(it) }
        val at = viewInWindow()
        val got = tapAt(b[0] + button.width / 2 - at[0], b[1] + button.height / 2 - at[1])
        assertEquals("", got)
        assertEquals("clicks on the bar's button at ${b.toList()}", 1, buttonClicks)
    }

    @Test
    fun `taps on the keys next to space, and on space itself, keep their keys`() {
        val space = key(KeyCodes.SPACE)
        val row = kb.service.keys().keys.filter { it.y == space.y }.sortedBy { it.x }
        val i = row.indexOf(space)
        val neighbours = listOfNotNull(row.getOrNull(i - 1), row.getOrNull(i + 1)).filter { it.primaryCode > 0 }
        assertTrue("space has typing neighbours: ${row.map { it.primaryCode }}", neighbours.isNotEmpty())
        for (k in neighbours) {
            val got = tapAt(Keyboard.Key.getCenterX(k) + view.paddingLeft, Keyboard.Key.getCenterY(k) + view.paddingTop)
            assertEquals("tap on key ${k.primaryCode}", String(Character.toChars(k.primaryCode)), got)
        }
        assertEquals(" ", tapAt(Keyboard.Key.getCenterX(space) + view.paddingLeft, Keyboard.Key.getCenterY(space) + view.paddingTop))
        // The row above: its keys keep their touches too.
        val above = kb.service.keys().keys.filter { it.y + it.height <= space.y && it.primaryCode > 0 && Character.isLetter(it.primaryCode) }
            .maxByOrNull { it.y }!!
        assertEquals(String(Character.toChars(above.primaryCode)),
            tapAt(Keyboard.Key.getCenterX(above) + view.paddingLeft, Keyboard.Key.getCenterY(above) + view.paddingTop).take(1))
    }
}
