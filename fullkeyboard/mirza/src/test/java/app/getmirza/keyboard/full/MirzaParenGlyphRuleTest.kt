package app.getmirza.keyboard.full

import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import java.text.Bidi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 12 Dec 2026 (test build alpha15, Samsung SM-S731B, zoomed screenshots): on the Persian keys the glyph drawn at
 * the cursor is the glyph printed on the key pressed; the stored code point does not count. A bracket drawn in a
 * right-to-left run (a Persian letter before it on the line) is drawn mirrored, so the key stores the other bracket of
 * its pair there. Measured with the field's first-letter direction (`java.text.Bidi`, as Android lays text out).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaParenGlyphRuleTest {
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

    /** A fresh ordinary field holding [start], on the Persian keys; [mirror]: an app that mirrors brackets. */
    private fun field(start: String = "", mirror: Boolean = false) {
        kb.open(kb.textField())
        kb.field.appReplace(start)
        kb.idle()
        kb.field.mirrorBrackets = mirror
        kb.field.mirrorOnce = false
        letters("fa")
        kb.field.deletes = 0
    }

    /** The glyph drawn for the last bracket in the field: the mirrored one in a right-to-left run. */
    private fun lastGlyph(): Char {
        val text = kb.field.value
        val at = text.indexOfLast { MirzaParentheses.isBracket(it.code) }
        assertTrue("a bracket was written: ${points(text)}", at >= 0)
        val rtl = Bidi(text, Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT).getLevelAt(at) % 2 == 1
        return if (rtl) MirzaParentheses.mirrorOf(text[at].code).toChar() else text[at]
    }

    private fun assertGlyph(what: String, label: Char) =
        assertEquals("$what: the key «$label» must draw «$label»; field ${points(kb.field.value)}", label, lastGlyph())

    @Test
    fun `after a persian word each parenthesis key draws its own label`() {
        for (label in listOf('(', ')')) {
            field(); kb.type("سلام"); symbol(label)
            assertGlyph("right after a word", label)
            field(); kb.type("سلام"); kb.space(); symbol(label)
            assertGlyph("after a word and a space", label)
            field(start = "سلام "); symbol(label)
            assertGlyph("after a space the app wrote", label)
        }
    }

    @Test
    fun `the measured cases store the mirror of the label`() {
        // Fact 1 of the owner's phone: key «(» after Persian letters stored U+0028 and drew «)».
        field(); kb.type("سلام"); symbol('(')
        assertEquals("سلام)", kb.field.value)
        // The key «)» with a parenthesis open on the line (alpha15 branch 'else' stored U+0029 and drew «(»).
        field(start = "(سلام "); kb.type("مهدی"); symbol(')')
        assertGlyph("an open parenthesis on the line", ')')
        // A Persian writer's pair: the key «)» opens, the key «(» closes; stored as a proper pair.
        field(); kb.type("سلام"); kb.space(); symbol(')'); kb.type("مهدی"); symbol('(')
        assertEquals("سلام (مهدی)", kb.field.value)
    }

    @Test
    fun `the key labelled opening joins the word before a space only when a parenthesis is open`() {
        // Rule 3 stays: the closing parenthesis (now the key «(» after a Persian letter) joins when one is open.
        field(start = "(سلام"); kb.space(); symbol('(')
        assertEquals("(سلام) ", kb.field.value)
        assertGlyph("closing an open parenthesis", '(')
        // With nothing open it stays where it is typed.
        field(start = "سلام"); kb.space(); symbol('(')
        assertEquals("سلام )", kb.field.value)
    }

    @Test
    fun `a smiley after a persian word draws the key's glyph`() {
        for (smiley in listOf(":)", ":))", ":-)))")) {
            field(start = "سلام ")
            smiley.forEach { c -> if (c == ')') { symbol(')'); assertGlyph("smiley $smiley", ')') } else kb.field.appReplace(kb.field.value + c).also { kb.idle() } }
        }
    }

    @Test
    fun `the other brackets draw their own label after a persian word`() {
        for (label in listOf('[', ']', '{', '}', '«', '»')) {
            field(); kb.type("سلام"); kb.press(label.code)
            assertGlyph("bracket after a word", label)
        }
    }

    @Test
    fun `an app that mirrors brackets ends with the glyph of the label`() {
        for ((i, label) in listOf('(', ')').withIndex()) {
            field(mirror = true); kb.type("سلام"); symbol(label)
            assertGlyph("mirroring app", label)
            // 13 Dec 2026: the first press in the app corrects once; the keyboard then knows the app and writes the
            // pre-mirrored bracket in one commit, so the second key needs no correction (MirzaBracketOneEditTest).
            if (i == 0) assertTrue("the app mirrored and the keyboard corrected once", kb.field.deletes > 0)
            else assertEquals("a known mirroring app needs no correction", 0, kb.field.deletes)
        }
    }

    @Test
    fun `a persian word in a left to right line takes the mark and draws the label`() {
        field(); letters("en"); kb.type("hello"); kb.space(); letters("fa"); kb.type("سلام"); kb.space(); symbol('(')
        assertEquals("hello سلام )‏", kb.field.value)
        assertGlyph("left to right line", '(')
    }

    @Test
    fun `left to right context keeps the label stored`() {
        field(); letters("en"); kb.type("hello"); letters("fa"); symbol('(')
        assertEquals("hello(", kb.field.value)
        assertGlyph("after a Latin word", '(')
    }

    @Test
    fun `text key pair after a persian word draws as printed`() {
        // The pair «()» is mirrored and reversed as a whole in a right-to-left run: screen order stays «()».
        field(); kb.type("سلام"); kb.space()
        kb.service.onText(kb.service.keys().keys.first { it.primaryCode > 0 }, "()"); kb.idle()
        assertEquals("سلام ()", kb.field.value)
        val shown = BidiReading.visualOrder(kb.field.value, BidiReading.Field.FIRST_LETTER)
        assertTrue("screen order shows «()»: $shown", shown.startsWith("()"))
    }
}
