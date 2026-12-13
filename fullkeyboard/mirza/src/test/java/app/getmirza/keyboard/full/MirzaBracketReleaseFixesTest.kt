package app.getmirza.keyboard.full

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.test.SharedPrefsHelper
import com.menny.android.anysoftkeyboard.R
import java.text.Bidi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Review of test build alpha17, before release 1.1.1 (13 Dec 2026), findings 2 and 3. Owner's rule: the glyph that appears
 * equals the glyph printed on the key pressed.
 *
 * Finding 2: the Persian keys store the mirror of the label after a right-to-left letter whether or not suggestions are on,
 * but the direction mark that keeps a left-to-right line right was written only with suggestions on.
 * Finding 3: the English keys never read the field, so nothing was learned about an app that flips a bracket: each press
 * in such an app on a Persian line deleted and rewrote the bracket (3 edits).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaBracketReleaseFixesTest {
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

    private fun symbol(label: Char) {
        kb.press(KeyCodes.MODE_SYMBOLS)
        val key = kb.service.keys().keys.first { it.label?.toString() == label.toString() }
        kb.press(key.primaryCode)
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
    }

    private fun points(text: String): String = text.codePoints().toArray().joinToString(" ") { "U+%04X".format(it) }

    private val webBox = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE

    /** A field of [inputType] holding [start], on the Persian keys; [mirror]: an app that flips brackets. */
    private fun field(inputType: Int = InputType.TYPE_CLASS_TEXT, start: String = "", mirror: Boolean = false) {
        kb.open(EditorInfo().apply { packageName = "com.example.notes"; this.inputType = inputType })
        kb.field.appReplace(start)
        kb.idle()
        kb.field.mirrorBrackets = mirror
        kb.field.mirrorOnce = false
        letters("fa")
        kb.field.commits = 0; kb.field.bracketCommits = 0; kb.field.deletes = 0
    }

    /**
     * The glyph drawn for the last bracket in the field: the mirrored one in a right-to-left run. [direction] is how the
     * field lays the paragraph out: the first letter decides (an ordinary field) or always left to right (a web box).
     */
    private fun lastGlyph(direction: Int = Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT): Char {
        val text = kb.field.value
        val at = text.indexOfLast { MirzaParentheses.isBracket(it.code) }
        assertTrue("a bracket was written: ${points(text)}", at >= 0)
        val rtl = Bidi(text, direction).getLevelAt(at) % 2 == 1
        return if (rtl) MirzaParentheses.mirrorOf(text[at].code).toChar() else text[at]
    }

    // ---- finding 2: the mark does not depend on the suggestions setting ----

    @Test
    fun `suggestions turned off by the person - a persian word ends a left to right line and the key draws its label`() {
        SharedPrefsHelper.setPrefsValue(R.string.settings_key_show_suggestions, false)
        kb.idle()
        for (label in listOf(')', '(')) {
            field(start = "Hi ")
            assertFalse("suggestions are off", kb.service.isPredictionOnForTests())
            kb.type("سلام"); symbol(label)
            assertEquals("key $label, suggestions off, «Hi سلام»: ${points(kb.field.value)}", label, lastGlyph())
        }
    }

    @Test
    fun `an app that asked for no suggestions - a persian word ends a left to right line and the key draws its label`() {
        for (label in listOf(')', '(')) {
            field(inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, start = "Hi ")
            kb.type("سلام"); symbol(label)
            assertEquals("key $label, app flag, «Hi سلام»: ${points(kb.field.value)}", label, lastGlyph())
        }
    }

    @Test
    fun `a web text box without suggestions - a persian only line is drawn left to right and the key draws its label`() {
        for (label in listOf(')', '(')) {
            field(inputType = webBox or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
            kb.type("سلام"); symbol(label)
            assertEquals("key $label, web box, no suggestions: ${points(kb.field.value)}", label, lastGlyph(Bidi.DIRECTION_LEFT_TO_RIGHT))
        }
    }

    @Test
    fun `the mark is the same with suggestions on and off`() {
        field(start = "Hi "); kb.type("سلام"); symbol(')'); val on = kb.field.value
        field(inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, start = "Hi "); kb.type("سلام"); symbol(')')
        assertEquals("suggestions on ${points(on)}; app asked for none ${points(kb.field.value)}", on, kb.field.value)
    }

    // ---- finding 3: the English keys learn an app that flips brackets ----

    private class Press(val bracketCommits: Int, val commits: Int, val deletes: Int)

    private fun press(label: Char): Press {
        val (bc, c, d) = Triple(kb.field.bracketCommits, kb.field.commits, kb.field.deletes)
        symbol(label)
        return Press(kb.field.bracketCommits - bc, kb.field.commits - c, kb.field.deletes - d)
    }

    /** A Persian word, then the English keys: «سلام» + the key (letters("en") from the Persian line). */
    private fun persianLineEnglishKeys(mirror: Boolean) {
        field(mirror = mirror); kb.type("سلام"); letters("en")
    }

    @Test
    fun `english keys in an app that flips brackets - one commit and no delete once learned`() {
        persianLineEnglishKeys(mirror = true)
        val first = press('(')
        assertEquals("the first press in an unknown app corrects once: ${points(kb.field.value)}", 1, first.deletes)
        assertEquals("what is stored is the bracket the key means", "سلام(", kb.field.value)
        for (label in listOf('(', ')', '(', ')')) {
            val p = press(label)
            assertEquals("one commit with a bracket for the English key $label", 1, p.bracketCommits)
            assertEquals("no delete for the English key $label: ${points(kb.field.value)}", 0, p.deletes)
        }
        assertEquals("what is stored is what the keys mean", "سلام(()()", kb.field.value)
    }

    @Test
    fun `english keys store the same text in an app that flips and in one that does not`() {
        fun run() { for (label in listOf('(', ')', '(', ')')) symbol(label) }
        persianLineEnglishKeys(mirror = false); run(); val plain = kb.field.value
        persianLineEnglishKeys(mirror = true); run()
        assertEquals("plain ${points(plain)}; flipping ${points(kb.field.value)}", plain, kb.field.value)
    }

    @Test
    fun `english keys in an app that does not flip are never rewritten`() {
        persianLineEnglishKeys(mirror = false)
        for (label in listOf('(', ')', '(')) {
            val p = press(label)
            assertEquals(1, p.bracketCommits); assertEquals(0, p.deletes)
        }
    }
}
