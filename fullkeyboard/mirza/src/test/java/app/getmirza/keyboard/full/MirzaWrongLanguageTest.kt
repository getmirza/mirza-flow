package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Spec پ۱۳ «زبان را اشتباه گرفتم» on the real keyboard: a word typed with the other language's letters offers the word
 * meant in the bar, by key position, and Space never writes it. The real service on a fake field, the shipped table.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaWrongLanguageTest {
    private val kb = KeyboardHarness()
    private val table = MirzaWrongLanguage.parse(File("src/main/assets/${MirzaWrongLanguage.ASSET}").readText())

    private fun locale() = kb.service.keys().defaultDictionaryLocale.orEmpty()
    private fun switchTo(lang: String) {
        repeat(3) { if (!locale().startsWith(lang)) kb.press(KeyCodes.MODE_ALPHABET) }
        assertTrue("$lang keys: ${locale()}", locale().startsWith(lang))
    }
    private fun field(type: Int, pkg: String = "org.telegram.messenger") = EditorInfo().apply { packageName = pkg; inputType = type }

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        MirzaWrongLanguage.setTableForTests(table)
        kb.start()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
    }

    @After
    fun tearDown() = kb.stop()

    /** The table's rows are the real keys: the same place on the English and the Persian letters, row by row. */
    @Test
    fun `پ۱۳ the key rows of the table are the real english and persian letters`() {
        fun rows(): List<String> = kb.service.keys().keys
            .filter { it.primaryCode > 0 && Character.isLetter(it.primaryCode) }
            .groupBy { it.y }.toSortedMap().values.map { row -> row.sortedBy { it.x }.joinToString("") { it.primaryCode.toChar().toString() } }
        switchTo("en")
        assertEquals(MirzaWrongLanguage.ENGLISH_ROWS, rows())
        switchTo("fa")
        assertEquals(MirzaWrongLanguage.PERSIAN_ROWS, rows())
        val toFa = MirzaWrongLanguage.ENGLISH_ROWS.zip(MirzaWrongLanguage.PERSIAN_ROWS).flatMap { (e, f) -> e.zip(f) }.toMap()
        val toEn = toFa.entries.associate { (e, f) -> f to e }
        assertTrue("the table has both directions: ${table.size}", table.size > 5_000)
        for ((keys, word) in table) {
            val mapped = keys.map { toFa[it] ?: toEn[it] }.joinToString("")
            assertEquals("$keys is $word by key place", word, mapped)
        }
    }

    @Test
    fun `پ۱۳ «sghl» on the english keys offers «سلام» in the bar, space keeps what was typed, and a tap writes it`() {
        switchTo("en")
        kb.type("sghl")
        assertTrue("offered: ${kb.service.strip()}", "سلام" in kb.service.strip())
        kb.space()
        assertFalse("space never writes the other language: ${kb.field.value}", kb.field.value.contains("سلام"))
        kb.field.appReplace("")
        kb.idle()
        kb.type("Sghl") // a capital at the start of a sentence
        assertTrue("offered: ${kb.service.strip()}", "سلام" in kb.service.strip())
        kb.service.pickSuggestionManually(kb.service.strip().indexOf("سلام"), "سلام")
        kb.idle()
        assertEquals("سلام ", kb.field.value)
    }

    @Test
    fun `the server can switch the other language's word off`() {
        app.getmirza.qalam.RemoteFlags.values = mapOf("wrong_language" to false)
        try {
            switchTo("en")
            kb.type("sghl")
            assertFalse("offered: ${kb.service.strip()}", "سلام" in kb.service.strip())
        } finally { app.getmirza.qalam.RemoteFlags.values = emptyMap() }
    }

    @Test
    fun `پ۱۳ «اقممج» on the persian keys offers «hello» and a tap writes it`() {
        switchTo("fa")
        kb.type("اقممج")
        assertTrue("offered: ${kb.service.strip()}", "hello" in kb.service.strip())
        kb.service.pickSuggestionManually(kb.service.strip().indexOf("hello"), "hello")
        kb.idle()
        assertEquals("hello ", kb.field.value)
    }

    @Test
    fun `پ۱۳ ordinary words of the language in use are never answered in the other language`() {
        switchTo("en")
        for (word in listOf("the", "and", "hello", "keyboard", "with")) {
            kb.field.appReplace("")
            kb.idle()
            kb.type(word)
            val other = kb.service.strip().filter { it.any { c -> c in '\u0600'..'\u06FF' } }
            assertTrue("$word: no persian offer, got $other", other.isEmpty())
            kb.space()
        }
        switchTo("fa")
        for (word in listOf("سلام", "کتاب", "خیلی")) {
            kb.field.appReplace("")
            kb.idle()
            kb.type(word)
            val other = kb.service.strip().filter { it.any { c -> c in 'a'..'z' } }
            assertTrue("$word: no english offer, got $other", other.isEmpty())
            kb.space()
        }
    }

    /** Review of #97: «یشه» is in the real-word table and its keys spell «day»; a real Persian word is meant as typed. */
    @Test
    fun `پ۱۳ a persian word of the real-word table gets no english offer`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals("the table would answer it", "day", table["یشه"])
        switchTo("fa")
        MirzaTypoFix.install(context)
        kb.waitFor("dictionaries") { MirzaTypoFix.fixer != null && MirzaTypoFix.realWords != null }
        assertTrue("a real word the main list lacks", MirzaTypoFix.fixer!!.listed("یشه") && !MirzaTypoFix.fixer!!.known("یشه"))
        kb.type("یشه")
        assertFalse("no english offer: ${kb.service.strip()}", "day" in kb.service.strip())
    }

    @Test
    fun `پ۱۳ nothing is offered in private mode`() {
        switchTo("en")
        kb.service.privateMode(true)
        kb.type("sghl")
        assertFalse("private: ${kb.service.strip()}", "سلام" in kb.service.strip())
    }

    @Test
    fun `پ۱۳ nothing is offered in a password, url or e-mail field`() {
        for (type in listOf(
            EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD,
            EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI,
            EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
        )) {
            kb.open(field(type))
            kb.field.appReplace("")
            kb.idle()
            switchTo("en")
            kb.type("sghl")
            assertFalse("type $type: ${kb.service.strip()}", "سلام" in kb.service.strip())
        }
    }
}
