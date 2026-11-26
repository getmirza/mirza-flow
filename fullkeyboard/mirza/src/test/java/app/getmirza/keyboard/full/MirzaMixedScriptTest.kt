package app.getmirza.keyboard.full

import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Spec پ۷ (work package A5): Persian and English in one text. The real keyboard on a fake field, driven by key
 * presses; each test presses space and reads what the field holds. The engine's own English auto-correct fixes
 * «teh» → «the» (test word list), and the corrections table below stands for the Persian and brand fixes.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, shadows = [ShadowTestWordList::class])
class MirzaMixedScriptTest {
    private val kb = KeyboardHarness()

    /** Typed word -> the word space writes when auto-correct may act. Two of them cross scripts on purpose. */
    private val corrections = mapOf(
        "سلم" to "سلام", "Snapp" to "Snap", "PDF" to "PDA", "slm" to "سلام", "مسل" to "hello", "teh" to "the",
    )

    @Before fun setUp() = kb.start(corrections)
    @After fun tearDown() = kb.stop()

    private fun locale() = kb.service.keys().defaultDictionaryLocale.orEmpty()

    /** The language key goes Persian → English → Arabic → Persian. */
    private fun english() { kb.press(KeyCodes.MODE_ALPHABET); assertTrue(locale(), locale().startsWith("en")) }
    private fun persianFromEnglish() { kb.press(KeyCodes.MODE_ALPHABET); kb.press(KeyCodes.MODE_ALPHABET); assertTrue(locale(), locale().startsWith("fa")) }

    private fun words(vararg w: String) = w.forEach { kb.type(it); kb.space() }

    @Test
    fun `پ۷ a latin word inside persian text is written as typed`() {
        words("سلام")
        english()
        words("teh")
        assertEquals("سلام teh ", kb.field.value)
    }

    @Test
    fun `پ۷ «فایل PDF رو» keeps the latin word and the persian word after it is still fixed`() {
        words("فایل")
        english(); words("PDF"); persianFromEnglish()
        words("سلم")
        assertEquals("فایل PDF سلام ", kb.field.value)
    }

    @Test
    fun `پ۷ «اپ Snapp رو» keeps the brand name`() {
        words("اپ")
        english(); words("Snapp"); persianFromEnglish()
        words("سلم")
        assertEquals("اپ Snapp سلام ", kb.field.value)
    }

    @Test
    fun `پ۷ the suggestion of a latin word in persian text stays in the bar`() {
        words("سلام")
        english()
        kb.type("Snapp")
        assertTrue("strip ${kb.service.strip()}", "Snap" in kb.service.strip())
        kb.space()
        assertEquals("سلام Snapp ", kb.field.value)
    }

    @Test
    fun `پ۷ in english text the english word is still corrected`() {
        english()
        words("hello", "teh")
        assertEquals("hello the ", kb.field.value)
    }

    @Test
    fun `پ۷ after a persian sentence ends, a new english sentence is corrected`() {
        kb.type("سلام"); kb.press('.'.code); kb.space()
        english()
        words("teh")
        assertEquals("سلام. the ", kb.field.value)
    }

    @Test
    fun `پ۷ a persian word inside an english sentence is written as typed`() {
        english()
        words("hello", "hello")
        persianFromEnglish()
        words("سلم")
        assertEquals("hello hello سلم ", kb.field.value)
    }

    @Test
    fun `پ۷ a word in a web address is never corrected`() {
        english()
        kb.type("www"); kb.press('.'.code); words("teh")
        assertEquals("www.teh ", kb.field.value)
    }

    @Test
    fun `پ۷ a word in an e-mail address is never corrected`() {
        english()
        kb.type("ali"); kb.press('@'.code); words("teh")
        assertEquals("ali@teh ", kb.field.value)
    }

    @Test
    fun `پ۷ a latin word written with a capital inside is never corrected`() {
        english()
        words("hello", "PDF", "tEh")
        assertEquals("hello PDF tEh ", kb.field.value)
    }

    @Test
    fun `پ۷ space never writes a persian word for a latin one`() {
        english()
        words("hello", "slm")
        assertEquals("hello slm ", kb.field.value)
    }

    @Test
    fun `پ۷ space never writes a latin word for a persian one`() {
        words("مسل")
        assertEquals("مسل ", kb.field.value)
    }

    /** Review of #89, 1: a word left as typed by this rule is not learned, so English correction keeps working. */
    @Test
    fun `پ۷ a latin word kept in persian text five times is not learned and english text still corrects it`() {
        words("فایل")
        english()
        kb.service.learnAsks.clear()
        repeat(5) { words("teh") }
        assertTrue("the engine asked: ${kb.service.learnAsks}", kb.service.learnAsks.size >= 5 && kb.service.learnAsks.none { it })
        assertFalse("learned", kb.service.knows("teh"))
        kb.press('.'.code); kb.space()
        words("hello", "teh")
        assertTrue(kb.field.value, kb.field.value.endsWith("hello the "))
    }

    /** The engine counts the refused word as replaced, so it never offers it for learning; this keeps it so. */
    @Test
    fun `پ۷ a word refused by the other-script rule is not learned`() {
        english()
        repeat(5) { words("hello", "slm") }
        assertFalse("learned", kb.service.knows("slm"))
        assertTrue(kb.field.value, kb.field.value.endsWith("hello slm "))
    }

    /** Review of #89, 2: digits of both shapes, a half-space, an emoji and an address in the persian text before the word. */
    @Test
    fun `پ۷ persian text with digits, a half-space, an emoji and an address keeps the latin word`() {
        kb.type("می"); kb.press(0x200C); kb.type("روم"); kb.space()
        kb.type("۱۲"); kb.space()
        english()
        kb.type("34"); kb.space()
        @Suppress("UNCHECKED_CAST")
        val onEmoji = MirzaEmojiPanel::class.java.getDeclaredField("onEmoji").apply { isAccessible = true }.get(kb.emojiPanel) as (String) -> Unit
        onEmoji("😀"); kb.idle()
        kb.space()
        kb.type("www"); kb.press('.'.code); kb.type("x"); kb.press('.'.code); kb.type("ir"); kb.space()
        words("teh")
        assertTrue(kb.field.value, kb.field.value.endsWith(" teh "))
        assertTrue(kb.field.value, kb.field.value.startsWith("می\u200Cروم ۱۲ 34 😀"))
    }

    @Test
    fun `پ۷ backspace right after a refused other-script word deletes one letter and nothing else`() {
        english()
        words("hello", "slm")
        assertEquals("hello slm ", kb.field.value)
        kb.backspace()
        assertEquals("hello slm", kb.field.value)
    }

    @Test
    fun `پ۷ in private mode the latin word in persian text is kept and nothing is learned`() {
        kb.service.privateMode(true)
        words("فایل")
        english()
        repeat(5) { words("teh") }
        assertEquals("فایل teh teh teh teh teh ", kb.field.value)
        assertFalse("learned", kb.service.knows("teh"))
    }

    @Test
    fun `پ۷ after the cursor jumps to the start of the field an english word is corrected`() {
        words("سلام")
        kb.field.setSelection(0, 0); kb.idle(500)
        english()
        kb.type("teh"); kb.space()
        assertTrue(kb.field.value, kb.field.value.startsWith("the "))
        assertTrue(kb.field.value, kb.field.value.endsWith("سلام "))
    }

    /** Typing speed (plan rule 8): the text before a word is read once per word, never once per key. */
    @Test
    fun `پ۷ the text before a word is read once per word, not per key`() {
        fun reads() = kb.field.beforeReads.filterKeys { it in MirzaMixedScript.LOOK_BEHIND + 1..MirzaMixedScript.LOOK_BEHIND + 20 }.values.sum()
        words("سلام")
        val afterOne = reads()
        english()
        words("hello", "teh")
        assertEquals("one read for each word of 4-5 letters: ${kb.field.beforeReads}", afterOne + 2, reads())
        assertEquals("سلام hello teh ", kb.field.value)
    }

    @Test
    fun `پ۷ script and sentence rules on real examples`() {
        val s = MirzaMixedScript
        assertEquals(MirzaMixedScript.Script.LATIN, s.scriptOf("Snapp"))
        assertEquals(MirzaMixedScript.Script.PERSIAN, s.scriptOf("می‌روم"))
        assertEquals(MirzaMixedScript.Script.NONE, s.scriptOf("PDFها"))
        assertFalse(s.mayCorrect("PDF", "فایل "))
        assertFalse(s.mayCorrect("Snapp", "اپ "))
        assertFalse(s.mayCorrect("snapp", "سایت www."))
        assertFalse(s.mayCorrect("gmail", "ali@"))
        assertFalse(s.mayCorrect("iPhone", null))
        assertFalse(s.mayCorrect("mp3", "the "))
        assertTrue(s.mayCorrect("teh", "I saw "))
        assertTrue(s.mayCorrect("teh", "سلام. "))
        assertTrue(s.mayCorrect("teh", "سلام\n"))
        assertFalse(s.mayCorrect("teh", "سلام.teh "))
        assertTrue(s.mayCorrect("بفرسن", "فایل PDF رو "))
        assertTrue(s.mayCorrect("رو", "PDF "))
        assertFalse(s.mayCorrect("سلم", "I said hello "))
        assertTrue(s.sameScript("teh", "the"))
        assertFalse(s.sameScript("slm", "سلام"))
        assertTrue(s.sameScript("سلم", "سلام"))
    }
}
