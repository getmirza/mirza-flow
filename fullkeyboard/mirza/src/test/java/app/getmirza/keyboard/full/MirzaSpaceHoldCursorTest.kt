package app.getmirza.keyboard.full

import android.content.Context
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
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
 * Owner, 29 Nov: «در عمل این چیزی که گفتم را عمل نمیکنه. صرفا با هولد روی اسپیس زبان عوض میشه … تو سامسونگ با هولد رو
 * اسپیس میتونیم کرسر را به دست بگیریم و یه کاراکتر یه کاراکتر کرسر را بالا و پایین و چپ و راست کنیم». On his phone a
 * quick flick typed a space (the slide waited 150 ms) and only a hold then a slide switched the language. Now, as on
 * Samsung (spec ن۲): a quick flick on space switches the language, also one that lifts before any move is seen; a
 * finger that rests on space first holds the cursor, sideways one place per step, up and down one line. Driven through
 * the real keyboard view with touches on a fake field; the test keyboard has Persian, English and Arabic.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaSpaceHoldCursorTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        MirzaSpaceLanguage.set(context, true)
        kb.start()
        kb.attachWindow()
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaSpaceLanguage.set(context, true)
    }

    private fun language() = kb.service.keys().defaultDictionaryLocale.orEmpty().substringBefore('_').substringBefore('-')
    private fun view() = kb.service.inputView as View
    private fun space() = kb.service.keys().keys.first { it.primaryCode == KeyCodes.SPACE }
    private fun cursor() = kb.field.selection.first
    private fun now() = SystemClock.uptimeMillis()
    private fun pause(ms: Long) = shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun touch(down: Long, action: Int, x: Float, y: Float) {
        view().dispatchTouchEvent(MotionEvent.obtain(down, now(), action, x, y, 0))
    }

    /**
     * A finger goes down on the middle of space, rests [rest] ms, then moves by each (dx, dy) of [moves] in px, one
     * move event per [every] ms, and lifts.
     */
    private fun onSpace(vararg moves: Pair<Int, Int>, rest: Long = 0, every: Long = 16) {
        var x = Keyboard.Key.getCenterX(space()).toFloat()
        var y = Keyboard.Key.getCenterY(space()).toFloat()
        val down = now()
        touch(down, MotionEvent.ACTION_DOWN, x, y)
        if (rest > 0) pause(rest)
        for ((dx, dy) in moves) {
            pause(every); x += dx; y += dy
            touch(down, MotionEvent.ACTION_MOVE, x, y)
        }
        pause(every)
        touch(down, MotionEvent.ACTION_UP, x, y)
        kb.idle()
    }

    /** A quick flick: the finger goes down and lifts [dx] px away [ms] later, with no move event between. */
    private fun flick(dx: Int, ms: Long = 60) {
        val x = Keyboard.Key.getCenterX(space()).toFloat()
        val y = Keyboard.Key.getCenterY(space()).toFloat()
        val down = now()
        touch(down, MotionEvent.ACTION_DOWN, x, y)
        pause(ms)
        touch(down, MotionEvent.ACTION_UP, x + dx, y)
        kb.idle()
    }

    private fun steps(n: Int, dx: Int, dy: Int) = Array(n) { dx to dy }

    private fun field(info: EditorInfo, text: String, at: Int) {
        kb.open(info)
        kb.field.commitText(text, 1)
        kb.field.setSelection(at, at)
        kb.idle(500)
        kb.field.sentKeys.clear()
    }

    private val notes get() = EditorInfo().apply {
        packageName = "com.example.notes"
        inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE
    }

    @Test
    fun `a quick flick on space switches the language and types nothing, also one that lifts before any move`() {
        field(kb.textField(), "سلام", 4)
        flick(40)
        assertEquals("a flick right in 60 ms: the next language", "en", language())
        flick(-40, ms = 30)
        assertEquals("a flick left in 30 ms: back", "fa", language())
        onSpace(*steps(3, 15, 0)) // three moves of 15 px in 48 ms
        assertEquals("a quick flick seen moving", "en", language())
        assertEquals("no space and no cursor move", "سلام", kb.field.value)
        assertEquals(4, cursor())
    }

    @Test
    fun `a tap and a small wobble still type a space`() {
        field(kb.textField(), "سلام", 4)
        flick(6)
        assertEquals("fa", language())
        assertEquals("سلام ", kb.field.value)
    }

    @Test
    fun `a rest on space and then a slide sideways moves the cursor one place per step and switches no language`() {
        field(kb.textField(), "سلام دوست", 9)
        onSpace(*steps(10, 4, 0), rest = 500) // 40 px to the right after half a second (back, in Persian)
        assertEquals("fa", language())
        assertEquals("first step at 16 px, then one per 10 px: 3 places", 6, cursor())
        assertEquals("nothing typed, no half-space", "سلام دوست", kb.field.value)
        assertTrue("no key sent: ${kb.field.sentKeys}", kb.field.sentKeys.isEmpty())
    }

    @Test
    fun `a rest on space and then up or down moves the cursor one line in a field of several lines`() {
        field(notes, "سطر یک\nسطر دو\nسطر سه", 10) // place 3 of the second line
        onSpace(*steps(7, 0, -4), rest = 500) // 28 px up: one line
        assertEquals("one line up, the same place in it", 3, cursor())
        assertEquals("fa", language())
        onSpace(*steps(13, 0, 4), rest = 500) // 52 px down: two lines
        assertEquals("two lines down", 17, cursor())
        assertEquals("nothing typed", "سطر یک\nسطر دو\nسطر سه", kb.field.value)
        onSpace(*steps(7, 0, -4), *steps(10, 4, 0), rest = 500) // up a line, then right in it
        assertEquals("up to the second line, then 3 places", 7, cursor())
    }

    @Test
    fun `up and down never go past the start or end of the text, and a field of one line sends no arrow key`() {
        field(notes, "سطر یک\nسطر دو", 0)
        onSpace(*steps(13, 0, -4), rest = 500)
        assertEquals(0, cursor())
        assertTrue("no arrow up at the start: ${kb.field.sentKeys}", KeyEvent.KEYCODE_DPAD_UP !in kb.field.sentKeys)
        kb.field.setSelection(13, 13)
        kb.idle(500)
        onSpace(*steps(13, 0, 4), rest = 500)
        assertTrue("no arrow down at the end: ${kb.field.sentKeys}", KeyEvent.KEYCODE_DPAD_DOWN !in kb.field.sentKeys)
        field(kb.textField(), "سلام", 2)
        onSpace(*steps(13, 0, -4), rest = 500)
        assertTrue("one line: no arrow key: ${kb.field.sentKeys}", kb.field.sentKeys.isEmpty())
        assertEquals(2, cursor())
    }

    @Test
    fun `with the setting off a flick moves the cursor and a rest then up moves a line`() {
        MirzaSpaceLanguage.set(context, false)
        field(notes, "سطر یک\nسطر دو", 10)
        onSpace(*steps(10, 4, 0), rest = 200)
        assertEquals("fa", language())
        assertEquals("the cursor moved", 7, cursor())
        onSpace(*steps(7, 0, -4), rest = 500)
        assertEquals("one line up, from the second line's start", 0, cursor())
    }
}
