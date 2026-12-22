package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import app.getmirza.keyboard.full.BidiReading.Field.FIRST_LETTER
import app.getmirza.keyboard.full.BidiReading.Field.LEFT_TO_RIGHT
import app.getmirza.keyboard.full.BidiReading.Field.RIGHT_TO_LEFT
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Spec پ۱۴ (owner, 27 Nov: "writing parentheses in Persian and English is a very bad experience in all keyboards"):
 * parentheses typed through the real keyboard on a fake field. Each case presses the keys a writer presses (a
 * parenthesis key is chosen by its fixed meaning on the active keys, then checks the characters in the field and what a reader
 * sees of them ([BidiReading]). The rules alone are in [ParenthesesTest]; the cases and the reasons in
 * keyboard/PARENTHESES.md.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaParenthesesTest {
    private val kb = KeyboardHarness()
    private val rlm = '‏'

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        MirzaSymbolStore.resetForTests()
        kb.start()
        assertEquals("the keyboard starts on the persian letters", "fa", language())
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaSymbolStore.resetForTests()
    }

    /**
     * Case 14 (owner, 7 Dec 2026; replaces the 4 Dec rule, an owner-driven change and not a weakening): on the Persian
     * keys the key labelled «)» opens with [po] (U+0028) and the key labelled «(» closes with [pc] (U+0029).
     * The English keys store what they show.
     */
    private val po = '('
    private val pc = ')'

    private fun language() = kb.service.keys().defaultDictionaryLocale.orEmpty().take(2)
    private fun keys() = kb.service.keys().keys

    /** The language key, until the letters of [code] show. */
    private fun letters(code: String) {
        repeat(4) { if (language() != code) kb.press(KeyCodes.MODE_ALPHABET) }
        assertEquals(code, language())
    }

    /** On the symbols page of the letters now shown: the key that shows [shape] is pressed; then back to the letters. */
    private fun symbol(shape: Char) {
        kb.press(KeyCodes.MODE_SYMBOLS)
        val key = keys().firstOrNull { it.label?.toString() == shape.toString() } ?: error("no key shows $shape on ${keys().mapNotNull { it.label }}")
        kb.press(key.primaryCode)
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
    }

    /**
     * Owner, 12 Dec 2026 (glyph rule): on the Persian keys after a right-to-left letter the key labelled «)» opens and «(»
     * closes, since the glyph drawn is the glyph on the key ([GlyphKeys]); elsewhere, and on the English keys, each key
     * writes its label.
     */
    private fun meaning(c: Char) = if (language() == "fa") GlyphKeys.labelFor(c, kb.field.value, kb.field.cursor) else c
    private fun open() = symbol(meaning('('))
    private fun close() = symbol(meaning(')'))

    private fun persian(text: String) { letters("fa"); kb.type(text) }
    private fun english(text: String) { letters("en"); kb.type(text) }

    private fun field(type: Int) = EditorInfo().apply { packageName = "com.example.notes"; inputType = type }

    /** A message field of many lines, where Enter writes a new line (a chat app). */
    private fun message() = field(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE).apply { imeOptions = EditorInfo.IME_FLAG_NO_ENTER_ACTION }

    // ---- the parenthesis keys ----

    /*
     * Rule 1, changed by the owner on 4 Dec 2026 (an owner-driven change, not a weakening). Before, the key's drawn
     * shape decided (27 Nov), then the text before the cursor (3 Dec). The owner, 4 Dec: «اصل مشکل اینه که معلوم نیست
     * چه زمانی کیبورد داره پرانتز باز را ثبت می‌کنه و چه زمانی پرانتز بسته … )( الان هر دوی این علامت ها با دکمه ی
     * پرانتز باز از کیبورد فارسی در میانه ی جمله فارسی نوشته شده است!!!! این ها هم هر دو با دکمه پرانتز بسته نوشته شده
     * است )()(!!!!». Now each key always writes the same character: «(» U+0028, «)» U+0029.
     */

    /** Where a parenthesis key may be pressed: the text typed before it. */
    private val places = listOf<Pair<String, () -> Unit>>(
        "at the start of a line" to { },
        "after a word" to { persian("سلام") },
        "after a space" to { persian("سلام"); kb.space() },
        "after «(»" to { persian("سلام"); kb.space(); symbol('(') },
        "after a space inside an open bracket" to { persian("سلام"); kb.space(); symbol('('); persian("خوبی"); kb.space() },
    )

    private fun pressedAt(place: () -> Unit, key: Char): Pair<String, String> {
        kb.field.appReplace("", 0); kb.idle()
        place()
        val before = kb.field.value.filter { it == '(' || it == ')' }
        symbol(key)
        return before to kb.field.value.filter { it == '(' || it == ')' }
    }

    /** The shape drawn for the last parenthesis in the field, as the field lays it out by its first letter. */
    private fun lastShape(): Char {
        val text = kb.field.value
        return BidiReading.shape(text, text.indexOfLast { it == '(' || it == ')' }, FIRST_LETTER)
    }

    /*
     * Rewritten for the glyph rule (owner, 12 Dec 2026, alpha15 on his phone): these two tests said the key «(» always
     * stores U+0028 and the key «)» closes when a bracket is open. After a Persian letter that drew the wrong glyph. Now
     * the glyph drawn is the key's label; at the start of a line the stored characters are those of 11 Dec.
     */
    @Test
    fun `پ۱۴ the persian key labelled opening parenthesis always draws its label`() {
        for ((name, place) in places) {
            pressedAt(place, '(')
            // Owner, 22 Dec 2026: was U+0028, the same as the key «)» there; U+0029 is drawn «(» once the line has its Persian letter.
            if (name == "at the start of a line") assertEquals("$name: «${kb.field.value}»", ")", kb.field.value)
            else assertEquals("$name: «${kb.field.value}»", '(', lastShape())
        }
    }

    @Test
    fun `پ۱۴ the persian key labelled closing parenthesis draws its label, and opens at the start of a line`() {
        for ((name, place) in places) {
            pressedAt(place, ')')
            if (name == "at the start of a line") assertEquals("$name: «${kb.field.value}»", "(", kb.field.value)
            else assertEquals("$name: «${kb.field.value}»", ')', lastShape())
        }
    }

    @Test
    fun `پ۱۴ on the persian symbols page the two keys are in the usual order`() {
        kb.press(KeyCodes.MODE_SYMBOLS)
        val shown = keys().filter { it.primaryCode == '('.code || it.primaryCode == ')'.code }.sortedBy { it.x }.map { it.label.toString() }
        assertEquals("the two keys as on every keyboard, left to right", listOf("(", ")"), shown)
    }

    @Test
    fun `پ۱۴ on the english symbols page the parenthesis keys write what they show`() {
        letters("en")
        kb.type("hello")
        kb.space()
        symbol('(')
        symbol(')')
        assertEquals("hello ()", kb.field.value)
    }

    /** The glyph rule also applies to the number-row popup labels (rewritten 12 Dec 2026: the popup «)» opens here). */
    @Test
    fun `پ۱۴ the long press of the persian number row draws the parenthesis it shows`() {
        kb.type("سلام"); kb.space()
        kb.longPress('۰'.code, ')')
        assertEquals(')', lastShape())
        kb.type("۱")
        kb.longPress('۹'.code, '(')
        assertEquals('(', lastShape())
        val text = kb.field.value
        assertEquals("سلام ${po}۱$pc", text)
        assertEquals(text, BidiReading.fromRight(text, FIRST_LETTER))
    }

    @Test
    fun `پ۱۴ the closing key tapped on the symbols page after a word curves toward the word`() {
        // The symbols left the bar (owner, 28 Nov): the key on the symbols page is the one place to tap it.
        kb.type("سلام")
        kb.press(KeyCodes.MODE_SYMBOLS)
        val at = kb.field.value.length
        kb.press(keys().first { it.label?.toString() == ")" }.primaryCode)
        // Nothing is open: the key opens (owner, 12 Dec 2026).
        assertEquals("سلام$po", kb.field.value)
        assertEquals("the shape drawn: an opening bracket", ')', BidiReading.shape(kb.field.value, at, FIRST_LETTER))
    }

    /** Both keys of the Persian symbols page, in the order given; the field is read as a Persian reader meets it. */
    private fun bracketsTyped(first: Char, second: Char): String {
        persian("سلام"); kb.space(); symbol(first); kb.type("خوبی"); symbol(second)
        return kb.field.value
    }

    private fun readsAsWritten(text: String) {
        for (f in listOf(FIRST_LETTER, RIGHT_TO_LEFT)) assertEquals("$f", text, BidiReading.fromRight(text, f))
    }

    /** Rewritten 12 Dec 2026 (glyph rule): after Persian letters the key «)» draws the opening and «(» the closing. */
    @Test
    fun `پ۱۴ the key labelled closing then the key labelled opening give a persian sentence in parentheses`() {
        val text = bracketsTyped(')', '(')
        assertEquals("سلام ${po}خوبی$pc", text)
        assertEquals(po.code, text.codePointAt(5))
        assertEquals(pc.code, text.codePointAt(10))
        readsAsWritten(text)
    }

    /**
     * Owner, 4 Dec: «)(» came from the opening key twice and «)()(» from the closing key, mid-sentence. Rewritten 12 Dec
     * 2026 (glyph rule): the same key twice draws the same glyph twice.
     */
    @Test
    fun `پ۱۴ the owner's two sequences give two opening and two closing parentheses`() {
        persian("سلام"); kb.space(); symbol(')'); symbol(')')
        assertEquals("the key «)» twice", "سلام $po$po", kb.field.value)
        kb.field.appReplace("", 0); kb.idle()
        kb.field.appReplace("$po$po", 2); kb.idle()
        persian("سلام"); kb.space(); persian("خوبی"); symbol('('); symbol('(')
        assertEquals("the key «(» twice, with two open", "$po${po}سلام خوبی$pc$pc", kb.field.value)
    }

    @Test
    fun `پ۱۴ the keys pressed the other way round draw their own labels`() {
        // Rewritten 12 Dec 2026 (glyph rule; before: the closing key opened after a space with nothing open).
        val text = bracketsTyped('(', ')')
        assertEquals("سلام ${pc}خوبی$po", text)
        assertEquals(')', lastShape())
        // With a bracket open before it, the key «(» after a typed space closes it and joins the word.
        kb.field.appReplace("$po", 1); kb.idle()
        assertEquals("${po}سلام$pc خوبی$po", bracketsTyped('(', ')'))
    }

    @Test
    fun `پ۱۴ a bracket pair at the start of a line`() {
        // Rewritten 12 Dec 2026 (glyph rule): after the Persian word the key «(» closes.
        symbol(')'); persian("خوبی"); symbol('(')
        assertEquals("${po}خوبی$pc", kb.field.value)
        readsAsWritten(kb.field.value)
    }

    @Test
    fun `پ۱۴ a list marker after a lone letter or digit at the start of a line`() {
        kb.open(message())
        // Rewritten 12 Dec 2026 (glyph rule): after a Persian letter the list marker's bracket is drawn «(», its key.
        persian("الف"); symbol('('); kb.space(); persian("سلام"); kb.press(KeyCodes.ENTER)
        kb.type("۱"); symbol(')'); kb.space(); persian("خوبی")
        val text = kb.field.value
        assertEquals("الف$pc سلام\n۱$pc خوبی", text)
        for (line in text.split('\n')) assertEquals(line, BidiReading.fromRight(line, FIRST_LETTER))
    }

    @Test
    fun `پ۱۴ nested brackets and an empty pair`() {
        // Rewritten 12 Dec 2026 (glyph rule): after Persian letters «)» opens and «(» closes.
        persian("سلام"); kb.space(); symbol(')'); symbol(')'); kb.type("خوبی"); symbol('('); symbol('(')
        val text = kb.field.value
        assertEquals("سلام $po${po}خوبی$pc$pc", text)
        readsAsWritten(text)
        kb.field.appReplace("", 0); kb.idle()
        persian("سلام"); kb.space(); symbol(')'); symbol('(')
        assertEquals("an empty pair, which the 3 Dec rule could not type", "سلام $po$pc", kb.field.value)
    }

    /** A picked word leaves a space after it; the closing key puts its bracket against the word. */
    @Test
    fun `پ۱۴ the closing key after a space closes against the word`() {
        persian("سلام"); kb.space(); open(); kb.type("خوب"); kb.pick("خوبی"); close()
        assertEquals("سلام ${po}خوبی$pc ", kb.field.value)
    }

    /** Owner, 9 Dec 2026 (report A): a space the person typed stays before the bracket, the closing one too. */
    @Test
    fun `پ۱۴ a closing parenthesis after a typed space joins the word before it`() {
        persian("سلام"); kb.space(); open(); kb.type("خوبی"); kb.space(); close()
        assertEquals("سلام (خوبی) ", kb.field.value)
    }

    @Test
    fun `پ۱۴ the english keys still write what they show`() {
        letters("en")
        kb.type("a"); symbol(')'); symbol('('); kb.type("b")
        assertEquals("a)(b", kb.field.value)
    }

    // ---- sentences ----

    @Test
    fun `پ۱۴ a latin word in parentheses inside a persian sentence`() {
        persian("سلام"); kb.space(); open(); english("hello"); letters("fa"); close(); kb.space(); persian("خوبی")
        val text = kb.field.value
        assertEquals("سلام ${po}hello$pc خوبی", text)
        assertEquals("سلام ${po}hello$pc خوبی", BidiReading.fromRight(text, FIRST_LETTER))
        assertEquals("سلام ${po}hello$pc خوبی", BidiReading.fromRight(text, RIGHT_TO_LEFT))
    }

    @Test
    fun `پ۱۴ the closing parenthesis after a latin word may also come from the english symbols page`() {
        persian("سلام"); kb.space(); open(); english("hello"); close(); kb.space(); persian("خوبی")
        // Owner, 9 Dec 2026 (report D): the English closing key in a right-to-left line draws «)» too, so it writes U+0028.
        val text = kb.field.value
        assertEquals("سلام ${po}hello$pc خوبی", text)
        assertEquals("سلام ${po}hello$pc خوبی", BidiReading.fromRight(text, FIRST_LETTER))
    }

    @Test
    fun `پ۱۴ digits and a persian word in parentheses at the end of the line`() {
        persian("سال"); kb.space(); open(); kb.type("۲۰۰"); kb.space(); kb.type("من"); close()
        val text = kb.field.value
        assertEquals("سال ${po}۲۰۰ من$pc", text)
        for (f in listOf(FIRST_LETTER, RIGHT_TO_LEFT)) assertEquals("$f", text, BidiReading.fromRight(text, f))
        assertEquals("the same limit in a field fixed left to right", text, BidiReading.fromRight(text, LEFT_TO_RIGHT))
    }

    @Test
    fun `پ۱۴ a persian line that ends with a parenthesis, also in a field fixed left to right`() {
        persian("سلام"); kb.space(); open(); kb.type("خوبی"); close()
        val text = kb.field.value
        assertEquals("سلام ${po}خوبی$pc", text)
        for (f in listOf(FIRST_LETTER, RIGHT_TO_LEFT)) assertEquals("$f", text, BidiReading.fromRight(text, f))
        assertEquals(text, BidiReading.fromRight(text, LEFT_TO_RIGHT))
    }

    @Test
    fun `پ۱۴ a lone closing parenthesis after a persian word`() {
        kb.field.appReplace("$po", 1); kb.idle()
        persian("من"); close()
        val text = kb.field.value
        assertEquals("$po" + "من$pc", text)
        assertEquals(text, BidiReading.fromRight(text, FIRST_LETTER))
        assertEquals("the shape drawn: a closing bracket", '(', BidiReading.shape(text, 3, FIRST_LETTER))
    }

    @Test
    fun `پ۱۴ a persian line that starts with a latin word in parentheses keeps the word at the right`() {
        open(); english("hello"); letters("fa"); close(); kb.space(); persian("سلام")
        val text = kb.field.value
        assertEquals("$rlm${po}hello$pc سلام", text)
        assertEquals("${po}hello$pc سلام", BidiReading.fromRight(text, FIRST_LETTER))
        assertEquals("${po}hello$pc سلام", BidiReading.fromRight(text, RIGHT_TO_LEFT))
    }

    @Test
    fun `پ۱۴ the same on a second line of a message`() {
        kb.open(message())
        persian("سلام"); kb.press(KeyCodes.ENTER)
        open(); english("hello"); letters("fa"); close(); kb.space(); persian("خوبی")
        assertEquals("سلام\n$rlm${po}hello$pc خوبی", kb.field.value)
    }

    @Test
    fun `پ۱۴ a swiped latin word after the opening parenthesis gets the mark too`() {
        open(); letters("en"); kb.settle(); kb.swipeReady()
        kb.swipe("they")
        val text = kb.field.value
        assertTrue("the swipe wrote its word: «$text»", text.endsWith("they"))
        assertTrue("one mark, before the parenthesis: «$text»", text.startsWith("$rlm${po}") && text.count { it == rlm } == 1)
    }

    /** Review 1, finding 2: the mark is written only once the swipe gave a word. */
    @Test
    fun `پ۱۴ a swipe that gives no word leaves no mark`() {
        open(); letters("en"); kb.settle(); kb.swipeReady(emptyList())
        assertFalse("the swipe finds no word", kb.swipe("they", mustWrite = false))
        assertEquals("$po", kb.field.value)
        kb.type("h")
        assertEquals("the letter typed next still gets the mark", "$rlm${po}h", kb.field.value)
    }

    // ---- K2: a swiped or picked word right after an opening bracket ----

    /** The swipe engine put a space before every swiped word that follows a character: «( they». None after an opening bracket. */
    @Test
    fun `پ۱۴ a swiped word right after an opening parenthesis has no space before it`() {
        english("hello"); kb.space(); open(); kb.settle(); kb.swipeReady()
        kb.swipe("they")
        assertEquals("hello (they", kb.field.value)
    }

    @Test
    fun `پ۱۴ a swiped persian word right after the opening parenthesis of the persian keys has no space before it`() {
        persian("من"); kb.space(); open(); kb.settle(); kb.swipeReady()
        kb.swipe("سلام")
        assertEquals("من ${po}سلام", kb.field.value)
    }

    @Test
    fun `پ۱۴ a swiped latin word at the start of a persian line keeps its mark and gets no space`() {
        open(); letters("en"); kb.settle(); kb.swipeReady()
        kb.swipe("they")
        assertEquals("$rlm${po}they", kb.field.value)
    }

    // Re-review of a357e345, finding 1: the opening bracket may take the keyboard's U+200F after it (rule 1c in a web
    // page's multi-line box, rule 1d in a line that starts in English). The engine reads only the last character before a
    // swiped word; it must look past that mark to the bracket, or the word gets a space («( خوبی»).
    @Test
    fun `پ۱۴ a swiped word after an opening bracket with its mark in a web box has no space before it`() {
        kb.field.appReplace("")
        kb.open(EditorInfo().apply {
            packageName = "com.android.chrome"
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE
        })
        persian("سلام"); kb.space(); open()
        assertEquals("the bracket took its mark", "سلام $po$rlm", kb.field.value)
        kb.settle(); kb.swipeReady()
        kb.swipe("خوبی")
        assertEquals("سلام $po${rlm}خوبی", kb.field.value)
    }

    @Test
    fun `پ۱۴ a swiped word after an opening bracket with its mark in a line that starts in english has no space before it`() {
        kb.field.appReplace("@AGENTS.md ")
        kb.open(EditorInfo().apply {
            packageName = "com.t3tools.t3code"
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE or EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES
        })
        persian("سلام"); kb.space(); open()
        assertEquals("the bracket took its mark", "@AGENTS.md سلام $po$rlm", kb.field.value)
        kb.settle(); kb.swipeReady()
        kb.swipe("خوبی")
        assertEquals("@AGENTS.md سلام $po${rlm}خوبی", kb.field.value)
        // A closing bracket still gets the space before the next swiped word.
        close()
        assertEquals("@AGENTS.md سلام $po${rlm}خوبی$pc$rlm", kb.field.value)
        kb.settle(); kb.swipeReady()
        kb.swipe("سلام")
        assertEquals("@AGENTS.md سلام $po${rlm}خوبی$pc$rlm سلام", kb.field.value)
    }

    @Test
    fun `پ۱۴ no space before a swiped word after the other opening brackets and quotes`() {
        letters("en"); kb.settle(); kb.swipeReady()
        // The square and curly brackets, the guillemet, the curly quote, and the Arabic ornate opening parenthesis.
        for (opening in listOf("[", "{", "«", "“", "\uFD3F")) {
            kb.service.ownEdit(opening); kb.idle()
            kb.swipe("they")
            assertTrue("after «$opening»: «${kb.field.value}»", kb.field.value.endsWith("${opening}they"))
            kb.space()
        }
    }

    @Test
    fun `پ۱۴ a swiped word after a closing bracket, a word or a comma still gets its space`() {
        letters("en"); kb.settle(); kb.swipeReady()
        for (before in listOf(")", "]", "}", "»", "”", "hello", ",")) {
            kb.service.ownEdit(before); kb.idle()
            kb.swipe("they")
            assertTrue("after «$before»: «${kb.field.value}»", kb.field.value.endsWith("$before they"))
            kb.space()
        }
    }

    @Test
    fun `پ۱۴ a swiped word at the start of a new line has no space before it`() {
        kb.open(message())
        english("hello"); kb.press(KeyCodes.ENTER); kb.settle(); kb.swipeReady()
        kb.swipe("they")
        assertEquals("hello\nthey", kb.field.value)
    }

    @Test
    fun `پ۱۴ a suggestion picked right after an opening parenthesis has no space before it`() {
        english("hello"); kb.space(); open()
        kb.type("th"); kb.pick("they")
        assertEquals("the word typed after the parenthesis", "hello (they ", kb.field.value)
        open(); kb.settle(); kb.swipeReady()
        kb.swipe("they"); kb.pick("the")
        assertEquals("another word chosen for the swiped one", "hello (they (the ", kb.field.value)
    }

    @Test
    fun `پ۱۴ an english sentence with a persian word in parentheses`() {
        english("hello"); kb.space(); open(); persian("سلام"); letters("en"); close(); kb.space(); kb.type("they")
        val text = kb.field.value
        assertEquals("hello (سلام) they", text)
        assertEquals(text, BidiReading.fromLeft(text, FIRST_LETTER))
        assertEquals(text, BidiReading.fromLeft(text, LEFT_TO_RIGHT))
    }

    // ---- no mark where none is needed ----

    @Test
    fun `پ۱۴ a mark is written only in the line that does not read right without one`() {
        kb.open(message())
        open(); kb.type("سلام"); close(); kb.space(); kb.type("خوبی"); kb.press(KeyCodes.ENTER) // a line that opens with a Persian word
        kb.type("سلام"); kb.space(); open(); english("hello"); letters("fa"); close(); kb.press(KeyCodes.ENTER) // Latin after Persian
        letters("en"); open(); kb.type("hello"); close(); kb.space(); kb.type("they") // an English line from the English keys
        val text = kb.field.value
        assertEquals("${po}سلام$pc خوبی\nسلام ${po}hello$pc\n(hello) they", text)
        val marks = text.split('\n').map { line -> line.count { it == rlm || it == '‎' } }
        assertEquals("no line needs a directional mark", listOf(0, 0, 0), marks)
    }

    @Test
    fun `پ۱۴ no mark and no swapped parenthesis in password, address and e-mail fields`() {
        val fields = mapOf(
            "password" to (EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD),
            "shown password" to (EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD),
            "address" to (EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI),
            "e-mail" to (EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS),
        )
        for ((name, type) in fields) {
            kb.open(field(type))
            letters("fa")
            symbol('(')
            english("hello")
            letters("fa")
            symbol(')')
            assertTrue("$name: «${kb.field.value}»", kb.field.value.endsWith("(hello)"))
            assertFalse("$name: no mark", kb.field.value.any { it == rlm })
        }
    }

    // Owner, 2 Dec, reproduced on the emulator in Chrome's address bar (an address field that is mostly a search box):
    // «سلام (خوبی)» came out «سلام) خوبی(». Since 9 Dec (case 14 by the line) a right-to-left line there gets the shape
    // on the key too, as in ordinary text; an address with no Persian letter before it stays plain. No mark is written.
    @Test
    fun `پ۱۴ in an address bar persian text in parentheses reads as written`() {
        kb.open(field(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI))
        persian("سلام")
        kb.space()
        symbol('(')
        persian("خوبی")
        symbol(')')
        val text = kb.field.value
        assertEquals("سلام ${po}خوبی$pc", text)
        assertEquals(text, BidiReading.fromRight(text, BidiReading.Field.FIRST_LETTER))
        assertEquals("the labels are stored unchanged in an address field", "(یبوخ) مالس", BidiReading.visualOrder(text, BidiReading.Field.FIRST_LETTER))
        assertFalse(text.any { it == rlm })
    }

    @Test
    fun `پ۱۴ the number pad writes plain parentheses and no mark`() {
        kb.open(field(EditorInfo.TYPE_CLASS_PHONE))
        // «(» and «)» are keys of the signs page (side key); «123» comes back to the digits
        kb.press(KeyCodes.KEYBOARD_CYCLE_INSIDE_MODE)
        kb.press('('.code)
        kb.press(KeyCodes.KEYBOARD_CYCLE_INSIDE_MODE)
        kb.type("021")
        kb.press(KeyCodes.KEYBOARD_CYCLE_INSIDE_MODE)
        kb.press(')'.code)
        assertEquals("(021)", kb.field.value)
    }

    // ---- pairs and backspace ----

    @Test
    fun `پ۱۴ backspace takes the two parentheses of a pair one press each`() {
        persian("سلام"); kb.space(); open(); kb.type("۱"); close()
        assertEquals("سلام ${po}۱$pc", kb.field.value)
        kb.backspace()
        assertEquals("سلام ${po}۱", kb.field.value)
        kb.backspace()
        assertEquals("سلام $po", kb.field.value)
        kb.backspace()
        assertEquals("سلام ", kb.field.value)
    }

    @Test
    fun `پ۱۴ one backspace takes the opening parenthesis with its mark`() {
        kb.open(message())
        persian("سلام"); kb.press(KeyCodes.ENTER)
        open(); english("h")
        assertEquals("سلام\n$rlm${po}h", kb.field.value)
        kb.backspace()
        assertEquals("سلام\n$rlm${po}", kb.field.value)
        kb.backspace()
        assertEquals("the mark goes with its parenthesis", "سلام\n", kb.field.value)
        kb.backspace()
        assertEquals("the next press is an ordinary backspace", "سلام", kb.field.value)
    }

    /** The keyboard cannot know who wrote a mark it finds when a field opens: it is the person's or the app's (review 1, finding 1). */
    @Test
    fun `پ۱۴ a marked parenthesis found in a field that opens loses only its parenthesis on backspace`() {
        kb.field.appReplace("سلام $rlm(")
        kb.open(kb.textField().apply { initialSelStart = 6; initialSelEnd = 6; setInitialSurroundingText("سلام $rlm(") })
        kb.backspace()
        assertEquals("the mark is not the keyboard's: an ordinary backspace", "سلام $rlm", kb.field.value)
    }

    @Test
    fun `پ۱۴ backspace over a selection that follows a marked parenthesis deletes the selection only`() {
        open(); english("hello")
        kb.space()
        assertEquals("$rlm${po}hello ", kb.field.value)
        kb.field.setSelection(2, kb.field.value.length)
        kb.idle()
        kb.backspace()
        assertEquals("$rlm${po}", kb.field.value)
    }

    // ---- only the keyboard's own marks, only for typed text (review 1) ----

    @Test
    fun `پ۱۴ a marked parenthesis from a paste loses only its parenthesis, the keyboard's own goes in one press`() {
        kb.open(message())
        open(); english("h")
        assertEquals("$rlm${po}h", kb.field.value)
        kb.field.pasteText = "\n$rlm("
        kb.service.appPaste()
        kb.idle()
        assertEquals("$rlm${po}h\n$rlm(", kb.field.value)
        kb.backspace()
        assertEquals("the pasted mark is not the keyboard's", "$rlm${po}h\n$rlm", kb.field.value)
        repeat(3) { kb.backspace() }
        assertEquals("$rlm${po}", kb.field.value)
        kb.backspace()
        assertEquals("the keyboard's own mark goes with its parenthesis", "", kb.field.value)
    }

    @Test
    fun `پ۱۴ a marked parenthesis the app put in the field loses only its parenthesis`() {
        open(); english("h"); kb.backspace()
        assertEquals("$rlm${po}", kb.field.value)
        kb.field.appReplace("سلام\n$rlm(")
        kb.idle()
        kb.backspace()
        assertEquals("سلام\n$rlm", kb.field.value)
    }

    /** Stated limit: after the field opens again the keyboard no longer knows the mark as its own. */
    @Test
    fun `پ۱۴ after the field opens again the keyboard's mark takes a second backspace`() = reopened()

    /**
     * Android 8 to 11 have no surrounding-text read; the keyboard then reads the extracted text. The harness cannot
     * start the keyboard on Robolectric's Android 10 (no window), so the field here refuses the newer read instead.
     */
    @Test
    fun `پ۱۴ the same where the field has no surrounding-text read, as before android 12`() {
        kb.field.noSurroundingText = true
        val extracted = kb.field.extractedReads
        reopened()
        assertTrue("the place of the mark came from the extracted text", kb.field.extractedReads > extracted)
    }

    private fun reopened() {
        open(); english("h"); kb.backspace()
        assertEquals("$rlm${po}", kb.field.value)
        kb.backspace()
        assertEquals("in the same session: one press", "", kb.field.value)
        letters("fa"); open(); english("h"); kb.backspace()
        assertEquals("$rlm${po}", kb.field.value)
        kb.reopen()
        kb.backspace()
        assertEquals("$rlm", kb.field.value)
        kb.backspace()
        assertEquals("", kb.field.value)
    }

    @Test
    fun `پ۱۴ no mark in a field that asks for no suggestions`() {
        kb.open(field(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI or EditorInfo.TYPE_TEXT_FLAG_NO_SUGGESTIONS))
        letters("fa"); symbol('('); english("hello")
        assertEquals("(hello", kb.field.value)
    }

    /** Review of 0f179489, item 1: a search or user-name box (ordinary text, no suggestions) gets the plain bracket. */
    @Test
    fun `پ۱۴ no mark after the closing bracket in a text field that asks for no suggestions`() {
        kb.open(field(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_NO_SUGGESTIONS))
        persian("سلام"); kb.space(); open(); english("hello"); letters("fa"); close()
        assertEquals("سلام ${po}hello$pc", kb.field.value)
    }

    // ---- the closing bracket and its mark go together (review of 0f179489, item 3) ----

    private fun closedWithoutMark() {
        persian("سلام"); kb.space(); open(); english("hello"); letters("fa"); close()
        assertEquals("سلام ${po}hello$pc", kb.field.value)
    }

    @Test
    fun `پ۱۴ after the keyboard is hidden and shown again one Backspace takes the closing bracket`() {
        closedWithoutMark()
        kb.reopen()
        kb.backspace()
        assertEquals("سلام ${po}hello", kb.field.value)
    }

    @Test
    fun `پ۱۴ after text was put in earlier in the line one Backspace takes the closing bracket`() {
        closedWithoutMark()
        kb.field.appReplace("ای " + kb.field.value)
        kb.idle()
        kb.backspace()
        assertEquals("ای سلام ${po}hello", kb.field.value)
    }

    @Test
    fun `پ۱۴ no mark for another parenthesis the cursor was moved to`() {
        kb.open(message())
        kb.field.appReplace("(\n")
        kb.idle()
        letters("fa"); open()
        assertEquals("(\n$po", kb.field.value)
        kb.field.setSelection(1, 1) // the person taps after the parenthesis of the first line
        kb.idle()
        english("h")
        assertEquals("(h\n$po", kb.field.value)
    }

    @Test
    fun `پ۱۴ pasted latin text after the opening parenthesis gets no mark, and no stray one follows`() {
        open()
        kb.field.pasteText = "test"
        kb.service.appPaste()
        kb.idle()
        english("s")
        assertEquals("${po}tests", kb.field.value)
    }

    @Test
    fun `پ۱۴ dictated text after the opening parenthesis gets no mark, and no stray one follows`() {
        open()
        kb.service.voicePanel.insertDictation("hello")
        kb.idle()
        english("s")
        assertFalse("«${kb.field.value}»", kb.field.value.any { it == rlm })
        assertTrue("«${kb.field.value}»", kb.field.value.startsWith("$po") && kb.field.value.contains("hello"))
    }

    /** The engine puts a pair around selected text; the keyboard adds no mark to that pair (stated limit). */
    @Test
    fun `پ۱۴ an opening parenthesis typed over a selection wraps it, with no mark`() {
        persian("سلام")
        kb.field.setSelection(0, kb.field.value.length)
        kb.idle()
        open()
        assertEquals("(سلام)", kb.field.value)
        english("h")
        assertFalse("«${kb.field.value}»", kb.field.value.any { it == rlm })
    }

    // ---- fast typing: the app's cursor reports come late (review 1, finding 3) ----

    /** Types [text]; the reports of each key's edits arrive [lag] keys later, in order (as MirzaFastTypingOrderTest). */
    private fun typeLate(text: String, lag: Int) {
        val due = ArrayList<Pair<Int, Int>>()
        text.forEachIndexed { i, c ->
            val heldBefore = kb.field.heldReports
            kb.press(if (c == '⌫') KeyCodes.DELETE else c.code, waitForApp = false)
            due += (i + lag) to (kb.field.heldReports - heldBefore)
            var send = 0
            while (due.isNotEmpty() && due.first().first <= i) send += due.removeAt(0).second
            kb.field.releaseOldest(send)
            kb.idle(100)
        }
        kb.field.releaseReports()
        kb.idle(2000)
    }

    @Test
    fun `پ۱۴ with late cursor reports the latin word after the mark is still composed and suggested`() {
        runCatching { kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) } // the first open is voice
        kb.putOnScreen()
        for (lag in 0..3) {
            kb.field.appReplace("")
            kb.reopen()
            letters("fa")
            kb.field.holdReports = true // the report of the parenthesis itself is late too
            open(); letters("en")
            typeLate("hello", lag)
            assertEquals("lag $lag", "$rlm${po}hello", kb.field.value)
            assertEquals("lag $lag: the word is still being composed", "hello", kb.field.composingText)
            assertEquals("lag $lag", "hello", kb.service.typedNow())
            assertTrue("lag $lag: suggested ${kb.service.strip()}", kb.service.strip().contains("hello"))
            kb.space()
            kb.type("the")
            assertEquals("lag $lag", "$rlm${po}hello the", kb.field.value)
        }
    }

    @Test
    fun `پ۱۴ with late cursor reports backspace still takes the own mark in one press`() {
        kb.field.holdReports = true
        open(); letters("en")
        typeLate("he⌫⌫⌫", 2)
        assertEquals("", kb.field.value)
    }
}
