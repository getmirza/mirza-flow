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
class MirzaParenPersianKeysTest {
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

    @Test
    fun `persian labels write a stored pair around a persian name`() {
        letters("fa")
        kb.type("سلام"); kb.space(); symbol('('); kb.type("مهدی"); symbol(')')

        val text = "سلام (مهدی)"
        assertText(text)
        val bidi = Bidi(text, Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT)
        assertFalse("paragraph must be RTL; ${points(text)}", bidi.baseIsLeftToRight())
        assertTrue("closing bracket level must be odd; ${points(text)}", bidi.getLevelAt(text.lastIndex) % 2 == 1)
    }

    @Test
    fun `persian closing label at the start of a line opens`() {
        letters("fa"); symbol(')')
        assertText("(")

        kb.open(EditorInfo().apply {
            packageName = "com.example.notes"
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE
            imeOptions = EditorInfo.IME_FLAG_NO_ENTER_ACTION
        })
        kb.field.appReplace(""); kb.idle()
        letters("fa"); kb.type("سلام"); kb.press(KeyCodes.ENTER); symbol(')')
        assertText("سلام\n(")
    }

    @Test
    fun `persian opening label after a word never performs deleted case 14b`() {
        kb.field.appReplace("سلام (مهدی"); kb.idle(); letters("fa"); symbol('(')
        assertText("سلام (مهدی(")
    }

    @Test
    fun `persian closing label right after a word opens when nothing is open, else writes U+0029`() {
        letters("fa"); kb.type("سلام"); symbol(')')
        assertText("سلام(")
        kb.field.appReplace("(", 1); kb.idle(); kb.type("سلام"); symbol(')')
        assertText("(سلام)")
    }

    @Test
    fun `persian closing label keeps closing a smiley's mouth`() {
        // Review of alpha13: «سلام :))» was stored «:)(», the second «)» counted as an opening.
        for (smiley in listOf(":))", ":-)))", ";))", "=))")) {
            kb.field.appReplace("سلام "); kb.idle(); letters("fa")
            smiley.forEach { c -> if (c == ')') symbol(')') else kb.field.appReplace(kb.field.value + c).also { kb.idle() } }
            assertText("سلام $smiley")
        }
        // A closed pair still lets the key open again (rule 2): only a smiley's mouth goes on closing.
        kb.field.appReplace("(سلام)"); kb.idle(); letters("fa"); symbol(')')
        assertText("(سلام)(")
    }

    @Test
    fun `a beta build logs one line per bracket key and never the text`() {
        MirzaBracketDiagnostic.logOn = true
        try {
            org.robolectric.shadows.ShadowLog.clear()
            // The owner's phone, 12 Dec 2026 (alpha13, Telegram): the key «)», «سلام», the key «(», the key «)».
            letters("fa"); symbol(')'); kb.type("سلام"); symbol('('); symbol(')')
            kb.service.onText(kb.service.keys().keys.first { it.primaryCode > 0 }, "()"); kb.idle()
            val lines = org.robolectric.shadows.ShadowLog.getLogsForTag(MirzaBracketDiagnostic.TAG).map { it.msg }
            val end = "persian_keys=true host=com.example.notes channel=${app.getmirza.keyboard.BuildConfig.UPDATE_CHANNEL}"
            org.junit.Assert.assertEquals(
                listOf(
                    "label=U+0029 wrote=U+0028 branch=line_start composing=false read=ok before=start after=U+0028 host_flipped=false corrected=false $end",
                    "label=U+0028 wrote=U+0028 branch=else composing=true read=ok before=letter,letter,letter after=letter,letter,U+0028 host_flipped=false corrected=false $end",
                    "label=U+0029 wrote=U+0029 branch=else composing=false read=ok before=letter,letter,U+0028 after=letter,U+0028,U+0029 host_flipped=false corrected=false $end",
                    "label=other wrote=U+0028+U+0029 branch=text_key composing=false read=ok before=letter,U+0028,U+0029 after=U+0029,U+0028,U+0029 host_flipped=unchecked corrected=false $end",
                ),
                lines,
            )
            assertFalse("no typed letter is logged", lines.any { line -> "سلام".any { it in line } })
        } finally {
            MirzaBracketDiagnostic.logOn = false
        }
    }

    @Test
    fun `english labels write themselves`() {
        letters("en"); symbol('('); symbol(')')
        assertText("()")
    }

    @Test
    fun `url field and code mode keep persian labels unchanged`() {
        val url = EditorInfo().apply {
            packageName = "com.android.chrome"
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI
        }
        kb.open(url); letters("fa"); symbol('('); symbol(')')
        assertText("()")

        val code = EditorInfo().apply { packageName = "com.example.code"; inputType = EditorInfo.TYPE_CLASS_TEXT }
        MirzaCodeModeStore.get(kb.service).set(code.packageName, true)
        kb.open(code); kb.field.appReplace(""); kb.idle(); letters("fa"); symbol('('); symbol(')')
        assertText("()")
    }

    @Test
    fun `text key parentheses are committed unchanged on persian keys`() {
        letters("fa"); kb.service.onText(kb.service.keys().keys.first { it.primaryCode > 0 }, "()"); kb.idle()
        assertText("()")
    }

    @Test
    fun `backspace removes the persian key bracket and its own mark only`() {
        letters("fa"); symbol(')'); kb.backspace()
        assertText("")

        letters("en"); kb.type("hello"); kb.space(); letters("fa"); kb.type("سلام"); kb.space(); symbol('(')
        assertText("hello سلام (\u200F")
        kb.backspace()
        assertText("hello سلام ")
    }
}
