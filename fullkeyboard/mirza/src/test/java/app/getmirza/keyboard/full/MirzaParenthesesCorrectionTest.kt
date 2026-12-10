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
        MirzaParenByKey.set(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>(), true) // these cases are the shape rule (case 14); the default is by meaning since 10 Dec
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

    /** The same without a mark (a Persian line): the undo as after any separator, for comparison. */
    @Test
    fun `پ۱۴ Backspace after a closing bracket without a mark undoes the auto-correction of the word`() {
        letters("fa"); kb.type("سلام"); kb.space(); symbol('('); kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.type("جیم")
        val typed = kb.field.value
        symbol(')')
        assertTrue("corrected and closed, no mark: «${kb.field.value}»", kb.field.value.endsWith("جیمیل("))
        kb.backspace()
        assertEquals(typed, kb.field.value)
    }

    @Test
    fun `پ۱۴ Backspace after a closing bracket with a mark undoes the auto-correction of the word`() {
        letters("en"); kb.type("google"); kb.space(); letters("fa"); kb.type("سرویس"); kb.space(); symbol('('); kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.type("جیم")
        val typed = kb.field.value
        symbol(')')
        val closed = kb.field.value
        assertTrue("corrected, closed and marked: «$closed»", closed.contains("جیمیل") && (closed.last() == MirzaParentheses.RLM || closed.last() == MirzaParentheses.LRM))
        kb.backspace()
        assertEquals("the typed word is back, without the bracket and its mark", typed, kb.field.value)
    }
}
