package app.getmirza.keyboard.full

import android.content.Context
import android.text.style.SuggestionSpan
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.ime.AnySoftKeyboardSuggestions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Spec م۷: a Persian word that no word list knows (the shipped lexicon, the real-word table, the person's dictionary)
 * is underlined when it ends, as Android's spell checkers mark a word; a tap on it in the app shows the suggestions
 * the bar had. Never for a known, real, inflected or corrected word, never in private mode or a sensitive field.
 * The real service with the shipped tables on a fake field, and a real text view for the mark itself.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaSpellCheckTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        kb.start()
        MirzaTypoFix.install(context)
        MirzaHalfSpace.install(context)
        kb.waitFor("dictionaries") {
            MirzaTypoFix.fixer != null && MirzaTypoFix.realWords != null && AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter != null
        }
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) // the first open is voice
        kb.reopen()
    }

    @After
    fun tearDown() {
        MirzaSpellCheck.systemMarksEnabled = false
        kb.stop()
    }

    @Test
    fun `system red underline and Android popup are off by default and top bar prompts are Persian`() {
        assertTrue("systemMarksEnabled must default to false", !MirzaSpellCheck.systemMarksEnabled)
        write("کتابر", "زژزژ")
        assertEquals("کتابر زژزژ ", kb.field.value)
        assertEquals("no system SuggestionSpan attached by default", emptyList<String>(), marked().map { it.first })
        assertEquals("افزودن به واژه‌نامه", context.getString(com.menny.android.anysoftkeyboard.R.string.hint_add_to_dictionary))
        assertEquals("\u200F«\u2068سلام\u2069» ذخیره شد", context.getString(com.menny.android.anysoftkeyboard.R.string.added_word, "سلام"))
        assertEquals("حذف؟", context.getString(com.menny.android.anysoftkeyboard.R.string.revert_added_word_question))
        assertEquals("\u200F«\u2068سلام\u2069» حذف شد", context.getString(com.menny.android.anysoftkeyboard.R.string.removed_word, "سلام"))
    }

    /** The words the keyboard marked as misspelled, with their marks. */
    private fun marked(): List<Pair<String, SuggestionSpan>> =
        kb.field.spans(SuggestionSpan::class.java).filter { it.second.flags and SuggestionSpan.FLAG_MISSPELLED != 0 }

    private fun write(vararg words: String) = words.forEach { kb.type(it); kb.space() }

    @Test
    fun `م۷ a persian word no list knows is underlined when it ends, with the bar's suggestions`() {
        MirzaSpellCheck.systemMarksEnabled = true
        kb.type("کتابر")
        val strip = kb.service.strip()
        assertTrue("not underlined while it is typed", marked().isEmpty())
        kb.space()
        assertEquals("space keeps it: ${kb.field.value}", "کتابر ", kb.field.value)
        val (word, mark) = marked().single()
        assertEquals("کتابر", word)
        assertTrue("a tap in the app shows the suggestions", mark.flags and SuggestionSpan.FLAG_EASY_CORRECT != 0)
        assertEquals("the bar's other words, in its order", strip.filter { it != "کتابر" }, mark.suggestions.toList())
        assertTrue("«کتاب» among them: ${mark.suggestions.toList()}", "کتاب" in mark.suggestions)
        write("زژزژ")
        assertEquals("a word with no suggestion is underlined too", listOf("کتابر", "زژزژ"), marked().map { it.first })
    }

    @Test
    fun `م۷ known, real, inflected and corrected words and the person's own words are never underlined`() {
        // A list word, a real word the list lacks (D1-R2), a known word with a personal ending, a typo space fixes.
        write("سلام", "مسته", "کتابش", "کناب")
        assertTrue("«کناب» was corrected: ${kb.field.value}", kb.field.value.contains("کتاب "))
        assertEquals(emptyList<String>(), marked().map { it.first })
        kb.service.addUserWord("زژزژ")
        kb.settle()
        kb.waitFor("learned") { kb.service.knows("زژزژ") }
        write("زژزژ")
        assertEquals("a word of the personal dictionary", emptyList<String>(), marked().map { it.first })
    }

    @Test
    fun `م۷ a word picked from the bar is never underlined`() {
        kb.type("زژز")
        kb.service.pickSuggestionManually(0, "زژز")
        kb.idle()
        assertEquals(emptyList<String>(), marked().map { it.first })
    }

    @Test
    fun `english and arabic spell check marks unknown words and skips known words, abbreviations and camelCase`() {
        val enKnown = setOf("the", "hello", "today", "don't", "Monday")
        assertTrue("unknown english word is suspect", MirzaSpellCheck.suspectEnglish("hellizz") { it in enKnown })
        assertTrue("known lowercase is not suspect", !MirzaSpellCheck.suspectEnglish("hello") { it in enKnown })
        assertTrue("capitalized known word is not suspect", !MirzaSpellCheck.suspectEnglish("Hello") { it in enKnown })
        assertTrue("curly apostrophe contraction is not suspect", !MirzaSpellCheck.suspectEnglish("don’t") { it in enKnown })
        assertTrue("ALL-CAPS abbreviation is not suspect", !MirzaSpellCheck.suspectEnglish("API") { it in enKnown })
        assertTrue("camelCase identifier is not suspect", !MirzaSpellCheck.suspectEnglish("GitHub") { it in enKnown })
        assertTrue("word with digits is not suspect", !MirzaSpellCheck.suspectEnglish("v2") { it in enKnown })
        assertTrue("possessive of capitalized dictionary word is not suspect", !MirzaSpellCheck.suspectEnglish("Monday's") { it in enKnown })
        assertTrue("curly possessive of capitalized dictionary word is not suspect", !MirzaSpellCheck.suspectEnglish("Monday’s") { it in enKnown })

        val arKnown = setOf("في", "مرحبا", "السلام")
        assertTrue("unknown arabic word is suspect", MirzaSpellCheck.suspectArabic("مرحباا") { it in arKnown })
        assertTrue("known arabic word is not suspect", !MirzaSpellCheck.suspectArabic("مرحبا") { it in arKnown })
        assertTrue("arabic word with diacritics matching known base is not suspect", !MirzaSpellCheck.suspectArabic("مَرحَبا") { it in arKnown })
        assertTrue("arabic word with tatweel matching known base is not suspect", !MirzaSpellCheck.suspectArabic("مـرحبا") { it in arKnown })
    }

    @Test
    fun `service underlines unknown english and arabic words with matching locale and leaves known words clean`() {
        MirzaSpellCheck.systemMarksEnabled = true
        repeat(3) { if (!kb.service.keys().defaultDictionaryLocale.orEmpty().startsWith("en")) kb.press(KeyCodes.MODE_ALPHABET) }
        assertTrue("on English layout", kb.service.keys().defaultDictionaryLocale.orEmpty().startsWith("en"))
        kb.settle()
        kb.waitFor("en dict") { kb.service.knows("the") }
        write("hello", "qzxv")
        val enMarked = marked()
        assertEquals(listOf("qzxv"), enMarked.map { it.first })
        assertEquals(MirzaSpellCheck.ENGLISH.language, enMarked.single().second.localeObject?.language)

        repeat(3) { if (!kb.service.keys().defaultDictionaryLocale.orEmpty().startsWith("ar")) kb.press(KeyCodes.MODE_ALPHABET) }
        assertTrue("on Arabic layout", kb.service.keys().defaultDictionaryLocale.orEmpty().startsWith("ar"))
        kb.settle()
        kb.waitFor("ar dict") { kb.service.knows("في") }
        write("مرحبا", "قزخث")
        val arMarked = marked().filter { it.first != "qzxv" }
        assertEquals(listOf("قزخث"), arMarked.map { it.first })
        assertEquals(MirzaSpellCheck.ARABIC.language, arMarked.single().second.localeObject?.language)
    }

    @Test
    fun `mirza_full_method suppresses Android system spell checker`() {
        val parser = context.resources.getXml(app.getmirza.keyboard.R.xml.mirza_full_method)
        var found = false
        while (parser.eventType != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "input-method") {
                found = parser.getAttributeBooleanValue("http://schemas.android.com/apk/res/android", "suppressesSpellChecker", false)
                break
            }
            parser.next()
        }
        assertTrue("mirza_full_method.xml must declare android:suppressesSpellChecker=\"true\"", found)
    }

    @Test
    fun `م۷ nothing is underlined in private mode or a password, e-mail or url field`() {
        kb.service.privateMode(true)
        write("زژزژ")
        kb.service.privateMode(false)
        for (type in listOf(
            EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI,
        )) {
            kb.open(EditorInfo().apply { packageName = "org.telegram.messenger"; inputType = type })
            write("زژزژ")
        }
        assertEquals(emptyList<String>(), marked().map { it.first })
    }

    /** Review of #97: correct words the lists cannot hold in full (plurals, comparatives, compounds, verb forms). */
    @Test
    fun `م۷ plurals, comparatives, half-space compounds and verb forms of listed words are never underlined`() {
        val words = listOf("معصیت‌ها", "نادانها", "لپ‌هایش", "ساکت‌ترین", "خوش‌محضر", "تشریف‌فرمایی", "بی‌نزاکتی", "گذاردیم")
        val fixer = MirzaTypoFix.fixer!!
        for (word in words) assertTrue("$word is not suspect", !MirzaSpellCheck.suspect(word, fixer) { false })
        for (word in listOf("کتابر", "زژزژ", "زژزژ‌ها", "ماشیینها", "پزرگترین")) assertTrue("$word is suspect", MirzaSpellCheck.suspect(word, fixer) { false })
        write(*words.toTypedArray())
        assertEquals(kb.field.value, emptyList<String>(), marked().map { it.first })
    }

    @Test
    fun `م۷ nothing is underlined in a person-name field`() {
        kb.open(EditorInfo().apply {
            packageName = "com.android.contacts"
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PERSON_NAME
        })
        write("زژزژ")
        assertEquals("زژزژ ", kb.field.value)
        assertEquals(emptyList<String>(), marked().map { it.first })
    }

    @Test
    fun `م۷ the word is checked once when it ends, never on a key press`() {
        MirzaSpellCheck.systemMarksEnabled = true
        val before = MirzaSpellCheck.checks
        kb.type("زژزژزژ")
        assertEquals("no check while typing", before, MirzaSpellCheck.checks)
        kb.space()
        assertEquals("one check for the word", before + 1, MirzaSpellCheck.checks)
    }

    /** The mark is the one Android's spell checkers use: a real text view keeps it as a misspelled word. */
    @Test
    fun `م۷ a real text field keeps the mark on the word`() {
        val edit = EditText(context)
        val ic = edit.onCreateInputConnection(EditorInfo())
        ic.commitText(MirzaSpellCheck.mark(context, "کتابر", listOf("کتاب", "کباب")), 1)
        val spans = edit.text.getSpans(0, edit.text.length, SuggestionSpan::class.java)
        assertEquals(1, spans.size)
        assertEquals(0 to 5, edit.text.getSpanStart(spans[0]) to edit.text.getSpanEnd(spans[0]))
        assertEquals(listOf("کتاب", "کباب"), spans[0].suggestions.toList())
        assertTrue(spans[0].flags and SuggestionSpan.FLAG_MISSPELLED != 0)
    }
}
