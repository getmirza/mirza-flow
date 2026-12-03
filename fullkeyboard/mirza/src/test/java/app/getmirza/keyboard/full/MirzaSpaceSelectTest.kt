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
 * Coordinator, 3 Dec (as on the iPhone): the space bar is a cursor pad. A held slide reaches any line of a note (a
 * finger pushed above the keyboard, or at its bottom edge, keeps moving lines), and a second finger that touches during
 * the slide starts a selection at the cursor: the slide moves the selection's end, sideways and between lines, and
 * lifting ends it. No arrow key that could carry the focus to another field. Driven through the real keyboard view.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaSpaceSelectTest {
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

    private fun view() = kb.service.inputView as View
    private fun space() = kb.service.keys().keys.first { it.primaryCode == KeyCodes.SPACE }
    private fun now() = SystemClock.uptimeMillis()
    private fun pause(ms: Long) = shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun low() = minOf(kb.field.selection.first, kb.field.selection.second)
    private fun high() = maxOf(kb.field.selection.first, kb.field.selection.second)

    private fun event(down: Long, action: Int, vararg points: Pair<Float, Float>): MotionEvent {
        val props = Array(points.size) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = Array(points.size) { i -> MotionEvent.PointerCoords().apply { x = points[i].first; y = points[i].second; pressure = 1f; size = 1f } }
        return MotionEvent.obtain(down, now(), action, points.size, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0)
    }

    /**
     * A finger rests on space half a second and moves by [before] (one move per 16 ms); then, with [second], a second
     * finger touches the keys and the first moves by [after]; both lift (the second first).
     */
    private fun slide(before: List<Pair<Int, Int>>, after: List<Pair<Int, Int>> = emptyList(), second: Boolean = true) {
        var x = Keyboard.Key.getCenterX(space()).toFloat()
        var y = Keyboard.Key.getCenterY(space()).toFloat()
        val other = 40f to 40f
        val down = now()
        view().dispatchTouchEvent(event(down, MotionEvent.ACTION_DOWN, x to y))
        pause(500)
        for ((dx, dy) in before) {
            pause(16); x += dx; y += dy
            view().dispatchTouchEvent(event(down, MotionEvent.ACTION_MOVE, x to y))
        }
        if (second) {
            pause(16)
            view().dispatchTouchEvent(event(down, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), x to y, other))
        }
        for ((dx, dy) in after) {
            pause(16); x += dx; y += dy
            view().dispatchTouchEvent(if (second) event(down, MotionEvent.ACTION_MOVE, x to y, other) else event(down, MotionEvent.ACTION_MOVE, x to y))
        }
        pause(16)
        if (second) view().dispatchTouchEvent(event(down, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), x to y, other))
        view().dispatchTouchEvent(event(down, MotionEvent.ACTION_UP, x to y))
        kb.idle()
    }

    private fun steps(n: Int, dx: Int, dy: Int) = List(n) { dx to dy }

    private fun field(info: EditorInfo, text: String, at: Int) {
        kb.open(info)
        kb.field.appReplace("", 0) // a fresh field each time
        kb.idle()
        kb.field.commitText(text, 1)
        kb.field.setSelection(at, at)
        kb.idle(500)
        kb.field.sentKeys.clear()
        kb.field.keyDowns.clear()
    }

    private val notes get() = EditorInfo().apply {
        packageName = "com.example.notes"
        inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE
    }

    /** Where a one-finger slide of the same moves puts the cursor in [text] from [at]. */
    private fun cursorAfter(text: String, at: Int, moves: List<Pair<Int, Int>>): Int {
        field(kb.textField(), text, at)
        slide(moves, second = false)
        return kb.field.selection.first
    }

    @Test
    fun `a second finger during the slide selects from the cursor, in Persian, English and a mixed line`() {
        for ((text, at) in listOf("سلام دوست من" to 9, "hello my friend" to 8, "سلام hello دوست" to 10)) {
            // Where the cursor is when the second finger touches, and where the whole slide takes it.
            val anchor = cursorAfter(text, at, steps(3, 6, 0))
            val reached = cursorAfter(text, at, steps(3, 6, 0) + steps(10, 4, 0))
            assertTrue("$text: the plain slide moved on: $anchor, $reached", reached != anchor)
            field(kb.textField(), text, at)
            slide(steps(3, 6, 0), steps(10, 4, 0))
            assertEquals("$text: the selection starts at the cursor", minOf(anchor, reached), low())
            assertEquals("$text: and ends where the slide reached", maxOf(anchor, reached), high())
            assertEquals("$text: nothing typed", text, kb.field.value)
        }
    }

    @Test
    fun `the selection crosses lines with Shift and the arrow key, never past the text's edges`() {
        field(notes, "سطر یک\nسطر دو\nسطر سه", 10) // place 3 of the second line
        slide(steps(3, 6, 0), steps(7, 0, -4)) // a little sideways, then a line up with two fingers
        val up = kb.field.keyDowns.filter { it.keyCode == KeyEvent.KEYCODE_DPAD_UP }
        assertEquals("one arrow up: ${kb.field.keyDowns}", 1, up.size)
        assertTrue("with Shift", up.single().isShiftPressed)
        assertTrue("a selection: ${kb.field.selection}", low() < high())
        assertTrue("it reaches the first line: ${kb.field.selection}", low() < 7)
        assertEquals("nothing typed", "سطر یک\nسطر دو\nسطر سه", kb.field.value)

        field(notes, "سطر یک\nسطر دو", 2)
        slide(steps(3, 6, 0), steps(26, 0, -4)) // two fingers, up past the first line
        val ups = kb.field.keyDowns.count { it.keyCode == KeyEvent.KEYCODE_DPAD_UP }
        assertTrue("at most the one arrow up that reaches the start: ${kb.field.keyDowns}", ups <= 1)
        assertEquals("the selection runs from the text's start", 0, low())
        assertEquals("nothing typed", "سطر یک\nسطر دو", kb.field.value)
    }

    @Test
    fun `lifting ends the selection, and the next slide moves the cursor again`() {
        field(kb.textField(), "سلام دوست من", 9)
        slide(steps(3, 6, 0), steps(10, 4, 0))
        assertTrue(low() < high())
        slide(steps(3, 6, 0) + steps(5, 4, 0), second = false)
        assertEquals("one finger: a cursor, no selection: ${kb.field.selection}", low(), high())
    }

    @Test
    fun `one held slide reaches any line - a finger pushed above the keys keeps going up`() {
        val text = (1..40).joinToString("\n") { "سطر $it" } // more lines than the keyboard is tall
        field(notes, text, text.length)
        var x = Keyboard.Key.getCenterX(space()).toFloat()
        var y = Keyboard.Key.getCenterY(space()).toFloat()
        val down = now()
        view().dispatchTouchEvent(event(down, MotionEvent.ACTION_DOWN, x to y))
        pause(500)
        while (y > -30f) {
            pause(16); y -= 8f
            view().dispatchTouchEvent(event(down, MotionEvent.ACTION_MOVE, x to y))
        }
        pause(4000) // the finger rests above the keys
        view().dispatchTouchEvent(event(down, MotionEvent.ACTION_UP, x to y))
        kb.idle()
        assertTrue("the first line is reached: ${kb.field.selection}", kb.field.selection.first <= "سطر 1".length)
        assertEquals("nothing typed", text, kb.field.value)
    }

    @Test
    fun `a finger at the bottom edge keeps going down`() {
        val text = (1..12).joinToString("\n") { "سطر $it" }
        field(notes, text, 0)
        val x = Keyboard.Key.getCenterX(space()).toFloat()
        var y = Keyboard.Key.getCenterY(space()).toFloat()
        val down = now()
        view().dispatchTouchEvent(event(down, MotionEvent.ACTION_DOWN, x to y))
        pause(500)
        while (y < view().height - 1f) {
            pause(16); y = minOf(y + 6f, view().height - 1f)
            view().dispatchTouchEvent(event(down, MotionEvent.ACTION_MOVE, x to y))
        }
        pause(4000)
        view().dispatchTouchEvent(event(down, MotionEvent.ACTION_UP, x to y))
        kb.idle()
        assertTrue("the last line is reached: ${kb.field.selection}", kb.field.selection.first > text.lastIndexOf('\n'))
    }

    /** Review, 3 Dec: after a selection made backwards, the next slide starts from its start, in the right line. */
    @Test
    fun `the slide after a backward selection moves from the selection's start`() {
        val text = "سلام دوست من عزیز"
        field(kb.textField(), text, 13)
        slide(steps(3, 6, 0), steps(10, 4, 0)) // in Persian, right goes back: the selection ends before its anchor
        assertTrue("a backward selection: ${kb.field.selection}", kb.field.selection.first > kb.field.selection.second)
        val low = low()
        slide(steps(3, -6, 0) + steps(5, -4, 0), second = false)
        val expected = cursorAfter(text, low, steps(3, -6, 0) + steps(5, -4, 0))
        field(kb.textField(), text, 13)
        slide(steps(3, 6, 0), steps(10, 4, 0))
        slide(steps(3, -6, 0) + steps(5, -4, 0), second = false)
        assertEquals("from the selection's start: ${kb.field.selection}", expected, kb.field.selection.first)
        assertEquals("nothing typed", text, kb.field.value)
    }
}
