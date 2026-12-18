package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.ToggleRow
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * ن۲ (owner, 27 Nov: "You did not build language switching with space correctly. Samsung's way: we hold the space bar
 * and move left and right."). With the setting «عوض کردن زبان با فاصله» on (the default), a finger on the space bar that
 * slides sideways past the slide's start switches the language once for that touch: right to the next language, left
 * to the previous one. The cursor does not move in that touch. A plain long press on space no longer switches. With
 * the setting off the slide moves the cursor (پ۸, [MirzaSpaceSlideTest]). Driven through the real keyboard view with
 * touches on a fake field; the test keyboard has Persian, English and Arabic, in that order.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaSpaceLanguageSlideTest {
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

    private fun pause(ms: Long) {
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    }

    private fun touch(down: Long, action: Int, x: Float, y: Float) {
        view().dispatchTouchEvent(MotionEvent.obtain(down, now(), action, x, y, 0))
    }

    /**
     * A finger goes down on the middle of the space bar, [rest] ms still, then slides by each of [parts] px in turn
     * (negative: left) in moves of 4 px every [every] ms, and up. Returns the language after each move.
     */
    private fun slideOnSpace(vararg parts: Int, rest: Long = 200, every: Long = 16): List<String> {
        val x0 = Keyboard.Key.getCenterX(space()).toFloat()
        val y = Keyboard.Key.getCenterY(space()).toFloat()
        val down = now()
        var x = x0
        val seen = mutableListOf<String>()
        touch(down, MotionEvent.ACTION_DOWN, x, y)
        if (rest > 0) pause(rest)
        for (part in parts) {
            repeat(Math.abs(part) / 4) {
                pause(every); x += if (part < 0) -4 else 4
                touch(down, MotionEvent.ACTION_MOVE, x, y)
                seen += language()
            }
        }
        pause(16)
        touch(down, MotionEvent.ACTION_UP, x, y)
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
    fun `a slide to the right on the space bar switches to the next language, each touch one step`() {
        assertEquals("fa", language())
        slideOnSpace(40)
        assertEquals("right: the next language", "en", language())
        slideOnSpace(40)
        assertEquals("right again: the one after", "ar", language())
        slideOnSpace(40)
        assertEquals("and round to the first", "fa", language())
    }

    @Test
    fun `a slide to the left on the space bar switches to the previous language`() {
        assertEquals("fa", language())
        slideOnSpace(-40)
        assertEquals("left of Persian is the last language", "ar", language())
        slideOnSpace(-40)
        assertEquals("left again", "en", language())
        slideOnSpace(-40)
        assertEquals("fa", language())
    }

    @Test
    fun `one touch switches the language once, however far or back and forth the finger goes`() {
        val seen = slideOnSpace(160)
        assertEquals("a long slide is one switch: $seen", "en", language())
        assertEquals("only Persian and then English were shown: $seen", listOf("fa", "en"), seen.distinct())
        val back = slideOnSpace(60, -120, 60)
        assertEquals("turning back in the same touch does not switch again: $back", "ar", language())
        assertEquals(listOf("en", "ar"), back.distinct())
    }

    @Test
    fun `the new language shows as soon as the finger passes the start, before it lifts`() {
        val seen = slideOnSpace(40)
        // 28 px to start: six 4 px moves reach 24 px (before), the seventh reaches 28 px (at start).
        assertEquals("not before the start distance: $seen", "fa", seen[5])
        assertEquals("at the start distance, the finger still down: $seen", "en", seen[6])
        val shown = (view() as com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase).keyboard as com.anysoftkeyboard.keyboards.AnyKeyboard
        assertTrue("the keys on the screen (the space bar's name) are the new language: ${shown.defaultDictionaryLocale}", shown.defaultDictionaryLocale.orEmpty().startsWith("en"))
    }

    @Test
    fun `the slide that switches the language moves no cursor and types nothing`() {
        field("سلام دوست", 5)
        slideOnSpace(80)
        slideOnSpace(-80)
        assertEquals("the cursor stays", 5, cursor())
        assertEquals("the text is the same, no space typed", "سلام دوست", kb.field.value)
        assertTrue("no key event: ${kb.field.sentKeys}", kb.field.sentKeys.isEmpty())
    }

    /**
     * Owner, 29 Nov: on his phone only a hold and then a slide switched the language; on Samsung the hold takes the
     * cursor and the quick flick switches ([MirzaSpaceHoldCursorTest]). Before, this test asked for the switch.
     */
    @Test
    fun `a rest on space before the slide holds the cursor and switches no language, as on Samsung`() {
        slideOnSpace(40, rest = 500)
        assertEquals("fa", language())
    }

    /**
     * Owner, 29 Nov (was 27 Nov: "we HOLD the space bar and move left and right", read then as a language switch).
     * A finger that rests longer than a long press and then slides moves the cursor; the space bar's long press waits
     * for the lift, so nothing is written.
     */
    @Test
    fun `a finger that rests on space longer than a long press and then slides moves the cursor and writes nothing`() {
        field("سلام", 2)
        slideOnSpace(40, rest = 800)
        assertEquals("held 800 ms, then right: no language change", "fa", language())
        assertEquals("no half-space and no space", "سلام", kb.field.value)
        assertEquals("right in Persian text: back to the start", 0, cursor())
        slideOnSpace(-40, rest = 2000)
        assertEquals("held 2 s, then left: three places on", 3, cursor())
        assertEquals("fa", language())
        assertEquals("سلام", kb.field.value)
        assertTrue("no key event: ${kb.field.sentKeys}", kb.field.sentKeys.isEmpty())
        assertFalse("no popup is left open", (view() as com.anysoftkeyboard.keyboards.views.AnyKeyboardViewWithMiniKeyboard).isPopupKeyboardShowing)
    }

    @Test
    fun `a hold on space without a slide writes the half-space when the finger lifts, not before`() {
        field("سلام", 2)
        val x = Keyboard.Key.getCenterX(space()).toFloat()
        val y = Keyboard.Key.getCenterY(space()).toFloat()
        val down = now()
        touch(down, MotionEvent.ACTION_DOWN, x, y)
        pause(1500)
        assertEquals("nothing while the finger is down (it may still slide)", "سلام", kb.field.value)
        assertFalse("and no popup", (view() as com.anysoftkeyboard.keyboards.views.AnyKeyboardViewWithMiniKeyboard).isPopupKeyboardShowing)
        touch(down, MotionEvent.ACTION_UP, x, y)
        kb.idle()
        assertEquals("the lift writes the half-space, and no space", "سل\u200Cام", kb.field.value)
        assertEquals("fa", language())
        // A finger never lifts where it went down: a wobble under the slide's start distance is still the hold.
        slideOnSpace(8, rest = 800)
        assertEquals("سل\u200C\u200Cام", kb.field.value)
        assertEquals("fa", language())
        assertFalse((view() as com.anysoftkeyboard.keyboards.views.AnyKeyboardViewWithMiniKeyboard).isPopupKeyboardShowing)
        // English has no long press on space: the hold writes its space, as before.
        slideOnSpace(40)
        assertEquals("en", language())
        slideOnSpace(rest = 1500)
        assertEquals("سل\u200C\u200C ام", kb.field.value)
    }

    @Test
    fun `a plain long press on space switches no language`() {
        slideOnSpace(rest = 1500)
        assertEquals("held still for 1.5 s: still Persian", "fa", language())
        slideOnSpace(rest = 1500)
        assertEquals("fa", language())
    }

    @Test
    fun `with two languages a slide to either side goes to the other one`() {
        val page = MirzaKeysSettings.sections(Robolectric.buildActivity(Activity::class.java).setup().get())[0].view!!
        try {
            kb.views(page).filterIsInstance<ToggleRow>().first { it.contentDescription == "عربی" }.performClick()
            kb.settle()
            slideOnSpace(40)
            assertEquals("en", language())
            slideOnSpace(40)
            assertEquals("fa", language())
            slideOnSpace(-40)
            assertEquals("en", language())
            slideOnSpace(-40)
            assertEquals("fa", language())
        } finally {
            com.menny.android.anysoftkeyboard.AnyApplication.getKeyboardFactory(context).setAddOnEnabled(MirzaFullKeyboardApp.ARABIC_KEYBOARD_ID, true)
        }
    }

    @Test
    fun `a slide on space on a symbols page goes to the letters of the next language`() {
        kb.press(KeyCodes.MODE_SYMBOLS)
        slideOnSpace(40)
        assertEquals("en", language())
        assertTrue("the English letters are showing", kb.service.keys().keys.any { it.primaryCode == 'q'.code })
    }

    @Test
    fun `with the setting off the slide moves the cursor and switches no language`() {
        MirzaSpaceLanguage.set(context, false)
        field("سلام دوست", 9)
        slideOnSpace(60)
        assertEquals("fa", language())
        assertEquals("1 + 4 places back in the Persian text", 4, cursor())
        assertEquals("سلام دوست", kb.field.value)
    }

    @Test
    fun `a tap and a short wobble on space write a space and switch nothing`() {
        kb.type("سلام")
        slideOnSpace(rest = 0)
        assertEquals("سلام ", kb.field.value)
        kb.type("من")
        slideOnSpace(12, rest = 0) // under the start distance
        assertEquals("سلام من ", kb.field.value)
        kb.type("و")
        slideOnSpace(-12, rest = 100)
        assertEquals("سلام من و ", kb.field.value)
        assertEquals("fa", language())
    }

    @Test
    fun `after the slide the next taps type as usual`() {
        slideOnSpace(40)
        assertEquals("en", language())
        assertTrue(
            "no key is held after the slide",
            MirzaTouchBias.shared.prepare() != com.anysoftkeyboard.keyboards.views.MirzaTouchAreas.HELD,
        )
        val letter = kb.service.keys().keys.first { it.primaryCode == 'a'.code }
        val x = Keyboard.Key.getCenterX(letter).toFloat()
        val y = Keyboard.Key.getCenterY(letter).toFloat()
        val down = now()
        touch(down, MotionEvent.ACTION_DOWN, x, y)
        pause(60)
        touch(down, MotionEvent.ACTION_UP, x, y)
        kb.idle()
        slideOnSpace(rest = 0)
        assertEquals("a ", kb.field.value)
    }

    @Test
    fun `the screen reader has a next-language action on space while the setting is on`() {
        fun actions(): Map<String, Int> {
            val provider = view().accessibilityNodeProvider!!
            val node = provider.createAccessibilityNodeInfo(kb.service.keys().keys.indexOf(space()))!!
            return node.actionList.filter { it.label != null }.associate { it.label.toString() to it.id }
        }
        assertTrue("space offers «زبان بعدی»: ${actions().keys}", "زبان بعدی" in actions().keys)
        assertTrue("and its own long press, the half-space: ${actions().keys}", "نوشتن نیم‌فاصله" in actions().keys)
        val index = kb.service.keys().keys.indexOf(space())
        assertTrue(view().accessibilityNodeProvider!!.performAction(index, actions().getValue("زبان بعدی"), null))
        kb.idle()
        assertEquals("the action switched to the next language", "en", language())
        assertEquals("nothing was typed", "", kb.field.value)
        MirzaSpaceLanguage.set(context, false)
        assertFalse("off: the action is gone: ${actions().keys}", "زبان بعدی" in actions().keys)
    }

    @Test
    fun `the setting's row names the slide`() {
        val page = MirzaKeysSettings.sections(Robolectric.buildActivity(Activity::class.java).setup().get())[2].view!!
        val texts = kb.views(page).mapNotNull { (it as? android.widget.TextView)?.text?.toString() }
        assertTrue("title: $texts", "روش تغییر زبان" in texts)
        assertTrue("help: $texts", "کشیدن روی کلید فاصله یا نمایش دکمه‌ی تغییر زبان" in texts)
    }

    @Test
    fun `sliding space shows the floating language pill with the new language and hides after lift`() {
        val pill = view().rootView.findViewWithTag<android.view.ViewGroup>(MirzaSpaceLanguagePill.TAG)
            ?: error("floating language pill missing from input shell")
        assertEquals("hidden before slide", View.GONE, pill.visibility)

        val x0 = Keyboard.Key.getCenterX(space()).toFloat()
        val y = Keyboard.Key.getCenterY(space()).toFloat()
        val down = now()
        var x = x0
        touch(down, MotionEvent.ACTION_DOWN, x, y)
        pause(60)
        repeat(10) {
            pause(16); x += 4f
            touch(down, MotionEvent.ACTION_MOVE, x, y)
        }
        assertEquals("en", language())
        assertEquals("pill visible while finger is still down", View.VISIBLE, pill.visibility)
        val shown = (0 until pill.childCount).mapNotNull { (pill.getChildAt(it) as? android.widget.TextView)?.text?.toString() }
        assertTrue("pill shows the new language: $shown", shown.any { it.equals("English", ignoreCase = true) })

        pause(16)
        touch(down, MotionEvent.ACTION_UP, x, y)
        pause(MirzaSpaceLanguagePill.RELEASE_HOLD_MS + MirzaSpaceLanguagePill.FADE_OUT_MS + 100L)
        assertEquals("pill hides after release hold and fade", View.GONE, pill.visibility)
    }

    /** Owner, 10 Dec (Samsung video): while space moves the cursor the keys fade and «کنترل مکان‌نما» shows. */
    @Test
    fun `holding space to move the cursor fades the keys and shows the cursor label until the lift`() {
        field("سلام دوست", 9)
        val label = view().rootView.findViewWithTag<android.widget.TextView>(MirzaCursorModeOverlay.TAG)
            ?: error("cursor label missing from input shell")
        assertEquals("hidden before the slide", View.GONE, label.visibility)
        assertEquals(1f, view().alpha)

        val x0 = Keyboard.Key.getCenterX(space()).toFloat()
        val y = Keyboard.Key.getCenterY(space()).toFloat()
        val down = now()
        var x = x0
        touch(down, MotionEvent.ACTION_DOWN, x, y)
        pause(800)
        repeat(10) {
            pause(16); x -= 4f
            touch(down, MotionEvent.ACTION_MOVE, x, y)
        }
        pause(MirzaCursorModeOverlay.FADE_MS + 50)
        assertEquals("label shows while the finger is down", View.VISIBLE, label.visibility)
        assertEquals("کنترل مکان‌نما", label.text.toString())
        assertTrue("keys fade: ${view().alpha}", view().alpha < 0.5f)

        touch(down, MotionEvent.ACTION_UP, x, y)
        kb.idle()
        assertEquals("label goes at the lift", View.GONE, label.visibility)
        assertEquals("keys come back at the lift", 1f, view().alpha)
        assertEquals("the cursor moved, the text did not change", "سلام دوست", kb.field.value)
    }

    @Test
    fun `a language slide shows no cursor label and leaves the keys as they are`() {
        val label = view().rootView.findViewWithTag<android.widget.TextView>(MirzaCursorModeOverlay.TAG)!!
        val x0 = Keyboard.Key.getCenterX(space()).toFloat()
        val y = Keyboard.Key.getCenterY(space()).toFloat()
        val down = now()
        var x = x0
        touch(down, MotionEvent.ACTION_DOWN, x, y)
        pause(60)
        repeat(10) {
            pause(16); x += 4f
            touch(down, MotionEvent.ACTION_MOVE, x, y)
        }
        assertEquals("en", language())
        assertEquals(View.GONE, label.visibility)
        assertEquals(1f, view().alpha)
        touch(down, MotionEvent.ACTION_UP, x, y)
        kb.idle()
    }

    @Test
    fun `space bar arrows have wider breathing room around the language name`() {
        assertTrue(
            "arrow gap should be wider than the old 8 dp",
            com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase.MIRZA_LANGUAGE_ARROW_GAP_DP >= 14f,
        )
    }
}
