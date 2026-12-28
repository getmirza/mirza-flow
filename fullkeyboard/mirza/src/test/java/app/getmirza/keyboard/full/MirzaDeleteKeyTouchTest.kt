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
 * Owner, 14 Dec 2026: "every backspace that times wrong" costs taps. The delete key through the real keys view, with
 * real touches: a backspace pressed while the thumb of the letter before it is still down (fast two-thumb typing), and
 * how long a press may last before the key repeats.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaDeleteKeyTouchTest {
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
    private fun deleteKey() = kb.service.keys().keys.first { it.primaryCode == KeyCodes.DELETE }
    private fun letterKey() = kb.service.keys().keys.filter { Character.isLetter(it.primaryCode) }.let { it[it.size / 2] }

    private class Finger(val id: Int, val key: Keyboard.Key) {
        val x = Keyboard.Key.getCenterX(key).toFloat()
        val y = Keyboard.Key.getCenterY(key).toFloat()
    }

    private fun ev(down: Long, action: Int, fingers: List<Finger>, actionId: Int = -1) {
        val props = Array(fingers.size) { MotionEvent.PointerProperties().apply { id = fingers[it].id; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = Array(fingers.size) { MotionEvent.PointerCoords().apply { x = fingers[it].x; y = fingers[it].y; pressure = 1f; size = 1f } }
        val a = if (actionId >= 0) action or (fingers.indexOfFirst { it.id == actionId } shl MotionEvent.ACTION_POINTER_INDEX_SHIFT) else action
        view().dispatchTouchEvent(MotionEvent.obtain(down, now(), a, fingers.size, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0))
    }

    /** The app's field holds [text], as typed earlier; nothing is being composed. */
    private fun fieldHas(text: String) {
        kb.field.appReplace(text)
        kb.open(kb.textField())
        kb.idle(300)
    }

    /** A letter goes down; 40 ms later backspace goes down; 30 ms later the letter lifts; backspace stays [holdMs] more. */
    private fun letterRolledIntoBackspace(holdMs: Long): String {
        val t0 = now()
        val letter = Finger(0, letterKey())
        val delete = Finger(1, deleteKey())
        ev(t0, MotionEvent.ACTION_DOWN, listOf(letter))
        pause(40)
        ev(t0, MotionEvent.ACTION_POINTER_DOWN, listOf(letter, delete), actionId = 1)
        pause(30)
        ev(t0, MotionEvent.ACTION_POINTER_UP, listOf(letter, delete), actionId = 0)
        pause(holdMs)
        ev(t0, MotionEvent.ACTION_UP, listOf(delete))
        kb.idle()
        return kb.field.value
    }

    /** One finger on backspace for [ms]. */
    private fun press(ms: Long): String {
        val f = Finger(0, deleteKey())
        val t0 = now()
        ev(t0, MotionEvent.ACTION_DOWN, listOf(f))
        pause(ms)
        ev(t0, MotionEvent.ACTION_UP, listOf(f))
        kb.idle()
        return kb.field.value
    }

    @Test
    fun `a backspace pressed while the letter before it is still down deletes that letter, not the one before`() {
        fieldHas("abcdefgh")
        // Before the fix the backspace acted at once and the letter came after it: «abcdefg» + the letter.
        assertEquals("abcdefgh", letterRolledIntoBackspace(60))
    }

    @Test
    fun `the letter thumb lifting does not stop a held backspace`() {
        fieldHas("abcdefgh")
        val left = letterRolledIntoBackspace(1200)
        // Before the fix the letter's lift cancelled the repeat: one delete in 1.3 s («abcdefg» + the letter).
        assertTrue("a 1.3 s hold went on deleting: «$left»", left.length <= 4 && "abcdefgh".startsWith(left))
    }

    @Test
    fun `a tap on backspace deletes one letter`() {
        fieldHas("abcdefgh")
        assertEquals("abcdefg", press(60))
    }

    @Test
    fun `a deliberate press up to 390 ms deletes one letter only`() {
        fieldHas("abcdefgh")
        // Before the fix the repeat started at the long-press delay (350 ms) and took a second letter.
        assertEquals("abcdefg", press(390))
    }

    @Test
    fun `a hold past 400 ms starts the repeat`() {
        fieldHas("abcdefgh")
        assertEquals("abcdef", press(420))
    }
}
