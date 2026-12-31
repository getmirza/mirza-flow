package app.getmirza.keyboard.full

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.VoicePanel
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.dictionaries.SuggestionsProvider
import com.anysoftkeyboard.ime.AnySoftKeyboardSuggestions
import com.anysoftkeyboard.keyboards.Keyboard
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Feature guard G1 (owner, 25 Nov 2026: "write a test first for everything, so that later tasks do not break earlier
 * features"). One test per built spec row that had no test driving the real keyboard: the real service with key
 * presses on a fake field, its real views tapped, the real settings page and the real stores. Row ids are in each
 * test's comment; the map is keyboard/SPEC_TESTS.md.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaFeatureGuardTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val events = mutableListOf<String>()

    /** Typed word -> the word the keyboard writes on space (as in MirzaBackspaceTest). */
    private val corrections = mapOf("سلم" to "سلام")

    @Before
    fun setUp() {
        Monitoring.errors = object : Monitoring.ErrorSink {
            override fun setUser(id: String?) {}
            override fun setTag(key: String, value: String) {}
            override fun breadcrumb(category: String, message: String) { if (category == "action") events += message }
        }
        Keyboard.sMirzaNumberRowShown = true // as the app reads it at start (MirzaNumberRow.load), default on
        // The top bar is counted button by button; on an occasion day its chip would be there too (spec ه۳).
        MirzaOccasions.set(context, false)
        kb.start(corrections)
    }

    @After
    fun tearDown() {
        kb.stop()
        Keyboard.sMirzaNumberRowShown = true
        Monitoring.errors = null
        SuggestionsProvider.sMirzaPrebuiltNextWords = null
    }

    private fun rows(): List<List<Keyboard.Key>> =
        kb.service.keys().keys.groupBy { it.y }.toSortedMap().values.map { row -> row.sortedBy { it.x } }

    private fun codes(row: List<Keyboard.Key>) = row.map { it.primaryCode }
    private fun allCodes(): Set<Int> = kb.service.keys().keys.flatMap { key ->
        (0 until key.codesCount).flatMap { listOf(key.getCodeAtIndex(it, false), key.getCodeAtIndex(it, true)) } +
            key.popupCharacters?.toString().orEmpty().codePoints().toArray().toList()
    }.toSet()

    private fun key(code: Int) = kb.service.keys().keys.first { it.primaryCode == code }
    private fun locale() = kb.service.keys().defaultDictionaryLocale.orEmpty()

    // ---- پ۱, ظ۶, م۳, م۴: the Persian keys as the keyboard loads them ----

    /** پ۱ (owner, 22 Nov: Samsung's Persian layout), ظ۶, م۳, م۴: rows, long-press letters, number row, bottom row. */
    @Test
    fun `the persian keys the keyboard shows are samsung's rows, long-press letters and number row`() {
        assertTrue("opens in Persian: ${locale()}", locale().startsWith("fa"))
        val rows = rows()
        assertEquals("number row, three letter rows, bottom row", 5, rows.size)
        assertEquals("۱۲۳۴۵۶۷۸۹۰".map { it.code }, codes(rows[0]))
        // B1 (spec ع۱): in an ordinary Persian text field the row also shows and types the Persian digits.
        assertEquals("۱۲۳۴۵۶۷۸۹۰", rows[0].joinToString("") { it.label.toString() })
        // Left to right on screen; read right to left: چ ج ح خ ه ع ف ق ث ص / پ م ن ت ا ل ب ی س ش / گ ک و د ر ز ط.
        assertEquals("صثقفعهخحجچ".map { it.code }, codes(rows[1]))
        assertEquals("شسیبلاتنمپ".map { it.code }, codes(rows[2]))
        assertEquals(listOf(KeyCodes.SHIFT) + "طزردوکگ".map { it.code } + KeyCodes.DELETE, codes(rows[3]))
        // م۳ (owner, 4 Dec: the comma and the language key swapped): symbols, comma, language, space, half-space, period, enter.
        assertEquals(listOf(KeyCodes.MODE_SYMBOLS, '،'.code, KeyCodes.MODE_ALPHABET, KeyCodes.SPACE, 0x200C, '.'.code, KeyCodes.ENTER), codes(rows[4]))
        // Rarer letters on a long press, with the second letter shown on the key (م۴).
        for ((letter, rare) in listOf('ع' to 'غ', 'ص' to 'ض', 'ا' to 'آ', 'ی' to 'ئ', 'د' to 'ذ', 'ز' to 'ژ', 'ط' to 'ظ')) {
            assertTrue("$letter holds $rare", key(letter.code).popupCharacters?.toString().orEmpty().contains(rare))
            assertEquals("$letter shows $rare", rare.toString(), (key(letter.code) as com.anysoftkeyboard.keyboards.AnyKeyboard.AnyKey).hintLabel?.toString())
        }
        // ظ۶: the letter rows are as tall as each other, no two keys touch. Owner, 4 Dec: the number row and the space row
        // are shorter than the letters (Samsung's proportions), so they are not held to the letters' height.
        val height = rows[1][0].height
        for (row in rows.subList(1, 4)) for (k in row) assertEquals("key ${k.primaryCode} height", height, k.height)
        assertTrue("number row shorter than the letters", rows[0][0].height < height)
        assertTrue("space row shorter than the letters", rows[4][0].height < height)
        for (row in rows) row.zipWithNext().forEach { (a, b) -> assertTrue("keys ${a.primaryCode} and ${b.primaryCode} touch", b.x > a.x + a.width) }
        // Every letter key types its letter.
        for (row in rows.subList(1, 4)) for (k in row) if (k.primaryCode > 0) kb.press(k.primaryCode)
        assertEquals("صثقفعهخحجچشسیبلاتنمپطزردوکگ", kb.field.value)
    }

    /** پ۱ and the owner's Persian weaknesses (24 Nov): no key, long press or shifted key types Arabic «ي ى ك». */
    @Test
    fun `no persian key, long press or shift types arabic yeh or kaf`() {
        val reachable = allCodes()
        for (arabic in listOf(0x64A, 0x649, 0x643)) assertFalse("U+${arabic.toString(16)} on the Persian keys", arabic in reachable)
        kb.type("یک")
        assertEquals("ی".plus("ک"), kb.field.value)
        assertEquals(listOf(0x6CC, 0x6A9), kb.field.value.map { it.code })
    }

    /** پ۱, ظ۹: the language key goes Persian → English → Arabic «العربية» → Persian, and each types its letters. */
    @Test
    fun `the language key brings english, then arabic named in arabic, then persian again`() {
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue("English: ${locale()}", locale().startsWith("en"))
        kb.type("hi")
        assertEquals("hi", kb.field.value)
        kb.space()
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue("Arabic: ${locale()}", locale().startsWith("ar"))
        assertEquals("العربية", kb.service.keys().keyboardName.toString())
        kb.type("من")
        assertEquals("hi من", kb.field.value)
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue("back to Persian: ${locale()}", locale().startsWith("fa"))
    }

    // ---- پ۲, ظ۲, ظ۷: three suggestions and five buttons ----

    /** پ۲ (owner, 22 Nov: only 3 suggestions): the shipped table has 5 words after «سلام»; the real strip shows 3. */
    @Test
    fun `the strip shows exactly three suggestions, the mic stays, and an empty field shows the buttons again`() {
        val table = MirzaNextWords.parse(File("src/main/assets/persian_nextwords.tsv").readText())
        assertEquals("the table offers five after «سلام»", 5, table["سلام"].orEmpty().size)
        SuggestionsProvider.sMirzaPrebuiltNextWords = MirzaNextWords.Table(table)
        kb.type("سلام")
        kb.space()
        assertEquals("strip: ${kb.service.strip()}", 3, kb.service.strip().size)
        val bar = kb.topBar.view
        // Owner, 26 Nov: a toggle at the bar's start edge gives the tools while typing; the microphone stays reachable.
        assertEquals("over the suggestions: the toggle to the tools and the microphone", setOf(tr("حالت صوتی", "Voice mode"), tr("ابزارها", "Tools")), kb.buttons(bar).map(kb::name).toSet())
        repeat(5) { kb.backspace() }
        assertEquals("", kb.field.value)
        assertEquals("the buttons are back", 5, kb.buttons(bar).size)
    }

    /**
     * پ۲, ظ۲, ظ۷, ا۵ (owner, 22 Nov: 5 buttons; 24 Nov: «میرزا» in settings' place, settings in «بیشتر»): the real top
     * bar shows five named buttons, «بیشتر» holds the rest, each works, and the microphone is in its corner throughout.
     */
    @Test
    fun `the top bar shows five buttons and «بیشتر» holds the rest, the microphone always in its corner`() {
        val bar = kb.topBar.view
        val mic = tr("حالت صوتی", "Voice mode")
        val five = listOf(tr("ایموجی", "Emoji"), tr("کلیپ‌بورد", "Clipboard"), tr("هوش مصنوعی میرزا", "Mirza AI"), tr("بیشتر", "More"), mic)
        assertEquals(five.toSet(), kb.buttons(bar).map(kb::name).toSet())
        assertEquals(5, kb.buttons(bar).size)
        bar.measure(View.MeasureSpec.makeMeasureSpec(411, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(46, View.MeasureSpec.EXACTLY))
        bar.layout(0, 0, 411, 46)
        val micView = kb.buttons(bar).single { kb.name(it) == mic }
        assertEquals("microphone in the right corner", 411, micView.right)
        for (b in kb.buttons(bar)) assertTrue("${kb.name(b)} fills the bar's height, its icon centred", b.height == 46 && (b as ImageView).scaleType == ImageView.ScaleType.CENTER)

        kb.tap(bar, tr("بیشتر", "More"))
        val more = listOf(tr("یک‌دستی", "1-hand"), tr("برگرد", "Undo"), tr("دوباره", "Redo"), tr("خصوصی", "Private"), tr("انتخاب", "Select"), tr("صفحه‌ی کد", "Code page"), tr("شعر و پیام", "Verses"), tr("تازه‌ها", "New"), MirzaDiagReportActivity.TITLE, tr("تنظیمات", "Settings"))
        assertEquals((more + tr("بستن", "Close") + mic).toSet(), kb.buttons(bar).map(kb::name).toSet())
        kb.tap(bar, tr("خصوصی", "Private"))
        assertTrue("private mode on", kb.service.isPrivateNow())
        assertEquals("«بیشتر» closes after a choice, and the bar says private mode is on", setOf(MirzaPrivateBar.TURN_OFF, tr("ابزارها", "Tools"), mic), kb.buttons(bar).map(kb::name).toSet())
        kb.tap(bar, tr("ابزارها", "Tools"))
        kb.tap(bar, tr("بیشتر", "More"))
        kb.tap(bar, tr("تنظیمات", "Settings"))
        assertEquals("Mirza's settings open", VoicePanel.ACTION_SETTINGS, shadowOf(context as android.app.Application).nextStartedActivity?.action)
        kb.tap(bar, tr("هوش مصنوعی میرزا", "Mirza AI"))
        assertTrue("microphone beside the «میرزا» row", kb.buttons(bar).any { kb.name(it) == mic })
    }

    /** ظ۴, ظ۵: in the real bar only the microphone has Mirza's blue; the others have the icon grey. */
    @Test
    fun `only the microphone in the real top bar is coloured`() {
        val palette = if (MirzaFullKeyboardApp.isDarkLook(context)) TopBarPalette.DARK else TopBarPalette.LIGHT
        val bar = kb.topBar.view
        for (b in kb.buttons(bar)) {
            val tint = if (kb.name(b) == tr("حالت صوتی", "Voice mode")) palette.accent else palette.icon
            assertEquals(kb.name(b), PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_ATOP), (b as ImageView).colorFilter)
            assertTrue("${kb.name(b)} has an icon", b.drawable != null)
        }
    }

    // ---- ص۱, ظ۲, ظ۳: voice first, the last mode remembered, one tap each way, one frame ----

    /** ص۱ (owner, 24 Nov), ظ۲: the first open is voice; one tap to keys and one back; the next start keeps the last. */
    @Test
    fun `the first open is voice, one tap switches each way, and a new start opens in the last mode`() {
        assertEquals("first open: voice", View.VISIBLE, kb.voiceView.visibility)
        assertEquals(View.INVISIBLE, kb.keysView.visibility)
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        assertEquals("keys after one tap", View.VISIBLE, kb.keysView.visibility)
        assertEquals(View.GONE, kb.voiceView.visibility)
        kb.reopen()
        assertEquals("the next field keeps the keys", View.VISIBLE, kb.keysView.visibility)
        kb.start(corrections) // a new keyboard process
        assertEquals("a new start keeps the keys", View.VISIBLE, kb.keysView.visibility)
        kb.tap(kb.topBar.view, tr("حالت صوتی", "Voice mode"))
        assertEquals("voice after one tap on the microphone", View.VISIBLE, kb.voiceView.visibility)
        assertEquals(View.INVISIBLE, kb.keysView.visibility)
        kb.start(corrections)
        assertEquals("a new start keeps voice", View.VISIBLE, kb.voiceView.visibility)
    }

    @Test
    fun `opening in keys defers building the voice controls until the mic is tapped`() {
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.start(corrections)
        val keyboard = tr("صفحه‌کلید", "Keyboard")
        assertEquals("the voice controls are not built on this open", 0, (kb.voiceView as ViewGroup).childCount)

        kb.tap(kb.topBar.view, tr("حالت صوتی", "Voice mode"))
        assertTrue("the first switch builds usable controls", kb.buttons(kb.voiceView).any { kb.name(it) == keyboard })
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        assertEquals(View.VISIBLE, kb.keysView.visibility)
    }

    /** ظ۳ (owner, 24 Nov: one fixed frame): in the real keyboard the voice screen is exactly the keys' height. */
    @Test
    fun `in the real keyboard the voice screen fills the keys frame and switching keeps the height`() {
        val root = kb.voiceView.parent as FrameLayout
        fun measure(): Int {
            root.measure(View.MeasureSpec.makeMeasureSpec(411, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(891, View.MeasureSpec.AT_MOST))
            root.layout(0, 0, 411, root.measuredHeight)
            return root.measuredHeight
        }
        val voiceHeight = measure()
        assertTrue("keys laid out under the voice screen: ${kb.keysView.height}", kb.keysView.height > 200)
        assertEquals("voice fills the keys' frame", kb.keysView.height, kb.voiceView.height)
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        assertEquals("same height with the keys", voiceHeight, measure())
    }

    // ---- پ۳, پ۵: half-space and next words with the shipped tables ----

    /** پ۳, ب۲: the shipped half-space table writes «می‌روم» and «کتاب‌ها» on space; one backspace gives the typed word. */
    @Test
    fun `the shipped half-space table writes the half-space on space`() {
        AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter = null
        MirzaHalfSpace.install(context)
        kb.waitFor("half-space table") { AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter != null }
        kb.reopen()
        kb.type("میروم")
        kb.space()
        kb.type("کتابها")
        kb.space()
        assertEquals("می‌روم کتاب‌ها ", kb.field.value)
    }

    /** پ۵ (owner, 24 Nov: next-word suggestions): after «سلام» and space the strip offers the shipped table's words. */
    @Test
    fun `after a word and space the strip offers the shipped next words`() {
        val table = MirzaNextWords.parse(File("src/main/assets/persian_nextwords.tsv").readText())
        SuggestionsProvider.sMirzaPrebuiltNextWords = MirzaNextWords.Table(table)
        kb.type("سلام")
        kb.space()
        val strip = kb.service.strip()
        assertTrue("strip after «سلام»: $strip", strip.isNotEmpty() && strip.size <= 3 && strip.all { it in table["سلام"].orEmpty() })
        kb.pick(strip[0])
        assertEquals("سلام ${strip[0]} ", kb.field.value)
    }

    // ---- م۱: the Persian symbols pages ----

    /**
     * م۱ (owner, 24 Nov, Samsung's pages 1/2 and 2/2): «﷼ ٪ ؛ ، ؟» and one digit shape on each page; «اب» back. Since
     * 29 Nov (ع۶) page 1 has the digits the letters do not: English with the default Persian letters' digits.
     */
    @Test
    fun `the symbols key opens the two persian symbols pages and «اب» comes back`() {
        kb.press(KeyCodes.MODE_SYMBOLS)
        val page1 = allCodes()
        for (c in "1234567890﷼٪؛،؟") assertTrue("page 1 has $c", c.code in page1)
        assertEquals("page 1 starts with the Latin digits", "1234567890".map { it.code }, codes(rows()[0]))
        kb.press('؟'.code)
        kb.press('﷼'.code)
        assertEquals("؟﷼", kb.field.value)
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertEquals("page 2 starts with the Persian digits", "۱۲۳۴۵۶۷۸۹۰".map { it.code }, codes(rows()[0]))
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        assertTrue("back to the Persian letters", locale().startsWith("fa") && 'ص'.code in allCodes())
        kb.type("م")
        assertEquals("؟﷼م", kb.field.value)
    }

    // ---- The emoji page ----

    /** Owner, 24 Nov ("the emoji need work"): the real emoji page writes an emoji, remembers it first, «اب» goes back. */
    @Test
    fun `the emoji page writes an emoji, keeps it first among the recent ones, and «اب» goes back`() {
        // The shipped list. On a phone MirzaEmoji.groups also drops the emoji the phone cannot draw; the build
        // machine draws none, so the list is given as read, before that filter.
        MirzaEmoji::class.java.getDeclaredField("groups").apply { isAccessible = true }
            .set(MirzaEmoji, MirzaEmoji.parse(File("src/main/assets/emoji.tsv").readText()))
        val bar = kb.topBar.view
        kb.tap(bar, tr("ایموجی", "Emoji"))
        val page = kb.emojiPanel
        assertTrue("emoji page open", page.isShowing)
        val grid = kb.views(page.view).filterIsInstance<GridView>().single()
        kb.waitFor("emoji listed") { grid.adapter.count > 50 }
        val emoji = grid.adapter.getItem(3) as String
        grid.performItemClick(grid, 3, 3)
        kb.idle()
        assertEquals(emoji, kb.field.value)
        kb.tap(page.view, tr("صفحه‌کلید", "Keyboard"))
        assertFalse("«اب» goes back to the keys", page.isShowing)
        kb.tap(bar, tr("ایموجی", "Emoji"))
        kb.waitFor("recent first") { grid.adapter.count > 0 && grid.adapter.getItem(0) == emoji }
        kb.backspace()
    }

    /**
     * Owner, 14 Dec 2026: an «ایرانی» tab of Iranian-culture emoji. Standard Unicode only (each one is also in a Unicode
     * group, so the receiver's own font draws it), none of the left-out ones, and a tap writes it as text.
     */
    @Test
    fun `the «ایرانی» tab lists standard emoji and a tap writes one`() {
        val shipped = MirzaEmoji.parse(File("src/main/assets/emoji.tsv").readText())
        val iranian = shipped.getValue(MirzaEmoji.IRANIAN)
        val unicode = shipped.filterKeys { it != MirzaEmoji.IRANIAN }.values.flatten().toSet()
        assertTrue("about one hundred and thirty: ${iranian.size}", iranian.size in 100..160)
        assertEquals("no repeats", iranian.size, iranian.toSet().size)
        assertEquals("all standard Unicode", emptyList<String>(), iranian.filter { it !in unicode })
        for (left in listOf("🍷", "🍺", "🐷", "👍", "👌")) assertFalse("$left left out", left in iranian)
        assertEquals("second tab, after the recent ones", MirzaEmoji.IRANIAN, MirzaEmoji.TABS[1].first)
        MirzaEmoji::class.java.getDeclaredField("groups").apply { isAccessible = true }.set(MirzaEmoji, shipped)
        kb.tap(kb.topBar.view, tr("ایموجی", "Emoji"))
        val page = kb.emojiPanel
        val grid = kb.views(page.view).filterIsInstance<GridView>().single()
        // The emoji load on their own thread and then open the first tab; a tap before that would be undone.
        kb.waitFor("emoji loaded") { grid.adapter.count > 0 }
        kb.tap(page.view, "ایرانی")
        kb.waitFor("iranian listed") { grid.adapter.count == iranian.size }
        assertEquals(iranian.first(), grid.adapter.getItem(0))
        grid.performItemClick(grid, 0, 0)
        kb.idle()
        assertEquals(iranian.first(), kb.field.value)
        kb.tap(page.view, tr("صفحه‌کلید", "Keyboard"))
    }

    /** An old phone that cannot draw an emoji (an empty box) does not list it, in the «ایرانی» tab as in the others. */
    @Test
    fun `emoji the phone cannot draw are left out of every tab`() {
        MirzaEmoji::class.java.getDeclaredField("groups").apply { isAccessible = true }.set(MirzaEmoji, null)
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val paint = android.graphics.Paint()
        val groups = MirzaEmoji.groups(context)
        assertTrue("the tab is read", MirzaEmoji.IRANIAN in groups)
        for ((key, list) in groups) assertTrue("$key: only drawable", list.all { paint.hasGlyph(it) })
        MirzaEmoji::class.java.getDeclaredField("groups").apply { isAccessible = true }.set(MirzaEmoji, null)
    }

    // ---- ب۶, ا۱: the «میرزا» row and its states ----

    /** ب۶, ا۱ (owner, 24 Nov): signed out the row offers «ورود»; in private mode «مرتب کن» sends nothing; text kept. */
    @Test
    fun `the «میرزا» row offers sign-in when signed out, refuses in private mode, and never loses the text`() {
        val bar = kb.topBar.view
        kb.type("سلام")
        kb.space()
        kb.tap(bar, tr("هوش مصنوعی میرزا", "Mirza AI"))
        val status = { kb.views(bar).filterIsInstance<TextView>().map { it.text.toString() } }
        assertTrue("signed out: ${status()}", ServerActionState.messageOf(ServerActionState.Outcome.SIGNED_OUT) in status())
        assertTrue("«ورود» offered", kb.buttons(bar).any { kb.name(it) == ServerActionState.Button.SIGN_IN.label })
        assertEquals("سلام ", kb.field.value)
        kb.tap(bar, tr("بستن", "Close"))
        assertEquals("closed: the five buttons", 5, kb.buttons(bar).size)
        kb.service.privateMode(true)
        kb.tap(bar, tr("ابزارها", "Tools")) // the private line stands in the tools' place
        kb.tap(bar, tr("هوش مصنوعی میرزا", "Mirza AI"))
        kb.tap(bar, tr("مرتب کن", "Tidy"))
        assertTrue("private: ${status()}", ServerActionState.messageOf(ServerActionState.Outcome.PRIVATE_MODE) in status())
        assertEquals("سلام ", kb.field.value)
        kb.tap(bar, tr("بستن", "Close"))
        kb.service.privateMode(false)
        kb.tap(bar, tr("هوش مصنوعی میرزا", "Mirza AI"))
        kb.tap(bar, ServerActionState.Button.SIGN_IN.label)
        assertEquals("«ورود» opens Mirza's account page", VoicePanel.ACTION_SETTINGS, shadowOf(context as android.app.Application).nextStartedActivity?.action)
        assertTrue("events: $events", events.any { it.startsWith("keyboard_ai ") } && events.contains("keyboard_ai_sign_in"))
        assertTrue("no text in the events: $events", events.none { it.contains("سلام") })
    }

    // ---- Settings: sections, number row, auto-correct ----

    private fun settings(): List<app.getmirza.qalam.SettingsSection> =
        MirzaKeysSettings.sections(Robolectric.buildActivity(Activity::class.java).setup().get())

    /** Owner, 24 Nov (two levels like Samsung's and SwiftKey's): the keyboard's settings pages, each with its rows. */
    @Test
    fun `the settings have the languages, typing, layout, sound and licences pages`() {
        val sections = settings()
        assertEquals(
            listOf(tr("زبان‌ها", "Languages"), tr("تایپ", "Typing"), tr("چیدمان و کلیدها", "Layout and keys"), tr("صدا و لرزش", "Sound and vibration")),
            sections.take(4).map { it.title },
        )
        // Spec ا۲ (owner's spec, 3 Azar): «حریم خصوصی» is its own page, before the licences.
        // Owner, 14 Dec 2026: «ارسال گزارش مشکل» after it.
        // Owner, 15 Dec 2026: «مدل‌های میرزا» after the sound page.
        // Owner, 29 Dec 2026: «به میرزا امتیاز بدهید» after the privacy page.
        // Owner, 31 Dec 2026: «تازه‌ها» after the report.
        assertEquals(10, sections.size)
        assertEquals(MirzaWhatsNew.TITLE, sections[8].title)
        assertEquals(tr("مدل‌های میرزا", "Mirza's models"), sections[4].title)
        assertEquals(MirzaPrivacyPage.TITLE, sections[5].title)
        assertEquals(MirzaRatingPolicy.rowTitle(), sections[6].title)
        assertEquals(MirzaDiagReportActivity.TITLE, sections[7].title)
        fun rows(i: Int) = kb.views(sections[i].view!!).mapNotNull { it.contentDescription?.toString() }
        assertTrue(rows(0).containsAll(listOf("فارسی", "انگلیسی", "عربی")))
        assertTrue(rows(1).containsAll(listOf(tr("تایپ کشیدنی", "Swipe typing"), tr("پیشنهاد کلمه", "Word suggestions"), tr("اصلاح خودکار", "Auto-correct"), tr("سابقه‌ی کلیپ‌بورد", "Clipboard history"))))
        assertTrue(rows(2).containsAll(listOf(tr("نمایش حرف بالای کلید", "Show letter above key")) + MirzaLetterDigits.ORDER.map { tr(it.fa, it.en) }))
        assertTrue(rows(3).containsAll(listOf(tr("لرزش هنگام زدن کلید", "Vibrate on key press"), tr("صدای کلید", "Key sound"))))
    }

    /**
     * Owner, 24 Nov («ردیف عدد»): the real setting takes the number row off the Persian keys at the next open; on puts it
     * back. Since 17 Dec 2026 it is the «بدون ردیف عدد» choice of «عددها».
     */
    @Test
    fun `the number row setting takes the persian number row off and puts it back`() {
        assertEquals(5, rows().size)
        var choice = MirzaLetterDigits.Choice.NO_ROW
        fun flip() {
            val page = settings()[2].view!!
            kb.views(page).first { it.contentDescription == tr(choice.fa, choice.en) }.performClick()
            choice = MirzaLetterDigits.Choice.PERSIAN
            kb.settle()
            kb.closeAndOpen() // the settings page is open while the keyboard is closed
        }
        flip()
        assertFalse("no Persian digits on the letters", '۱'.code in codes(rows().flatten()))
        assertEquals(4, rows().size)
        flip()
        assertEquals("number row back", "۱۲۳۴۵۶۷۸۹۰".map { it.code }, codes(rows()[0]))
    }

    /** Owner, 24 Nov («اصلاح خودکار»): with the real setting off, space keeps the typed word. */
    @Test
    fun `with the auto-correct setting off space keeps the typed word`() {
        kb.type("سلم")
        kb.space()
        assertEquals("on by default", "سلام ", kb.field.value)
        val page = settings()[1].view!!
        kb.views(page).first { it.contentDescription == tr("اصلاح خودکار", "Auto-correct") }.performClick()
        kb.settle()
        kb.closeAndOpen()
        kb.type("سلم")
        kb.space()
        assertEquals("سلام سلم ", kb.field.value)
    }

    // ---- User words: the personal dictionary page and its storage ----

    /** Owner, 24 Nov («فرهنگ واژهٔ شخصی»): a word added on the real page is kept on the phone and can be deleted. */
    @Test
    fun `a word added to the personal dictionary stays after the page reopens and can be deleted`() {
        val word = "میرزاگرام"
        fun open() = Robolectric.buildActivity(MirzaUserWordsActivity::class.java).setup()
        fun listed(a: Activity) = kb.views(a.window.decorView).filterIsInstance<TextView>().any { it.text.toString() == word }
        var page = open()
        kb.views(page.get().window.decorView).filterIsInstance<EditText>().single().setText(word)
        kb.views(page.get().window.decorView).first { it.isClickable && kb.name(it) == tr("افزودن", "Add") }.performClick()
        kb.waitFor("listed") { shadowOf(android.os.Looper.getMainLooper()).idle(); listed(page.get()) }
        page.pause().stop().destroy()
        page = open()
        kb.waitFor("listed after reopening") { shadowOf(android.os.Looper.getMainLooper()).idle(); listed(page.get()) }
        kb.views(page.get().window.decorView).first { it.contentDescription == tr("حذف $word", "Delete $word") }.performClick()
        kb.waitFor("deleted") { shadowOf(android.os.Looper.getMainLooper()).idle(); !listed(page.get()) }
        page.pause().stop().destroy()
        page = open()
        Thread.sleep(300)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertFalse("stays deleted", listed(page.get()))
    }

    // ---- Usage events carry no text ----

    /** Plan rule 12, spec ا۳: typing, picking, pasting, the «میرزا» row and switching send counts, never the text. */
    @Test
    fun `usage events from typing, pasting, the «میرزا» row and switching carry no text`() {
        val words = listOf("سلام", "خوبی", "رمزمن", "کپی‌شده")
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.type("سلم")
        kb.space()
        kb.type("خو")
        kb.pick("خوبی")
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("", "متن کپی‌شده"))
        kb.idle()
        kb.buttons(kb.topBar.view).first { kb.name(it).startsWith("چسباندن") }.performClick()
        kb.idle()
        assertTrue(kb.field.value.endsWith("متن کپی‌شده"))
        kb.tap(kb.topBar.view, tr("کلیپ‌بورد", "Clipboard"))
        kb.tap(kb.topBar.view, tr("هوش مصنوعی میرزا", "Mirza AI"))
        kb.tap(kb.topBar.view, tr("حالت صوتی", "Voice mode"))
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue("some events were sent: $events", events.isNotEmpty())
        for (e in events) for (w in words) assertFalse("«$w» in event «$e»", e.contains(w))
    }

    // ---- G1 spot check: rows whose mapped tests read source files or constants, now driven for real ----

    /**
     * پ۳ (spec: completion before the word ends; weakness ۶: the engine cannot complete across a half-space): with the
     * shipped word list, the real strip offers «می‌خوام» for «میخو»; a pick writes it. «کتابه» is itself a listed
     * word, so the spec's own example is left to A4 (see SPEC_TESTS.md).
     */
    @Test
    fun `unfinished letters bring the half-space word into the strip and a pick writes it`() {
        AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter = null
        MirzaTypoFix.install(context)
        MirzaHalfSpace.install(context)
        kb.waitFor("dictionaries") { MirzaTypoFix.fixer != null && AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter != null }
        kb.reopen()
        val want = "می‌خوام"
        kb.type("میخو")
        assertTrue("strip after «میخو»: ${kb.service.strip()}", want in kb.service.strip())
        kb.pick(want)
        assertEquals("$want ", kb.field.value)
    }

    private fun slide(from: Int, left: Boolean) {
        kb.service.onFirstDownKey(from)
        if (left) kb.service.onSwipeLeft(false) else kb.service.onSwipeRight(false)
        kb.idle()
    }

    /** پ۸ (the engine's backspace gesture): a slide on backspace deletes the last word and leaves the rest. */
    @Test
    fun `a slide on backspace deletes the last word`() {
        kb.type("سلام")
        kb.space()
        kb.type("من")
        slide(KeyCodes.DELETE, left = true)
        assertEquals("the word «من» is gone", "سلام ", kb.field.value)
    }

    /**
     * پ۸ (Mirza's own defaults, mirza/src/full/res/values/strings.xml: «Gboard-style cursor control when swiping
     * left/right on the spacebar»): a slide on the space bar sends the cursor keys, and the keys stay on the letters.
     */
    @Test
    fun `a slide on the space bar sends the cursor keys`() {
        kb.type("سلام")
        slide(KeyCodes.SPACE, left = true)
        slide(KeyCodes.SPACE, left = false)
        assertEquals(listOf(android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT), kb.field.sentKeys)
        assertEquals("سلام", kb.field.value)
        assertTrue("still the Persian letters: ${locale()}", locale().startsWith("fa") && 'ص'.code in allCodes())
    }

    /** ظ۵: the real top bar shows the icons of Mirza's design system (Solar), and the microphone is the thin outline one. */
    @Test
    fun `the real top bar draws mirza's design-system icons`() {
        val expected = mapOf(
            tr("ایموجی", "Emoji") to app.getmirza.keyboard.R.drawable.sol_emoji,
            tr("کلیپ‌بورد", "Clipboard") to app.getmirza.dictation.R.drawable.sol_copy,
            tr("هوش مصنوعی میرزا", "Mirza AI") to app.getmirza.dictation.R.drawable.sol_sparkles,
            tr("بیشتر", "More") to app.getmirza.dictation.R.drawable.sol_more,
            tr("حالت صوتی", "Voice mode") to app.getmirza.keyboard.R.drawable.mirza_mic_line,
        )
        val shown = kb.buttons(kb.topBar.view).associate { kb.name(it) to shadowOf((it as ImageView).drawable).createdFromResId }
        assertEquals(expected, shown)
    }

    /** ظ۹ (owner, 22 Nov): the real Arabic keys are drawn in Noto Sans Arabic; Persian and English use Vazirmatn (owner, 4 Dec). */
    @Test
    fun `the arabic keys are drawn in their own typeface and persian keys in mirza's`() {
        val view = kb.service.inputView as com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
        fun typeface() = com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase::class.java
            .getDeclaredField("mCustomRegularTypeface").apply { isAccessible = true }.get(view)
        val persian = androidx.core.content.res.ResourcesCompat.getFont(context, app.getmirza.keyboard.R.font.vazirmatn_regular)
        val arabic = androidx.core.content.res.ResourcesCompat.getFont(context, app.getmirza.keyboard.R.font.noto_sans_arabic_medium)
        assertTrue("two typefaces load", persian != null && arabic != null && persian !== arabic)
        assertTrue("Persian keys: Vazirmatn", typeface() === persian)
        kb.press(KeyCodes.MODE_ALPHABET) // English
        assertTrue("English keys: Vazirmatn", typeface() === persian)
        kb.press(KeyCodes.MODE_ALPHABET) // Arabic
        assertTrue("Arabic: ${locale()}", locale().startsWith("ar"))
        assertTrue("Arabic keys: Noto Sans Arabic", typeface() === arabic)
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue("Persian again: Vazirmatn", typeface() === persian)
    }

    /**
     * ظ۱۰: the app as Android reads it (merged manifest and resources): its id and its name. Owner, 28 Nov: one product,
     * «کیبورد صوتی میرزا» (Mirza Voice Keyboard), on app.getmirza.keyboard; no separate «full keyboard» any more.
     * Owner, 1 Dec: the name is «کیبورد صوتی فارسی میرزا» (also in Android's microphone question, which shows the app's
     * name); the home-screen icon keeps the short name.
     */
    @Test
    fun `the app and its keyboard are app getmirza keyboard named mirza persian voice keyboard`() {
        // Owner, 27 Nov: one keyboard app; it takes the voice keyboard's id (MirzaOneAppTest).
        assertEquals("app.getmirza.keyboard", context.packageName)
        val ime = context.packageManager.getServiceInfo(android.content.ComponentName(context, app.getmirza.qalam.FlowKeyboardService::class.java), 0)
        val imeLabel = if (ime.labelRes != 0) ime.labelRes else context.applicationInfo.labelRes
        val launcher = context.packageManager.getActivityInfo(android.content.ComponentName(context, app.getmirza.keyboard.KeyboardActivity::class.java), 0)
        for ((language, name, short) in listOf(
            Triple("fa", "کیبورد صوتی فارسی میرزا", "کیبورد صوتی میرزا"),
            Triple("en", "کیبورد صوتی فارسی میرزا", "کیبورد صوتی میرزا"),
        )) {
            val config = android.content.res.Configuration(context.resources.configuration).apply { setLocale(java.util.Locale(language)) }
            val res = context.createConfigurationContext(config).resources
            assertEquals("$language app name", name, res.getString(context.applicationInfo.labelRes))
            assertEquals("$language keyboard name", name, res.getString(imeLabel))
            assertEquals("$language home-screen name", short, res.getString(launcher.labelRes))
        }
    }

    /** م۸ (height setting): «بلند» on the real settings page makes the keys taller at the next open, «کوتاه» shorter. */
    @Test
    fun `the keyboard height setting makes the keys taller and shorter`() {
        val normal = rows()[1][0].height
        fun choose(choice: String): Int {
            val page = settings()[2].view!!
            kb.views(page).filterIsInstance<TextView>().first { it.text.toString() == choice }.performClick()
            kb.settle()
            kb.closeAndOpen()
            return rows()[1][0].height
        }
        val tall = choose(tr("بلند", "Tall"))
        assertTrue("tall $tall > normal $normal", tall > normal)
        val short = choose(tr("کوتاه", "Short"))
        assertTrue("short $short < normal $normal", short < normal)
        assertEquals("normal again", normal, choose(tr("معمولی", "Normal")))
    }

    /**
     * ص۳, ص۴ (owner, 24 Nov: «مرتب کن» and «برگردان»): signed in and online, «مرتب کن» sends the field's text and writes
     * the server's tidy text; «برگردان» puts the typed text back. A local server stands in for Mirza's.
     */
    @Test
    fun `«مرتب کن» writes the server's tidy text and «برگردان» puts the typed text back`() {
        val tidy = "سلام، خوبی؟"
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/dictation/cleanup") { ex ->
            asked += org.json.JSONObject(ex.requestBody.readBytes().toString(Charsets.UTF_8)).getString("text")
            val answer = org.json.JSONObject().put("text", tidy).put("uid", "t1").toString().toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, answer.size.toLong())
            ex.responseBody.use { it.write(answer) }
        }
        server.start()
        try {
            val prefs = app.getmirza.qalam.Prefs(context)
            prefs.apiBase = "http://127.0.0.1:${server.address.port}"
            fun b64(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
            prefs.accessToken = b64("""{"alg":"none"}""") + "." + b64("""{"sub":"u","exp":${System.currentTimeMillis() / 1000 + 3600}}""") + ".sig"
            val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
            val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
            shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
            shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)

            kb.type("سلام")
            kb.space()
            kb.type("خوبی")
            kb.space() // a finished word: the bar shows its buttons again, not suggestions
            val typed = kb.field.value
            val bar = kb.topBar.view
            val status = { kb.views(bar).filterIsInstance<TextView>().map { it.text.toString() } }
            kb.tap(bar, tr("هوش مصنوعی میرزا", "Mirza AI"))
            kb.tap(bar, tr("مرتب کن", "Tidy"))
            kb.waitFor("the tidy text in the field") { shadowOf(android.os.Looper.getMainLooper()).idle(); kb.field.value == tidy }
            assertEquals("the field's text went to the server", listOf(typed), asked.toList())
            assertTrue("status: ${status()}", "مرتب شد" in status())
            kb.tap(bar, tr("برگردان", "Undo"))
            assertEquals("«برگردان» puts the typed text back", typed, kb.field.value)
            assertTrue("status: ${status()}", "متن قبلی برگشت" in status())
            assertTrue("no text in the events: $events", events.none { it.contains("سلام") || it.contains("خوبی") })
        } finally {
            server.stop(0)
        }
    }
}
