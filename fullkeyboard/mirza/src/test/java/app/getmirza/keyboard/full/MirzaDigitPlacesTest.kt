package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import app.getmirza.qalam.tr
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
import org.robolectric.annotation.Config

/**
 * Owner, 17 Dec 2026: one «عددها» setting chooses the number row and the digits of each place (no row; English in both;
 * Persian in both; Persian above the letters and English in symbols; the reverse). A sign between numbers (: - + × ÷ /
 * =) brings the letters back only when the symbols page would type the other shape of digit.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaDigitPlacesTest {
    private val kb = KeyboardHarness()
    private val chat get() = EditorInfo().apply {
        packageName = "org.telegram.messenger"
        inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE
        hintText = "پیام"
    }

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        kb.start()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) // the first open is voice
    }

    @After
    fun tearDown() {
        MirzaLetterDigits.set(kb.service, MirzaLetterDigits.Choice.PERSIAN)
        kb.stop()
    }

    private fun codes() = kb.service.keys().keys.map { it.primaryCode }
    private fun letters() = 'ص'.code in codes()

    private fun choose(choice: MirzaLetterDigits.Choice) {
        MirzaLetterDigits.set(kb.service, choice)
        // The keyboards are built again for the new number row, as when the keyboard comes back from its settings.
        kb.stop()
        kb.start()
        runCatching { kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) } // only the very first open is voice
        kb.open(chat)
        kb.idle()
        repeat(4) { if (!kb.service.keys().defaultDictionaryLocale.orEmpty().startsWith("fa")) kb.press(KeyCodes.MODE_ALPHABET) }
        assertTrue("on the Persian keys: ${kb.service.keys().keyboardId}", kb.service.keys().defaultDictionaryLocale.orEmpty().startsWith("fa"))
        kb.field.appReplace("")
        kb.idle()
    }

    private fun symbols() {
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertFalse("on the symbols page", letters())
    }

    @Test
    fun `the six choices are listed in the owner's order and each place gets its digits`() {
        assertEquals(
            listOf("NO_ROW", "BOTH_LATIN", "BOTH_PERSIAN", "PERSIAN", "LATIN", "AUTO"),
            MirzaLetterDigits.ORDER.map { it.name },
        )
        for (choice in MirzaLetterDigits.ORDER) {
            choose(choice)
            assertEquals("number row of $choice", choice.numberRow, MirzaNumberRow.isOn(kb.service))
            symbols()
            val zero = if (choice.symbols == DigitShape.PERSIAN) '۰' else '0'
            assertTrue("symbols page of $choice has ${choice.symbols} digits: ${kb.service.keys().keyboardId} ${codes().filter { it in 32..0xFFFF }.map { it.toChar() }.joinToString("")}", zero.code in codes())
        }
    }

    @Test
    fun `persian above the letters and english in symbols - a sum keeps persian digits`() {
        choose(MirzaLetterDigits.Choice.PERSIAN)
        kb.press('۲'.code)
        symbols()
        kb.press('×'.code)
        assertTrue("the letters are back after ×", letters())
        kb.press('۳'.code)
        assertEquals("۲×۳", kb.field.value.trim())
    }

    @Test
    fun `persian in both places - the symbols page stays after a sign`() {
        choose(MirzaLetterDigits.Choice.BOTH_PERSIAN)
        kb.press('۲'.code)
        symbols()
        kb.press('+'.code)
        assertFalse("the symbols page stays: its digits are Persian too", letters())
        kb.press('۵'.code)
        assertEquals("۲+۵", kb.field.value.trim())
    }

    @Test
    fun `english above the letters and persian in symbols - a range typed in symbols stays there`() {
        choose(MirzaLetterDigits.Choice.LATIN)
        symbols()
        kb.press('۱'.code)
        kb.press('-'.code)
        assertFalse("the page's digits match the number: it stays", letters())
        kb.press('۲'.code)
        assertEquals("۱-۲", kb.field.value.trim())
    }

    @Test
    fun `a saved switched-off number row reads back as the no-row choice`() {
        MirzaNumberRow.set(kb.service, false)
        com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences.create(kb.service).edit().remove("mirza_letter_digits").commit()
        MirzaLetterDigits.load(kb.service)
        assertEquals(MirzaLetterDigits.Choice.NO_ROW, MirzaLetterDigits.choice)
        MirzaNumberRow.set(kb.service, true)
    }
}
