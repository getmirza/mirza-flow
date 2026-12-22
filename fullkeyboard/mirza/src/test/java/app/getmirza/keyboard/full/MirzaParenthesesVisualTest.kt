package app.getmirza.keyboard.full

import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.BidiReading.Field.FIRST_LETTER
import app.getmirza.keyboard.full.BidiReading.Field.FIRST_LETTER_RTL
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

@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaParenthesesVisualTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val kb = KeyboardHarness()
    private val rig = ParenRig(kb, context)

    @Before
    fun start() {
        Keyboard.sMirzaNumberRowShown = true
        MirzaSymbolStore.resetForTests()
        kb.start()
    }

    @After
    fun stop() {
        MirzaSymbolStore.resetForTests()
        kb.stop()
    }

    // Keys start on Persian unless marked otherwise. ⇄ changes language, ‹ and › choose the same
    // bracket shapes from long-press popups, ← moves the editor cursor, and ⌫ is Backspace.
    // Only the stored expectation uses | to mark a cursor that is inside the field.
    // [before]: text the field already holds (pasted or written by the app), the cursor at its end. A [visual] of "?"
    // is not checked (the stored text is the point of the case).
    private data class Case(val name: String, val keys: String, val stored: String, val visual: String, val before: String = "")

    // Owner, 11 Dec 2026: «(» opens and «)» closes; the phone mirrors them in Persian text. At the start of a line the
    // Persian key «)» opens too. Owner, 12 Dec 2026 (glyph rule, alpha15 on his phone): after a Persian letter the glyph
    // drawn is the key's label, so a writer opens with «)» and closes with «(» there. The keys of the cases after a
    // Persian letter were swapped to match (their stored text and reading are unchanged).
    @Test
    fun persian() = checkCases(
        Case("the key «(» at line start draws «(»", "(", ")", "("), // owner, 22 Dec 2026: was stored «(», drawn «)»
        Case("the key «)» at line start opens", ")", "(", ")"),
        Case("opening right after word", "سلام)", "سلام(", ")مالس"),
        Case("the key «(» right after a word draws «(»", "سلام(", "سلام)", "(مالس"),
        Case("opening after typed space", "سلام )", "سلام (", ") مالس"),
        Case("closing right after word", "سلام )ب(", "سلام (ب)", "(ب) مالس"),
        Case("the key «(» after Enter draws «(»", "سلام\n(", "سلام\n)", "مالس\n("), // owner, 22 Dec 2026
        Case("nested brackets", "سلام )ب )د((", "سلام (ب (د))", "((د) ب) مالس"),
        Case("Persian digits", "سلام )۱۲(", "سلام (۱۲)", "(۱۲) مالس"),
        Case("a pair and a question mark", "سلام )ب(؟", "سلام (ب)؟", "؟(ب) مالس"),
        Case("a closing bracket after a typed space joins the word", "سلام )ب (", "سلام (ب) ", " (ب) مالس"),
        Case("the key «)» after Enter opens", "سلام\n)", "سلام\n(", "مالس\n)"),
        Case("pair from the popups", "سلام ›ب‹", "سلام (ب)", "(ب) مالس"),
        Case("the key «(» right after a word closes (no case 14b)", "سلام )ب )د(", "سلام (ب (د)", "(د) ب) مالس"),
    )

    @Test
    fun englishLine() = checkCases(
        Case("English pair", "hi (go)", "hi (go)", "hi (go)"),
        Case("Persian word in English parentheses", "hi (⇄سلام⇄) go", "hi (سلام) go", "hi (مالس) go"),
        startLanguage = "en",
        field = FIRST_LETTER,
    )

    @Test
    fun latinInsidePersian() = checkCases(
        Case("an English word in Persian brackets", "سلام )⇄hi⇄)", "سلام (hi)", "(hi) مالس"),
        Case("an English call in a Persian line stays print(x)", "تابع ⇄print(x)⇄ را", "تابع print(x) را", "ار print(x) عبات"),
    )

    // A line laid out left to right (a Latin chip or word first): the opening bracket takes U+200F so it draws its shape
    // at once (meaning rule, report B of 10 Dec 2026).
    @Test
    fun persianInALineThatStartsInEnglish() = checkCases(
        Case("T3: opening after a Persian word in a line that starts with a chip", "سلام )", "@AGENTS.md سلام (\u200F", "@AGENTS.md ) مالس", before = "@AGENTS.md "),
        Case("T3: a pair there", "سلام )خوبی(", "@AGENTS.md سلام (\u200Fخوبی)\u200F", "@AGENTS.md (یبوخ) مالس", before = "@AGENTS.md "),
        Case("T3: Backspace takes the opening bracket with its mark", "سلام )⌫", "@AGENTS.md سلام ", "@AGENTS.md مالس ", before = "@AGENTS.md "),
        field = FIRST_LETTER,
        pkg = "com.t3tools.t3code",
    )

    private val webLtr = listOf(
        Case("web: opening after a word and a space", "سلام )", "سلام (\u200F", ") مالس"),
        Case("web: a pair after a word", "سلام )خوبی(", "سلام (\u200Fخوبی)\u200F", "(یبوخ) مالس"),
    )

    private val webBox = InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT

    @Test
    fun webBoxLaidOutLeftToRight() = checkCases(*webLtr.toTypedArray(), field = BidiReading.Field.LEFT_TO_RIGHT, pkg = "com.android.chrome", extra = webBox)

    @Test
    fun webBoxLaidOutByItsFirstLetter() = checkCases(*webLtr.toTypedArray(), field = FIRST_LETTER, pkg = "com.android.chrome", extra = webBox)

    // An address field keeps the English meaning of each key, with no mark.
    @Test
    fun addressFieldWritesTheLabels() = checkCases(
        Case("address: the keys write what they show", "سلام (ب)", "سلام (ب)", "?"),
        field = FIRST_LETTER,
        editor = ParenRig.Field.URI,
    )

    private fun checkCases(
        vararg cases: Case,
        startLanguage: String = "fa",
        field: BidiReading.Field = FIRST_LETTER_RTL,
        editor: ParenRig.Field = ParenRig.Field.MULTILINE,
        pkg: String? = null,
        extra: Int = 0,
    ) {
        val failures = mutableListOf<String>()
        for (case in cases) {
            kb.field.appReplace(case.before)
            kb.open(editor.info().apply {
                imeOptions = EditorInfo.IME_FLAG_NO_ENTER_ACTION
                inputType = inputType or extra
                if (pkg != null) packageName = pkg
            })
            var lang = startLanguage
            rig.letters(lang)
            for (key in case.keys) {
                when (key) {
                    '⇄' -> {
                        lang = if (lang == "fa") "en" else "fa"
                        rig.letters(lang)
                    }
                    '⌫' -> kb.backspace()
                    '←' -> {
                        val cursor = kb.field.cursor - 1
                        assertTrue(kb.field.setSelection(cursor, cursor))
                        kb.idle()
                    }
                    '\n' -> kb.press(KeyCodes.ENTER)
                    ' ' -> kb.space()
                    '(', ')', '،', '؟' -> {
                        rig.show(lang, ParenRig.Page.SYMBOLS_1)
                        kb.press(rig.keys().first { it.label?.toString() == key.toString() }.primaryCode)
                    }
                    '‹', '›' -> {
                        rig.letters(lang)
                        val bracket = if (key == '‹') '(' else ')'
                        val road = rig.findRoad(lang, ParenRig.Page.LETTERS, ParenRig.How.POPUP_CHAR, bracket, 0)
                        road.type()
                    }
                    else -> {
                        rig.letters(lang)
                        assertTrue("${case.name}: $lang has a '$key' key", rig.keys().any { it.primaryCode == key.code })
                        kb.press(key.code)
                    }
                }
            }
            val stored = case.stored.replace("|", "")
            val cursor = case.stored.indexOf('|').let { if (it < 0) stored.length else it }
            val actual = kb.field.value
            val visual = BidiReading.visualOrder(actual, field)
            val selection = kb.field.selection
            val probe = if (lang == "fa") 'ب' else 'x'
            rig.letters(lang)
            kb.press(probe.code)
            val expectedWithProbe = stored.substring(0, cursor) + probe + stored.substring(cursor)
            println("PAREN ${case.name} | ${report(case.keys)} | ${report(case.visual)} | ${report(visual)} | ${report(actual)} | $selection")
            if (actual != stored || (case.visual != "?" && visual != case.visual) || selection != (cursor to cursor) ||
                kb.field.value != expectedWithProbe || kb.field.selection != (cursor + 1 to cursor + 1)
            ) {
                failures += "${case.name}: stored ${report(actual)} vs ${report(stored)}, " +
                    "visual ${report(visual)} vs ${report(case.visual)}, selection $selection vs $cursor, " +
                    "after probe ${report(kb.field.value)} vs ${report(expectedWithProbe)} (${kb.field.selection})"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun report(text: String): String =
        text.replace(" ", "·").replace("\n", "↵").replace("\u200F", "<RLM>").replace("\u200E", "<LRM>")
}
