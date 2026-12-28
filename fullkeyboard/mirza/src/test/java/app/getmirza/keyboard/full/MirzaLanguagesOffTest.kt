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
import com.anysoftkeyboard.rx.TestRxSchedulers
import com.menny.android.anysoftkeyboard.AnyApplication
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

/**
 * Owner, 26 Nov (1.0.20-alpha21, real phone): "Only Persian and English are switched on in Settings → زبان‌ها, but the
 * keyboard still gives me Arabic." Arabic is switched off on the real settings page (a tap on its row), then every way of
 * changing language on the real service — the language key, a long press on space, the next/previous keyboard keys —
 * never shows Arabic, also after the keyboard starts again. keyboard/SPEC_TESTS.md row ن۲.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaLanguagesOffTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        MirzaSpaceLanguage.set(context, true)
        kb.start()
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaSpaceLanguage.set(context, true)
    }

    private fun locale() = kb.service.keys().defaultDictionaryLocale.orEmpty()

    // Owner's screenshot, 5 Dec: the held language key opened Android's grey list with a purple «لغو» and the engine's
    // old settings, not the app's look.
    @Test
    fun `a held language key opens the app's own menu, and its rows change the language or open mirza's settings`() {
        kb.attachWindow()
        assertEquals("fa", locale().take(2))
        kb.press(KeyCodes.MODE_ALPHABET_POPUP)
        val sheet = kb.service.languageSheet
        assertTrue("the menu is open", sheet?.isShowing == true)
        assertFalse("not Android's list", sheet is androidx.appcompat.app.AlertDialog || sheet is android.app.AlertDialog)
        val rows = kb.views(sheet!!.window!!.decorView).filter { it.isClickable && it.contentDescription != null }
        val names = rows.map { it.contentDescription.toString() }
        assertEquals("one row per language that is on, then another keyboard, then settings: $names", AnyApplication.getKeyboardFactory(context).enabledIds.size + 2, names.size)
        assertTrue(names.toString(), names.containsAll(listOf("فارسی", "English")))
        assertEquals("تنظیم زبان‌ها", names.last())
        assertEquals("کیبورد دیگر", names[names.size - 2])
        rows.first { it.contentDescription == "English" }.performClick()
        kb.settle()
        assertEquals("en", locale().take(2))
        assertFalse("the menu closed", sheet.isShowing)

        kb.press(KeyCodes.MODE_ALPHABET_POPUP)
        val again = kb.service.languageSheet!!
        kb.views(again.window!!.decorView).first { it.contentDescription == "تنظیم زبان‌ها" }.performClick()
        val opened = shadowOf(kb.service).nextStartedActivity ?: shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).nextStartedActivity
        assertEquals("Mirza's settings, not the engine's", app.getmirza.qalam.VoicePanel.ACTION_SETTINGS, opened?.action)

        kb.press(KeyCodes.MODE_ALPHABET_POPUP)
        val closing = kb.service.languageSheet!!
        kb.service.onFinishInputView(true)
        assertFalse("the keyboard closing closes the menu", closing.isShowing)
    }

    private fun settingsPage(): View = MirzaKeysSettings.sections(Robolectric.buildActivity(Activity::class.java).setup().get())[0].view!!

    private fun row(page: View, name: String) = kb.views(page).filterIsInstance<ToggleRow>().first { it.contentDescription == name }

    /** The person taps the language's row on the settings page, as on the phone. */
    private fun tapLanguage(name: String) {
        row(settingsPage(), name).performClick()
        kb.settle()
    }

    /** A finger slides on the space bar, [dx] px sideways (owner, 27 Nov: the slide switches the language). */
    private fun slideOnSpace(dx: Int) {
        kb.attachWindow()
        val key = kb.service.keys().keys.first { it.primaryCode == KeyCodes.SPACE }
        val view = kb.service.inputView as View
        var x = Keyboard.Key.getCenterX(key).toFloat()
        val y = Keyboard.Key.getCenterY(key).toFloat()
        val down = SystemClock.uptimeMillis()
        view.dispatchTouchEvent(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0))
        repeat(10) {
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(30))
            x += dx / 10f
            view.dispatchTouchEvent(MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, x, y, 0))
        }
        view.dispatchTouchEvent(MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0))
        kb.idle()
    }

    /**
     * Every way the keyboard changes language, many times over; returns the languages of the letter pages seen. The
     * engine's next-keyboard keys also pass through the symbols pages (no language), which are left out.
     */
    private fun everySwitch(): Set<String> {
        val seen = linkedSetOf<String>()
        fun see() { seen += locale().substringBefore('_').substringBefore('-') }
        see()
        repeat(6) { kb.press(KeyCodes.MODE_ALPHABET); see() }
        repeat(4) { slideOnSpace(40); see() }
        repeat(4) { slideOnSpace(-40); see() }
        repeat(4) { kb.press(KeyCodes.KEYBOARD_CYCLE); see() }
        repeat(4) { kb.press(KeyCodes.KEYBOARD_REVERSE_CYCLE); see() }
        // From the symbols page the language key steps on too (PR #75).
        kb.press(KeyCodes.MODE_SYMBOLS)
        repeat(3) { kb.press(KeyCodes.MODE_ALPHABET); see() }
        return seen - ""
    }

    @Test
    fun `arabic switched off in settings never shows on any language switch, also after a restart`() {
        tapLanguage("عربی")
        assertFalse("the settings store has Arabic off", AnyApplication.getKeyboardFactory(context).isAddOnEnabled(MirzaFullKeyboardApp.ARABIC_KEYBOARD_ID))
        assertFalse("the settings page shows Arabic off", row(settingsPage(), "عربی").isChecked)

        assertEquals("only Persian and English while the keyboard is open", setOf("fa", "en"), everySwitch())

        kb.start() // the keyboard starts again (a new service on a new field)
        assertEquals("only Persian and English after a restart", setOf("fa", "en"), everySwitch())
        assertFalse("the settings page still shows Arabic off", row(settingsPage(), "عربی").isChecked)
    }

    @Test
    fun `arabic switched on again comes back`() {
        tapLanguage("عربی")
        tapLanguage("عربی")
        assertEquals(setOf("fa", "en", "ar"), everySwitch())
    }

    @Test
    fun `the languages summary names the languages that are on`() {
        // One row of the settings home, read again after each change on the languages page (as the list shows again).
        val row = MirzaKeysSettings.sections(Robolectric.buildActivity(Activity::class.java).setup().get())[0]
        assertEquals("فارسی، انگلیسی، عربی", row.caption)
        tapLanguage("عربی")
        assertEquals("فارسی، انگلیسی", row.caption)
        tapLanguage("انگلیسی")
        assertEquals("فارسی", row.caption)
        tapLanguage("عربی")
        assertEquals("فارسی، عربی", row.caption)
    }

    // ---- The switch's look (owner's screenshot, 26 Nov, dark: "on" was a pale track, "off" a dark track with a bright
    // thumb, easy to read the wrong way round). Gboard / Material: on = the accent track with the thumb at the end. ----

    private data class Look(val track: Int, val thumbAtEnd: Boolean)

    /** Draws a real switch and reads the track colour and which end the thumb is at (the end is the left in RTL). */
    private fun look(on: Boolean, dark: Boolean, rtl: Boolean): Look {
        val was = app.getmirza.qalam.MirzaTokens.dark
        app.getmirza.qalam.MirzaTokens.dark = dark
        try {
            val toggle = app.getmirza.qalam.MirzaToggle(context)
            toggle.layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            toggle.isChecked = on
            toggle.measure(0, 0)
            toggle.layout(0, 0, toggle.measuredWidth, toggle.measuredHeight)
            val bmp = android.graphics.Bitmap.createBitmap(toggle.width, toggle.height, android.graphics.Bitmap.Config.ARGB_8888)
            toggle.draw(android.graphics.Canvas(bmp))
            val mid = bmp.height / 2
            // The track between the two thumb places; the thumb is at the left or the right quarter.
            val track = bmp.getPixel(bmp.width / 2, mid)
            val left = bmp.getPixel(bmp.width / 4 - 1, mid)
            val right = bmp.getPixel(bmp.width * 3 / 4 + 1, mid)
            val thumbLeft = left != track && right == track
            val thumbRight = right != track && left == track
            assertTrue("the thumb is at one end (on=$on dark=$dark rtl=$rtl)", thumbLeft xor thumbRight)
            return Look(track, if (rtl) thumbLeft else thumbRight)
        } finally {
            app.getmirza.qalam.MirzaTokens.dark = was
        }
    }

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun `a switched-on switch has the accent track and its thumb at the end, in light and dark, left to right and right to left`() {
        val accent = app.getmirza.qalam.MirzaTokens.primary.main
        for (dark in listOf(false, true)) for (rtl in listOf(false, true)) {
            val on = look(on = true, dark = dark, rtl = rtl)
            val off = look(on = false, dark = dark, rtl = rtl)
            assertTrue("on: thumb at the end (dark=$dark rtl=$rtl)", on.thumbAtEnd)
            assertFalse("off: thumb at the start (dark=$dark rtl=$rtl)", off.thumbAtEnd)
            assertEquals("on: the accent track (dark=$dark rtl=$rtl)", Integer.toHexString(accent), Integer.toHexString(on.track))
            assertTrue("off is not the accent (dark=$dark rtl=$rtl)", off.track != accent)
        }
    }
}
