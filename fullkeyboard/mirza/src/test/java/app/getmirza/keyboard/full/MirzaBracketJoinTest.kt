package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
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

    /**
     * Owner, 12 Dec 2026 (glyph rule): on the Persian keys after a Persian letter a bracket is drawn mirrored, so the
     * writer presses the key that shows the glyph wanted: the key of the other bracket ([GlyphKeys]). The tests that type
     * a bracket by its meaning press this key; before 12 Dec they pressed the key of [meaning] itself.
     */
    private fun pressMeaning(meaning: Char) {
        val persian = kb.service.keys().defaultDictionaryLocale.orEmpty().startsWith("fa")
        kb.press((if (persian) GlyphKeys.labelFor(meaning, kb.field.value, kb.field.cursor) else meaning).code)
    }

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
    fun `only the first of a run of spaces becomes a full stop`() {
        field()
        kb.type("سلام")
        repeat(5) { kb.space() }
        assertText("five space presses", "سلام.    ")
        kb.type("خوبی"); kb.space(); kb.space()
        assertText("a new run starts after a word", "سلام.    خوبی. ")
    }

    @Test
    fun `every closing bracket typed after a space joins the word before it`() {
        for ((open, close) in pairs) {
            field()
            kb.field.appReplace("$open"); kb.idle()
            kb.type("سلام"); kb.space(); pressMeaning(close)
            assertText("Persian keys $close", "${open}سلام$close ")
            kb.type("خوبی")
            assertText("the next word after $close", "${open}سلام$close خوبی")

            field(language = "en")
            kb.type("hello"); kb.space(); kb.press(close.code)
            assertText("English keys $close", "hello$close ")
        }
    }

    /**
     * Owner, 11 Dec 2026, test build alpha7: «الان این جا)» — the key «)» (the Persian opening shape) pressed after a
     * space with nothing open joined the word as a closing bracket. With nothing of its kind open it opens.
     */
    @Test
    fun `on the persian keys a closing key after a space opens when nothing is open`() {
        for ((open, close) in pairs) {
            field()
            kb.type("این"); kb.space(); kb.type("جا"); kb.space(); kb.press(close.code)
            assertEquals("$close with nothing open: ${points(kb.field.value)}", "این جا $open", kb.field.value.replace("$mark", ""))
            // Rewritten 12 Dec 2026 (glyph rule): after a Persian word the closing glyph is on the other key.
            kb.type("مثلا"); kb.space(); pressMeaning(close)
            assertEquals("then $close closes: ${points(kb.field.value)}", "این جا ${open}مثلا$close ", kb.field.value.replace("$mark", ""))

            field()
            kb.field.appReplace("${open}قبلی$close "); kb.idle()
            kb.type("جا"); kb.space(); kb.press(close.code)
            assertEquals("a closed pair before: ${points(kb.field.value)}", "${open}قبلی$close جا $open", kb.field.value.replace("$mark", ""))
        }
    }

    @Test
    fun `every opening bracket typed after a space stays after it`() {
        for (open in pairs.map { it.first } + '<') {
            field()
            kb.type("سلام"); kb.space(); pressMeaning(open)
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

        // Rewritten 12 Dec 2026 (glyph rule): after a Persian word the key «>» stores «<», drawn «>» as its label; it
        // still stays where it is typed.
        field()
        kb.type("سلام"); kb.space(); kb.press('>'.code)
        assertText("greater than", "سلام <")
    }

    @Test
    fun `in a web box every bracket after a persian word takes the direction mark`() {
        for ((open, close) in pairs + ('<' to '>')) {
            field(web = true)
            kb.type("سلام"); kb.space(); pressMeaning(open)
            assertText("$open", "سلام $open$mark")
            kb.backspace()
            assertText("one backspace removes $open and its mark", "سلام ")

            field(web = true)
            kb.field.appReplace("$open"); kb.idle()
            kb.type("سلام"); pressMeaning(close)
            assertText("$close", "$open" + "سلام$close$mark")
            kb.backspace()
            assertText("one backspace removes $close and its mark", "$open" + "سلام")
        }
    }

    @Test
    fun `in a web box a closing bracket joins the word and a space after it is not doubled`() {
        for ((open, close) in pairs) {
            field(web = true)
            kb.field.appReplace("$open$open"); kb.idle()
            kb.type("سلام"); kb.space(); pressMeaning(close)
            assertText("$close joins", "$open${open}سلام$close$mark ")
            // The space key right after the join: the space is there already. Two spaces stopped the next bracket
            // from joining («سلام)‏  )‏»).
            kb.space()
            assertText("no second space after $close", "$open${open}سلام$close$mark ")
            pressMeaning(close)
            assertText("the next $close joins too", "$open${open}سلام$close$mark$close$mark ")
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
            kb.type("سلام"); kb.space(); pressMeaning(open); kb.space(); pressMeaning(close)
            assertEquals("$open $close web=$web: ${points(kb.field.value)}", "سلام $open $close", kb.field.value.replace("$mark", ""))
        }
    }
}
