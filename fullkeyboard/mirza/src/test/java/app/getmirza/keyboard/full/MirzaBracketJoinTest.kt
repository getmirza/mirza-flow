package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Ali and the owner, 11 Dec 2026: the rules of the parentheses hold for «[ ]», «{ }», the guillemets and «< >» too.
 * A closing bracket typed after a space joins the word before it; on the Persian keys it opens at the start of a line;
 * in a line that may be laid out left to right a bracket after a Persian word takes U+200F. «>» is also "greater
 * than" and the Markdown quote mark: it takes the mark only.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaBracketJoinTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        MirzaSymbolStore.resetForTests()
        MirzaCodeModeStore.resetForTests()
        kb.start(mapOf("استه" to "خسته"))
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaSymbolStore.resetForTests()
        MirzaCodeModeStore.resetForTests()
    }

    private val pairs = listOf('(' to ')', '[' to ']', '{' to '}', '«' to '»')
    private val mark = '\u200F'

    private fun language() = kb.service.keys().defaultDictionaryLocale.orEmpty().take(2)

    private fun letters(code: String) {
        repeat(4) { if (language() != code) kb.press(KeyCodes.MODE_ALPHABET) }
        assertEquals(code, language())
    }

    /** An empty field: an ordinary one, or a multi-line web box (it may lay a Persian line out left to right). */
    private fun field(web: Boolean = false, language: String = "fa") {
        kb.open(
            if (!web) kb.textField()
            else EditorInfo().apply {
                packageName = "com.android.chrome"
                inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT or
                    EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE
            },
        )
        kb.field.appReplace("")
        kb.idle()
        letters(language)
    }

    private fun points(text: String): String = text.codePoints().toArray().joinToString(" ") { "U+%04X".format(it) }

    private fun assertText(what: String, expected: String) =
        assertEquals("$what: expected ${points(expected)}; actual ${points(kb.field.value)}", expected, kb.field.value)

    @Test
    fun `every closing bracket typed after a space joins the word before it`() {
        for ((_, close) in pairs) {
            field()
            kb.type("سلام"); kb.space(); kb.press(close.code)
            assertText("Persian keys $close", "سلام$close ")
            kb.type("خوبی")
            assertText("the next word after $close", "سلام$close خوبی")

            field(language = "en")
            kb.type("hello"); kb.space(); kb.press(close.code)
            assertText("English keys $close", "hello$close ")
        }
    }

    @Test
    fun `every opening bracket typed after a space stays after it`() {
        for (open in pairs.map { it.first } + '<') {
            field()
            kb.type("سلام"); kb.space(); kb.press(open.code)
            assertText("Persian keys $open", "سلام $open")
        }
    }

    @Test
    fun `on the persian keys every closing bracket opens at the start of a line`() {
        for ((open, close) in pairs) {
            field()
            kb.press(close.code)
            assertText("$close in an empty field", "$open")

            field()
            kb.field.appReplace("سلام\n"); kb.idle(); kb.press(close.code)
            assertText("$close on a new line", "سلام\n$open")

            field(language = "en")
            kb.press(close.code)
            assertText("English keys $close", "$close")
        }
    }

    @Test
    fun `the greater-than sign stays where it is typed`() {
        field()
        kb.press('>'.code)
        assertText("the Markdown quote mark", ">")

        field()
        kb.type("سلام"); kb.space(); kb.press('>'.code)
        assertText("greater than", "سلام >")
    }

    @Test
    fun `in a web box every bracket after a persian word takes the direction mark`() {
        for ((open, close) in pairs + ('<' to '>')) {
            field(web = true)
            kb.type("سلام"); kb.space(); kb.press(open.code)
            assertText("$open", "سلام $open$mark")
            kb.backspace()
            assertText("one backspace removes $open and its mark", "سلام ")

            field(web = true)
            kb.type("سلام"); kb.press(close.code)
            assertText("$close", "سلام$close$mark")
            kb.backspace()
            assertText("one backspace removes $close and its mark", "سلام")
        }
    }

    @Test
    fun `in a web box a closing bracket joins the word and a space after it is not doubled`() {
        for ((_, close) in pairs) {
            field(web = true)
            kb.type("سلام"); kb.space(); kb.press(close.code)
            assertText("$close joins", "سلام$close$mark ")
            // The space key right after the join: the space is there already. Two spaces stopped the next bracket
            // from joining («سلام)‏  )‏»).
            kb.space()
            assertText("no second space after $close", "سلام$close$mark ")
            kb.press(close.code)
            assertText("the next $close joins too", "سلام$close$mark$close$mark ")
        }
    }

    @Test
    fun `in a password field no bracket joins, and a comma does as before`() {
        fun password() {
            kb.open(EditorInfo().apply { inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD })
            kb.field.appReplace(""); kb.idle()
        }
        for (close in listOf(')', ']', '}', '»')) {
            password()
            "ab".forEach { kb.press(it.code) }; kb.space(); kb.press(close.code)
            assertText("$close in a password", "ab $close")
        }
        password()
        "ab".forEach { kb.press(it.code) }; kb.space(); kb.press(','.code)
        assertText("a comma in a password, as before this change", "ab, ")
    }

    @Test
    fun `an empty pair of brackets stays as it is typed`() {
        field()
        kb.press('-'.code); kb.space(); kb.press('['.code); kb.space(); kb.press(']'.code)
        assertText("a Markdown task", "- [ ]")
        for ((open, close) in pairs) for (web in listOf(false, true)) {
            field(web)
            kb.type("سلام"); kb.space(); kb.press(open.code); kb.space(); kb.press(close.code)
            assertEquals("$open $close web=$web: ${points(kb.field.value)}", "سلام $open $close", kb.field.value.replace("$mark", ""))
        }
    }

    /** The owner's video of test build alpha6 (11 Dec 2026): each place where «)» was left after the space. */
    @Test
    fun `a closing parenthesis joins after a correction was undone and after other punctuation`() {
        fun symbols() = kb.press(KeyCodes.MODE_SYMBOLS)
        fun back() = kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        fun close() { symbols(); kb.press(')'.code) }
        for (web in listOf(false, true)) {
            // a word typed again after two backspaces, then a letter typed and deleted
            field(web)
            kb.type("سلام"); kb.space(); close(); kb.backspace(); kb.backspace(); kb.idle(400); back()
            kb.space(); kb.type("م"); kb.backspace(); close(); back()
            assertFalse("web=$web retyped: «${kb.field.value}»", " )" in kb.field.value)

            // the correction of the word before «)» undone by backspace, then space and «)»
            field(web)
            kb.type("سلام"); kb.space(); symbols(); kb.press('('.code); back()
            kb.type("این"); kb.space(); kb.type("استه"); close(); kb.backspace(); kb.idle(400)
            kb.space(); kb.press(')'.code); back()
            assertFalse("web=$web undone: «${kb.field.value}»", " )" in kb.field.value)

            // three «)» after a question mark and a space
            field(web)
            kb.type("این"); kb.space(); kb.type("خوب"); symbols(); kb.press('؟'.code)
            kb.space(); kb.press(')'.code); kb.press(')'.code); kb.press(')'.code); back()
            assertFalse("web=$web repeated: «${kb.field.value}»", " )" in kb.field.value)
        }
    }
}
