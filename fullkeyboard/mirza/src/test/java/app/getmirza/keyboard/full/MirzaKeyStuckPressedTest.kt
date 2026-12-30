package app.getmirza.keyboard.full

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Owner, 14 Dec: «گاهی گ الکی روشن میمونه». After every finger is up, no key may still be drawn pressed, whatever
 * the fingers did: a plain tap, a long hold, a second finger on another key (rollover), or a page change under the finger.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaKeyStuckPressedTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        kb.start()
        kb.attachWindow()
        kb.open(kb.textField())
        kb.idle(300)
    }

    @After
    fun tearDown() = kb.stop()

    private fun view() = kb.service.inputView as View
    private fun now() = SystemClock.uptimeMillis()
    private fun pause(ms: Long) = shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** Fingers in order of their ids, unless [ids] names them (a finger keeps its id after another lifts). */
    private fun touch(down: Long, action: Int, vararg fingers: Pair<Float, Float>, ids: IntArray? = null) {
        val props = Array(fingers.size) { MotionEvent.PointerProperties().apply { id = ids?.get(it) ?: it; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = Array(fingers.size) { MotionEvent.PointerCoords().apply { x = fingers[it].first; y = fingers[it].second; pressure = 1f; size = 1f } }
        view().dispatchTouchEvent(MotionEvent.obtain(down, now(), action, fingers.size, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0))
    }

    private fun key(code: Int) = kb.service.keys().keys.first { it.primaryCode == code }
    private fun at(k: Keyboard.Key) = Keyboard.Key.getCenterX(k).toFloat() to Keyboard.Key.getCenterY(k).toFloat()
    private val gaf get() = key(1711)

    private fun assertNoneLit(why: String) {
        kb.idle()
        val lit = kb.service.keys().keys.filter { it.pressed }.map { it.label }
        assertEquals(why, emptyList<CharSequence?>(), lit)
    }

    @Test
    fun `a tap on gaf leaves nothing lit`() {
        val down = now()
        touch(down, MotionEvent.ACTION_DOWN, at(gaf))
        pause(60)
        assertTrue("lit while held", gaf.pressed)
        touch(down, MotionEvent.ACTION_UP, at(gaf))
        assertNoneLit("after the tap")
    }

    @Test
    fun `a long hold on gaf leaves nothing lit`() {
        val down = now()
        touch(down, MotionEvent.ACTION_DOWN, at(gaf))
        pause(1500)
        touch(down, MotionEvent.ACTION_UP, at(gaf))
        assertNoneLit("after a long hold")
    }

    @Test
    fun `a second finger on another key while gaf is held leaves nothing lit`() {
        val other = key(1605) // م
        val down = now()
        touch(down, MotionEvent.ACTION_DOWN, at(gaf))
        pause(40)
        touch(down, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), at(gaf), at(other))
        pause(40)
        touch(down, MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), at(gaf), at(other))
        pause(40)
        touch(down, MotionEvent.ACTION_UP, at(other), ids = intArrayOf(1))
        assertNoneLit("after a rollover from gaf")
    }

    @Test
    fun `gaf held while the page changes is not lit when the letters come back`() {
        val g = at(gaf)
        val down = now()
        touch(down, MotionEvent.ACTION_DOWN, g)
        pause(40)
        kb.service.onKey(KeyCodes.MODE_SYMBOLS, null, 0, intArrayOf(KeyCodes.MODE_SYMBOLS), true)
        kb.idle()
        touch(down, MotionEvent.ACTION_UP, g)
        kb.idle()
        kb.service.onKey(KeyCodes.KEYBOARD_MODE_CHANGE, null, 0, intArrayOf(KeyCodes.KEYBOARD_MODE_CHANGE), true)
        assertTrue("the same letters are back", kb.service.keys().keys.any { it.primaryCode == 1711 })
        assertNoneLit("letters back after a page change under a held gaf")
    }

    /** A fast slide from [from] to [to] in a few moves, then up there: what a swipe from the delete key looks like. */
    private fun fling(from: Pair<Float, Float>, to: Pair<Float, Float>, down: Long = now(), first: Boolean = true) {
        if (first) touch(down, MotionEvent.ACTION_DOWN, from)
        repeat(4) { i ->
            pause(10)
            touch(down, MotionEvent.ACTION_MOVE, from.first + (to.first - from.first) * (i + 1) / 4 to from.second + (to.second - from.second) * (i + 1) / 4)
        }
        pause(5)
        touch(down, MotionEvent.ACTION_UP, to)
    }

    @Test
    fun `a fast swipe from delete that ends on gaf leaves nothing lit`() {
        val del = at(key(KeyCodes.DELETE))
        fling(del, at(gaf))
        assertNoneLit("after a swipe from delete over gaf")
    }

    @Test
    fun `a fast swipe from delete across the letters leaves nothing lit`() {
        val del = at(key(KeyCodes.DELETE))
        fling(del, del.first - 400f to del.second - 120f)
        assertNoneLit("after a swipe from delete across the letters")
    }

    /** Whatever path lost a key's lift, the next lift of the last finger clears it (the guard in the view). */
    @Test
    fun `a key left lit by a lost lift is cleared when the last finger is up`() {
        gaf.onPressed() // as if a handler had kept gaf's lift from its tracker
        val other = key(1605) // م
        val down = now()
        touch(down, MotionEvent.ACTION_DOWN, at(other))
        pause(60)
        touch(down, MotionEvent.ACTION_UP, at(other))
        assertNoneLit("gaf is no longer lit after the next lift")
    }

    /** The letters' own keys, also while another page is shown: a cached page must not come back with a key lit. */
    @Test
    fun `gaf held while the page changes is let go at once, on its own page too`() {
        val letters = kb.service.keys()
        val g = at(gaf)
        val down = now()
        touch(down, MotionEvent.ACTION_DOWN, g)
        pause(40)
        kb.service.onKey(KeyCodes.MODE_SYMBOLS, null, 0, intArrayOf(KeyCodes.MODE_SYMBOLS), true)
        kb.idle()
        assertEquals("letters page, finger still down", emptyList<CharSequence?>(), letters.keys.filter { it.pressed }.map { it.label })
        touch(down, MotionEvent.ACTION_UP, g)
        assertNoneLit("symbols page")
        assertEquals("letters page, finger up", emptyList<CharSequence?>(), letters.keys.filter { it.pressed }.map { it.label })
    }

    @Test
    fun `the keyboard closing under a finger on gaf leaves nothing lit when it opens again`() {
        touch(now(), MotionEvent.ACTION_DOWN, at(gaf))
        pause(60)
        kb.closeAndOpen()
        assertNoneLit("closed with no lift")
    }

    @Test
    fun `a second finger lost with the keyboard closing leaves nothing lit`() {
        val other = key(1605)
        val down = now()
        touch(down, MotionEvent.ACTION_DOWN, at(other))
        pause(40)
        touch(down, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), at(other), at(gaf))
        pause(40)
        touch(down, MotionEvent.ACTION_CANCEL, at(other), at(gaf))
        assertNoneLit("two fingers taken by the system")
    }

    @Test
    fun `gaf slid onto from another key while a letter is typed leaves nothing lit`() {
        val kaf = key(1705)
        val down = now()
        touch(down, MotionEvent.ACTION_DOWN, at(kaf))
        pause(30)
        touch(down, MotionEvent.ACTION_MOVE, at(gaf))
        pause(700)
        kb.closeAndOpen()
        assertNoneLit("slid and closed")
    }

    @Test
    fun `what is told - a key found lit, a finger resting on a letter while another types, and nothing in plain typing`() {
        val told = mutableListOf<String>()
        com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase.sMirzaLitKey = java.util.function.Consumer { told += it }
        try {
            val m = key(1605)
            fun two(restMs: Long) {
                val down = now()
                touch(down, MotionEvent.ACTION_DOWN, at(gaf))
                pause(restMs)
                touch(down, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), at(gaf), at(m))
                pause(40)
                touch(down, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), at(gaf), at(m))
                touch(down, MotionEvent.ACTION_UP, at(gaf))
            }
            two(60)
            assertEquals("fast typing with two thumbs", emptyList<String>(), told)
            two(2000)
            assertEquals(listOf("rest"), told)
            gaf.onPressed()
            val down = now()
            touch(down, MotionEvent.ACTION_DOWN, at(m))
            touch(down, MotionEvent.ACTION_UP, at(m))
            assertEquals(listOf("rest", "lift"), told)
        } finally {
            com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase.sMirzaLitKey = null
        }
    }

    /** What the view tells while [block] runs (AnyKeyboardViewBase.sMirzaLitKey). */
    private fun told(block: () -> Unit): List<String> {
        val told = mutableListOf<String>()
        com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase.sMirzaLitKey = java.util.function.Consumer { told += it }
        try { block() } finally { com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase.sMirzaLitKey = null }
        return told
    }

    private fun tap(k: Keyboard.Key) {
        val down = now()
        touch(down, MotionEvent.ACTION_DOWN, at(k))
        pause(40)
        touch(down, MotionEvent.ACTION_UP, at(k))
        kb.idle()
    }

    /** GlitchTip MIRZA-QALAM-1P: Android cancels all fingers with one event; the second finger was forgotten. */
    @Test
    fun `two fingers taken by the system are both let go, and the next tap writes only its own letter`() {
        val m = key(1605)
        val told = told {
            val down = now()
            touch(down, MotionEvent.ACTION_DOWN, at(m))
            pause(40)
            touch(down, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), at(m), at(gaf))
            pause(40)
            touch(down, MotionEvent.ACTION_CANCEL, at(m), at(gaf))
        }
        tap(key(1576)) // ب
        assertEquals("no letter from the cancelled fingers", "ب", kb.service.typedNow())
        assertEquals("the guard had nothing to let go", emptyList<String>(), told)
    }

    @Test
    fun `a long press taken by the system closes its popup, and the next tap writes its own letter`() {
        val held = kb.service.keys().keys.first { it.popupResId != 0 && Character.isLetter(it.primaryCode) }
        val view = view() as com.anysoftkeyboard.keyboards.views.AnyKeyboardViewWithMiniKeyboard
        val told = told {
            val down = now()
            touch(down, MotionEvent.ACTION_DOWN, at(held))
            pause(900)
            assertTrue("the popup is open", view.isPopupKeyboardShowing)
            touch(down, MotionEvent.ACTION_CANCEL, at(held))
        }
        assertEquals("popup after the cancel", false, view.isPopupKeyboardShowing)
        tap(key(1576)) // ب
        assertEquals("ب", kb.service.typedNow())
        assertEquals("the guard had nothing to let go", emptyList<String>(), told)
    }
}
