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
 * Owner's phone, 12 Dec 2026 (test build alpha14, Telegram; Bale too): the app mirrors a bracket right after it is
 * committed in a line that already has right-to-left letters, so the key «)» could never store U+0028 after a Persian
 * word. The keyboard reads the bracket back and, when the app flipped it, writes it once more ([FakeField.mirrorBrackets]
 * is such an app). An app that does not mirror sees no extra edit.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaBracketMirrorHostTest {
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

    /** The Persian keys' symbols page, the key labelled [label], back to the letters (as a person types it). */
    private fun symbol(label: Char) {
        kb.press(KeyCodes.MODE_SYMBOLS)
        val key = kb.service.keys().keys.first { it.label?.toString() == label.toString() }
        kb.press(key.primaryCode)
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
    }

    private fun points(text: String): String = text.codePoints().toArray().joinToString(" ") { "U+%04X".format(it) }

    /** An empty ordinary field on the Persian keys; [mirror]: an app that mirrors brackets. */
    private fun field(mirror: Boolean, start: String = "", pkg: String = "com.example.notes") {
        kb.open(kb.textField().apply { packageName = pkg })
        kb.field.appReplace(start)
        kb.idle()
        kb.field.mirrorBrackets = mirror
        kb.field.mirrorOnce = false
        letters("fa")
        kb.field.commits = 0; kb.field.bracketCommits = 0; kb.field.deletes = 0
    }

    /** What [keys] store in a field that does not mirror and in one that does: they must be the same. */
    private fun sameInBoth(what: String, start: String = "", keys: () -> Unit): String {
        field(mirror = false, start = start); keys()
        val plain = kb.field.value
        field(mirror = true, start = start); keys()
        val mirrored = kb.field.value
        assertEquals("$what: plain ${points(plain)}; mirroring app ${points(mirrored)}", plain, mirrored)
        return plain
    }

    @Test
    fun `persian keys store the same in an app that mirrors brackets`() {
        // The owner's phone: the key «)», «سلام», the key «(», the key «)». Glyph rule (12 Dec 2026): after the Persian
        // word the key «(» stores U+0029 and «)» U+0028, each drawn as its label (alpha15 stored «(سلام()»).
        assertEquals("(سلام)(", sameInBoth("owner's sequence") { symbol(')'); kb.type("سلام"); symbol('('); symbol(')') })
        assertTrue("the app mirrored and the keyboard corrected", kb.field.deletes > 0)
        // Word, the key «)», word, the key «(»: «سلام(مهدی)» as the person sees it.
        sameInBoth("word ) word (") { kb.type("سلام"); symbol(')'); kb.type("مهدی"); symbol('(') }
        sameInBoth("word space ) word ( space") { kb.type("سلام"); kb.space(); symbol(')'); kb.type("مهدی"); symbol('('); kb.space() }
        // A closing bracket that joins the word before a space («(سلام )» → «(سلام) »).
        sameInBoth("closing joins", start = "(") { kb.type("سلام"); kb.space(); symbol(')') }
        // The rule-3 mark after an opening bracket that follows a Persian word in a left-to-right line.
        sameInBoth("mark after an opening bracket") {
            letters("en"); kb.type("hello"); kb.space(); letters("fa"); kb.type("سلام"); kb.space(); symbol('(')
        }
    }

    @Test
    fun `a bracket at the start of a line is kept and not corrected`() {
        field(mirror = true); symbol(')')
        assertEquals("(", kb.field.value)
        assertEquals("no correction at the start of a line", 0, kb.field.deletes)
        assertEquals(1, kb.field.bracketCommits)

        field(mirror = true, start = "سلام\n"); symbol(')')
        assertEquals("سلام\n(", kb.field.value)
        assertEquals("no correction at the start of a new line", 0, kb.field.deletes)
    }

    @Test
    fun `an app that does not mirror sees no extra edit`() {
        field(mirror = false)
        fun press(key: () -> Unit) {
            val (commits, deletes) = kb.field.bracketCommits to kb.field.deletes
            key()
            assertEquals("one commit with a bracket per bracket key", commits + 1, kb.field.bracketCommits)
            assertEquals("no delete for a bracket key", deletes, kb.field.deletes)
        }
        press { symbol(')') }; kb.type("سلام"); press { symbol('(') }; press { symbol(')') }
        kb.type("مهدی"); press { symbol(')') }
        for ((open, close) in listOf('[' to ']', '{' to '}', '«' to '»')) {
            kb.type("سلام"); press { kb.press(close.code) }; kb.type("مهدی"); press { kb.press(open.code) }
        }
        // The same keys in an app that mirrors: the counters see the correction.
        field(mirror = true); kb.type("سلام"); symbol(')')
        assertEquals("سلام(", kb.field.value)
        assertEquals("one delete of the mirrored bracket", 1, kb.field.deletes)
        assertEquals("the bracket and its correction", 2, kb.field.bracketCommits)
    }

    @Test
    fun `a field that answers late is not taken for an app that mirrors`() {
        // Review of 2aae5827: the text before the key ends with «(» and the key stores «)»; the late answer still shows «(».
        // Glyph rule (12 Dec 2026): the key that stores «)» after a Persian letter is the key «(».
        field(mirror = false, start = "(سلام("); kb.field.holdBracketCommits = true; symbol('(')
        assertEquals("no edit for a late answer", 0, kb.field.deletes)
        assertEquals(1, kb.field.bracketCommits)
        kb.field.releaseHeldCommits(); kb.idle()
        assertEquals("(سلام()", kb.field.value)
        // The same with «bracket space»: the key «)» after a space joins the word before it.
        field(mirror = false, start = "(سلام "); kb.field.holdBracketCommits = true; symbol('(')
        assertEquals("only the engine's own delete of the space", 1, kb.field.deletes)
        kb.field.releaseHeldCommits(); kb.idle()
        assertEquals("(سلام) ", kb.field.value)
    }

    @Test
    fun `the other brackets are kept in an app that mirrors them`() {
        for ((open, close) in listOf('[' to ']', '{' to '}', '«' to '»')) {
            sameInBoth("$close at the line start, word, $open, $close") {
                kb.press(close.code); kb.type("سلام"); kb.press(open.code); kb.press(close.code)
            }
            sameInBoth("word $close word $open") { kb.type("سلام"); kb.press(close.code); kb.type("مهدی"); kb.press(open.code) }
            sameInBoth("$close joins", start = "$open") { kb.type("سلام"); kb.space(); kb.press(close.code) }
        }
    }

    @Test
    fun `backspace right after a corrected bracket takes it and its own mark only`() {
        // Glyph rule (12 Dec 2026): the opening glyph after a Persian word is on the key «)».
        // 13 Dec 2026: the mark now goes in the bracket's own commit, so the app here flips a bracket with its mark too
        // (an app that flips only a lone bracket sees no correction: the mark keeps it from flipping).
        field(mirror = true); kb.field.mirrorMarkedBrackets = true; letters("en"); kb.type("hello"); kb.space(); letters("fa"); kb.type("سلام"); kb.space(); symbol(')')
        assertEquals("hello سلام (‏", kb.field.value)
        assertTrue("the app mirrored and the keyboard corrected", kb.field.deletes > 0)
        kb.backspace()
        assertEquals("hello سلام ", kb.field.value)

        field(mirror = true); kb.type("سلام"); symbol(')')
        assertEquals("سلام(", kb.field.value)
        kb.backspace()
        assertEquals("سلام", kb.field.value)
    }

    @Test
    fun `a smiley's mouth keeps closing in an app that mirrors brackets`() {
        for (smiley in listOf(":))", ":-)))", ";))", "=))")) {
            field(mirror = true, start = "سلام ")
            smiley.forEach { c -> if (c == ')') symbol(')') else kb.field.appReplace(kb.field.value + c).also { kb.idle() } }
            // Glyph rule (12 Dec 2026): each mouth stores U+0028, drawn «)» as the key shows.
            assertEquals("سلام ${smiley.replace(')', '(')}", kb.field.value)
        }
    }

    @Test
    fun `a beta build logs the app's mirror and the correction`() {
        MirzaBracketDiagnostic.logOn = true
        org.robolectric.shadows.ShadowLog.clear()
        // 13 Dec 2026: an app is learned by its package, so each kind of app here has its own (an app learned as flipping
        // and then keeping a bracket is the «forgotten» line of MirzaBracketOneEditTest).
        field(mirror = true, pkg = "com.example.flips"); kb.type("سلام"); symbol(')')
        field(mirror = false, pkg = "com.example.keeps"); kb.type("سلام"); symbol(')')
        // An app that mirrors the bracket but not the keyboard's correction: one try, then the line says so.
        field(mirror = true, pkg = "com.example.onlyonce"); kb.field.mirrorOnce = true; kb.type("سلام"); symbol(')')
        assertEquals("one try only", 1, kb.field.deletes)
        val lines = org.robolectric.shadows.ShadowLog.getLogsForTag(MirzaBracketDiagnostic.TAG).map { it.msg }
        assertEquals(3, lines.size)
        assertTrue(lines[0], " after=letter,letter,U+0028 host_flipped=true corrected=true " in lines[0])
        assertTrue(lines[1], " after=letter,letter,U+0028 host_flipped=false corrected=false " in lines[1])
        assertTrue(lines[2], " after=letter,letter,U+0029 host_flipped=true corrected=failed " in lines[2])
        assertTrue("no typed letter is logged", lines.none { line -> "سلام".any { it in line } })
    }
}
