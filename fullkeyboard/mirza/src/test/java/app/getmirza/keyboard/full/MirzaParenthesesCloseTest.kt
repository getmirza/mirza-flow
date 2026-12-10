package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Spec پ۱۴ case 14b (owner, 7 Dec 2026): the one exception to «the key acts as it is labelled». On the Persian (right to
 * left) letters, in ordinary text, when a bracket opened earlier in the line is still open and the cursor is right after
 * a word, the first press of the OPENING key writes the CLOSING bracket. A Backspace that takes it away, then the opening
 * key again, writes an opening bracket (the undo means «I meant to open»). A space, a newline or another character after
 * the word cancels it. Not in password, address, e-mail, phone, number or code fields, not on the code page and not on
 * the English keys. Holds with the setting «پرانتز مطابق شکل کلید» on (the Persian keys store U+0029 for «(») and off.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaParenthesesCloseTest {
    private val kb = KeyboardHarness()
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    /** What the Persian keys store with the setting on: «(» → [po], «)» → [pc]. */
    private var po = ')'
    private var pc = '('

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        MirzaSymbolStore.resetForTests()
        MirzaParenByKey.set(context, true)
        kb.start()
    }

    @After
    fun tearDown() {
        MirzaParenByKey.set(context, true)
        kb.stop()
        MirzaSymbolStore.resetForTests()
    }

    private fun settingOff() {
        MirzaParenByKey.set(context, false)
        po = '('; pc = ')'
    }

    private fun keys() = kb.service.keys().keys
    private fun language() = kb.service.keys().defaultDictionaryLocale.orEmpty().take(2)
    private fun letters(code: String) { repeat(4) { if (language() != code) kb.press(KeyCodes.MODE_ALPHABET) }; assertEquals(code, language()) }
    private fun persian(text: String) { letters("fa"); kb.type(text) }

    /** The key that shows [shape] on the symbols page of the letters now shown, then back to the letters. */
    private fun symbol(shape: Char) {
        kb.press(KeyCodes.MODE_SYMBOLS)
        val key = keys().firstOrNull { it.label?.toString() == shape.toString() } ?: error("no key shows $shape")
        kb.press(key.primaryCode)
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
    }

    private fun open() = symbol('(')
    private fun close() = symbol(')')

    private fun field(type: Int) = EditorInfo().apply { packageName = "com.example.notes"; inputType = type }

    // ---- the exception, setting on and off ----

    @Test fun `پ۱۴ open unclosed, a word, the opening key closes - setting on`() = closes()
    @Test fun `پ۱۴ open unclosed, a word, the opening key closes - setting off`() { settingOff(); closes() }

    private fun closes() {
        persian("سلام"); kb.space(); open(); persian("خوبی")
        open()
        assertEquals("the opening key closed", "سلام ${po}خوبی$pc", kb.field.value)
    }

    @Test fun `پ۱۴ then Backspace and the opening key again opens - setting on`() = undo()
    @Test fun `پ۱۴ then Backspace and the opening key again opens - setting off`() { settingOff(); undo() }

    private fun undo() {
        persian("سلام"); kb.space(); open(); persian("خوبی")
        open()
        kb.backspace()
        assertEquals("سلام ${po}خوبی", kb.field.value)
        open()
        assertEquals("the undo means «I meant to open»", "سلام ${po}خوبی$po", kb.field.value)
        open()
        assertEquals("only that press: the next one opens as well, after a bracket", "سلام ${po}خوبی$po$po", kb.field.value)
    }

    /**
     * Review of 0f179489, item 2: where the closing bracket takes a direction mark, the Backspace takes both and the
     * opening key then opens (one character, no mark; in a line that starts in English, with U+200F after it so it draws
     * «(» at once: report B, 10 Dec 2026).
     */
    @Test fun `پ۱۴ undo after a closing bracket that took a mark - a persian word in a line that starts in english`() {
        letters("en"); kb.type("google"); kb.space(); persian("سرویس"); kb.space(); open(); persian("جیمیل")
        undoWithMark(openMark = true)
    }

    @Test fun `پ۱۴ undo after a closing bracket that took a mark - a latin word in a persian line`() {
        persian("سلام"); kb.space(); open(); letters("en"); kb.type("hello"); letters("fa")
        undoWithMark(openMark = false)
    }

    private fun undoWithMark(openMark: Boolean) {
        val before = kb.field.value
        open()
        val closed = kb.field.value
        assertEquals("the opening key closed, with a mark: «$closed»", before.length + 2, closed.length)
        assertEquals(true, closed.last() == MirzaParentheses.RLM || closed.last() == MirzaParentheses.LRM)
        kb.backspace()
        assertEquals("one Backspace takes the bracket and its mark", before, kb.field.value)
        open()
        val opened = kb.field.value
        val mark = if (openMark) MirzaParentheses.RLM.toString() else ""
        assertEquals("the undo means «I meant to open»: one opening bracket${if (openMark) " and its mark" else ", no mark"}: «$opened»", before.length + 1 + mark.length, opened.length)
        assertEquals(true, opened.startsWith(before) && opened.endsWith(mark) && opened[before.length] != closed[closed.length - 2])
    }

    @Test fun `پ۱۴ the exception is first press only - after it the next opening key opens`() {
        persian("سلام"); kb.space(); open(); persian("خوبی")
        open(); open()
        assertEquals("سلام ${po}خوبی$pc$po", kb.field.value)
    }

    @Test fun `پ۱۴ open unclosed, a word, a space, the opening key opens - setting on`() = spaceCancels()
    @Test fun `پ۱۴ open unclosed, a word, a space, the opening key opens - setting off`() { settingOff(); spaceCancels() }

    private fun spaceCancels() {
        persian("سلام"); kb.space(); open(); persian("خوبی"); kb.space()
        open()
        assertEquals("سلام ${po}خوبی $po", kb.field.value)
    }

    @Test fun `پ۱۴ a newline after the word cancels it too`() {
        kb.open(field(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE).apply { imeOptions = EditorInfo.IME_FLAG_NO_ENTER_ACTION })
        persian("سلام"); kb.space(); open(); persian("خوبی"); kb.press(KeyCodes.ENTER)
        open()
        assertEquals("سلام ${po}خوبی\n$po", kb.field.value)
    }

    @Test fun `پ۱۴ nothing open, a word, the opening key opens - setting on`() = nothingOpen()
    @Test fun `پ۱۴ nothing open, a word, the opening key opens - setting off`() { settingOff(); nothingOpen() }

    private fun nothingOpen() {
        persian("سلام")
        open()
        assertEquals("سلام$po", kb.field.value)
    }

    @Test fun `پ۱۴ a bracket already closed, a word, the opening key opens - setting on`() = alreadyClosed()
    @Test fun `پ۱۴ a bracket already closed, a word, the opening key opens - setting off`() { settingOff(); alreadyClosed() }

    private fun alreadyClosed() {
        persian("سلام"); kb.space(); open(); persian("خوبی"); close(); persian("ب")
        open()
        assertEquals("سلام ${po}خوبی${pc}ب$po", kb.field.value)
    }

    @Test fun `پ۱۴ nested brackets - the opening key closes the innermost, then the closing key closes the other`() {
        persian("سلام"); kb.space(); open(); persian("الف"); kb.space(); open(); persian("ب")
        open()
        assertEquals("سلام ${po}الف ${po}ب$pc", kb.field.value)
        close()
        assertEquals("the closing key is never changed", "سلام ${po}الف ${po}ب$pc$pc", kb.field.value)
    }

    @Test fun `پ۱۴ the closing key is never changed by the exception`() {
        persian("سلام"); kb.space(); open(); persian("خوبی")
        close()
        assertEquals("سلام ${po}خوبی$pc", kb.field.value)
    }

    @Test fun `پ۱۴ after the Backspace a letter typed after the word cancels the undo`() {
        persian("سلام"); kb.space(); open(); persian("خوبی")
        open(); kb.backspace()
        kb.type("ب")
        open()
        assertEquals("a letter after the word: the exception holds again", "سلام ${po}خوبیب$pc", kb.field.value)
    }

    @Test fun `پ۱۴ after the Backspace a space cancels the undo, then the opening key opens anyway`() {
        persian("سلام"); kb.space(); open(); persian("خوبی")
        open(); kb.backspace(); kb.space()
        open()
        assertEquals("سلام ${po}خوبی $po", kb.field.value)
    }

    @Test fun `پ۱۴ the exception works from the long press and the number row too - every road of the opening key`() {
        persian("سلام"); kb.space(); open(); persian("خوبی")
        kb.longPress('۹'.code, '(')
        assertEquals("the long press of the opening bracket", "سلام ${po}خوبی$pc", kb.field.value)
    }

    // ---- where it does not apply ----

    @Test fun `پ۱۴ no exception in password, address and e-mail fields - the key writes what it shows`() {
        val fields = mapOf(
            "password" to (EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD),
            "address" to (EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI),
            "e-mail" to (EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS),
        )
        for ((name, type) in fields) {
            kb.open(field(type))
            kb.field.appReplace(""); kb.idle()
            letters("fa")
            symbol('(')
            letters("en"); kb.type("abc"); letters("fa")
            symbol('(')
            assertEquals("$name: plain, no exception", "(abc(", kb.field.value)
        }
    }

    @Test fun `پ۱۴ no exception on the English keys`() {
        letters("en")
        symbol('('); kb.type("abc")
        symbol('(')
        assertEquals("(abc(", kb.field.value)
    }

    @Test fun `پ۱۴ no exception on the code page - code opens brackets after names`() {
        letters("fa")
        kb.service.onKey(MirzaCodeKeys.CODE_PAGE, null, 0, intArrayOf(MirzaCodeKeys.CODE_PAGE), true); kb.idle()
        val open = keys().first { it.label?.toString() == "(" }.primaryCode
        kb.press(open); kb.type("g")
        kb.press(open)
        assertEquals("the code page's key writes the swapped bracket both times, no exception: ${kb.field.value}", "${po}g$po", kb.field.value)
    }
}
