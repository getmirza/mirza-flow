package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.AnyKeyboard
import com.anysoftkeyboard.keyboards.Keyboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Spec پ۱۴ guard (owner, 3 Dec: "again!!"): every way the keyboard can type «(» or «)» follows the same rule. On the
 * Persian letters and their pages a bracket in Persian text comes out in the shape the key shows (the other character
 * is stored, because Persian text draws it mirrored); on the English ones the key writes what it shows. The test
 * walks every key of the letters and of every symbols page, in both languages: the key itself, its long-press
 * characters, its shifted character and any text it types. A new key, page or popup that types a bracket by another
 * road fails here.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaParenthesesPathsTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        MirzaSymbolStore.resetForTests()
        kb.start()
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaSymbolStore.resetForTests()
    }

    private val message = EditorInfo().apply {
        packageName = "org.telegram.messenger"
        inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE or EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES
        hintText = "پیام"
    }

    private fun language() = kb.service.keys().defaultDictionaryLocale.orEmpty().take(2)
    private fun brackets(s: CharSequence?): String = s?.toString().orEmpty().filter { it == '(' || it == ')' }
    private fun mirror(c: Char) = if (c == '(') ')' else '('

    /** One road that types a bracket: what it shows and how it types. */
    private data class Road(val name: String, val shown: Char, val type: () -> Unit)

    /** The roads on the page shown now. */
    private fun roads(page: String): List<Road> {
        val out = ArrayList<Road>()
        for (key in kb.service.keys().keys) {
            val label = key.label?.toString().orEmpty()
            val code = key.primaryCode
            if ((code == '('.code || code == ')'.code) && label.length == 1) {
                out += Road("$page key «$label»", label[0]) { kb.press(code) }
            }
            for (c in brackets(key.popupCharacters)) {
                out += Road("$page long press of «$label» → «$c»", c) { kb.longPress(code, c) }
            }
            val text = (key as? AnyKeyboard.AnyKey)?.let { listOfNotNull(it.text, it.typedText) }.orEmpty()
            for (t in text) if (brackets(t).isNotEmpty()) {
                out += Road("$page text key «$t»", brackets(t)[0]) { kb.service.onText(key, t); kb.idle() }
            }
        }
        return out
    }

    private fun check(road: Road, lang: String, symbolsPage: Int): String? {
        val rtl = lang == "fa"
        kb.open(message)
        kb.field.appReplace("", 0)
        kb.idle()
        repeat(4) { if (language() != lang) kb.press(KeyCodes.MODE_ALPHABET) }
        kb.type(if (rtl) "سل" else "ab")
        kb.space()
        repeat(symbolsPage) { kb.press(KeyCodes.MODE_SYMBOLS) }
        road.type()
        val written = brackets(kb.field.value).firstOrNull() ?: return "${road.name}: nothing written («${kb.field.value}»)"
        val expected = if (rtl) mirror(road.shown) else road.shown
        return if (written == expected) null else "${road.name}: shows «${road.shown}», wrote «$written» (expected «$expected»)"
    }

    @Test
    fun `every key, page and popup that types a bracket follows the parentheses rule`() {
        val wrong = ArrayList<String>()
        var seen = 0
        for (lang in listOf("fa", "en")) {
            kb.open(message)
            repeat(4) { if (language() != lang) kb.press(KeyCodes.MODE_ALPHABET) }
            assertEquals(lang, language())
            val pages = ArrayList<Pair<String, List<Road>>>()
            pages += "$lang letters" to roads("$lang letters")
            kb.press(KeyCodes.MODE_SYMBOLS)
            for (n in 1..3) {
                pages += "$lang symbols $n" to roads("$lang symbols $n")
                kb.press(KeyCodes.MODE_SYMBOLS)
            }
            for ((page, list) in pages) for (road in list) {
                seen++
                check(road, lang, page.substringAfter("symbols ", "0").toInt())?.let { wrong += it }
            }
        }
        assertTrue("the walk found the bracket keys: $seen", seen >= 4)
        assertTrue("roads that skip the rule:\n" + wrong.joinToString("\n"), wrong.isEmpty())
    }
}
