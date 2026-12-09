package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.AnyKeyboard
import com.anysoftkeyboard.keyboards.Keyboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Spec پ۱۴ guard (owner, 3 Dec: "again!!"): every way the keyboard can type «(» or «)» follows the same rule. Rule
 * changed by the owner on 4 Dec 2026 (an owner-driven change, not a weakening; it replaces the 3 Dec rule "either key
 * opens or closes by the text before it", which the owner found unpredictable): every key writes the bracket it
 * shows (from 7 Dec, with the setting on, the Persian and Arabic keys write the other one). Each road is checked in two places,
 * after «سل » and inside an open bracket after «(سل», so no road can guess from the text before it. Owner, 7 Dec 2026 (case 14, replaces the 4 Dec rule): on Persian and Arabic pages of ordinary text the key labelled «(» writes U+0029 and the key labelled «)» U+0028, by every road; the setting off restores the 4 Dec rule. The walk covers the letters and every symbols page of both languages (each key's character, its
 * shifted character, its long-press characters and its text), the code page and the phone pad. A new key, page or
 * popup that types a bracket by another road fails here. Emoji, kaomoji and saved texts are typed as written on purpose
 * (they are text, not keys) and are not walked.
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
    private val phone = EditorInfo().apply { packageName = "com.android.contacts"; inputType = EditorInfo.TYPE_CLASS_PHONE }

    private fun language() = kb.service.keys().defaultDictionaryLocale.orEmpty().take(2)
    private fun brackets(s: CharSequence?): String = s?.toString().orEmpty().filter { it == '(' || it == ')' }
    private fun isBracket(code: Int) = code == '('.code || code == ')'.code

    /** Where a road starts: the field, the letters, and how to reach its page from them. */
    private data class Page(val name: String, val field: EditorInfo, val lang: String, val open: () -> Unit)

    /** One road that types a bracket: what it shows and how it types. */
    private data class Road(val name: String, val shown: Char, val type: () -> Unit)

    /** Shows the phone pad's page [id]: a restart of the same field keeps the page it was on. */
    private fun phonePage(id: String) {
        if (kb.service.keys().keyboardId != id) kb.press(KeyCodes.KEYBOARD_CYCLE_INSIDE_MODE)
        assertEquals(id, kb.service.keys().keyboardId)
    }

    private fun letters(lang: String) = repeat(4) { if (language() != lang) kb.press(KeyCodes.MODE_ALPHABET) }

    /** The roads of the page shown now. Each one checks, when it runs, that its key is on the page. */
    private fun roads(page: String): List<Road> {
        val out = ArrayList<Road>()
        for (key in kb.service.keys().keys) {
            val label = key.label?.toString().orEmpty()
            val code = key.primaryCode
            fun onPage() = assertNotNull("$page: the key «$label» is on the page", kb.service.keys().keys.firstOrNull { it.primaryCode == code })
            if (isBracket(code)) {
                assertEquals("$page: a bracket key shows its bracket", 1, label.length)
                out += Road("$page key «$label»", label[0]) { onPage(); kb.press(code) }
            }
            val any = key as? AnyKeyboard.AnyKey
            val shifted = if (key.getCodesCount() > 0) key.getCodeAtIndex(0, true) else 0
            if (isBracket(shifted) && shifted != code) {
                out += Road("$page shifted «$label» → «${shifted.toChar()}»", shifted.toChar()) { onPage(); kb.press(shifted) }
            }
            for (c in brackets(key.popupCharacters)) {
                out += Road("$page long press of «$label» → «$c»", c) { onPage(); kb.longPress(code, c) }
            }
            for (t in listOfNotNull(any?.text, any?.typedText)) if (brackets(t).isNotEmpty()) {
                out += Road("$page text key «$t»", brackets(t)[0]) { onPage(); kb.service.onText(key, t); kb.idle() }
            }
        }
        return out
    }

    /** [closes]: the line before the road holds an open bracket, «(سل»; otherwise it is «سل ». */
    private fun run(page: Page, road: Road, closes: Boolean): String? {
        kb.open(page.field)
        // The bracket already open before the road: the one the page's own opening key stores (case 14).
        val rtlPage = page.lang != "en"
        val ordinary = page.field === message
        val opened = ParenModel.written('(', "", rtlPage, ordinary, settingOn = MirzaParenByKey.on)
        kb.field.appReplace(if (closes) opened.toString() else "")
        kb.idle()
        letters(page.lang)
        if (page.field === message) { kb.type(if (page.lang == "fa") "سل" else "ab"); if (!closes) kb.space() }
        page.open()
        road.type()
        val written = brackets(kb.field.value).drop(if (closes) 1 else 0).firstOrNull()
            ?: return "${road.name}: nothing written («${kb.field.value}»)"
        // Case 14 (owner, 7 Dec): on Persian pages (and Arabic) of an ordinary text field the key labelled «(» writes U+0029
        // and the key labelled «)» U+0028, by every road, in both places (no guess from the text before it). English
        // pages and the phone pad write what they show; with the setting off every key does.
        // Case 14b (owner, 7 Dec): inside an open bracket, right after the word «سل», the opening key writes the closing
        // bracket; this holds on the Persian pages of ordinary text, not on the code page and not for a text key.
        val closesInstead = closes && road.shown == '(' && rtlPage && ordinary && !page.name.endsWith("code page") && !road.name.contains("text key")
        val before = (if (closes) opened.toString() else "") +
            (if (page.field === message) (if (page.lang == "fa") "سل" else "ab") + (if (closes) "" else " ") else "")
        val expected = ParenModel.written(
            if (closesInstead) ')' else road.shown, before, rtlKeys = rtlPage, textField = ordinary,
            settingOn = MirzaParenByKey.on, codePage = page.name.endsWith("code page"),
        )
        val place = if (closes) "after «(سل»" else "after «سل »"
        return if (written == expected) null else "${road.name} $place: shows «${road.shown}», wrote «$written» (expected «$expected»)"
    }

    @Test
    fun `every key, page and popup that types a bracket follows the parentheses rule`() = walk()

    /** The setting «پرانتز مطابق شکل کلید» off restores the 4 Dec rule on every road: each key writes what its label means. */
    @Test
    fun `with the setting off every road writes the bracket by its meaning again`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        MirzaParenByKey.set(context, false)
        try { walk() } finally { MirzaParenByKey.set(context, true) }
    }

    private fun walk() {
        val pages = ArrayList<Page>()
        for (lang in listOf("fa", "en")) {
            pages += Page("$lang letters", message, lang, {})
            for (n in 1..2) pages += Page("$lang symbols $n", message, lang, { repeat(n) { kb.press(KeyCodes.MODE_SYMBOLS) } })
            // The code page writes code: left to right, every key as it shows.
            pages += Page("$lang code page", message, lang, {
                kb.service.onKey(MirzaCodeKeys.CODE_PAGE, null, 0, intArrayOf(MirzaCodeKeys.CODE_PAGE), true); kb.idle()
            })
        }
        // A phone number is not Persian text: the pad writes what it shows.
        // The digits page has no bracket key since 5 Dec (its side key opens the signs page, which has «(» and «)»).
        pages += Page("phone pad", phone, "fa", { phonePage("phone_symbols_keyboard") })
        pages += Page("phone signs page", phone, "fa", { phonePage("phone_more_symbols_keyboard") })

        val wrong = ArrayList<String>()
        val perPage = LinkedHashMap<String, Int>()
        for (page in pages) {
            kb.open(page.field)
            letters(page.lang)
            page.open()
            val list = roads(page.name)
            perPage[page.name] = list.size
            for (road in list) for (closes in listOf(false, true)) run(page, road, closes)?.let { wrong += it }
        }
        for (lang in listOf("fa", "en")) {
            val keys = perPage.getValue("$lang symbols 1")
            assertTrue("$lang symbols page 1 has both bracket keys: $perPage", keys >= 2)
            assertTrue("$lang code page has its brackets: $perPage", perPage.getValue("$lang code page") >= 2)
        }
        assertTrue("the phone signs page has its brackets: $perPage", perPage.getValue("phone signs page") >= 2)
        assertTrue("roads that skip the rule:\n" + wrong.joinToString("\n"), wrong.isEmpty())
    }
}
