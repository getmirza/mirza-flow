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
        MirzaParenByKey.set(context, true)
        MirzaSymbolStore.resetForTests()
        kb.stop()
    }

    // Keys start on Persian unless marked otherwise. ⇄ changes language, ‹ and › choose the same
    // bracket shapes from long-press popups, ← moves the editor cursor, and ⌫ is Backspace.
    // Only the stored expectation uses | to mark a cursor that is inside the field.
    // [before]: text the field already holds (pasted or written by the app), the cursor at its end. A [visual] of "?"
    // is not checked (the stored text is the point of the case).
    private data class Case(val name: String, val keys: String, val stored: String, val visual: String, val before: String = "")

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
        // Review 3 of ae70ac73: the closing bracket after the English word takes U+200F, so a word of either script
        // after it leaves it where it is.
        Case("English word in Persian parentheses", "سلام (⇄hi⇄) ب", "سلام )hi(\u200F ب", "ب )hi( مالس"),
        Case("Latin first word after opening on Persian keys", "(⇄hi⇄)", "\u200F)hi(\u200F", ")hi("),
    )

    // Review of b4cc47af (9 Dec 2026): a bracket in the middle of a line with text after it, not only as the line's last
    // character. Each case checks the stored text and the screen order of the whole line (java.text.Bidi): every key
    // draws its label's shape. Reports A–D as read from keyboard/PARENTHESES.md, «Sweep of 9 Dec 2026»: A a typed space
    // stays, B English keys in a Persian line, C Persian keys in an English line, D Persian keys in an address field.
    @Test
    fun midLineInAPersianLine() = checkCases(
        Case("1: an English call in a Persian line stays print(x)", "تابع ⇄print(x)⇄ را", "تابع print(x) را", "ار print(x) عبات"),
        Case("1: English brackets after an English word in a Persian line", "سلام ⇄check (this) out", "سلام check (this) out", "check (this) out مالس"),
        Case("the English closing key pairs with the bracket that opened the English stretch", "سلام (⇄hello)⇄ خوبی", "سلام )hello(\u200F خوبی", "یبوخ )hello( مالس"),
        Case("the same with the English opening key", "سلام ⇄(hello)⇄ خوبی", "سلام )hello(\u200F خوبی", "یبوخ )hello( مالس"),
        Case("report A: the closing key after a typed space, a word after it", "سلام )ب", "سلام (ب", "ب) مالس"),
        Case("report A on the English closing key", "سلام ⇄)⇄ب", "سلام (ب", "ب) مالس"),
        Case("report B: the English closing key right after a Persian word", "سلام⇄)⇄ ب", "سلام( ب", "ب )مالس"),
        // Review 2 (9 Dec 2026), finding 1: the closing key draws «)» at the line's end and with Persian after it.
        Case("review 2-1: an English closing key after a Persian bracket and words in both scripts", "سلام (نسخه ⇄beta)", "سلام )نسخه beta(\u200F", ")beta هخسن( مالس"),
        Case("review 2-1: the same with Persian after it", "سلام (نسخه ⇄beta)⇄ خوبی", "سلام )نسخه beta(\u200F خوبی", "یبوخ )beta هخسن( مالس"),
        Case("review 2-1: an English closing key after an English word, no bracket open", "سلام ⇄hi)", "سلام hi(\u200F", ")hi مالس"),
        Case("review 2-1: the same with Persian after it", "سلام ⇄hi)⇄ ب", "سلام hi(\u200F ب", "ب )hi مالس"),
        // Review 2, finding 2: all on the English keys; right at the line's end (and with Persian after it, above).
        Case("review 2-2: an English pair after a Persian word, at the line's end", "سلام ⇄(hello)", "سلام )hello(\u200F", ")hello( مالس"),
        // Review 3 of ae70ac73: the cases «Not mended» in 1.0.40, now right.
        Case("review 3: an English pair after a Persian word, then English", "سلام ⇄(hello) world", "سلام )hello(\u200F world", "world )hello( مالس"),
        Case("review 3: two English pairs after a Persian word, then Persian", "سلام ⇄(a) (b)⇄ خوبی", "سلام )a(\u200F )b(\u200F خوبی", "یبوخ )b( )a( مالس"),
    )

    @Test
    fun midLineInAnEnglishLine() = checkCases(
        // Review 3 of ae70ac73: the closing bracket takes U+200F, so it is right before English (review 2) and before
        // Persian (the case as it was first written, restored). Report B (10 Dec): the opening one takes it too, so it
        // draws «(» before its content is typed.
        Case("2: Persian keys in a line that starts with a Latin word, then English", "ok ⇄سلام (خوبی)⇄ x", "ok سلام )\u200Fخوبی(\u200F x", "ok )یبوخ( مالس x"),
        Case("2: Persian keys in a line that starts with a Latin word", "ok ⇄سلام (خوبی) ب", "ok سلام )\u200Fخوبی(\u200F ب", "ok ب )یبوخ( مالس"),
        // Review 3, finding 1: a Persian sentence that starts with a Latin name («Google» where the field capitalises; this
        // test field does not, and a capital letter has the same direction).
        Case("review 3-1: a Persian sentence after a Latin name, at the line's end", "google ⇄سرویس (جیمیل)", "google سرویس )\u200Fجیمیل(\u200F", "google )لیمیج( سیورس"),
        Case("review 3-1: the same with Persian after it", "google ⇄سرویس (جیمیل) را معرفی کرد", "google سرویس )\u200Fجیمیل(\u200F را معرفی کرد", "google درک یفرعم ار )لیمیج( سیورس"),
        Case("review 3-2: the Persian opening key after the word closes the bracket open there", "google ⇄سرویس (جیمیل(", "google سرویس )\u200Fجیمیل(\u200F", "google )لیمیج( سیورس"),
        Case("report C: Persian brackets after a Latin word", "hi ⇄(ب) د", "hi (ب) د", "hi (ب) د"),
        Case("review 2-1 mirror: a Persian closing key after a Persian word", "hi ⇄سلام)", "hi سلام)\u200E", "hi مالس)"),
        Case("review 2-1 mirror: the same with English after it", "hi ⇄سلام)⇄ x", "hi سلام)\u200E x", "hi مالس) x"),
        Case("review 3: the same with Persian after it", "hi ⇄سلام) ب", "hi سلام)\u200E ب", "hi مالس) ب"),
        Case("review 2-6: the Persian opening key after a Persian letter closes the bracket open in an English line", "x⇄(ب(", "x(ب)", "x(ب)"),
        startLanguage = "en",
        field = FIRST_LETTER,
    )

    @Test
    fun midLineInAnAddressField() = checkCases(
        Case("report D: Persian keys after a Persian word", "سلام (ب) د", "سلام )ب( د", "د )ب( مالس"),
        Case("Persian keys after a Persian word that follows a Latin one", "⇄hi ⇄سلام (ب)⇄ x", "hi سلام )ب) x", "hi ب( مالس) x"),
        field = FIRST_LETTER,
        editor = ParenRig.Field.URI,
    )

    // Review 3 of ae70ac73, finding 4: the address-field case as first written, with Persian after the bracket. No mark
    // is ever written in an address field (rule 2), and no bracket alone is right both before English (above) and
    // before Persian: «Not mended» in keyboard/PARENTHESES.md. This pins what the field holds, so a change is seen.
    @Test
    fun anAddressFieldKeepsNoMarkAndThePersianEndingIsNotMended() = checkCases(
        Case("not mended: Persian after the bracket in an address field", "⇄hi ⇄سلام (ب) د", "hi سلام )ب) د", "hi د (ب( مالس"),
        field = FIRST_LETTER,
        editor = ParenRig.Field.URI,
    )

    // Review 3 of ae70ac73, finding 1: a Persian sentence that starts with a Latin name. The stored text, and the shape of
    // each bracket by the bidirectional algorithm at the line's end, before Persian and before «. بله». One backspace
    // takes the closing bracket with its mark.
    @Test
    fun aPersianSentenceAfterALatinNameKeepsItsParenthesesShape() {
        kb.field.appReplace("")
        kb.open(ParenRig.Field.MULTILINE.info().apply { imeOptions = EditorInfo.IME_FLAG_NO_ENTER_ACTION })
        rig.letters("en"); "google".forEach { kb.press(it.code) }
        kb.space()
        rig.letters("fa"); "سرویس".forEach { kb.press(it.code) }
        kb.space()
        rig.show("fa", ParenRig.Page.SYMBOLS_1); kb.press(rig.keys().first { it.label?.toString() == "(" }.primaryCode)
        rig.letters("fa"); "جیمیل".forEach { kb.press(it.code) }
        rig.show("fa", ParenRig.Page.SYMBOLS_1); kb.press(rig.keys().first { it.label?.toString() == ")" }.primaryCode)
        val stored = kb.field.value
        assertEquals("google سرویس )\u200Fجیمیل(\u200F", stored)
        for (after in listOf("", " را معرفی کرد", ". بله", " world")) {
            val line = stored + after
            assertEquals("opening bracket in «$line»", '(', BidiReading.shape(line, line.indexOf(')'), FIRST_LETTER))
            assertEquals("closing bracket in «$line»", ')', BidiReading.shape(line, line.indexOf('('), FIRST_LETTER))
        }
        kb.backspace()
        assertEquals("one backspace takes the bracket with its mark", "google سرویس )\u200Fجیمیل", kb.field.value)
    }

    // Review 2, finding 5: a text key holding «)» writes what the closing key writes there.
    @Test
    fun aTextKeyHoldingTheClosingBracketWritesWhatTheClosingKeyWrites() {
        kb.field.appReplace("")
        kb.open(ParenRig.Field.MULTILINE.info().apply { imeOptions = EditorInfo.IME_FLAG_NO_ENTER_ACTION })
        rig.letters("fa"); "سلام".forEach { kb.press(it.code) }
        kb.space()
        rig.letters("en"); "hi".forEach { kb.press(it.code) }
        kb.service.onText(rig.keys().first { it.primaryCode == 'h'.code }, ")")
        kb.idle()
        assertEquals("سلام hi(\u200F", kb.field.value)
        assertEquals(")hi مالس", BidiReading.visualOrder(kb.field.value, FIRST_LETTER_RTL))
        kb.backspace()
        assertEquals("one backspace takes the bracket with its mark", "سلام hi", kb.field.value)
    }

    // Owner, 10 Dec 2026 (report B on 1.0.41): in a web page's multi-line box laid out left to right (no `dir`), the key
    // labelled «(» after «سلام » drew «)» until the next word. Such a box may draw a line left to right (no `dir`) or by
    // its first letter (`dir=auto`); the keyboard cannot see which, so the bracket must draw its label under both. No bare
    // bracket does at the line's end: the bracket takes U+200F after it (one Backspace takes both).
    private val webLtr = listOf(
        Case("web: opening after a word and a space", "سلام (", "سلام )\u200F", "( مالس"),
        Case("web: a pair after a word", "سلام (خوبی)", "سلام )\u200Fخوبی(\u200F", ")یبوخ( مالس"),
        Case("web: the opening key closes the open bracket (case 14b)", "سلام (خوبی(", "سلام )\u200Fخوبی(\u200F", ")یبوخ( مالس"),
        // After a Latin word the first letter's layout decides (PARENTHESES.md, «Limits»): the bracket of any field.
        // These two rows are drawn differently by the two layouts (the space, the Latin word), so only their stored text is
        // checked here; the other rows are drawn the same by both.
        Case("web: 14b after a Latin word in the brackets", "سلام (⇄hi⇄(", "سلام )\u200Fhi(\u200F", "?"),
        Case("web: Backspace takes the opening bracket with its mark", "سلام (⌫", "سلام ", "?"),
        Case("web: Backspace takes the closing bracket with its mark", "سلام (خوبی)⌫", "سلام )\u200Fخوبی", "یبوخ( مالس"),
    )

    private val webBox = InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT

    @Test
    fun webBoxLaidOutLeftToRight() = checkCases(*webLtr.toTypedArray(), field = BidiReading.Field.LEFT_TO_RIGHT, pkg = "com.android.chrome", extra = webBox)

    @Test
    fun webBoxLaidOutByItsFirstLetter() = checkCases(*webLtr.toTypedArray(), field = FIRST_LETTER, pkg = "com.android.chrome", extra = webBox)

    // Review of 18a7f8cb: the Android System WebView gives the same field kind in any app.
    @Test
    fun webViewBoxInAnotherAppTakesTheMark() = checkCases(*webLtr.take(2).toTypedArray(), field = BidiReading.Field.LEFT_TO_RIGHT, pkg = "org.telegram.messenger", extra = webBox)

    // A native field follows Android's default, the line's first letter: no mark, also in a browser's own native field
    // (Chrome's address bar is one) and in a web page's one-line field.
    @Test
    fun appFieldKeepsTheBareBracket() {
        val app = arrayOf(
            Case("app: opening after a word and a space", "سلام (", "سلام )", "( مالس"),
            Case("app: a pair after a word", "سلام (خوبی)", "سلام )خوبی(", ")یبوخ( مالس"),
        )
        checkCases(*app, field = FIRST_LETTER)
        checkCases(*app, field = FIRST_LETTER, pkg = "com.android.chrome")
        checkCases(*app, field = FIRST_LETTER, pkg = "com.android.chrome", editor = ParenRig.Field.TEXT, extra = webBox)
    }

    // Owner, 10 Dec 2026 (report B, seen on the emulator in a copy of T3 Code's composer: a native EditText, text,
    // multi-line, laid out by its first letter). A line that starts with a Latin word (a file chip «@AGENTS.md», an English
    // word) is drawn left to right; the opening key after «سلام» drew «)» until its content was typed. Now it takes
    // U+200F and draws «(» at once.
    @Test
    fun theOpeningKeyAfterAStretchOfTheOtherScriptDrawsItsShapeAtOnce() = checkCases(
        Case("T3: opening after a Persian word in a line that starts with a chip", "سلام (", "@AGENTS.md سلام )\u200F", "@AGENTS.md ( مالس", before = "@AGENTS.md "),
        Case("T3: a pair there", "سلام (خوبی)", "@AGENTS.md سلام )\u200Fخوبی(\u200F", "@AGENTS.md )یبوخ( مالس", before = "@AGENTS.md "),
        Case("T3: Backspace takes the opening bracket with its mark", "سلام (⌫", "@AGENTS.md سلام ", "@AGENTS.md مالس ", before = "@AGENTS.md "),
        // Re-review of a357e345, finding 2: the text after the cursor counts. A Persian word there already makes the bare
        // bracket right (no mark); a Latin word there does not (the mark stays).
        Case("T3: opening before a Persian word already there", "سلام خوبی←←←←(", "@AGENTS.md سلام )|خوبی", "?", before = "@AGENTS.md "),
        Case("T3: opening before a Latin word already there", "سلام ⇄x⇄←(", "@AGENTS.md سلام )\u200F|x", "?", before = "@AGENTS.md "),
        // The English keys after a Latin word in a Persian line keep the bare bracket («print(x)», review of b4cc47af).
        Case("English keys after a Latin word in a Persian line", "سلام ⇄hi (x)", "سلام hi (x)", "hi (x) مالس"),
        field = FIRST_LETTER,
        pkg = "com.t3tools.t3code",
    )

    // No mark where rule 2 and rule 3 write none: password, address, e-mail, a field that asked for no suggestions
    // (where the engine honours it), in a web box and after a stretch of the other script too.
    @Test
    fun webAddressFieldTakesNoMark() {
        checkCases(Case("web address: opening after a Persian word", "سلام (", "سلام )", "( مالس"), field = FIRST_LETTER, editor = ParenRig.Field.URI, pkg = "com.android.chrome", extra = webBox)
        checkCases(Case("e-mail: opening after a Persian word", "سلام (", "سلام )", "( مالس"), field = FIRST_LETTER, editor = ParenRig.Field.EMAIL, pkg = "com.android.chrome")
        checkCases(Case("no suggestions: after a chip, no mark, so «)» until the content is typed", "سلام (", "@a سلام )", "@a مالس )", before = "@a "), field = FIRST_LETTER, editor = ParenRig.Field.NO_SUGGESTIONS, pkg = "com.t3tools.t3code")
    }

    // Owner, 10 Dec 2026 (fix 2): case 14b looks for a bracket still open in the line. A bracket typed on the English keys
    // inside a Latin stretch, a list number («1)») and a smiley («:)») are not open brackets of a Persian sentence.
    @Test
    fun theOpeningKeyIsNotFooledByBracketsThatOpenNothing() = checkCases(
        Case("a Latin call earlier in the line", "سلام ⇄f(x)⇄ خوبی(", "سلام f(x) خوبی)", "(یبوخ f(x) مالس"),
        Case("English words in brackets on the English keys", "سلام ⇄see (this) now⇄ خوبی(", "سلام see (this) now خوبی)", "(یبوخ see (this) now مالس"),
        Case("a smiley", "(", "سلام :) خوبی)", "(یبوخ (: مالس", before = "سلام :) خوبی"),
        Case("a smiley with a nose", "(", "سلام :-) خوبی)", "(یبوخ (-: مالس", before = "سلام :-) خوبی"),
        Case("a list number, Latin digit", "(", "1) سلام)", "(مالس (1", before = "1) سلام"),
        Case("a list number, Persian digit", "(", "۱) سلام)", "(مالس (۱", before = "۱) سلام"),
        Case("a second list number after a space", "(", "۱) سلام ۲) خوب)", "(بوخ (۲ مالس (۱", before = "۱) سلام ۲) خوب"),
        Case("a Latin stretch in brackets that the app wrote", "(", "سلام (see this) خوبی)", "(یبوخ (see this) مالس", before = "سلام (see this) خوبی"),
        // The rule itself still holds after such brackets.
        Case("a real bracket after a Latin call still closes", "سلام ⇄f(x)⇄ (ب(", "سلام f(x) )ب(", ")ب( f(x) مالس"),
        Case("a real bracket after a smiley still closes", "(ب(", "سلام :) )ب(", ")ب( (: مالس", before = "سلام :) "),
        // Review of 18a7f8cb: digits followed at once by a bracket and a word are not a list number: the bracket is open.
        Case("a year and an open bracket", "(", "در ۱۴۰۳)شمسی(", ")یسمش(۱۴۰۳ رد", before = "در ۱۴۰۳)شمسی"),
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
        pkg: String? = null,
        extra: Int = 0,
    ) {
        MirzaParenByKey.set(context, byShape)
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
