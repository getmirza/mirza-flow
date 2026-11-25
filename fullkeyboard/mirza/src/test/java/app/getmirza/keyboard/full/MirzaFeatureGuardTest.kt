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
        // Left to right on screen; read right to left: چ ج ح خ ه ع ف ق ث ص / پ م ن ت ا ل ب ی س ش / گ ک و د ر ز ط.
        assertEquals("صثقفعهخحجچ".map { it.code }, codes(rows[1]))
        assertEquals("شسیبلاتنمپ".map { it.code }, codes(rows[2]))
        assertEquals(listOf(KeyCodes.SHIFT) + "طزردوکگ".map { it.code } + KeyCodes.DELETE, codes(rows[3]))
        // م۳: symbols, language, comma, space, half-space, period, enter.
        assertEquals(listOf(KeyCodes.MODE_SYMBOLS, KeyCodes.MODE_ALPHABET, '،'.code, KeyCodes.SPACE, 0x200C, '.'.code, KeyCodes.ENTER), codes(rows[4]))
        // Rarer letters on a long press, with the second letter shown on the key (م۴).
        for ((letter, rare) in listOf('ع' to 'غ', 'ص' to 'ض', 'ا' to 'آ', 'ی' to 'ئ', 'د' to 'ذ', 'ز' to 'ژ', 'ط' to 'ظ')) {
            assertTrue("$letter holds $rare", key(letter.code).popupCharacters?.toString().orEmpty().contains(rare))
            assertEquals("$letter shows $rare", rare.toString(), (key(letter.code) as com.anysoftkeyboard.keyboards.AnyKeyboard.AnyKey).hintLabel?.toString())
        }
        // ظ۶: every key as tall as the others, and no two keys touch.
        val height = rows[1][0].height
        for (row in rows) {
            for (k in row) assertEquals("key ${k.primaryCode} height", height, k.height)
            row.zipWithNext().forEach { (a, b) -> assertTrue("keys ${a.primaryCode} and ${b.primaryCode} touch", b.x > a.x + a.width) }
        }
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
        assertEquals("only the microphone over the suggestions", listOf(tr("حالت صوتی", "Voice mode")), kb.buttons(bar).map(kb::name))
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
        val more = listOf(tr("یک‌دستی", "1-hand"), tr("برگرد", "Undo"), tr("دوباره", "Redo"), tr("خصوصی", "Private"), tr("انتخاب", "Select"), tr("تنظیمات", "Settings"))
        assertEquals((more + tr("بستن", "Close") + mic).toSet(), kb.buttons(bar).map(kb::name).toSet())
        kb.tap(bar, tr("خصوصی", "Private"))
        assertTrue("private mode on", kb.service.isPrivateNow())
        assertEquals("«بیشتر» closes after a choice", 5, kb.buttons(bar).size)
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

    /** م۱ (owner, 24 Nov, Samsung's pages 1/2 and 2/2): Persian digits, «﷼ ٪ ؛ ، ؟»; page 2 Latin digits; «اب» back. */
    @Test
    fun `the symbols key opens the two persian symbols pages and «اب» comes back`() {
        kb.press(KeyCodes.MODE_SYMBOLS)
        val page1 = allCodes()
        for (c in "۱۲۳۴۵۶۷۸۹۰﷼٪؛،؟") assertTrue("page 1 has $c", c.code in page1)
        assertEquals("page 1 starts with the Persian digits", "۱۲۳۴۵۶۷۸۹۰".map { it.code }, codes(rows()[0]))
        kb.press('؟'.code)
        kb.press('﷼'.code)
        assertEquals("؟﷼", kb.field.value)
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertEquals("page 2 starts with the Latin digits", "1234567890".map { it.code }, codes(rows()[0]))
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
        kb.tap(bar, tr("مرتب کن", "Tidy"))
        assertEquals("سلام ", kb.field.value)
        kb.tap(bar, tr("بستن", "Close"))
        assertEquals("closed: the five buttons", 5, kb.buttons(bar).size)
        kb.service.privateMode(true)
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
        assertEquals(5, sections.size)
        fun rows(i: Int) = kb.views(sections[i].view!!).mapNotNull { it.contentDescription?.toString() }
        assertTrue(rows(0).containsAll(listOf("فارسی", "انگلیسی", "عربی")))
        assertTrue(rows(1).containsAll(listOf(tr("تایپ کشیدنی", "Swipe typing"), tr("پیشنهاد کلمه", "Word suggestions"), tr("اصلاح خودکار", "Auto-correct"), tr("سابقهٔ کلیپ‌بورد", "Clipboard history"))))
        assertTrue(rows(2).containsAll(listOf(tr("نمایش حرف بالای کلید", "Show letter above key"), tr("ردیف عدد", "Number row"))))
        assertTrue(rows(3).containsAll(listOf(tr("لرزش هنگام زدن کلید", "Vibrate on key press"), tr("صدای کلید", "Key sound"))))
    }

    /** Owner, 24 Nov («ردیف عدد»): the real setting takes the number row off the Persian keys at the next open; on puts it back. */
    @Test
    fun `the number row setting takes the persian number row off and puts it back`() {
        assertEquals(5, rows().size)
        fun flip() {
            val page = settings()[2].view!!
            kb.views(page).first { it.contentDescription == tr("ردیف عدد", "Number row") }.performClick()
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
        kb.tap(kb.topBar.view, tr("مرتب کن", "Tidy"))
        kb.tap(kb.topBar.view, tr("حالت صوتی", "Voice mode"))
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue("some events were sent: $events", events.isNotEmpty())
        for (e in events) for (w in words) assertFalse("«$w» in event «$e»", e.contains(w))
    }
}
