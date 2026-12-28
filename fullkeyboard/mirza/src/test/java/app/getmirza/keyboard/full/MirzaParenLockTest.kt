package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import java.text.Bidi
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaParenLockTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        MirzaSymbolStore.resetForTests()
        MirzaCodeModeStore.resetForTests()
        kb.start()
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaSymbolStore.resetForTests()
        MirzaCodeModeStore.resetForTests()
    }

    private fun language() = kb.service.keys().defaultDictionaryLocale.orEmpty().take(2)

    private fun letters(code: String) {
        repeat(4) { if (language() != code) kb.press(KeyCodes.MODE_ALPHABET) }
        assertTrue("letters $code are shown", language() == code)
    }

    private fun symbol(label: Char) {
        kb.press(KeyCodes.MODE_SYMBOLS)
        val key = kb.service.keys().keys.first { it.label?.toString() == label.toString() }
        kb.press(key.primaryCode)
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
    }

    private fun points(text: String): String = text.codePoints().toArray().joinToString(" ") { "U+%04X".format(it) }

    private fun assertText(expected: String) {
        val actual = kb.field.value
        org.junit.Assert.assertEquals("expected ${points(expected)}; actual ${points(actual)}", expected, actual)
    }

    // The brackets of the Persian keys as the owner approved them (21 Dec 2026: «الان داری درست پرانتزگذاری می‌کنی. دستش نزن»).
    // «opener» is the key drawn «)», the one a Persian typist presses to open; «closer» is the key drawn «(».
    private fun opener() = symbol(')')
    private fun closer() = symbol('(')

    @Test
    fun `the opener key repeats at the start of a line`() {
        letters("fa"); opener(); opener(); opener()
        assertText("(((")
        kb.type("سلام")
        assertText("(((سلام")
    }

    @Test
    fun `two openers then a word at the start of a field`() {
        letters("fa"); opener(); opener(); kb.type("سلام")
        assertText("((سلام")
    }

    @Test
    fun `two openers after Enter`() {
        kb.open(EditorInfo().apply {
            packageName = "com.example.notes"
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE
            imeOptions = EditorInfo.IME_FLAG_NO_ENTER_ACTION
        })
        kb.field.appReplace(""); kb.idle()
        letters("fa"); kb.type("سلام"); kb.press(KeyCodes.ENTER); opener(); opener()
        assertText("سلام\n((")
    }

    @Test
    fun `two openers after a space in the middle of a sentence`() {
        letters("fa"); kb.type("سلام"); kb.space(); opener(); opener()
        assertText("سلام ((")
    }

    @Test
    fun `an opener, a word and a closer keep their pair in a Persian line`() {
        letters("fa"); opener(); kb.type("مهدی"); closer()
        val text = kb.field.value
        assertText("(مهدی)")
        val bidi = Bidi(text + "", Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT)
        assertFalse("the line is right to left; ${points(text)}", bidi.baseIsLeftToRight())
    }
}
