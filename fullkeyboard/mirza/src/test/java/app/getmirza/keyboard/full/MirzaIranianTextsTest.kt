package app.getmirza.keyboard.full

import android.content.Context
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.Keyboard
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Spec ه۳ and ه۵ (WP I3) in the real keyboard: the occasion's chip in the real top bar of the real service on a fake
 * field, the real «شعر و پیام» page, the real built-in texts (assets/iranian_texts.tsv) read through the pack loader.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaIranianTextsTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val crumbs = mutableListOf<String>()

    /** 30 Azar 1405, the night of Yalda. */
    private val yalda = LocalDate.of(2026, 12, 21)

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        MirzaPacks.resetForTests()
        MirzaIranianTexts.loaded = null
        MirzaIranianTexts.install(context)
        kb.waitFor("the built-in texts are read") { MirzaIranianTexts.loaded != null }
        MirzaOccasions.set(context, true)
        Monitoring.errors = object : Monitoring.ErrorSink {
            override fun setUser(id: String?) {}
            override fun setTag(key: String, value: String) { crumbs += "$key=$value" }
            override fun breadcrumb(category: String, message: String) { crumbs += message }
        }
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaIranianTexts.loaded = null
        MirzaIranianTexts.today = { LocalDate.now() }
        Monitoring.errors = null
        context.getSharedPreferences(context.packageName + "_preferences", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun openKeysOn(day: LocalDate) {
        MirzaIranianTexts.today = { day }
        kb.start()
        if (kb.voiceView.visibility == View.VISIBLE) kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.closeAndOpen()
    }

    private fun bar() = kb.topBar.view
    private fun names() = kb.buttons(bar()).map(kb::name)
    private fun chipShows(title: String) = kb.views(bar()).any { (it as? TextView)?.text?.toString() == title && kb.shown(it, bar()) }
    private fun pageOpen() = kb.views(kb.keysView).any { kb.name(it) == MirzaIranianTextsPanel.KEYS && kb.shown(it, kb.keysView) }
    private fun tapPage(name: String) = kb.tap(kb.keysView, name)

    @Test
    fun `ه۳ on yalda the real top bar shows its chip, a tap opens its messages and a tap writes one`() {
        assertEquals("30 Azar 1405", MirzaJalali.Date(1405, 9, 30), MirzaJalali.of(yalda))
        openKeysOn(yalda)
        assertTrue(names().toString(), chipShows("شب یلدا"))
        assertTrue(MirzaOccasionChipView.MESSAGES in names())
        kb.tap(bar(), MirzaOccasionChipView.MESSAGES)
        assertTrue("the page opens on the occasion", pageOpen())
        val message = "شب یلدا مبارک! دلتان گرم و سفره‌تان پربرکت."
        tapPage(message)
        assertEquals(message, kb.field.value)
        assertFalse("the keys come back", pageOpen())
        assertTrue("the keys still type", kb.field.value.let { kb.type("س"); kb.field.value == "$it" + "س" })
        assertTrue("nothing of the text leaves in a report: $crumbs", crumbs.none { "یلدا" in it })
    }

    @Test
    fun `ه۳ the chip is there on that day only - the day before and the day after show the buttons`() {
        openKeysOn(yalda.minusDays(1))
        assertFalse(chipShows("شب یلدا"))
        assertTrue(names().toString(), tr("ایموجی", "Emoji") in names())
        kb.stop()
        openKeysOn(yalda.plusDays(1))
        assertFalse(chipShows("شب یلدا"))
        assertFalse(MirzaOccasionChipView.MESSAGES in names())
    }

    @Test
    fun `ه۳ the chip appears when the pack finishes loading in an open keyboard`() {
        val builtin = MirzaIranianTexts.loaded
        MirzaIranianTexts.loaded = null
        openKeysOn(yalda)
        assertFalse(chipShows("شب یلدا"))
        MirzaIranianTexts.loaded = builtin
        kb.settle()
        assertTrue(chipShows("شب یلدا"))
    }

    @Test
    fun `ه۳ a hijri occasion comes from the year table - mother's day on 9 azar 1405, not on 9 azar 1406`() {
        assertEquals(MirzaJalali.Date(1405, 9, 9), MirzaJalali.of(LocalDate.of(2026, 11, 30)))
        openKeysOn(LocalDate.of(2026, 11, 30))
        assertTrue(names().toString(), chipShows("روز مادر"))
        kb.stop()
        // 9 Azar 1406: the lunar day has moved to 29 Aban.
        openKeysOn(LocalDate.of(2027, 11, 30))
        assertFalse(chipShows("روز مادر"))
        kb.stop()
        openKeysOn(LocalDate.of(2027, 11, 20))
        assertTrue(names().toString(), chipShows("روز مادر"))
    }

    @Test
    fun `ه۳ switched off in settings, no chip on the day`() {
        MirzaOccasions.set(context, false)
        openKeysOn(yalda)
        assertFalse(chipShows("شب یلدا"))
        assertTrue(tr("ایموجی", "Emoji") in names())
        MirzaOccasions.set(context, true)
        kb.closeAndOpen()
        assertTrue("on again", chipShows("شب یلدا"))
    }

    @Test
    fun `ه۳ no chip in a password field or in private mode, and «بیشتر» does not offer the page there`() {
        openKeysOn(yalda)
        assertTrue(chipShows("شب یلدا"))
        kb.open(kb.textField().apply { inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD })
        assertFalse("password field", chipShows("شب یلدا"))
        kb.tap(bar(), tr("بیشتر", "More"))
        assertFalse(names().toString(), tr("شعر و پیام", "Verses") in names())
        kb.tap(bar(), tr("بستن", "Close"))

        kb.open(kb.textField())
        assertTrue("back in an ordinary field", chipShows("شب یلدا"))
        kb.service.privateMode(true)
        kb.closeAndOpen()
        assertTrue(kb.service.isPrivateNow())
        assertFalse("private mode", chipShows("شب یلدا"))
        kb.tap(bar(), tr("ابزارها", "Tools"))
        kb.tap(bar(), tr("بیشتر", "More"))
        assertFalse(names().toString(), tr("شعر و پیام", "Verses") in names())
    }

    @Test
    fun `ه۳ turning occasions off also hides the occasion tab on its day`() {
        MirzaOccasions.set(context, false)
        openKeysOn(yalda)
        kb.tap(bar(), tr("بیشتر", "More"))
        kb.tap(bar(), tr("شعر و پیام", "Verses"))
        assertTrue(pageOpen())
        assertFalse(kb.views(kb.keysView).any { kb.name(it) == "شب یلدا" && kb.shown(it, kb.keysView) })
    }

    @Test
    fun `ه۵ switching to private mode closes the open page and removes the menu item immediately`() {
        openKeysOn(yalda)
        kb.tap(bar(), MirzaOccasionChipView.MESSAGES)
        assertTrue(pageOpen())
        kb.service.privateMode(true)
        assertFalse(pageOpen())
        assertFalse(chipShows("شب یلدا"))
        kb.tap(bar(), tr("ابزارها", "Tools"))
        kb.tap(bar(), tr("بیشتر", "More"))
        assertFalse(tr("شعر و پیام", "Verses") in names())
        assertEquals("", kb.field.value)

        kb.tap(bar(), tr("بستن", "Close"))
        kb.service.privateMode(false)
        kb.tap(bar(), tr("بیشتر", "More"))
        assertTrue(tr("شعر و پیام", "Verses") in names())
    }

    @Test
    fun `ه۳ typing hides the chip, and a closed chip stays away that day only`() {
        openKeysOn(yalda)
        kb.type("س")
        assertFalse(chipShows("شب یلدا"))
        kb.closeAndOpen()
        assertTrue("back at the next open", chipShows("شب یلدا"))
        kb.tap(bar(), "بستن")
        assertFalse(chipShows("شب یلدا"))
        kb.closeAndOpen()
        assertFalse("closed for the day", chipShows("شب یلدا"))
        // The next occasion's day brings its own chip (the closed day is only that day).
        MirzaIranianTexts.today = { LocalDate.of(2027, 3, 21) }
        kb.closeAndOpen()
        assertTrue(names().toString(), chipShows("نوروز"))
    }

    @Test
    fun `ه۳ a restart in the same field after typing keeps the chip away, a swiped word and a voice insert hide it too`() {
        openKeysOn(yalda)
        assertTrue(chipShows("شب یلدا"))
        kb.type("س")
        kb.service.onStartInputView(kb.textField(), true) // the field restarts (a sent message)
        kb.settle()
        assertFalse("typed today, a restart does not bring it back", chipShows("شب یلدا"))
        kb.closeAndOpen()
        assertTrue(chipShows("شب یلدا"))
        kb.swipeReady()
        kb.swipe("سلام")
        assertFalse("a swiped word hides it", chipShows("شب یلدا"))
        kb.closeAndOpen()
        assertTrue(chipShows("شب یلدا"))
        kb.service.voicePanel.beforeWrite() // dictated text goes in
        assertFalse("a voice insert hides it", chipShows("شب یلدا"))
    }

    @Test
    fun `ه۳ in 1407 after the table no hijri occasion chip appears, and a fixed one still does`() {
        openKeysOn(LocalDate.of(2028, 5, 1)) // 12 Ordibehesht 1407
        for (d in 0L until 365L) assertTrue(texts.on(LocalDate.of(2028, 3, 21).plusDays(d)).none { it.rule == MirzaIranianTexts.Rule.Table })
        assertFalse(chipShows("عید فطر"))
        assertTrue(texts.on(LocalDate.of(2028, 12, 20)).any { it.id == "yalda" })
    }

    @Test
    fun `a pack with a direction override or Esfand 30 of a common year is refused, half-spaces stay`() {
        val head = "occasion\tx\tx\ttable\nmessage\tx\t"
        assertNotNull(MirzaIranianTexts.parse(head + "می\u200cخواهم\ndate\tx\t1403/12/30\n"))
        assertNull("1405 is a common year", MirzaIranianTexts.parse(head + "ok\ndate\tx\t1405/12/30\n"))
        for (c in listOf('\u202A', '\u202E', '\u2066', '\u2069')) assertNull("U+" + c.code.toString(16), MirzaIranianTexts.parse(head + "a" + c + "b\ndate\tx\t1405/12/29\n"))
    }

    /** Opens a bar and drops it (a destroyed service); returns only a weak reference to it. */
    private fun openAndForget(): java.lang.ref.WeakReference<MirzaOccasionBar> {
        val bar = MirzaOccasionBar(context) {}
        bar.onOpen(blocked = false)
        return java.lang.ref.WeakReference(bar)
    }

    @Test
    fun `a keyboard that was never closed is not kept alive by the pack loader`() {
        val before = MirzaIranianTexts.listenerCount()
        val bar = openAndForget() // opened, never closed (a destroyed service)
        assertEquals(before + 1, MirzaIranianTexts.listenerCount())
        // The forgotten bar itself must be collected: exact, and tolerant of other bars collected in the same GC.
        repeat(100) { if (bar.get() != null) { System.gc(); Thread.sleep(50) } } // up to 5 s on a loaded host
        assertNull("the static listener set holds nothing strongly", bar.get())
    }

    @Test
    fun `ه۵ nothing is offered by itself - «بیشتر» opens the page, a category, a tap writes the verse and the page closes`() {
        // A day with no occasion: the bar shows its buttons only, and typing offers no verse.
        openKeysOn(LocalDate.of(2026, 12, 1))
        assertTrue(tr("ایموجی", "Emoji") in names())
        assertFalse(pageOpen())
        kb.type("حافظ")
        assertFalse(pageOpen())
        assertTrue(kb.service.strip().none { "/" in it })
        kb.field.appReplace("")
        kb.closeAndOpen()

        kb.tap(bar(), tr("بیشتر", "More"))
        kb.tap(bar(), tr("شعر و پیام", "Verses"))
        assertTrue(pageOpen())
        tapPage("پند")
        val verse = "بنی‌آدم اعضای یکدیگرند / که در آفرینش ز یک گوهرند"
        assertTrue("the source shows under the verse", kb.views(kb.keysView).any { (it as? TextView)?.text?.toString() == "سعدی، گلستان، باب اول، حکایت ۱۰" && kb.shown(it, kb.keysView) })
        tapPage(verse)
        assertEquals("one line field: the verse as one line, without its source", verse, kb.field.value)
        assertFalse(pageOpen())
    }

    @Test
    fun `ه۵ in a field that takes lines the two hemistichs go on two lines`() {
        openKeysOn(LocalDate.of(2026, 12, 1))
        kb.open(kb.textField().apply { inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE })
        kb.tap(bar(), tr("بیشتر", "More"))
        kb.tap(bar(), tr("شعر و پیام", "Verses"))
        tapPage("دلتنگی")
        tapPage("بشنو این نی چون شکایت می‌کند / از جدایی‌ها حکایت می‌کند")
        assertEquals("بشنو این نی چون شکایت می‌کند\nاز جدایی‌ها حکایت می‌کند", kb.field.value)
    }

    @Test
    fun `ه۵ a courtesy phrase is written from its category, after what was typed`() {
        openKeysOn(LocalDate.of(2026, 12, 1))
        kb.type("سلام")
        kb.space()
        kb.tap(bar(), tr("بیشتر", "More"))
        kb.tap(bar(), tr("شعر و پیام", "Verses"))
        tapPage(MirzaIranianTextsPanel.PHRASES)
        tapPage("سپاس")
        tapPage("دستت درد نکند، خیلی لطف کردی.")
        assertEquals("سلام دستت درد نکند، خیلی لطف کردی.", kb.field.value)
        assertTrue(crumbs.toString(), crumbs.none { "دستت" in it })
    }

    @Test
    fun `ه۵ the keys button closes the page and writes nothing`() {
        openKeysOn(LocalDate.of(2026, 12, 1))
        kb.tap(bar(), tr("بیشتر", "More"))
        kb.tap(bar(), tr("شعر و پیام", "Verses"))
        tapPage(MirzaIranianTextsPanel.KEYS)
        assertFalse(pageOpen())
        assertEquals("", kb.field.value)
    }

    // ---- The texts themselves (the built-in copy) ----

    private val texts get() = MirzaIranianTexts.loaded!!

    @Test
    fun `ه۳ chaharshanbe-suri is the tuesday evening before the last wednesday of the year`() {
        val o = texts.occasions.single { it.id == "chaharshanbe" }
        // Nowruz 1406 is Sunday 21 March 2027: the last Wednesday of 1405 is 17 March, its eve Tuesday 16 March.
        assertTrue(o.isOn(LocalDate.of(2027, 3, 16)))
        assertFalse(o.isOn(LocalDate.of(2027, 3, 9)))
        assertFalse(o.isOn(LocalDate.of(2027, 3, 17)))
        // Nowruz 1405 was Saturday 21 March 2026: Tuesday 17 March 2026.
        assertTrue(o.isOn(LocalDate.of(2026, 3, 17)))
        assertEquals(listOf("nowruz", "fitr"), texts.on(LocalDate.of(2026, 3, 21)).map { it.id })
        assertEquals((21..24).map { "nowruz" }, (21..25).flatMap { d -> texts.on(LocalDate.of(2027, 3, d)).map { it.id } })
    }

    @Test
    fun `ه۳ every hijri occasion has its day in the rest of 1405 and in 1406, and every occasion has a message`() {
        val table = texts.occasions.filter { it.rule == MirzaIranianTexts.Rule.Table }
        assertEquals(setOf("mother", "father", "mabath", "hossein", "shaban", "hasan", "fitr", "reza", "qorban", "ghadir", "prophet"), table.map { it.id }.toSet())
        for (o in table) assertTrue(o.id, o.days.any { it.year == 1406 })
        for (id in listOf("mother", "father", "mabath", "hossein", "shaban", "hasan", "fitr")) assertTrue(id, table.single { it.id == id }.days.any { it.year == 1405 && it.month >= 9 })
        for (o in texts.occasions) assertTrue(o.id, o.messages.isNotEmpty() && o.messages.all { it.length <= MirzaIranianTexts.MAX_TEXT })
        assertTrue(listOf("nowruz", "sizdah", "yalda", "chaharshanbe", "mother", "father").all { id -> texts.occasions.any { it.id == id } })
    }

    @Test
    fun `ه۵ every verse names a classical public-domain poet and its work, and has two hemistichs`() {
        val poets = setOf("حافظ", "سعدی", "مولانا", "فردوسی", "خیام", "باباطاهر")
        assertTrue(texts.verses.size >= 15)
        for (v in texts.verses) {
            assertTrue(v.text, poets.any { v.source.startsWith(it + "،") })
            assertEquals(v.text, 2, v.text.split(MirzaIranianTexts.VERSE_BREAK).size)
        }
        assertEquals(poets, texts.verses.map { it.source.substringBefore("،") }.toSet())
        assertEquals(texts.verses.size, texts.verses.map { it.text }.toSet().size)
        assertTrue(texts.phraseCategories.size >= 5 && texts.phrases.size >= 15)
    }

    @Test
    fun `the iranian texts are a pack kind - the built-in copy is good, a broken one is refused`() {
        val k = MirzaPackKind.IRANIAN_TEXTS
        assertTrue(k.readable)
        val builtin = context.assets.open(k.asset).use { it.readBytes() }
        assertTrue(MirzaPacks.valid(k, builtin))
        val good = "occasion\tyalda\tشب یلدا\tj:09/30\nmessage\tyalda\tیلدا مبارک!\n"
        assertNotNull(MirzaIranianTexts.parse(good))
        assertTrue(MirzaPacks.valid(k, good.toByteArray()))
        assertFalse("an occasion with no message", MirzaPacks.valid(k, "occasion\tyalda\tشب یلدا\tj:09/30\n".toByteArray()))
        assertFalse("a hijri occasion with no day", MirzaPacks.valid(k, "occasion\tfitr\tعید فطر\ttable\nmessage\tfitr\tعید فطر مبارک!\n".toByteArray()))
        assertFalse("a verse with no source", MirzaPacks.valid(k, "verse\tپند\tیک / دو\n".toByteArray()))
        assertFalse("a verse from an unlisted poet", MirzaPacks.valid(k, "verse\tپند\tیک / دو\tشاعر معاصر، دیوان\n"))
        assertFalse("an unknown record", MirzaPacks.valid(k, good + "sticker\tx\ty\n"))
        assertFalse("a day that does not exist", MirzaPacks.valid(k, good + "occasion\tx\tx\ttable\ndate\tx\t1405/09/31\nmessage\tx\tx\n"))
        assertFalse("a text too long", MirzaPacks.valid(k, good + "phrase\tسپاس\t" + "ب".repeat(MirzaIranianTexts.MAX_TEXT + 1) + "\n"))
        assertNull(MirzaIranianTexts.parse("message\tnone\tx\n"))
    }

    private fun MirzaPacks.valid(k: MirzaPackKind, s: String) = valid(k, s.toByteArray())
}
