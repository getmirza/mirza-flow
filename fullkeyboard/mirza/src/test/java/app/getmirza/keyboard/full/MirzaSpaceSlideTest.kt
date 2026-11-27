package app.getmirza.keyboard.full

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * پ۸ (plan WP A7; PERSIAN_WEAKNESSES ۷; review 1): a slide on the space bar moves the cursor as on Gboard, one place per
 * 10 dp of the finger's way, in the finger's direction on the screen, and stops at the start and end of the line. The
 * slide starts once the finger is 16 dp sideways and the touch is 150 ms old, so a quick tap, even a sideways brush,
 * types its space. Owner, 27 Nov: the slide moves the cursor only while «عوض کردن زبان با فاصله» is off (on, it
 * switches the language: [MirzaSpaceLanguageSlideTest]); holding space no longer switches the language. The space
 * bar's own long press comes after 600 ms; a sideways finger is never a hold.
 * Driven through the real keyboard view with touches on a fake field.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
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
        MirzaSpaceLanguage.set(context, false) // owner, 27 Nov: the cursor slide is the setting-off behaviour
        kb.start(mapOf("تهارن" to "تهران"))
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
    private fun cursor() = kb.field.selection.first

    /** [ms] of the phone's clock pass (the main looper's clock is the event clock). */
    private fun pause(ms: Long) {
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    }

    private fun now() = SystemClock.uptimeMillis()

    /** One finger (id 0) or two (ids 0 and 1) on the keys. */
    private fun touch(down: Long, at: Long, action: Int, vararg fingers: Pair<Float, Float>) {
        val props = Array(fingers.size) { MotionEvent.PointerProperties().apply { id = it; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = Array(fingers.size) { MotionEvent.PointerCoords().apply { x = fingers[it].first; y = fingers[it].second; pressure = 1f; size = 1f } }
        view().dispatchTouchEvent(MotionEvent.obtain(down, at, action, fingers.size, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0))
    }

    /**
     * A finger goes down on the middle of the space bar, [rest] ms still, then slides by each of [parts] px in turn
     * (negative: left) in moves of 4 px every [every] ms, [hold] ms still, and up. Returns the cursor after each move.
     */
    private fun slideOnSpace(vararg parts: Int, rest: Long = 0, every: Long = 16, hold: Long = 0): List<Int> {
        val x0 = Keyboard.Key.getCenterX(space()).toFloat()
        val y = Keyboard.Key.getCenterY(space()).toFloat()
        val down = SystemClock.uptimeMillis()
        var x = x0
        val seen = mutableListOf<Int>()
        touch(down, down, MotionEvent.ACTION_DOWN, x to y)
        if (rest > 0) pause(rest)
        for (part in parts) {
            repeat(Math.abs(part) / 4) {
                pause(every); x += if (part < 0) -4 else 4
                touch(down, now(), MotionEvent.ACTION_MOVE, x to y)
                seen += cursor()
            }
        }
        if (hold > 0) pause(hold)
        pause(16)
        touch(down, now(), MotionEvent.ACTION_UP, x to y)
        kb.idle()
        return seen
    }

    /** The field holds [text] with the cursor at [at] (as after a tap in the text). */
    private fun field(text: String, at: Int) {
        kb.field.commitText(text, 1)
        kb.field.setSelection(at, at)
        kb.idle(500)
        kb.field.sentKeys.clear()
    }

    @Test
    fun `a slow slide on the space bar moves the cursor one place per step and types nothing`() {
        field("سلام دوست", 9)
        slideOnSpace(60, rest = 200)
        // 16 dp to start, then one place per 10 dp: 1 + 4 places; right in Persian goes back in the text.
        assertEquals("five places back", 4, cursor())
        assertEquals("the text is the same, no space typed", "سلام دوست", kb.field.value)
        assertTrue("no arrow key is ever sent: ${kb.field.sentKeys}", kb.field.sentKeys.isEmpty())
        assertTrue("still the Persian letters: ${locale()}", persianLetters())
        slideOnSpace(-60, rest = 200)
        assertEquals("and back again", 9, cursor())
    }

    @Test
    fun `turning back inside one slide moves the cursor back the other way`() {
        field("سلام", 4)
        val seen = slideOnSpace(32, -20, rest = 200)
        assertTrue("two places back on the way right: $seen", 2 in seen)
        assertEquals("one place on again after turning: $seen", 3, cursor())
        assertEquals("سلام", kb.field.value)
    }

    /** Review 1, finding 1: a sideways brush or even a quick flick under 150 ms is a tap: the space is typed. */
    @Test
    fun `a quick sideways brush on space types the space and moves nothing`() {
        kb.type("سلام")
        slideOnSpace(-40, every = 8) // 40 dp in 80 ms
        assertEquals("سلام ", kb.field.value)
        kb.type("من")
        slideOnSpace(80, every = 5) // a fast flick: 80 dp in 100 ms
        assertEquals("سلام من ", kb.field.value)
        assertTrue("still the Persian letters: ${locale()}", persianLetters())
    }

    @Test
    fun `a tap on the space bar still types a space`() {
        kb.type("سلام")
        slideOnSpace(4) // a finger's wobble
        assertTrue("no cursor key: ${kb.field.sentKeys}", kb.field.sentKeys.isEmpty())
        assertEquals("سلام ", kb.field.value)
    }

    /** Emulator, 26 Nov: `adb shell input motionevent` gives every event its own down time; the slide still starts. */
    @Test
    fun `a slide whose events each carry a new down time still moves the cursor`() {
        field("سلام دوست", 9)
        val x0 = Keyboard.Key.getCenterX(space()).toFloat()
        val y = Keyboard.Key.getCenterY(space()).toFloat()
        touch(now(), now(), MotionEvent.ACTION_DOWN, x0 to y)
        var x = x0
        repeat(12) { pause(30); x += 4; val t = now(); touch(t, t, MotionEvent.ACTION_MOVE, x to y) }
        pause(16)
        touch(now(), now(), MotionEvent.ACTION_UP, x to y)
        kb.idle()
        assertEquals("1 + 3 places", 5, cursor())
        assertEquals("سلام دوست", kb.field.value)
    }

    /** A6 next to A7: the slide ends the space press, so the next tap right after a slide has the touch areas again. */
    @Test
    fun `after a slide the touch areas do not count the space press as still held`() {
        field("سلام دوست", 9)
        slideOnSpace(40, rest = 200)
        assertTrue("the slide moved: ${cursor()}", cursor() < 9)
        assertTrue(
            "no key is held after the slide",
            MirzaTouchBias.shared.prepare() != com.anysoftkeyboard.keyboards.views.MirzaTouchAreas.HELD,
        )
    }

    /** A6 next to a hold on space (owner, 27 Nov: the hold switches no language): the next taps have the touch areas. */
    @Test
    fun `after a hold on space the language is the same and the touch areas do not count the press as still held`() {
        field("سلام", 4)
        MirzaSpaceLanguage.set(context, true)
        slideOnSpace(rest = 1500) // held still
        assertTrue("the hold switched nothing: ${locale()}", persianLetters())
        assertTrue(
            "no key is held after the hold",
            MirzaTouchBias.shared.prepare() != com.anysoftkeyboard.keyboards.views.MirzaTouchAreas.HELD,
        )
        // The same for a letter's long press (the popup takes the press; no release comes for the letter).
        val letter = kb.service.keys().keys.first { it.primaryCode == 'ا'.code }
        val x = Keyboard.Key.getCenterX(letter).toFloat()
        val y = Keyboard.Key.getCenterY(letter).toFloat()
        val down = now()
        touch(down, down, MotionEvent.ACTION_DOWN, x to y)
        pause(1500)
        touch(down, now(), MotionEvent.ACTION_UP, x to y)
        kb.idle()
        assertTrue(
            "no key is held after a letter's long press",
            MirzaTouchBias.shared.prepare() != com.anysoftkeyboard.keyboards.views.MirzaTouchAreas.HELD,
        )
    }

    /** Review 1, finding 2: a slow slide and a rest before the slide are not a hold. */
    @Test
    fun `a slow slide at 20 dp a second moves the cursor and never switches the language`() {
        field("سلام دوست", 9)
        slideOnSpace(40, every = 200) // 4 dp every 200 ms
        assertTrue("the slide moved the cursor: ${cursor()} (${locale()})", cursor() < 9)
        assertTrue("no language change: ${locale()}", persianLetters())
        assertEquals("سلام دوست", kb.field.value)
    }

    @Test
    fun `a rest of 400 ms and then a slide moves the cursor`() {
        field("سلام دوست", 9)
        slideOnSpace(40, rest = 400)
        assertEquals("1 + 2 places (${locale()})", 6, cursor())
        assertTrue("no language change: ${locale()}", persianLetters())
    }

    @Test
    fun `a slide that lasts longer than a hold never switches the language`() {
        field("سلام", 4)
        slideOnSpace(30, rest = 200, hold = 1500)
        assertTrue("the slide moved the cursor: ${cursor()}", cursor() < 4)
        assertTrue("no language change: ${locale()}", persianLetters())
        assertEquals("سلام", kb.field.value)
    }

    /**
     * Owner, 27 Nov: a hold on space is the key's own long press (in Persian it writes the half-space); with the
     * setting off a slide after it moves no cursor and switches nothing. With the setting on the long press waits for
     * the lift, so a slide after any hold switches the language and writes nothing (owner, 27 Nov: "we HOLD the space
     * bar and move left and right").
     */
    @Test
    fun `holding space switches no language and a slide after the hold moves no cursor`() {
        field("سلام", 2)
        slideOnSpace(-60, rest = 1500)
        assertTrue("the hold switched nothing: ${locale()}", persianLetters())
        assertEquals("the key's own long press wrote the half-space", "سل\u200Cام", kb.field.value)
        assertEquals("the cursor is after it, the slide moved nothing", 3, cursor())
        MirzaSpaceLanguage.set(context, true)
        slideOnSpace(-60, rest = 1500)
        assertTrue("with the language slide on, the slide after the hold switches to the previous language: ${locale()}", locale().startsWith("ar"))
        assertEquals("and the hold wrote nothing", "سل\u200Cام", kb.field.value)
        assertEquals("no cursor move", 3, cursor())
    }

    /** Review 1, finding 3: past the start or end of the text nothing is sent, so no app can move to another field. */
    @Test
    fun `the slide stops at the start and end of the text and sends no key`() {
        field("سلام", 4)
        slideOnSpace(-60, rest = 200) // the end of a Persian line is its left edge
        assertEquals("nothing moves past the end", 4, cursor())
        slideOnSpace(200, rest = 200) // far more steps than letters
        assertEquals("stops at the start", 0, cursor())
        assertTrue("no arrow key: ${kb.field.sentKeys}", kb.field.sentKeys.isEmpty())
        field("", 0)
        kb.field.setSelection(0, 0)
        slideOnSpace(-60, rest = 200)
        slideOnSpace(60, rest = 200)
        assertTrue("an empty field: no key either: ${kb.field.sentKeys}", kb.field.sentKeys.isEmpty())
    }

    /** Review 1, finding 4: with own-word records the field is read once for a slide, not once per step. */
    @Test
    fun `a long slide reads the whole field once, not once per step`() {
        kb.type("تهارن")
        kb.space()
        kb.type("را دیدیم و رفتیم خانه")
        kb.space()
        assertEquals("the correction gives an own-word record", "تهران را دیدیم و رفتیم خانه ", kb.field.value)
        kb.idle(500)
        val before = kb.field.extractedReads
        slideOnSpace(200, rest = 200, every = 16) // 19 places
        kb.idle(500)
        val reads = kb.field.extractedReads - before
        assertTrue("the slide moved: ${cursor()}", cursor() <= 28 - 15)
        assertTrue("whole-field reads for one slide: $reads", reads <= 2)
    }

    /** Review 1, finding 5: a second finger before the start means no slide; a slide follows its own finger only. */
    @Test
    fun `a second finger before the start stops the slide and a lost up does not leave a slide running`() {
        field("سلام دوست", 9)
        val x0 = Keyboard.Key.getCenterX(space()).toFloat()
        val y = Keyboard.Key.getCenterY(space()).toFloat()
        val other = (x0 + 200f) to y - 300f
        val down = SystemClock.uptimeMillis()
        touch(down, down, MotionEvent.ACTION_DOWN, x0 to y)
        pause(50)
        touch(down, now(), MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), x0 to y, other)
        var x = x0
        repeat(15) { pause(16); x += 4; touch(down, now(), MotionEvent.ACTION_MOVE, x to y, other) }
        assertEquals("no slide with two fingers down first", 9, cursor())

        // A slide whose UP never comes; the next touch starts afresh and a tap types its letter.
        val d2 = now()
        touch(d2, d2, MotionEvent.ACTION_DOWN, x0 to y)
        pause(200)
        var x2 = x0
        repeat(8) { pause(16); x2 += 4; touch(d2, now(), MotionEvent.ACTION_MOVE, x2 to y) }
        val afterSlide = cursor()
        assertTrue("the slide moved: $afterSlide", afterSlide < 9)
        kb.idle()
        val letter = kb.service.keys().keys.first { it.primaryCode == 'ب'.code }
        val d3 = now()
        touch(d3, d3, MotionEvent.ACTION_DOWN, Keyboard.Key.getCenterX(letter).toFloat() to Keyboard.Key.getCenterY(letter).toFloat())
        pause(60)
        touch(d3, now(), MotionEvent.ACTION_UP, Keyboard.Key.getCenterX(letter).toFloat() to Keyboard.Key.getCenterY(letter).toFloat())
        kb.idle()
        assertTrue("the tap after a lost up types its letter: ${kb.field.value}", kb.field.value.contains('ب'))
    }

    @Test
    fun `a slide follows its own finger when a second finger comes later`() {
        field("سلام دوست", 9)
        val x0 = Keyboard.Key.getCenterX(space()).toFloat()
        val y = Keyboard.Key.getCenterY(space()).toFloat()
        val down = SystemClock.uptimeMillis()
        touch(down, down, MotionEvent.ACTION_DOWN, x0 to y)
        pause(200)
        var x = x0
        repeat(5) { pause(16); x += 4; touch(down, now(), MotionEvent.ACTION_MOVE, x to y) } // 20 dp: one place
        assertEquals(8, cursor())
        // A second finger lands far to the left and moves left; the first finger does not move.
        var ox = x0 - 150f
        touch(down, now(), MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), x to y, ox to y)
        repeat(10) { pause(16); ox -= 8; touch(down, now(), MotionEvent.ACTION_MOVE, x to y, ox to y) }
        assertEquals("the other finger moves nothing", 8, cursor())
        touch(down, now(), MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), x to y, ox to y)
        pause(16)
        touch(down, now(), MotionEvent.ACTION_UP, x to y)
        kb.idle()
        assertEquals("سلام دوست", kb.field.value)
    }

    /**
     * PERSIAN_WEAKNESSES ۷: the cursor goes where the finger goes on the screen, whatever the text's direction. Persian is
     * written right to left, so a slide to the left moves the cursor towards the end of a Persian word; in English
     * towards the start; in mixed text through each word as it is shown.
     */
    @Test
    fun `the cursor follows the finger on the screen in persian, english and mixed text`() {
        fun oneStep(text: String, at: Int, left: Boolean): Int {
            kb.field.setSelection(0, kb.field.value.length)
            kb.field.commitText("", 1)
            field(text, at)
            slideOnSpace(if (left) -16 else 16, rest = 200) // the start distance: one place
            return cursor()
        }
        assertEquals("Persian, finger left: one letter on in the text", 3, oneStep("سلام دوست", 2, true))
        assertEquals("Persian, finger right: one letter back", 1, oneStep("سلام دوست", 2, false))
        assertEquals("English, finger left: one letter back", 1, oneStep("hello", 2, true))
        assertEquals("English, finger right: one letter on", 3, oneStep("hello", 2, false))
        assertEquals("mixed, in the English word, finger left: back", 7, oneStep("سلام hello", 8, true))
        assertEquals("mixed, in the English word, finger right: on", 9, oneStep("سلام hello", 8, false))
        assertEquals("mixed, in the Persian word, finger left: on", 2, oneStep("سلام hello", 1, true))
    }
}
