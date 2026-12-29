package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.KeyboardSwitcher
import com.anysoftkeyboard.keyboards.MirzaSymbolsPresets
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * Owner, 21 Dec 2026 (card «چیدمان صفحه‌ی نمادها»): «چیدمان نمادها» in «چیدمان و کلیدها». «میرزا» (the default) leaves
 * the two symbols pages as they were; «سامسونگ» and «گوگل» put the symbols where the owner's screenshots of those
 * keyboards show them, in the same frame of keys. Driven through the real service and the real settings page.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaSymbolsLayoutTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    /** One symbols page as read from the keys on screen. */
    private data class Page(val digits: String, val rows: List<String>, val pageKey: String, val bottom: List<Int>, val heights: List<Set<Int>>, val keys: List<Keyboard.Key>) {
        val symbols: Set<Char> get() = rows.joinToString("").toSet()
    }

    @Before
    fun setUp() {
        DirectBootAwareSharedPreferences.create(context).edit().remove("mirza_symbols_layout").apply()
        MirzaSymbolsLayout.setCustom(context, emptyList())
        MirzaSymbolsLayout.load(context)
        Keyboard.sMirzaNumberRowShown = true
        kb.start()
    }

    @After
    fun tearDown() {
        kb.stop()
        DirectBootAwareSharedPreferences.create(context).edit().remove("mirza_symbols_layout").apply()
        KeyboardSwitcher.sMirzaSymbolsPreset = MirzaSymbolsPresets.MIRZA
    }

    private fun readPage(): Page {
        val rows = kb.service.keys().keys.groupBy { it.y }.toSortedMap().values.map { row -> row.sortedBy { it.x } }
        assertEquals("five rows", 5, rows.size)
        fun text(row: List<Keyboard.Key>) = row.filter { it.primaryCode > 0 }.joinToString("") { it.primaryCode.toChar().toString() }
        return Page(
            digits = text(rows[0]),
            rows = listOf(text(rows[1]), text(rows[2]), text(rows[3])),
            pageKey = rows[3].first { it.primaryCode == KeyCodes.MODE_SYMBOLS }.label.toString(),
            bottom = rows[4].map { it.primaryCode },
            heights = rows.map { row -> row.map { it.height }.toSet() },
            keys = rows.flatten(),
        )
    }

    /** Both symbols pages of the letters shown now; the letters are shown again at the end. */
    private fun pages(choice: MirzaSymbolsLayout.Choice): Pair<Page, Page> {
        MirzaSymbolsLayout.set(context, choice)
        kb.press(KeyCodes.MODE_SYMBOLS)
        val first = readPage()
        kb.press(KeyCodes.MODE_SYMBOLS)
        val second = readPage()
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        return first to second
    }

    private val mirzaPage1 = listOf("+-×÷=/<>[]", "_@#﷼٪^~*()", "«»؛:،!؟")
    private val mirzaPage2 = listOf("`&\\|{}€£¥$", "°•○●□■♤♡◇♧", "☆▪¤'\"¡¿")

    @Test
    fun `with no choice made the pages are Mirza's own, as before the setting`() {
        assertEquals(MirzaSymbolsLayout.Choice.MIRZA, MirzaSymbolsLayout.get(context))
        assertEquals(MirzaSymbolsPresets.MIRZA, KeyboardSwitcher.sMirzaSymbolsPreset)
        kb.press(KeyCodes.MODE_SYMBOLS)
        val first = readPage()
        kb.press(KeyCodes.MODE_SYMBOLS)
        val second = readPage()
        assertEquals("page 1 (the arithmetic signs together, 29 Dec)", mirzaPage1, first.rows)
        assertEquals("page 2", mirzaPage2, second.rows)
        assertEquals("۱/۲", first.pageKey)
        assertEquals("۲/۲", second.pageKey)
        assertEquals("the engine's table leaves Mirza's pages alone", null, MirzaSymbolsPresets.page(MirzaSymbolsPresets.MIRZA, true, false))
    }

    @Test
    fun `samsung - the rows of Samsung's pages, every symbol of Mirza's pages kept, the rest of the page untouched`() {
        val (m1, m2) = pages(MirzaSymbolsLayout.Choice.MIRZA)
        val (s1, s2) = pages(MirzaSymbolsLayout.Choice.SAMSUNG)
        assertEquals("page 1/2 as on Samsung's keyboard", listOf("+×÷=/_<>[]", "!@#﷼٪^&*()", "-'\":؛،؟"), s1.rows)
        assertEquals("page 2/2 as on Samsung's keyboard", listOf("`~\\|{}€£¥$", "°•○●□■♤♡◇♧", "☆▪¤«»¡¿"), s2.rows)
        assertEquals("1/2", s1.pageKey)
        assertEquals("2/2", s2.pageKey)
        assertEquals("no symbol lost, none new", m1.symbols + m2.symbols, s1.symbols + s2.symbols)
        for ((mirza, samsung) in listOf(m1 to s1, m2 to s2)) {
            assertEquals("the digits", mirza.digits, samsung.digits)
            assertEquals("the bottom row", mirza.bottom, samsung.bottom)
            assertEquals("the rows' heights", mirza.heights, samsung.heights)
            assertEquals("each key in its place", mirza.keys.map { listOf(it.x, it.y, it.width, it.height) }, samsung.keys.map { listOf(it.x, it.y, it.width, it.height) })
        }
        // A symbol keeps what Mirza's page gives it: the rial's label and the long presses.
        fun key(page: Page, c: Char) = page.keys.first { it.primaryCode == c.code }
        assertEquals("ریال", key(s1, '﷼').label.toString())
        for (c in "+=/<>٪*") assertEquals("long press of $c", key(m1, c).popupCharacters?.toString(), key(s1, c).popupCharacters?.toString())
        for (c in "!&'\"-") assertEquals("$c has no long press of another key", null, key(s1, c).popupCharacters)
    }

    @Test
    fun `samsung - each key types the symbol it shows`() {
        MirzaSymbolsLayout.set(context, MirzaSymbolsLayout.Choice.SAMSUNG)
        kb.press(KeyCodes.MODE_SYMBOLS)
        for (c in "!&-'\"؟") {
            assertEquals("the key shows $c", c.toString(), readPage().keys.first { it.primaryCode == c.code }.label.toString())
            kb.press(c.code)
        }
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertEquals("the key shows ~", "~", readPage().keys.first { it.primaryCode == '~'.code }.label.toString())
        kb.press('~'.code)
        assertEquals("!&-'\"؟~", kb.field.value)
    }

    /**
     * The brackets and the Persian quotes are written by the keyboard's bracket rules, which go by the key's character
     * and the text before it. A layout only moves the key, so the same presses write the same text in every layout.
     */
    @Test
    fun `the brackets and the quotes are the same keys and type the same in every layout`() {
        /** Presses the key of [c] on the symbols page that has it. */
        fun pressSymbol(choice: MirzaSymbolsLayout.Choice, c: Char) {
            kb.press(KeyCodes.MODE_SYMBOLS)
            if (kb.service.keys().keys.none { it.primaryCode == c.code }) kb.press(KeyCodes.MODE_SYMBOLS)
            val keys = kb.service.keys().keys.filter { it.primaryCode == c.code }
            assertEquals("$choice: one key for $c", 1, keys.size)
            assertEquals("$choice: the key shows $c", c.toString(), keys.single().label.toString())
            kb.press(c.code)
            kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        }
        fun typed(choice: MirzaSymbolsLayout.Choice): String {
            MirzaSymbolsLayout.set(context, choice)
            kb.press(KeyCodes.MODE_SYMBOLS)
            val page = readPage()
            assertEquals("$choice: ( is left of )", true, page.keys.first { it.primaryCode == 40 }.x < page.keys.first { it.primaryCode == 41 }.x)
            kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
            // The same text before the brackets in every layout: a new line, then a Persian word.
            kb.press(KeyCodes.ENTER)
            kb.type("سلام")
            kb.space()
            val before = kb.field.value.length
            for (c in "(+)«+»") pressSymbol(choice, c)
            return kb.field.value.substring(before)
        }
        val mirza = typed(MirzaSymbolsLayout.Choice.MIRZA)
        assertEquals("six characters written: $mirza", 6, mirza.filter { it in "()+«»" }.length)
        assertEquals("Samsung", mirza, typed(MirzaSymbolsLayout.Choice.SAMSUNG))
        assertEquals("Google", mirza, typed(MirzaSymbolsLayout.Choice.GOOGLE))
    }

    @Test
    fun `google - Gboard's rows in Mirza's frame, and what is not reachable there is this list`() {
        val (m1, m2) = pages(MirzaSymbolsLayout.Choice.MIRZA)
        val (g1, g2) = pages(MirzaSymbolsLayout.Choice.GOOGLE)
        assertEquals("page 1: Gboard's two rows under the row of Mirza's other page-1 symbols", listOf("×÷=<>[]٪^*", "@#﷼_&-+()٫", "/«»:؛!؟"), g1.rows)
        assertEquals("page 2: Gboard's three rows", listOf("~`|•√π÷×§Δ", "£¥$¢^°={}\\", "٪©®™✓[]"), g2.rows)
        assertEquals("=\\<", g1.pageKey)
        assertEquals("؟۳۲۱", g2.pageKey)
        for ((mirza, google) in listOf(m1 to g1, m2 to g2)) {
            assertEquals("the digits", mirza.digits, google.digits)
            assertEquals("the bottom row", mirza.bottom, google.bottom)
            assertEquals("the rows' heights (the keyboard keeps its height)", mirza.heights, google.heights)
        }
        val reachable = g1.symbols + g2.symbols + g1.bottom.filter { it > 0 }.map { it.toChar() }
        assertEquals("every symbol of Mirza's page 1 is still a key", emptySet<Char>(), m1.symbols - reachable)
        // Gboard's two pages do not have these; in this layout they are typed from «میرزا» or «سامسونگ» only.
        assertEquals("of Mirza's page 2, not in Google's layout", "€○●□■♤♡◇♧☆▪¤'\"¡¿".toSet(), m2.symbols - reachable)
        fun key(page: Page, c: Char) = page.keys.first { it.primaryCode == c.code }
        assertEquals("ریال", key(g1, '﷼').label.toString())
        for (c in "=<>٪*+/") assertEquals("long press of $c", key(m1, c).popupCharacters?.toString(), key(g1, c).popupCharacters?.toString())
        kb.press(KeyCodes.MODE_SYMBOLS)
        for (c in "٫&/") kb.press(c.code)
        kb.press(KeyCodes.MODE_SYMBOLS)
        for (c in "√™✓") kb.press(c.code)
        assertEquals("٫&/√™✓", kb.field.value)
    }

    @Test
    fun `english letters - Google's rows for Google, Mirza's own pages for Samsung`() {
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue("English letters", kb.service.keys().defaultDictionaryLocale.startsWith("en"))
        val (m1, m2) = pages(MirzaSymbolsLayout.Choice.MIRZA)
        val (s1, s2) = pages(MirzaSymbolsLayout.Choice.SAMSUNG)
        assertEquals("the English page has the arithmetic signs together too", listOf("+-×÷=/<>[]", "!@#\$%^&*()", "_'\":;,?"), m1.rows)
        assertEquals("no picture of Samsung's English symbols: page 1 stays", m1.rows to m1.pageKey, s1.rows to s1.pageKey)
        assertEquals("page 2 stays", m2.rows to m2.pageKey, s2.rows to s2.pageKey)
        val (g1, g2) = pages(MirzaSymbolsLayout.Choice.GOOGLE)
        assertEquals(listOf("×÷=<>[]%^~", "@#\$_&-+()/", "*\"':;!?"), g1.rows)
        assertEquals(listOf("~`|•√π÷×§Δ", "£¢€¥^°={}\\", "%©®™✓[]"), g2.rows)
        assertEquals("=\\<", g1.pageKey)
        assertEquals("?123", g2.pageKey)
        val reachable = g1.symbols + g2.symbols + g1.bottom.filter { it > 0 }.map { it.toChar() }
        assertEquals("every symbol of Mirza's page 1 is still a key", emptySet<Char>(), m1.symbols - reachable)
    }

    @Test
    fun `the engine's table - every page fills the frame and no preset repeats a symbol on a page`() {
        for (preset in listOf(MirzaSymbolsPresets.SAMSUNG, MirzaSymbolsPresets.GOOGLE)) for (persian in listOf(true, false)) for (second in listOf(false, true)) {
            val page = MirzaSymbolsPresets.page(preset, persian, second) ?: continue
            assertEquals("$preset/$persian/$second: rows of 10, 10 and 7", listOf(10, 10, 7), page.take(3).map { it.length })
            val all = page.take(3).joinToString("")
            assertEquals("$preset/$persian/$second: no symbol twice", all.length, all.toSet().size)
            assertTrue("$preset/$persian/$second: a label on the page key", page[3].isNotBlank())
        }
        assertEquals("no Samsung pages for English letters", null, MirzaSymbolsPresets.page(MirzaSymbolsPresets.SAMSUNG, false, false))
    }

    @Test
    fun `the setting is on the layout page, is kept, and changes nothing else`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val page = MirzaKeysSettings.sections(activity)[2].view!!
        val texts = kb.views(page).mapNotNull { (it as? TextView)?.text?.toString() }
        assertTrue("«چیدمان نمادها» on the page: $texts", tr("چیدمان نمادها", "Symbols layout") in texts)
        val template = MirzaKeyboardProfile.currentTemplate(context)
        // The template picker has «سامسونگ» and «گوگل» too; this setting's row comes after it.
        val title = kb.views(page).indexOfFirst { (it as? TextView)?.text?.toString() == tr("چیدمان نمادها", "Symbols layout") }
        fun tap(label: String) {
            kb.views(page).drop(title).first { (it as? TextView)?.text?.toString() == label }.performClick()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
        assertTrue("«میرزا» is a choice", kb.views(page).drop(title).any { (it as? TextView)?.text?.toString() == tr("میرزا", "Mirza") })
        tap(tr("گوگل", "Google"))
        assertEquals(MirzaSymbolsLayout.Choice.GOOGLE, MirzaSymbolsLayout.get(context))
        assertEquals("the layout template is not touched", template, MirzaKeyboardProfile.currentTemplate(context))
        tap(tr("سامسونگ", "Samsung"))
        assertEquals(MirzaSymbolsLayout.Choice.SAMSUNG, MirzaSymbolsLayout.get(context))
        assertEquals(template, MirzaKeyboardProfile.currentTemplate(context))
        // After a restart of the app the choice is read again.
        KeyboardSwitcher.sMirzaSymbolsPreset = MirzaSymbolsPresets.MIRZA
        MirzaSymbolsLayout.load(context)
        assertEquals(MirzaSymbolsPresets.SAMSUNG, KeyboardSwitcher.sMirzaSymbolsPreset)
        assertEquals(mapOf("layout" to "samsung"), MirzaSymbolsLayout.props(MirzaSymbolsLayout.Choice.SAMSUNG))
        // An applied template does not move the symbols.
        MirzaKeyboardProfile.applyTemplate(context, MirzaKeyboardProfile.Template.GOOGLE)
        assertEquals(MirzaSymbolsLayout.Choice.SAMSUNG, MirzaSymbolsLayout.get(context))
        if (template != null) MirzaKeyboardProfile.applyTemplate(context, template)
    }

    @Test
    fun `the editor starts from the rows the keyboard shows`() {
        for (preset in listOf(MirzaSymbolsPresets.MIRZA, MirzaSymbolsPresets.SAMSUNG, MirzaSymbolsPresets.GOOGLE)) {
            val choice = MirzaSymbolsLayout.Choice.entries.first { it.engine == preset }
            val (first, second) = pages(choice)
            assertEquals(choice.name, first.rows.joinToString(""), MirzaSymbolsPresets.symbols(preset, true, false))
            assertEquals(choice.name, second.rows.joinToString(""), MirzaSymbolsPresets.symbols(preset, true, true))
        }
    }

    @Test
    fun `two taps in the editor swap two symbols on the keyboard, and another symbol can be put on a key`() {
        val editor = Robolectric.buildActivity(MirzaSymbolsEditorActivity::class.java).setup().get()
        fun tap(label: String) = find(editor.window.decorView, label).performClick()
        tap("+") // the first key of page one
        tap("☆") // a key of page two
        assertEquals(MirzaSymbolsLayout.Choice.CUSTOM, MirzaSymbolsLayout.get(context))
        tap("×")
        field(editor.window.decorView)!!.setText("§")
        tap(tr("بگذار", "Put"))
        val (first, second) = pages(MirzaSymbolsLayout.Choice.CUSTOM)
        assertEquals("☆-§÷=/<>[]", first.rows[0])
        assertEquals("+▪¤'\"¡¿", second.rows[2])
        assertEquals("the digits stay", pages(MirzaSymbolsLayout.Choice.MIRZA).first.digits, first.digits)
    }

    @Test
    fun `a saved page that is not 27 single symbols is not used`() {
        MirzaSymbolsLayout.setCustom(context, listOf("abc", "", "", ""))
        assertEquals(listOf("", "", "", ""), MirzaSymbolsLayout.custom(context))
        val (first, _) = pages(MirzaSymbolsLayout.Choice.CUSTOM)
        assertEquals(mirzaPage1, first.rows)
        MirzaSymbolsLayout.setCustom(context, emptyList())
    }

    private fun find(view: android.view.View, label: String): android.view.View =
        search(view) { it is TextView && it.text.toString() == label } ?: error("no «$label»")

    private fun field(view: android.view.View) = search(view) { it is android.widget.EditText } as android.widget.EditText?

    private fun search(view: android.view.View, match: (android.view.View) -> Boolean): android.view.View? {
        if (match(view)) return view
        if (view !is android.view.ViewGroup) return null
        return (0 until view.childCount).firstNotNullOfOrNull { search(view.getChildAt(it), match) }
    }
}

