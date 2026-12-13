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
 * Owner, 13 Dec 2026 (alpha16 on his phone): a bracket appears, is deleted, and the other bracket appears; Gboard and
 * Samsung commit once. The keyboard now learns, per app, that the app flips a bracket (from the read-back of the first
 * press) and writes the pre-mirrored bracket in ONE commit afterwards, with the direction mark in the same commit. The
 * rule of alpha16 stays: the glyph drawn is the glyph printed on the key.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaBracketOneEditTest {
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
        MirzaBracketDiagnostic.logOn = false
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

    /** A fresh ordinary field holding [start] on the Persian keys; [mirror]: an app that flips brackets. */
    private fun field(mirror: Boolean, start: String = "", marked: Boolean = false) {
        kb.open(kb.textField())
        kb.field.appReplace(start)
        kb.idle()
        kb.field.mirrorBrackets = mirror
        kb.field.mirrorMarkedBrackets = marked
        kb.field.mirrorOnce = false
        letters("fa")
        kb.field.commits = 0; kb.field.bracketCommits = 0; kb.field.deletes = 0
    }

    /** The glyph drawn for the last bracket in the field: the mirrored one in a right-to-left run (as the phone draws it). */
    private fun lastGlyph(): Char {
        val text = kb.field.value
        val at = text.indexOfLast { MirzaParentheses.isBracket(it.code) }
        assertTrue("a bracket was written: ${points(text)}", at >= 0)
        val rtl = Bidi(text, Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT).getLevelAt(at) % 2 == 1
        return if (rtl) MirzaParentheses.mirrorOf(text[at].code).toChar() else text[at]
    }

    /** One bracket key press: its edits, and what was drawn. */
    private class Press(val bracketCommits: Int, val commits: Int, val deletes: Int)

    private fun press(label: Char): Press {
        val (bc, c, d) = Triple(kb.field.bracketCommits, kb.field.commits, kb.field.deletes)
        symbol(label)
        return Press(kb.field.bracketCommits - bc, kb.field.commits - c, kb.field.deletes - d)
    }

    /** The app is told to be a flipping one: the first press may correct once, the rest must not. */
    private fun learnFlipping() {
        field(mirror = true); kb.type("سلام"); symbol(')')
        assertEquals("the first press in an unknown app corrects once", 1, kb.field.deletes)
        kb.field.appReplace(""); kb.idle()
        kb.field.commits = 0; kb.field.bracketCommits = 0; kb.field.deletes = 0
    }

    @Test
    fun `the glyph drawn is the glyph on the key in every state of the learning`() {
        for (label in listOf('(', ')')) {
            // An app that does not flip, an unknown app that flips (first press), a learned one (second press).
            field(mirror = false); kb.type("سلام"); symbol(label)
            assertEquals("plain app, key $label: ${points(kb.field.value)}", label, lastGlyph())
            field(mirror = true); kb.type("سلام"); symbol(label)
            assertEquals("unknown flipping app, key $label: ${points(kb.field.value)}", label, lastGlyph())
            kb.field.appReplace(""); kb.idle(); kb.type("سلام"); symbol(label)
            assertEquals("learned flipping app, key $label: ${points(kb.field.value)}", label, lastGlyph())
            kb.type("مهدی"); symbol(label)
            assertEquals("learned flipping app, second press, key $label: ${points(kb.field.value)}", label, lastGlyph())
        }
    }

    @Test
    fun `a learned flipping app gets exactly one commit and no delete per bracket key`() {
        learnFlipping()
        kb.type("سلام")
        for (label in listOf(')', '(', '(', ')')) {
            val p = press(label)
            assertEquals("one commit with a bracket for key $label", 1, p.bracketCommits)
            assertEquals("no delete for key $label", 0, p.deletes)
            assertEquals("the key $label drew its own glyph: ${points(kb.field.value)}", label, lastGlyph())
        }
        kb.type("مهدی"); val p = press(')')
        assertEquals(1, p.bracketCommits); assertEquals(0, p.deletes)
        assertEquals(')', lastGlyph())
    }

    @Test
    fun `what is stored is the same in a plain app and in a learned flipping app`() {
        fun run() { kb.type("سلام"); symbol(')'); kb.type("مهدی"); symbol('('); symbol(')'); kb.space(); symbol('(') }
        field(mirror = false); run(); val plain = kb.field.value
        learnFlipping(); field(mirror = true); run()
        assertEquals("plain ${points(plain)}; learned ${points(kb.field.value)}", plain, kb.field.value)
        assertEquals("no correction after learning", 0, kb.field.deletes)
    }

    @Test
    fun `an app learned as flipping that stops flipping is forgotten after one correction`() {
        learnFlipping()
        // The app now keeps what it is given: the pre-mirrored bracket shows the wrong glyph once.
        field(mirror = false); kb.type("سلام"); val first = press(')')
        assertEquals("the glyph on the key still wins: ${points(kb.field.value)}", ')', lastGlyph())
        assertEquals("one correction of the wrong guess", 1, first.deletes)
        // Forgotten: the next press commits the key's bracket once and needs no delete.
        kb.type("مهدی"); val next = press('(')
        assertEquals(1, next.bracketCommits); assertEquals(0, next.deletes)
        assertEquals('(', lastGlyph())
        // An app that flips again is learned again (one correction), then one commit.
        field(mirror = true); kb.type("سلام"); assertEquals(1, press(')').deletes)
        kb.type("مهدی"); val again = press(')')
        assertEquals(1, again.bracketCommits); assertEquals(0, again.deletes)
    }

    @Test
    fun `the direction mark goes in the same commit as the bracket`() {
        // «hello سلام (» + mark: the key «)» opens after a Persian word (rule 3), the mark follows the bracket.
        fun markKey(): Press {
            kb.type("سلام"); kb.space()
            return press(')')
        }
        field(mirror = false, start = "hello "); val plain = markKey()
        assertEquals("hello سلام (‏", kb.field.value)
        assertEquals("bracket and mark in one commit", 1, plain.commits)
        assertEquals(0, plain.deletes)
        // A learned flipping app that flips a bracket with its mark too: one commit as well.
        field(mirror = true, start = "hello ", marked = true); markKey()
        kb.field.appReplace("hello "); kb.idle(); kb.field.commits = 0; kb.field.bracketCommits = 0; kb.field.deletes = 0
        val learned = markKey()
        assertEquals("hello سلام (‏", kb.field.value)
        assertEquals("bracket and mark in one commit in a learned app", 1, learned.commits)
        assertEquals(0, learned.deletes)
        // One backspace still takes the bracket with its own mark.
        kb.backspace()
        assertEquals("hello سلام ", kb.field.value)
    }

    @Test
    fun `a beta build logs the number of edits per bracket key`() {
        MirzaBracketDiagnostic.logOn = true
        org.robolectric.shadows.ShadowLog.clear()
        field(mirror = false); kb.type("سلام"); symbol(')')
        field(mirror = true); kb.type("سلام"); symbol(')')               // unknown flipping app: commit, delete, commit
        kb.field.appReplace(""); kb.idle(); kb.type("سلام"); symbol(')') // learned: one commit
        val lines = org.robolectric.shadows.ShadowLog.getLogsForTag(MirzaBracketDiagnostic.TAG).map { it.msg }
        assertEquals(3, lines.size)
        assertTrue(lines[0], lines[0].endsWith(" edits=1"))
        assertTrue(lines[1], lines[1].endsWith(" edits=3"))
        assertTrue(lines[2], lines[2].endsWith(" edits=1"))
        assertTrue("no typed letter is logged", lines.none { line -> "سلام".any { it in line } })
    }
}
