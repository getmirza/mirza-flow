package app.getmirza.keyboard.full

import android.content.Context
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.rx.TestRxSchedulers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/**
 * پ۸ (plan WP A7; PERSIAN_WEAKNESSES ۷): a slide on the space bar moves the cursor as on Gboard, one step for each bit of
 * the finger's way, in the finger's direction on the screen; holding space still switches language (PR #75), and the
 * two never trigger each other. Driven through the real keyboard view with touches; the cursor keys it sends are then
 * given to a real Android text field, in Persian, English and mixed text.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaSpaceSlideTest {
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

    private fun locale() = kb.service.keys().defaultDictionaryLocale.orEmpty()
    private fun view() = kb.service.inputView as View
    private fun space() = kb.service.keys().keys.first { it.primaryCode == KeyCodes.SPACE }
    private fun persianLetters() = locale().startsWith("fa") && kb.service.keys().keys.any { it.primaryCode == 'ص'.code }

    private fun touch(down: Long, at: Long, action: Int, x: Float, y: Float) {
        view().dispatchTouchEvent(MotionEvent.obtain(down, at, action, x, y, 0))
    }

    private fun pause(ms: Long) {
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        TestRxSchedulers.foregroundAdvanceBy(ms)
    }

    /**
     * A finger goes down on the middle of the space bar, [rest] ms still, then slides by [dx] px (negative: left) in
     * moves of 4 px every 16 ms (a slow, steady slide: well under the engine's swipe speed), [hold] ms still, and up.
     */
    private fun slideOnSpace(dx: Int, rest: Long = 0, hold: Long = 0, thenDx: Int = 0) {
        val x0 = Keyboard.Key.getCenterX(space()).toFloat()
        val y = Keyboard.Key.getCenterY(space()).toFloat()
        val down = SystemClock.uptimeMillis()
        var t = down
        var x = x0
        touch(down, t, MotionEvent.ACTION_DOWN, x, y)
        if (rest > 0) { pause(rest); t += rest }
        for (part in listOf(dx, thenDx)) {
            val stepPx = if (part < 0) -4 else 4
            repeat(Math.abs(part) / 4) {
                pause(16); t += 16; x += stepPx
                touch(down, t, MotionEvent.ACTION_MOVE, x, y)
            }
        }
        if (hold > 0) { pause(hold); t += hold }
        touch(down, t + 16, MotionEvent.ACTION_UP, x, y)
        kb.idle()
    }

    /** Where the cursor of a real Android text field holding [text], cursor at [at], ends after [keys]. */
    private fun cursorAfterKeys(text: String, at: Int, keys: List<Int>): Int {
        val field = EditText(context)
        field.layoutParams = android.view.ViewGroup.LayoutParams(1000, 200)
        field.setText(text)
        field.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY))
        field.layout(0, 0, 1000, 200)
        field.setSelection(at)
        for (code in keys) {
            field.onKeyDown(code, KeyEvent(KeyEvent.ACTION_DOWN, code))
            field.onKeyUp(code, KeyEvent(KeyEvent.ACTION_UP, code))
        }
        return field.selectionStart
    }

    @Test
    fun `a slow slide on the space bar moves the cursor one step at a time and types nothing`() {
        kb.type("سلام")
        kb.space()
        kb.type("دوست")
        val before = kb.field.value
        slideOnSpace(dx = -60)
        val keys = kb.field.sentKeys.toList()
        assertTrue("several cursor steps for a 60 dp slide: $keys", keys.size >= 3)
        assertTrue("only the left cursor key: $keys", keys.all { it == KeyEvent.KEYCODE_DPAD_LEFT })
        assertEquals("the text is the same, no space typed", before, kb.field.value)
        assertTrue("still the Persian letters: ${locale()}", persianLetters())

        kb.field.sentKeys.clear()
        slideOnSpace(dx = 60)
        val back = kb.field.sentKeys.toList()
        assertTrue("sliding right sends as many right steps: $back against $keys", back.size == keys.size && back.all { it == KeyEvent.KEYCODE_DPAD_RIGHT })
        assertEquals(before, kb.field.value)
    }

    @Test
    fun `turning back inside one slide sends steps back the other way`() {
        kb.type("سلام")
        slideOnSpace(dx = -48, thenDx = 48)
        val keys = kb.field.sentKeys.toList()
        val left = keys.count { it == KeyEvent.KEYCODE_DPAD_LEFT }
        val right = keys.count { it == KeyEvent.KEYCODE_DPAD_RIGHT }
        assertTrue("left steps first, then right steps: $keys", left >= 2 && right >= 2 && keys.indexOfLast { it == KeyEvent.KEYCODE_DPAD_LEFT } < keys.indexOfFirst { it == KeyEvent.KEYCODE_DPAD_RIGHT })
        assertEquals("سلام", kb.field.value)
    }

    @Test
    fun `a slide that lasts longer than a long press never switches the language`() {
        kb.type("سلام")
        slideOnSpace(dx = -40, hold = 1500)
        assertTrue("the slide moved the cursor: ${kb.field.sentKeys}", kb.field.sentKeys.isNotEmpty())
        assertTrue("no language change: ${locale()}", persianLetters())
        assertEquals("سلام", kb.field.value)
    }

    @Test
    fun `holding space switches the language and a slide after the hold moves no cursor`() {
        kb.type("سلام")
        slideOnSpace(dx = -60, rest = 1500)
        assertTrue("the hold switched to English: ${locale()}", locale().startsWith("en"))
        assertTrue("no cursor key after the hold: ${kb.field.sentKeys}", kb.field.sentKeys.isEmpty())
        assertEquals("سلام", kb.field.value)
    }

    @Test
    fun `a tap on the space bar still types a space`() {
        kb.type("سلام")
        slideOnSpace(dx = 4) // a finger's wobble
        assertTrue("no cursor key: ${kb.field.sentKeys}", kb.field.sentKeys.isEmpty())
        assertEquals("سلام ", kb.field.value)
    }

    /**
     * PERSIAN_WEAKNESSES ۷: the cursor goes where the finger goes on the screen, whatever the text's direction. Persian is
     * written right to left, so a slide to the left moves the cursor towards the end of a Persian word; in English
     * towards the start; in mixed text through each run as it is shown. The keys the real slide sent are given to a
     * real Android text field (which moves the cursor on the screen for the arrow keys, as apps do).
     */
    @Test
    fun `the cursor follows the finger on the screen in persian, english and mixed text`() {
        slideOnSpace(dx = -32)
        val leftKeys = kb.field.sentKeys.toList()
        assertTrue("a 32 dp slide makes steps: $leftKeys", leftKeys.isNotEmpty())
        val one = listOf(leftKeys.first())
        kb.field.sentKeys.clear()
        slideOnSpace(dx = 32)
        val oneRight = listOf(kb.field.sentKeys.first())

        // Persian «سلام دوست», cursor after «سل»: on screen the left neighbour is «ا», further on in the text.
        assertEquals("Persian, finger left: one letter on in the text", 3, cursorAfterKeys("سلام دوست", 2, one))
        assertEquals("Persian, finger right: one letter back", 1, cursorAfterKeys("سلام دوست", 2, oneRight))
        // English «hello», cursor after «he».
        assertEquals("English, finger left: one letter back", 1, cursorAfterKeys("hello", 2, one))
        assertEquals("English, finger right: one letter on", 3, cursorAfterKeys("hello", 2, oneRight))
        // Mixed: «سلام hello» shown right to left, «hello» inside it left to right. Cursor inside «hello» after «he» (8).
        assertEquals("mixed, in the English word, finger left: back", 7, cursorAfterKeys("سلام hello", 8, one))
        assertEquals("mixed, in the English word, finger right: on", 9, cursorAfterKeys("سلام hello", 8, oneRight))
        // Mixed, cursor in the Persian word after «س» (1): finger left goes on in the text.
        assertEquals("mixed, in the Persian word, finger left: on", 2, cursorAfterKeys("سلام hello", 1, one))
    }
}
