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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Coordinator, 3 Dec (as on the iPhone): press «۱۲۳», slide onto a digit or sign and lift: it is typed and the letters
 * come back. A plain tap on «۱۲۳» opens the symbols page and stays there, as before. Driven through the real view.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaSymbolsSlideTest {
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
    private fun touch(down: Long, action: Int, x: Float, y: Float) =
        view().dispatchTouchEvent(MotionEvent.obtain(down, now(), action, x, y, 0))
    /** The letters are shown (the symbols pages are generic keyboards). */
    private fun letters() = kb.service.keys() !is com.anysoftkeyboard.keyboards.GenericKeyboard
    private fun symbolsKey() = kb.service.keys().keys.first {
        it.primaryCode == KeyCodes.MODE_SYMBOLS || it.primaryCode == KeyCodes.KEYBOARD_MODE_CHANGE
    }

    /** Down on «۱۲۳», a slide up off it, then on to the first key [pick] finds on the page now shown, and up there. */
    private fun slideTo(pick: (Keyboard.Key) -> Boolean): Keyboard.Key {
        val from = symbolsKey()
        var x = Keyboard.Key.getCenterX(from).toFloat()
        var y = Keyboard.Key.getCenterY(from).toFloat()
        val down = now()
        touch(down, MotionEvent.ACTION_DOWN, x, y)
        repeat(6) { pause(16); y -= from.height / 4f; touch(down, MotionEvent.ACTION_MOVE, x, y) }
        assertFalse("the symbols page opens as the finger leaves «۱۲۳»", letters())
        val target = kb.service.keys().keys.first(pick)
        val tx = Keyboard.Key.getCenterX(target).toFloat()
        val ty = Keyboard.Key.getCenterY(target).toFloat()
        repeat(8) { i ->
            pause(16)
            touch(down, MotionEvent.ACTION_MOVE, x + (tx - x) * (i + 1) / 8, y + (ty - y) * (i + 1) / 8)
        }
        pause(16)
        touch(down, MotionEvent.ACTION_UP, tx, ty)
        kb.idle()
        return target
    }

    @Test
    fun `a slide from 123 to a digit types it and brings the letters back`() {
        assertTrue("letters first", letters())
        val digit = slideTo { it.primaryCode > 0 && Character.isDigit(it.primaryCode) }
        assertEquals("the digit is typed", String(Character.toChars(digit.primaryCode)), kb.field.value)
        assertTrue("the letters are back: ${kb.service.keys().keyboardId}", letters())
    }

    @Test
    fun `a slide from 123 to a sign types it and brings the letters back`() {
        val sign = slideTo { it.primaryCode > 0 && !Character.isLetterOrDigit(it.primaryCode) && it.primaryCode != ' '.code && it.primaryCode != 10 }
        assertEquals(String(Character.toChars(sign.primaryCode)), kb.field.value)
        assertTrue("the letters are back", letters())
    }

    @Test
    fun `a plain tap on 123 opens the symbols page and stays there, typing as before`() {
        val key = symbolsKey()
        val x = Keyboard.Key.getCenterX(key).toFloat()
        val y = Keyboard.Key.getCenterY(key).toFloat()
        val down = now()
        touch(down, MotionEvent.ACTION_DOWN, x, y)
        pause(40)
        touch(down, MotionEvent.ACTION_UP, x, y)
        kb.idle()
        assertFalse("the symbols page is open", letters())
        assertEquals("nothing typed", "", kb.field.value)
        val digit = kb.service.keys().keys.first { it.primaryCode > 0 && Character.isDigit(it.primaryCode) }
        val dx = Keyboard.Key.getCenterX(digit).toFloat()
        val dy = Keyboard.Key.getCenterY(digit).toFloat()
        val d2 = now()
        touch(d2, MotionEvent.ACTION_DOWN, dx, dy)
        pause(40)
        touch(d2, MotionEvent.ACTION_UP, dx, dy)
        kb.idle()
        assertEquals(String(Character.toChars(digit.primaryCode)), kb.field.value)
        assertFalse("a tapped page stays open after a digit", letters())
    }

    @Test
    fun `on the English letters too a slide from the symbols key types a digit`() {
        kb.service.onKey(KeyCodes.MODE_ALPHABET, null, 0, intArrayOf(KeyCodes.MODE_ALPHABET), true)
        kb.idle()
        assertEquals("en", kb.service.keys().defaultDictionaryLocale.orEmpty().substringBefore('_').substringBefore('-'))
        val digit = slideTo { it.primaryCode > 0 && Character.isDigit(it.primaryCode) }
        assertEquals(String(Character.toChars(digit.primaryCode)), kb.field.value)
        assertTrue("the letters are back", letters())
    }

    /** Review, 3 Dec: a tap whose finger rolls a few pixels over the key's edge is still a tap. */
    @Test
    fun `a tap that rolls a little past the edge of 123 still opens the symbols page and types nothing`() {
        val key = symbolsKey()
        val y = Keyboard.Key.getCenterY(key).toFloat()
        val x = (key.x + key.width - 2).toFloat()
        val down = now()
        touch(down, MotionEvent.ACTION_DOWN, x, y)
        pause(16)
        touch(down, MotionEvent.ACTION_MOVE, x + 4, y)
        pause(16)
        touch(down, MotionEvent.ACTION_UP, x + 4, y)
        kb.idle()
        assertFalse("the symbols page is open", letters())
        assertEquals("nothing typed", "", kb.field.value)
    }

    /** Review, 3 Dec: a slide that lifts on no key leaves the page open, and later text does not close it. */
    @Test
    fun `a slide that lifts outside the keys leaves the page, and later text keeps it`() {
        val from = symbolsKey()
        val x = Keyboard.Key.getCenterX(from).toFloat()
        var y = Keyboard.Key.getCenterY(from).toFloat()
        val down = now()
        touch(down, MotionEvent.ACTION_DOWN, x, y)
        repeat(6) { pause(16); y -= from.height / 4f; touch(down, MotionEvent.ACTION_MOVE, x, y) }
        assertFalse(letters())
        pause(16)
        touch(down, MotionEvent.ACTION_MOVE, x, -200f)
        pause(16)
        touch(down, MotionEvent.ACTION_UP, x, -200f)
        kb.idle()
        assertFalse("still the symbols page", letters())
        kb.service.onText(null, "؟")
        kb.idle()
        assertFalse("text from elsewhere does not bring the letters back", letters())
    }
}
