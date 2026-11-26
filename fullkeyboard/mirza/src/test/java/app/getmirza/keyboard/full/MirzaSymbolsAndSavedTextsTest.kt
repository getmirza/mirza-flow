package app.getmirza.keyboard.full

import android.content.Context
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.AnyKeyboard
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import java.io.File
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * Work package B5 on the real keyboard (keyboard/SPEC_TESTS.md rows م۱, م۲, م۴, پ۱۲): the Persian symbols pages, the
 * bar's most-used symbols, the second-letter hints on the keys, and saved texts with today's Jalali date. Driven
 * through the real service on a fake field, its real top bar tapped, the real stores on disk and the real settings page.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaSymbolsAndSavedTextsTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val breadcrumbs = mutableListOf<String>()

    /** Made-up numbers with valid check digits; not anyone's account. */
    private val iban = "IR050170000000123456789012"

    @Before
    fun setUp() {
        Monitoring.errors = object : Monitoring.ErrorSink {
            override fun setUser(id: String?) {}
            override fun setTag(key: String, value: String) { breadcrumbs += value }
            override fun breadcrumb(category: String, message: String) { breadcrumbs += message }
        }
        Keyboard.sMirzaNumberRowShown = true
        MirzaSymbolStore.resetForTests()
        MirzaSavedTextStore.resetForTests()
        MirzaSavedTextStore.today = { LocalDate.of(2026, 11, 26) }
        kb.start()
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaSavedTextStore.today = { LocalDate.now() }
        Monitoring.errors = null
        MirzaSymbolStore.resetForTests()
        MirzaSavedTextStore.resetForTests()
    }

    private fun keys() = kb.service.keys().keys
    private fun bar() = kb.topBar.view
    /** The symbols the bar shows now, left to right as they are added. */
    private fun barSymbols() = kb.buttons(bar()).map { kb.name(it) }.filter { it.codePointCount(0, it.length) == 1 }

    // ---- م۱: the Persian symbols pages ----

    /** م۱: «﷼ ٪ ؛ ، ؟ « »» are keys of their own on the Persian symbols pages, not only long presses. */
    @Test
    fun `the persian symbols pages have rial, persian percent, semicolon, comma, question mark and both quotes as keys`() {
        val height = keys().first { it.primaryCode == 'ص'.code }.height
        kb.press(KeyCodes.MODE_SYMBOLS)
        val page1 = keys().map { it.primaryCode }.toSet()
        val page1Heights = keys().map { it.height }.toSet()
        kb.press(KeyCodes.MODE_SYMBOLS)
        val page2 = keys().map { it.primaryCode }.toSet()
        val page2Heights = keys().map { it.height }.toSet()
        for (c in "﷼٪؛،؟") assertTrue("page 1 has the key $c", c.code in page1)
        for (c in "«»") assertTrue("page 2 has the key $c", c.code in page2)
        assertEquals("page 1 keys as tall as the letters", setOf(height), page1Heights)
        assertEquals("page 2 keys as tall as the letters", setOf(height), page2Heights)
        kb.press(KeyCodes.MODE_SYMBOLS)
        kb.press('٪'.code)
        kb.press(KeyCodes.MODE_SYMBOLS)
        kb.press('«'.code)
        kb.press('»'.code)
        assertEquals("٪«»", kb.field.value)
    }

    // ---- م۲: the most-used symbols in the bar ----

    /** م۲: a symbols page shows six symbols in the bar (the fixed list at first); a tap writes one; letters bring the buttons back. */
    @Test
    fun `a symbols page shows the symbols in the bar and a tap writes one`() {
        assertEquals("letters: no symbols in the bar", emptyList<String>(), barSymbols())
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertEquals(MirzaSymbolCounts.DEFAULTS_FA.take(6), barSymbols())
        kb.tap(bar(), "«")
        kb.tap(bar(), "؟")
        assertEquals("«؟", kb.field.value)
        assertTrue("the microphone stays", kb.buttons(bar()).any { kb.name(it) == tr("حالت صوتی", "Voice mode") })
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        assertEquals(emptyList<String>(), barSymbols())
        assertEquals("the five buttons", 5, kb.buttons(bar()).size)
    }

    /** م۲: the person's own most-used symbols come first, also after the keyboard starts again (kept on the phone). */
    @Test
    fun `the symbols typed most come first and are remembered after a restart`() {
        kb.press(KeyCodes.MODE_SYMBOLS)
        repeat(3) { kb.press('+'.code) }
        repeat(2) { kb.press('='.code) }
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertEquals(listOf("+", "="), barSymbols().take(2))
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        MirzaSymbolStore.awaitIdle()
        assertTrue("written to the phone", File(context.noBackupFilesDir, "mirza_symbol_counts.txt").exists())
        // The keyboard's process starts again: the counts come from the phone.
        MirzaSymbolStore.resetForTests()
        kb.start()
        MirzaSymbolStore.awaitIdle()
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertEquals(listOf("+", "="), barSymbols().take(2))
    }

    /** م۲: nothing is counted in private mode or in a password field (the symbols of a password are not kept). */
    @Test
    fun `no symbol is counted in private mode or in a password field`() {
        kb.service.privateMode(true)
        kb.press(KeyCodes.MODE_SYMBOLS)
        repeat(4) { kb.press('#'.code) }
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.service.privateMode(false)
        kb.open(EditorInfo().apply { packageName = "com.example.bank"; inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD })
        kb.press(KeyCodes.MODE_SYMBOLS)
        repeat(4) { kb.press('&'.code) }
        kb.tap(bar(), "!")
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.reopen()
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertEquals("nothing learned", MirzaSymbolCounts.DEFAULTS_FA.take(6), barSymbols())
        val counts = MirzaSymbolStore.peek()!!
        for (s in listOf("#", "&", "!")) assertEquals(s, 0, counts.countOf(s))
    }

    /**
     * Review of #85, finding 5: closing a symbols page that was not open (every letters keyboard set, a language switch)
     * keeps the tools the person chose over the suggestions. A real language switch also clears the suggestions, so
     * the bar is driven directly here.
     */
    @Test
    fun `a letters keyboard set with no symbols page open keeps the tools the person chose`() {
        val bar = MirzaTopBar(context, TopBarPalette.LIGHT, onToolbarAction = {}, onOverflowAction = {})
        bar.setSuggestionsVisible(true)
        kb.tap(bar.view, tr("ابزارها", "Tools"))
        assertTrue("tools shown", kb.buttons(bar.view).any { kb.name(it) == tr("ایموجی", "Emoji") })
        bar.setSymbols(null)
        assertTrue("tools still shown", kb.buttons(bar.view).any { kb.name(it) == tr("ایموجی", "Emoji") })
        // A symbols page that was open and closes does give the suggestions back.
        bar.setSymbols(listOf("!", "?"))
        bar.setSymbols(null)
        assertTrue("suggestions back", kb.buttons(bar.view).none { kb.name(it) == tr("ایموجی", "Emoji") })
    }

    // ---- م۴: the second letter on the key's corner ----

    /** م۴: every Persian letter key whose long press holds another letter shows that letter on its corner. */
    @Test
    fun `every persian letter key whose long press starts with a letter shows it on its corner`() {
        val letters = keys().filter { it.primaryCode in 0x620..0x6FF && Character.isLetter(it.primaryCode) }
        var hinted = 0
        for (key in letters) {
            val first = key.popupCharacters?.toString().orEmpty().codePoints().findFirst().orElse(0)
            val hint = (key as AnyKeyboard.AnyKey).hintLabel?.toString()
            if (first != 0 && Character.isLetter(first)) {
                assertEquals("${key.label} shows ${String(Character.toChars(first))}", String(Character.toChars(first)), hint)
                hinted++
            } else {
                assertTrue("${key.label}: no hint without a letter on its long press ($hint)", hint.isNullOrEmpty())
            }
        }
        // ع غ, ص ض, ا آ, ی ئ, د ذ, ز ژ, ط ظ, and ه ۀ, ت ة, و ؤ, ک ء.
        assertEquals(11, hinted)
    }

    /** م۴: the real keys view draws the hints (on by default, normal size) in a colour readable on the key in both looks. */
    @Test
    fun `the keys view draws the hints, readable on the light and the dark keys`() {
        val view = kb.askContainer.let { (it as com.anysoftkeyboard.keyboards.views.KeyboardViewContainerView).standardKeyboardView } as AnyKeyboardViewBase
        fun field(name: String) = AnyKeyboardViewBase::class.java.getDeclaredField(name).apply { isAccessible = true }.get(view)
        assertTrue("hints on", field("mShowHintsOnKeyboard") as Boolean)
        assertTrue("hint size from the theme", (field("mHintTextSize") as Float) > 1f)
        assertTrue("hint size setting not «none»", (field("mHintTextSizeMultiplier") as Float) > 0f)
        val themes = File("../ime/addons/keyboard_themes/src/main/res")
        val styles = File(themes, "values/styles_mirza_keyboard_theme.xml").readText()
        for (look in listOf("Dark", "Light")) {
            val style = Regex("<style name=\"Mirza${look}Theme\".*?</style>", RegexOption.DOT_MATCHES_ALL).find(styles)!!.value
            val hint = Regex("name=\"hintTextColor\">#([0-9A-Fa-f]{6})<").find(style)!!.groupValues[1]
            val key = Regex("android:color=\"#([0-9A-Fa-f]{6})\"").find(File(themes, "drawable/mirza_${look.lowercase()}_key_normal.xml").readText())!!.groupValues[1]
            val ratio = contrast(hint, key)
            assertTrue("$look: hint #$hint on key #$key contrast $ratio (WCAG AA for small text: 4.5)", ratio >= 4.5)
        }
    }

    private fun contrast(a: String, b: String): Double {
        fun lum(hex: String): Double {
            val c = (0..2).map { hex.substring(it * 2, it * 2 + 2).toInt(16) / 255.0 }
                .map { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
            return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]
        }
        val (hi, lo) = listOf(lum(a), lum(b)).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    // ---- پ۱۲: saved texts and today's date ----

    private fun savedTexts() = MirzaSavedTextStore.get(context).also { MirzaSavedTextStore.awaitIdle() }

    /** پ۱۲: typing a saved shortcut offers its text in the bar; a tap writes the text in place of the shortcut. */
    @Test
    fun `a saved shortcut offers its text and a tap writes it in place of the shortcut`() {
        savedTexts().add("آدرس", "تهران، خیابان آزادی، پلاک ۱۰")
        kb.type("آدرس")
        val label = MirzaSavedTexts.label("تهران، خیابان آزادی، پلاک ۱۰", false)
        assertTrue("offered: ${kb.service.strip()}", label in kb.service.strip())
        assertTrue("the typed word stays first: ${kb.service.strip()}", kb.service.strip().first() == "آدرس")
        pickShown(label)
        assertEquals("تهران، خیابان آزادی، پلاک ۱۰ ", kb.field.value)
        kb.backspace()
        assertEquals("one backspace takes the text back out (پ۴ب)", "", kb.field.value)
    }

    /** پ۱۲: «امروز» offers today's Jalali date; Space keeps the word as typed (nothing is applied by itself). */
    @Test
    fun `«امروز» offers today's jalali date and space keeps the word`() {
        savedTexts()
        kb.type("امروز")
        assertTrue("date offered: ${kb.service.strip()}", "۵ آذر ۱۴۰۵" in kb.service.strip())
        kb.space()
        assertEquals("امروز ", kb.field.value)
        kb.type("امروز")
        pickShown("۱۴۰۵/۰۹/۰۵")
        kb.waitFor("numeric date written") { kb.field.value == "امروز ۱۴۰۵/۰۹/۰۵ " }
    }

    /** پ۱۲: a saved IBAN shows masked, is written whole, and is never learned or put in the app's reports. */
    @Test
    fun `a saved iban is masked in the bar, written whole and never learned or reported`() {
        savedTexts().add("شبا", iban)
        kb.type("شبا")
        val label = kb.service.strip().first { it.startsWith("••••") }
        assertEquals("••••9012", label)
        pickShown(label)
        assertEquals("$iban ", kb.field.value)
        kb.settle()
        assertFalse("not in the dictionaries", kb.service.knows(iban))
        assertFalse("not in the personal dictionary", kb.service.knows(iban.lowercase()))
        assertTrue("not in the reports: $breadcrumbs", breadcrumbs.none { "9012" in it || "IR05" in it })
    }

    /** A tap on the strip's item at [label]'s place, as the strip sends it: its position and its text. */
    private fun pickShown(label: String, nth: Int = 0) {
        val strip = kb.service.strip()
        val at = strip.indices.filter { strip[it] == label }.getOrNull(nth) ?: error("«$label» #$nth not in $strip")
        kb.service.pickSuggestionManually(at, strip[at])
        kb.idle()
    }

    private val passwordField get() = EditorInfo().apply { packageName = "com.example.bank"; inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD }

    /** Review of #85, finding 3: two saved texts with the same masked label each write their own text (by place, not by label). */
    @Test
    fun `two saved texts with the same masked label each write their own text`() {
        val other = "IR570550000000987654329012" // made up, valid check digits, same last four digits as [iban]
        savedTexts().add("شبا", iban)
        savedTexts().add("شبا", other)
        kb.type("شبا")
        assertEquals("both masked alike: ${kb.service.strip()}", 2, kb.service.strip().count { it == "••••9012" })
        pickShown("••••9012", nth = 1)
        assertEquals("$other ", kb.field.value)
        kb.backspace()
        kb.type("شبا")
        pickShown("••••9012", nth = 0)
        assertEquals("$iban ", kb.field.value)
    }

    /** Review of #85, finding 8: in a password field neither a saved text nor today's date is offered. */
    @Test
    fun `no saved text or date is offered in a password field`() {
        savedTexts().add("آدرس", "تهران، خیابان آزادی، پلاک ۱۰")
        kb.open(passwordField)
        kb.type("آدرس")
        assertTrue("no saved text: ${kb.service.strip()}", kb.service.strip().none { it.startsWith("تهران") })
        kb.space()
        kb.type("امروز")
        assertTrue("no date: ${kb.service.strip()}", kb.service.strip().none { "آذر" in it || "۱۴۰۵" in it })
    }

    /** Review of #85, finding 1: what is typed on the saved-texts page (an IBAN, an address) is never learned. */
    @Test
    fun `the saved texts page fields ask the keyboard to learn nothing`() {
        val page = Robolectric.buildActivity(MirzaSavedTextsActivity::class.java).setup().get()
        MirzaSavedTextStore.awaitIdle()
        val inputs = kb.views(page.window.decorView).filterIsInstance<EditText>()
        assertEquals(2, inputs.size)
        // Control: in an ordinary field a word picked as typed is learned (D2).
        kb.type("زکتپ")
        kb.pick("زکتپ")
        kb.settle()
        assertTrue("control: learned in an ordinary field", kb.service.knows("زکتپ"))
        for ((i, input) in inputs.withIndex()) {
            val info = EditorInfo()
            input.onCreateInputConnection(info)
            info.packageName = context.packageName
            assertTrue("field $i: no personalised learning", info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
            kb.open(info)
            assertTrue("field $i: the keyboard is private there", kb.service.isPrivateNow())
            val word = "ژپگچ$i"
            kb.type(word)
            kb.pick(word)
            kb.settle()
            assertFalse("field $i: «$word» not learned", kb.service.knows(word))
        }
        assertTrue("the text field asks for no suggestions", inputs[1].inputType and EditorInfo.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0)
        page.finish()
    }

    /** Review of #85, finding 4: a full list refuses a new text, says so, and keeps every text it had. */
    @Test
    fun `a full list refuses a new text and the page says so`() {
        val texts = savedTexts()
        for (i in 1..MirzaSavedTexts.MAX) texts.add("s$i", "t$i")
        val page = Robolectric.buildActivity(MirzaSavedTextsActivity::class.java).setup().get()
        MirzaSavedTextStore.awaitIdle()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val inputs = kb.views(page.window.decorView).filterIsInstance<EditText>()
        inputs[0].setText("تازه")
        inputs[1].setText("متن تازه")
        kb.tap(page.window.decorView, tr("افزودن", "Add"))
        assertEquals(MirzaSavedTexts.MAX, texts.all.size)
        assertEquals("the oldest is kept", "s1", texts.all.first().shortcut)
        assertTrue(texts.all.none { it.shortcut == "تازه" })
        assertEquals(MirzaSavedTextsActivity.fullMessage(), org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        assertEquals("the typed text stays in the field", "متن تازه", inputs[1].text.toString())
        page.finish()
    }

    /** پ۱۲: the texts are kept on the phone (no-backup folder) and the settings page adds and deletes them. */
    @Test
    fun `the settings page adds and deletes saved texts, kept on the phone`() {
        val page = Robolectric.buildActivity(MirzaSavedTextsActivity::class.java).setup().get()
        MirzaSavedTextStore.awaitIdle()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val inputs = kb.views(page.window.decorView).filterIsInstance<EditText>()
        assertEquals("shortcut and text", 2, inputs.size)
        inputs[0].setText("کد")
        inputs[1].setText("کدپستی ۱۲۳۴۵۶۷۸۹۰")
        kb.tap(page.window.decorView, tr("افزودن", "Add"))
        MirzaSavedTextStore.awaitIdle()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(listOf(SavedText("کد", "کدپستی ۱۲۳۴۵۶۷۸۹۰")), MirzaSavedTextStore.peek()!!.all)
        assertTrue(File(context.noBackupFilesDir, "mirza_saved_texts.txt").readText().contains("کدپستی"))
        kb.tap(page.window.decorView, tr("حذف کد", "Delete کد"))
        MirzaSavedTextStore.awaitIdle()
        assertTrue(MirzaSavedTextStore.peek()!!.isEmpty)
        page.finish()
        // The typing page of the settings opens it.
        val settings = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val typing = MirzaKeysSettings.sections(settings)[1].view!!
        assertTrue(kb.views(typing).any { it.contentDescription?.toString() == tr("متن‌های آماده", "Saved texts") })
    }
}
