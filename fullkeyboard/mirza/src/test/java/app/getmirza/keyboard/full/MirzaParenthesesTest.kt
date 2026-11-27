package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import app.getmirza.keyboard.full.BidiReading.Field.FIRST_LETTER
import app.getmirza.keyboard.full.BidiReading.Field.LEFT_TO_RIGHT
import app.getmirza.keyboard.full.BidiReading.Field.RIGHT_TO_LEFT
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
 * parenthesis key is chosen by the shape drawn on it), then checks the characters in the field and what a reader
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
     * A Persian writer opens a parenthesis: in Persian text the opening one stands at the right and is drawn «)», so
     * that is the key the eye picks on the Persian keys. On the English keys the opening one is «(».
     */
    private fun open() = symbol(if (language() == "fa") ')' else '(')
    private fun close() = symbol(if (language() == "fa") '(' else ')')

    private fun persian(text: String) { letters("fa"); kb.type(text) }
    private fun english(text: String) { letters("en"); kb.type(text) }

    private fun field(type: Int) = EditorInfo().apply { packageName = "com.example.notes"; inputType = type }

    /** A message field of many lines, where Enter writes a new line (a chat app). */
    private fun message() = field(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE).apply { imeOptions = EditorInfo.IME_FLAG_NO_ENTER_ACTION }

    // ---- the shape on the key ----

    /** The engine writes the other parenthesis on right-to-left letters, so the shape on the key is the shape in the text. */
    @Test
    fun `پ۱۴ on the persian symbols page each parenthesis key writes the shape it shows in persian text`() {
        kb.press(KeyCodes.MODE_SYMBOLS)
        val shown = keys().filter { it.primaryCode == '('.code || it.primaryCode == ')'.code }.sortedBy { it.x }.map { it.label.toString() }
        assertEquals("the two keys as on every keyboard, left to right", listOf("(", ")"), shown)
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        for (shape in "()") {
            kb.type("سلام")
            symbol(shape)
            val text = kb.field.value
            for (f in listOf(FIRST_LETTER, RIGHT_TO_LEFT)) {
                assertEquals("the key that shows $shape, in a $f field: «$text»", shape, BidiReading.shape(text, text.length - 1, f))
            }
            kb.space()
        }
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

    @Test
    fun `پ۱۴ the long press of the persian number row writes the shape it shows`() {
        kb.type("سلام")
        kb.longPress('۹'.code, '(')
        kb.longPress('۰'.code, ')')
        val text = kb.field.value
        assertEquals("«$text»", 6, text.length)
        assertEquals("the shape picked first", '(', BidiReading.shape(text, 4, FIRST_LETTER))
        assertEquals("the shape picked second", ')', BidiReading.shape(text, 5, FIRST_LETTER))
    }

    @Test
    fun `پ۱۴ a parenthesis tapped in the symbols bar writes the shape it shows`() {
        kb.type("سلام")
        kb.press(KeyCodes.MODE_SYMBOLS)
        repeat(8) { kb.press(keys().first { it.label?.toString() == "(" }.primaryCode) } // now one of the most used
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.press(KeyCodes.MODE_SYMBOLS)
        val at = kb.field.value.length
        kb.tap(kb.topBar.view, "(")
        assertEquals('(', BidiReading.shape(kb.field.value, at, FIRST_LETTER))
    }

    // ---- sentences ----

    @Test
    fun `پ۱۴ a latin word in parentheses inside a persian sentence`() {
        persian("سلام"); kb.space(); open(); english("hello"); letters("fa"); close(); kb.space(); persian("خوبی")
        val text = kb.field.value
        assertEquals("سلام (hello) خوبی", text)
        assertEquals(text, BidiReading.fromRight(text, FIRST_LETTER))
        assertEquals(text, BidiReading.fromRight(text, RIGHT_TO_LEFT))
    }

    @Test
    fun `پ۱۴ the closing parenthesis after a latin word may also come from the english symbols page`() {
        persian("سلام"); kb.space(); open(); english("hello"); close(); kb.space(); persian("خوبی")
        assertEquals("سلام (hello) خوبی", kb.field.value)
    }

    @Test
    fun `پ۱۴ digits and a persian word in parentheses at the end of the line`() {
        persian("سال"); kb.space(); open(); kb.type("۲۰۰"); kb.space(); kb.type("من"); close()
        val text = kb.field.value
        assertEquals("سال (۲۰۰ من)", text)
        for (f in BidiReading.Field.values()) assertEquals("$f", text, BidiReading.fromRight(text, f))
    }

    @Test
    fun `پ۱۴ a persian line that ends with a parenthesis, also in a field fixed left to right`() {
        persian("سلام"); kb.space(); open(); kb.type("خوبی"); close()
        val text = kb.field.value
        assertEquals("سلام (خوبی)", text)
        for (f in BidiReading.Field.values()) assertEquals("$f", text, BidiReading.fromRight(text, f))
    }

    @Test
    fun `پ۱۴ a lone closing parenthesis after a persian word`() {
        persian("من"); close()
        val text = kb.field.value
        assertEquals("من)", text)
        assertEquals(text, BidiReading.fromRight(text, FIRST_LETTER))
        assertEquals("it curves toward the word", '(', BidiReading.shape(text, 2, FIRST_LETTER))
    }

    @Test
    fun `پ۱۴ a persian line that starts with a latin word in parentheses keeps the word at the right`() {
        open(); english("hello"); letters("fa"); close(); kb.space(); persian("سلام")
        val text = kb.field.value
        assertEquals("one mark, before the parenthesis", "$rlm(hello) سلام", text)
        assertEquals("(hello) سلام", BidiReading.fromRight(text, FIRST_LETTER))
        assertEquals("(hello) سلام", BidiReading.fromRight(text, RIGHT_TO_LEFT))
    }

    @Test
    fun `پ۱۴ the same on a second line of a message`() {
        kb.open(message())
        persian("سلام"); kb.press(KeyCodes.ENTER)
        open(); english("hello"); letters("fa"); close(); kb.space(); persian("خوبی")
        assertEquals("سلام\n$rlm(hello) خوبی", kb.field.value)
    }

    @Test
    fun `پ۱۴ a swiped latin word after the opening parenthesis gets the mark too`() {
        open(); letters("en"); kb.swipeReady()
        // The harness's swipe is refused on the English keys (its path is counted as too short), after the service was
        // told that the swipe ended: the mark is written there, before the word.
        runCatching { kb.swipe("they") }
        assertTrue("«${kb.field.value}»", kb.field.value.startsWith("$rlm("))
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
    fun `پ۱۴ no mark is written where the text reads right without one`() {
        kb.open(message())
        open(); kb.type("سلام"); close(); kb.space(); kb.type("خوبی"); kb.press(KeyCodes.ENTER) // a line that opens with a Persian word
        kb.type("سلام"); kb.space(); open(); english("hello"); letters("fa"); close(); kb.press(KeyCodes.ENTER) // Latin after Persian
        letters("en"); open(); kb.type("hello"); close(); kb.space(); kb.type("they") // an English line from the English keys
        val text = kb.field.value
        assertEquals("(سلام) خوبی\nسلام (hello)\n(hello) they", text)
        assertFalse("what is copied out carries no mark", text.any { it == rlm || it == '‎' })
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

    @Test
    fun `پ۱۴ the number pad writes plain parentheses and no mark`() {
        kb.open(field(EditorInfo.TYPE_CLASS_PHONE))
        kb.longPress('-'.code, '(')
        kb.type("021")
        kb.longPress('-'.code, ')')
        assertEquals("(021)", kb.field.value)
    }

    // ---- pairs and backspace ----

    @Test
    fun `پ۱۴ backspace takes the two parentheses of a pair one press each`() {
        persian("سلام"); kb.space(); open(); close()
        assertEquals("سلام ()", kb.field.value)
        kb.backspace()
        assertEquals("سلام (", kb.field.value)
        kb.backspace()
        assertEquals("سلام ", kb.field.value)
    }

    @Test
    fun `پ۱۴ one backspace takes the opening parenthesis with its mark`() {
        kb.open(message())
        persian("سلام"); kb.press(KeyCodes.ENTER)
        open(); english("h")
        assertEquals("سلام\n$rlm(h", kb.field.value)
        kb.backspace()
        assertEquals("سلام\n$rlm(", kb.field.value)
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
        assertEquals("$rlm(hello ", kb.field.value)
        kb.field.setSelection(2, kb.field.value.length)
        kb.idle()
        kb.backspace()
        assertEquals("$rlm(", kb.field.value)
    }
}
