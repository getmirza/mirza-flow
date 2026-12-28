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
        kb.service.onKey(KeyCodes.MODE_ALPHABET, null, 0, intArrayOf(KeyCodes.MODE_ALPHABET), true)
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
}
