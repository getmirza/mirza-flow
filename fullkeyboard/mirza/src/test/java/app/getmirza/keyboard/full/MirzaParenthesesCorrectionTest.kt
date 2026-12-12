package app.getmirza.keyboard.full

import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Spec پ۱۴, review of 0f179489 item 4: a closing bracket that auto-corrects the word before it and takes a direction
 * mark. The first Backspace undoes the correction as after any other separator: the typed word comes back, and the
 * bracket and its mark go.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaParenthesesCorrectionTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        MirzaSymbolStore.resetForTests()
        kb.start(mapOf("جیم" to "جیمیل"))
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaSymbolStore.resetForTests()
    }

    private fun keys() = kb.service.keys().keys
    private fun language() = kb.service.keys().defaultDictionaryLocale.orEmpty().take(2)
    private fun letters(code: String) { repeat(4) { if (language() != code) kb.press(KeyCodes.MODE_ALPHABET) }; assertEquals(code, language()) }

    /** The key that shows [shape] on the symbols page; the page stays (a change of page ends any undo). */
    private fun symbol(shape: Char) {
        kb.press(KeyCodes.MODE_SYMBOLS)
        val key = keys().firstOrNull { it.label?.toString() == shape.toString() } ?: error("no key shows $shape")
        kb.press(key.primaryCode)
    }

    /**
     * Owner, 12 Dec 2026 (glyph rule): on the Persian keys after a Persian letter «)» opens and «(» closes (rewritten: the
     * keys were pressed the other way round). Backspace after the closing bracket undoes the correction.
     */
    @Test
    fun `پ۱۴ Backspace after a closing bracket undoes the auto-correction of the word`() {
        letters("fa"); kb.type("سلام"); kb.space(); symbol(')'); kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.type("جیم")
        val typed = kb.field.value
        symbol('(')
        assertTrue("corrected and closed: «${kb.field.value}»", kb.field.value.endsWith("جیمیل)"))
        kb.backspace()
        assertEquals(typed, kb.field.value)
    }

    /** A line that starts in English: both brackets carry U+200F, and the undo still works. */
    @Test
    fun `پ۱۴ Backspace after a closing bracket in a line that starts in english undoes the auto-correction`() {
        letters("en"); kb.type("google"); kb.space(); letters("fa"); kb.type("سرویس"); kb.space(); symbol(')'); kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.type("جیم")
        val typed = kb.field.value
        assertTrue("the opening bracket carries its mark: «$typed»", typed.contains("(${MirzaParentheses.RLM}"))
        symbol('(')
        val closed = kb.field.value
        assertTrue("corrected, closed and marked: «$closed»", closed.endsWith("جیمیل)${MirzaParentheses.RLM}"))
        kb.backspace()
        assertEquals("the typed word is back, without the bracket", typed, kb.field.value)
    }
}
