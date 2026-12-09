package app.getmirza.keyboard.full

import android.content.Context
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.BidiReading.Field.FIRST_LETTER
import app.getmirza.keyboard.full.BidiReading.Field.FIRST_LETTER_RTL
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import org.junit.After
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
        MirzaParenByKey.set(context, true)
        MirzaSymbolStore.resetForTests()
        kb.stop()
    }

    // Keys start on Persian unless marked otherwise. ⇄ changes language, ‹ and › choose the same
    // bracket shapes from long-press popups, ← moves the editor cursor, and ⌫ is Backspace.
    // Only the stored expectation uses | to mark a cursor that is inside the field.
    private data class Case(val name: String, val keys: String, val stored: String, val visual: String)

    @Test
    fun persian() = checkCases(
        Case("opening at line start", "(", ")", "("),
        Case("closing at line start", ")", "(", ")"),
        Case("opening right after word", "سلام(", "سلام)", "(مالس"),
        Case("opening after typed space", "سلام (", "سلام )", "( مالس"),
        Case("opening after space inside text", "سلام ب←(", "سلام )|ب", "ب( مالس"),
        Case("closing right after word", "سلام)", "سلام(", ")مالس"),
        Case("closing after typed space", "سلام )", "سلام (", ") مالس"),
        Case("opening after Enter", "سلام\n(", "سلام\n)", "مالس\n("),
        Case("closing after Enter", "سلام\n)", "سلام\n(", "مالس\n)"),
        Case("consecutive openings", "سلام ((", "سلام ))", "(( مالس"),
        Case("consecutive closing keys", "سلام ))", "سلام ((", ")) مالس"),
        Case("opening and closing together", "سلام ()", "سلام )(", ")( مالس"),
        Case("opening, word, closing", "سلام (ب)", "سلام )ب(", ")ب( مالس"),
        Case("nested brackets", "سلام (ب (د))", "سلام )ب )د((", "))د( ب( مالس"),
        Case("Persian digits", "سلام (۱۲)", "سلام )۱۲(", ")۱۲( مالس"),
        Case("Latin digits", "سلام (⇄12⇄)", "سلام )12(", ")12( مالس"),
        Case("comma after space, then a pair and a question mark", "سلام ،(ب)؟", "سلام، )ب(؟", "؟)ب( ،مالس"),
        Case("opening from a popup after space", "سلام ‹", "سلام )", "( مالس"),
        Case("closing from a popup after a word", "سلام (ب›", "سلام )ب(", ")ب( مالس"),
    )

    @Test
    fun exception() = checkCases(
        Case("opening key closes an unfinished pair", "سلام (ب(", "سلام )ب(", ")ب( مالس"),
        Case("Backspace removes the auto-close", "سلام (ب(⌫", "سلام )ب", "ب( مالس"),
        Case("opening again after Backspace opens", "سلام (ب(⌫(", "سلام )ب)", "(ب( مالس"),
        Case("space cancels auto-close", "سلام (ب (", "سلام )ب )", "( ب( مالس"),
        Case("an earlier unmatched closing does not cancel a later opening", ") سلام (ب(", "( سلام )ب(", ")ب( مالس )"),
        Case("auto-close after moving off the last typed space", "سلام (ب د ←←←(", "سلام )ب(| د ", " د )ب( مالس"),
        Case("closing after moving off the last typed space", "سلام ب ←←←)", "سلام(| ب ", " ب )مالس"),
    )

    @Test
    fun mixed() = checkCases(
        Case("English pair", "hi (go)", "hi (go)", "hi (go)"),
        Case("Persian word in Latin-started field", "hi ⇄سلام", "hi سلام", "hi مالس"),
        Case("Persian word in English parentheses", "hi (⇄سلام⇄) go", "hi (سلام) go", "hi (مالس) go"),
        Case("English field after Enter, opening on English keys", "hi\n(", "hi\n(", "hi\n("),
        startLanguage = "en",
        field = FIRST_LETTER,
    )

    @Test
    fun latinInsidePersian() = checkCases(
        Case("English word in Persian parentheses", "سلام (⇄hi⇄) ب", "سلام )hi( ب", "ب )hi( مالس"),
        Case("Latin first word after opening on Persian keys", "(⇄hi⇄)", "\u200F)hi(", ")hi("),
    )

    // Review of b4cc47af (9 Dec 2026): a bracket in the middle of a line with text after it, not only as the line's last
    // character. Each case checks the stored text and the screen order of the whole line (java.text.Bidi): every key
    // draws its label's shape. Reports A–D as read from keyboard/PARENTHESES.md, «Sweep of 9 Dec 2026»: A a typed space
    // stays, B English keys in a Persian line, C Persian keys in an English line, D Persian keys in an address field.
    @Test
    fun midLineInAPersianLine() = checkCases(
        Case("1: an English call in a Persian line stays print(x)", "تابع ⇄print(x)⇄ را", "تابع print(x) را", "ار print(x) عبات"),
        Case("1: English brackets after an English word in a Persian line", "سلام ⇄check (this) out", "سلام check (this) out", "check (this) out مالس"),
        Case("the English closing key pairs with the bracket that opened the English stretch", "سلام (⇄hello)⇄ خوبی", "سلام )hello( خوبی", "یبوخ )hello( مالس"),
        Case("the same with the English opening key", "سلام ⇄(hello)⇄ خوبی", "سلام )hello( خوبی", "یبوخ )hello( مالس"),
        Case("report A: the closing key after a typed space, a word after it", "سلام )ب", "سلام (ب", "ب) مالس"),
        Case("report A on the English closing key", "سلام ⇄)⇄ب", "سلام (ب", "ب) مالس"),
        Case("report B: the English closing key right after a Persian word", "سلام⇄)⇄ ب", "سلام( ب", "ب )مالس"),
    )

    @Test
    fun midLineInAnEnglishLine() = checkCases(
        Case("2: Persian keys in a line that starts with a Latin word", "ok ⇄سلام (خوبی) ب", "ok سلام )خوبی( ب", "ok ب )یبوخ( مالس"),
        Case("report C: Persian brackets after a Latin word", "hi ⇄(ب) د", "hi (ب) د", "hi (ب) د"),
        startLanguage = "en",
        field = FIRST_LETTER,
    )

    @Test
    fun midLineInAnAddressField() = checkCases(
        Case("report D: Persian keys after a Persian word", "سلام (ب) د", "سلام )ب( د", "د )ب( مالس"),
        Case("Persian keys after a Persian word that follows a Latin one", "⇄hi ⇄سلام (ب) د", "hi سلام )ب( د", "hi د )ب( مالس"),
        field = FIRST_LETTER,
        editor = ParenRig.Field.URI,
    )

    @Test
    fun legacySetting() = checkCases(
        Case("opening after space", "سلام (", "سلام (", ") مالس"),
        Case("finished pair", "سلام (ب)", "سلام (ب)", "(ب) مالس"),
        Case("exception still closes", "سلام (ب(", "سلام (ب)", "(ب) مالس"),
        Case("undo still opens", "سلام (ب(⌫(", "سلام (ب(", ")ب) مالس"),
        byShape = false,
    )

    private fun checkCases(
        vararg cases: Case,
        startLanguage: String = "fa",
        field: BidiReading.Field = FIRST_LETTER_RTL,
        byShape: Boolean = true,
        editor: ParenRig.Field = ParenRig.Field.MULTILINE,
    ) {
        MirzaParenByKey.set(context, byShape)
        val failures = mutableListOf<String>()
        for (case in cases) {
            kb.field.appReplace("")
            kb.open(editor.info().apply { imeOptions = EditorInfo.IME_FLAG_NO_ENTER_ACTION })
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
            if (actual != stored || visual != case.visual || selection != (cursor to cursor) ||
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
        text.replace(" ", "·").replace("\n", "↵").replace("\u200F", "<RLM>")
}
