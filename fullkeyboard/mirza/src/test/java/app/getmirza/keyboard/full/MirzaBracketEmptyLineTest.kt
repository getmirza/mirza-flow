package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import java.text.Bidi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 22 Dec 2026: on the Persian keys, on a line with no letter yet (the start of a field, a new line, only
 * brackets so far) both keys of a pair wrote the opening bracket. Each key writes the bracket that is drawn as the
 * key's own label once the line has its Persian letter, so the two keys of a pair differ. The same key twice still
 * gives the same bracket twice (owner, 21 Dec 2026, [MirzaParenLockTest]).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaBracketEmptyLineTest {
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
        assertEquals(code, language())
    }

    /** The key labelled [label] of the symbols pages (the first page, or the second for the braces), as a finger finds it. */
    private fun symbol(label: Char) {
        kb.press(KeyCodes.MODE_SYMBOLS)
        var key = kb.service.keys().keys.firstOrNull { it.label?.toString() == label.toString() }
        if (key == null) {
            kb.press(KeyCodes.MODE_SYMBOLS)
            key = kb.service.keys().keys.first { it.label?.toString() == label.toString() }
        }
        kb.press(key.primaryCode)
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
    }

    private fun points(text: String): String = text.codePoints().toArray().joinToString(" ") { "U+%04X".format(it) }

    private fun assertText(expected: String) =
        assertEquals("expected ${points(expected)}; actual ${points(kb.field.value)}", expected, kb.field.value)

    /** A fresh ordinary field holding [start], on the Persian keys. */
    private fun field(start: String = "") {
        kb.open(kb.textField())
        kb.field.appReplace(start)
        kb.idle()
        letters("fa")
    }

    private fun notes(start: String) {
        kb.open(EditorInfo().apply {
            packageName = "com.example.notes"
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE
            imeOptions = EditorInfo.IME_FLAG_NO_ENTER_ACTION
        })
        kb.field.appReplace(start); kb.idle()
        letters("fa")
    }

    /** The glyph drawn for the bracket at [at], in a field that follows its first letter. */
    private fun glyph(at: Int): Char {
        val text = kb.field.value
        val line = text.lastIndexOf('\n', at) + 1
        val rtl = Bidi(text.substring(line), Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT).getLevelAt(at - line) % 2 == 1
        return if (rtl) MirzaParentheses.mirrorOf(text[at].code).toChar() else text[at]
    }

    private val pairs = listOf('(' to ')', '[' to ']', '{' to '}', '«' to '»')

    @Test
    fun `at the start of a field the two keys of a pair write different brackets, each drawn as its key`() {
        for ((left, right) in pairs) {
            field(); symbol(right)
            val fromRight = kb.field.value
            assertText(left.toString())
            kb.type("سلام")
            assertEquals("the key «$right» is drawn «$right» in its Persian line; ${points(kb.field.value)}", right, glyph(0))

            field(); symbol(left)
            assertText(right.toString())
            assertNotEquals("the keys «$left» and «$right» write different brackets", fromRight, kb.field.value)
            kb.type("سلام")
            assertEquals("the key «$left» is drawn «$left» in its Persian line; ${points(kb.field.value)}", left, glyph(0))
        }
    }

    @Test
    fun `on a new line the two keys of a pair write different brackets`() {
        for ((left, right) in pairs) {
            notes("سلام\n"); symbol(right)
            assertText("سلام\n$left")
            notes("سلام\n"); symbol(left)
            assertText("سلام\n$right")
            kb.type("مهدی")
            assertEquals("the key «$left» is drawn «$left»; ${points(kb.field.value)}", left, glyph(5))
        }
        // Enter typed on the keys, not by the app.
        notes(""); kb.type("سلام"); kb.press(KeyCodes.ENTER); symbol('(')
        assertText("سلام\n)")
    }

    @Test
    fun `on a line that holds only brackets each key still writes its own bracket`() {
        field(); symbol(')'); symbol('(')
        assertText("()")
        field(); symbol('('); symbol(')')
        assertText(")(")
        field(); symbol(')'); symbol('['); symbol(']'); symbol('(')
        assertText("(][)")
    }

    @Test
    fun `the same key twice writes the same bracket twice`() {
        for ((left, right) in pairs) {
            field(); symbol(right); symbol(right)
            assertText("$left$left")
            field(); symbol(left); symbol(left)
            assertText("$right$right")
        }
    }

    @Test
    fun `an empty pair then a word is a pair around nothing and the word after it`() {
        field(); symbol(')'); kb.type("مهدی"); symbol('(')
        assertText("(مهدی)")
    }

    @Test
    fun `the less-than and greater-than keys keep writing themselves`() {
        // «>» is also "greater than", an arrow head and the Markdown quote mark at the start of a line.
        field(); symbol('<')
        assertText("<")
        field(); symbol('>')
        assertText(">")
    }

    @Test
    fun `a line with a letter, a digit, a space or a smiley's eyes is as before`() {
        // After a Persian letter: the glyph rule of 12 Dec 2026.
        field(); kb.type("سلام"); symbol('(')
        assertText("سلام)")
        // A list marker and a number.
        field(start = "1"); symbol(')')
        assertText("1)")
        field(start = "1"); symbol('(')
        assertText("1(")
        // A space at the start of the line.
        field(start = " "); symbol('(')
        assertText(" (")
        // A smiley.
        field(start = ":"); symbol(')')
        assertText(":)")
        // After a Latin word.
        field(start = "hello"); symbol('(')
        assertText("hello(")
    }

    @Test
    fun `english keys, code mode and a web address field write the label`() {
        kb.open(kb.textField()); kb.field.appReplace(""); kb.idle()
        letters("en"); symbol('('); symbol(')'); symbol('['); symbol(']')
        assertText("()[]")

        val code = EditorInfo().apply { packageName = "com.example.code"; inputType = EditorInfo.TYPE_CLASS_TEXT }
        MirzaCodeModeStore.get(kb.service).set(code.packageName, true)
        kb.open(code); kb.field.appReplace(""); kb.idle(); letters("fa"); symbol('('); symbol(')'); symbol('['); symbol(']')
        assertText("()[]")

        kb.open(EditorInfo().apply {
            packageName = "com.android.chrome"
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI
        })
        kb.field.appReplace(""); kb.idle(); letters("fa"); symbol('('); symbol(')')
        assertText("()")
    }

    /** A number between the two brackets is not a letter: the two keys of the pair still differ. */
    @Test fun `bracket, number, bracket on an empty line writes the two brackets of the pair`() {
        field(); symbol('('); kb.type("۱"); symbol(')')
        assertText(")۱(")
        field(); symbol(')'); kb.type("۱"); symbol('(')
        assertText("(۱)")
    }
}
