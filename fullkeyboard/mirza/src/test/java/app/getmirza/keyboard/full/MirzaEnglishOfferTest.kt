package app.getmirza.keyboard.full

import android.content.Context
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import java.io.File
import okhttp3.OkHttpClient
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
 * The English model's offer (owner, 21 Dec 2026): who is asked ([MirzaEnglishOffer.typesEnglish]), how often
 * ([MirzaEnglishOffer.allowed]), where never (a private or password field, over a word being typed), what the two
 * buttons do, and what the phone is like after a download and after the model is taken off again.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaEnglishOfferTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val en = MirzaLmLanguage.ENGLISH
    private val kb = KeyboardHarness()
    private var started = false
    private lateinit var site: PackTestServer
    private lateinit var root: File
    private val day = 24L * 60 * 60 * 1000
    private val now = 20_000L * day
    private val today = MirzaEnglishOffer.dayOf(now)
    private val downloads = ArrayList<Boolean>()
    private var metered = false
    private val oldMetered = MirzaEnglishOffer.metered
    private val oldDownload = MirzaEnglishOffer.download
    /** The speech model's megabytes when this phone can be offered it; null: it is on the phone, or not for this phone. */
    private var voiceMb: Int? = null
    private val voiceDownloads = ArrayList<Boolean>()
    private val oldVoiceMb = MirzaEnglishOffer.voiceMb
    private val oldDownloadVoice = MirzaEnglishOffer.downloadVoice
    private val fakeModel = ByteArray(64) { if (it == 0) 0x08.toByte() else it.toByte() }
    private val fakePieces = "▁hello\t-1\n▁don't\t-2\n".toByteArray(Charsets.UTF_8)
    private val fakeEngine = object : MirzaNextWordLm.Engine {
        override fun benchmark() = LongArray(20) { 5_000_000L }
        override fun predict(context: List<String>, prefix: String) = listOf("world")
        override fun close() {}
    }
    private val oldEngine = MirzaNextWordLm.engine
    private val oldGate = MirzaNextWordLm.gate
    private val oldGateDelay = MirzaNextWordLm.gateDelayMs
    private val oldHasEngine = MirzaNextWordLm.hasEngine
    private val oldAllowed = MirzaNextWordLm.allowed

    @Before
    fun setUp() {
        site = PackTestServer()
        root = File(context.filesDir, "lm-en-offer-test").apply { deleteRecursively() }
        MirzaEnglishOffer.clearForTests(context)
        context.getSharedPreferences(en.prefs, Context.MODE_PRIVATE).edit().clear().commit()
        MirzaEnglishOffer.metered = { metered }
        MirzaEnglishOffer.download = { _, wifiOnly -> downloads += wifiOnly }
        MirzaEnglishOffer.voiceMb = { voiceMb }
        MirzaEnglishOffer.downloadVoice = { _, wifiOnly -> voiceDownloads += wifiOnly }
        MirzaNextWordLm.engine = { _, _ -> fakeEngine }
        MirzaNextWordLm.gateDelayMs = 0
        MirzaNextWordLm.gate = { MirzaNextWordLm.Speed(20, 5.0, 5.0, 5.0, 6.0) }
        MirzaNextWordLm.hasEngine = { true }
        MirzaNextWordLm.allowed = false
        MirzaNextWordLm.words = null
        MirzaNextWordLm.english.unload()
    }

    @After
    fun tearDown() {
        site.close()
        MirzaEnglishOffer.metered = oldMetered
        MirzaEnglishOffer.download = oldDownload
        MirzaEnglishOffer.voiceMb = oldVoiceMb
        MirzaEnglishOffer.downloadVoice = oldDownloadVoice
        MirzaNextWordLm.engine = oldEngine
        MirzaNextWordLm.gate = oldGate
        MirzaNextWordLm.gateDelayMs = oldGateDelay
        MirzaNextWordLm.hasEngine = oldHasEngine
        MirzaNextWordLm.allowed = oldAllowed
        MirzaNextWordLm.words = null
        MirzaNextWordLm.unload()
        MirzaNextWordLm.english.unload()
        MirzaPacks.resetForTests()
        MirzaEnglishOffer.clearForTests(context)
        if (started) kb.stop()
    }

    // ---- Who is asked: the counts ------------------------------------------------------------------------------

    private fun week(letters: Int, english: Int, words: Int) = listOf(MirzaEnglishOffer.Day(today, letters, english, words))

    @Test
    fun `a person is asked from thirty percent English letters and forty English words, so on a first day of writing English`() {
        assertEquals(listOf(7, 30, 40), listOf(MirzaEnglishOffer.DAYS, MirzaEnglishOffer.MIN_SHARE_PERCENT, MirzaEnglishOffer.MIN_WORDS))
        assertTrue(MirzaEnglishOffer.typesEnglish(week(letters = 10_000, english = 3_000, words = 40), today))
        assertFalse("29.99 percent", MirzaEnglishOffer.typesEnglish(week(10_000, 2_999, 40), today))
        assertFalse("39 words", MirzaEnglishOffer.typesEnglish(week(10_000, 3_000, 39), today))
        assertFalse("nothing typed", MirzaEnglishOffer.typesEnglish(emptyList(), today))
        // The seven days are added up; an older day counts for nothing.
        val spread = (0 until 7).map { MirzaEnglishOffer.Day(today - it, 100, 40, 6) }
        assertTrue(MirzaEnglishOffer.typesEnglish(spread, today))
        assertFalse(MirzaEnglishOffer.typesEnglish(spread, today + 1))
        assertFalse(MirzaEnglishOffer.typesEnglish(listOf(MirzaEnglishOffer.Day(today - 7, 10_000, 9_000, 900)), today))
    }

    @Test
    fun `the keys count letters and English words only, and no text is kept`() {
        "hello world, don't ".forEach { MirzaEnglishOffer.key(it.code) }
        "سلام دنیا ".forEach { MirzaEnglishOffer.key(it.code) }
        MirzaEnglishOffer.key(KeyCodes.DELETE)
        MirzaEnglishOffer.key(KeyCodes.SHIFT)
        "ok".forEach { MirzaEnglishOffer.key(it.code) }
        MirzaEnglishOffer.wordEnded() // a picked suggestion
        MirzaEnglishOffer.swiped("typing")
        MirzaEnglishOffer.swiped("میرزا")
        MirzaEnglishOffer.flush(context, now)
        // hello world dont ok typing = 22 English letters, 5 words; سلام دنیا میرزا = 13 more letters.
        assertEquals(listOf(MirzaEnglishOffer.Day(today, letters = 35, english = 22, words = 5)), MirzaEnglishOffer.days(context))
        val kept = context.getSharedPreferences("mirza_english_offer", Context.MODE_PRIVATE).all
        assertEquals(setOf("days"), kept.keys)
        assertTrue("numbers only: $kept", kept["days"].toString().all { it.isDigit() || it == ',' || it == ';' })
        // A later day adds its own line, and a day older than seven leaves.
        "more ".forEach { MirzaEnglishOffer.key(it.code) }
        MirzaEnglishOffer.flush(context, now + 7 * day)
        assertEquals(listOf(MirzaEnglishOffer.Day(today + 7, 4, 4, 1)), MirzaEnglishOffer.days(context))
        assertEquals(emptyList<MirzaEnglishOffer.Day>(), MirzaEnglishOffer.decode("x;1,2;;1,2,3,y"))
    }

    // ---- How often ---------------------------------------------------------------------------------------------

    @Test
    fun `the offer comes once in fourteen days, three times at most, and never after an answer`() {
        assertEquals(listOf(14 * day, 3L, 2L), listOf(MirzaEnglishOffer.EVERY_MS, MirzaEnglishOffer.MAX_SHOWN.toLong(), MirzaEnglishOffer.MAX_NOT_NOW.toLong()))
        val asked = MirzaEnglishOffer.Asked()
        assertTrue(MirzaEnglishOffer.allowed(now, asked))
        assertFalse(MirzaEnglishOffer.allowed(now + 14 * day - 1, asked.copy(shown = 1, lastShown = now)))
        assertTrue(MirzaEnglishOffer.allowed(now + 14 * day, asked.copy(shown = 1, lastShown = now)))
        assertTrue(MirzaEnglishOffer.allowed(now + 99 * day, asked.copy(shown = 2, lastShown = now)))
        assertFalse("three looks", MirzaEnglishOffer.allowed(now + 99 * day, asked.copy(shown = 3, lastShown = now)))
        assertTrue("one «فعلاً نه»", MirzaEnglishOffer.allowed(now + 99 * day, asked.copy(shown = 1, lastShown = now, notNow = 1)))
        assertFalse("two", MirzaEnglishOffer.allowed(now + 99 * day, asked.copy(shown = 2, lastShown = now, notNow = 2)))
        assertFalse("asked for", MirzaEnglishOffer.allowed(now + 99 * day, asked.copy(shown = 1, lastShown = now, done = true)))
    }

    @Test
    fun `no offer without the pack on the site, with the model on the phone, during a download or in a blocked field`() {
        fun due(typesEnglish: Boolean = true, listed: Boolean = true, installed: Boolean = false, downloading: Boolean = false, blocked: Boolean = false) =
            MirzaEnglishOffer.due(now, typesEnglish, MirzaEnglishOffer.Asked(), listed, installed, downloading, blocked)
        assertTrue(due())
        assertFalse(due(typesEnglish = false))
        assertFalse(due(listed = false))
        assertFalse(due(installed = true))
        assertFalse(due(downloading = true))
        assertFalse(due(blocked = true))
    }

    @Test
    fun `the words follow the rules of Persian writing and say the size`() {
        val all = listOf(MirzaEnglishOffer.TEXT(), MirzaEnglishOffer.METERED_TEXT(), MirzaEnglishOffer.DOWNLOAD(), MirzaEnglishOffer.NOT_NOW(),
            MirzaEnglishOffer.ON_WIFI(), MirzaEnglishOffer.STARTED(), MirzaEnglishOffer.WAITS_WIFI(), MirzaEnglishOffer.READY(), MirzaEnglishOffer.REMOVED())
        assertEquals("کلمه‌ی بعدی انگلیسی را هم حدس بزنم؟ ۱۳ مگابایت", MirzaEnglishOffer.TEXT())
        assertEquals(listOf("دانلود", "فعلاً نه"), listOf(MirzaEnglishOffer.DOWNLOAD(), MirzaEnglishOffer.NOT_NOW()))
        assertTrue(MirzaEnglishOffer.METERED_TEXT(), "۱۳ مگابایت" in MirzaEnglishOffer.METERED_TEXT())
        for (text in all) {
            assertFalse(text, 'ٔ' in text || 'ۀ' in text)
            assertFalse("no Latin letter in a Persian line: $text", text.any { it in 'a'..'z' || it in 'A'..'Z' })
        }
    }

    // ---- Both English models in one chip (owner, 21 Dec 2026) --------------------------------------------------

    @Test
    fun `one chip offers both models, or the one that is missing, under the same limits`() {
        val asked = MirzaEnglishOffer.Asked()
        fun parts(words: Boolean, voice: Int?, typesEnglish: Boolean = true, blocked: Boolean = false, a: MirzaEnglishOffer.Asked = asked) =
            MirzaEnglishOffer.parts(now, typesEnglish, a, words, voice, blocked)
        assertEquals(MirzaEnglishOffer.Parts(words = true, voiceMb = 55), parts(true, 55))
        assertEquals("the next-word model is on the phone", MirzaEnglishOffer.Parts(words = false, voiceMb = 55), parts(false, 55))
        assertEquals("the speech model is on the phone", MirzaEnglishOffer.Parts(words = true, voiceMb = null), parts(true, null))
        assertNull("both on the phone", parts(false, null))
        assertNull(parts(true, 55, typesEnglish = false))
        assertNull(parts(true, 55, blocked = true))
        assertNull("after a download", parts(true, 55, a = asked.copy(done = true)))
        assertNull("after the second «فعلاً نه»", parts(true, 55, a = asked.copy(notNow = 2)))
        assertNull("three looks", parts(true, 55, a = asked.copy(shown = 3)))
        assertNull("fourteen days", parts(true, 55, a = asked.copy(shown = 1, lastShown = now - 14 * day + 1)))
        // The size said is all of it.
        assertEquals(listOf(68, 13, 55), listOf(parts(true, 55)!!.mb, parts(true, null)!!.mb, parts(false, 55)!!.mb))
    }

    @Test
    fun `the words of the chip for both models say the whole size and name both`() {
        val both = MirzaEnglishOffer.Parts(words = true, voiceMb = 55)
        val voice = MirzaEnglishOffer.Parts(words = false, voiceMb = 46)
        assertEquals("کلمه‌ی بعدی و دیکته‌ی انگلیسی را هم دانلود کنم؟ ۶۸ مگابایت", MirzaEnglishOffer.TEXT(both))
        assertEquals("دیکته‌ی انگلیسی بدون اینترنت را هم دانلود کنم؟ ۴۶ مگابایت", MirzaEnglishOffer.TEXT(voice))
        assertEquals("وای‌فای وصل نیست. ۶۸ مگابایت با اینترنت همراه دانلود شود؟", MirzaEnglishOffer.METERED_TEXT(both))
        assertEquals("مدل‌های انگلیسی دانلود می‌شوند.", MirzaEnglishOffer.STARTED(both))
        assertEquals("مدل‌های انگلیسی با وای‌فای دانلود می‌شوند.", MirzaEnglishOffer.WAITS_WIFI(both))
        assertEquals("مدل‌های انگلیسی آماده شدند.", MirzaEnglishOffer.READY(words = true, voice = true))
        assertEquals("مدل صوتی انگلیسی آماده شد.", MirzaEnglishOffer.READY(words = false, voice = true))
        val all = listOf(both, voice).flatMap { listOf(MirzaEnglishOffer.TEXT(it), MirzaEnglishOffer.METERED_TEXT(it), MirzaEnglishOffer.STARTED(it), MirzaEnglishOffer.WAITS_WIFI(it)) } +
            listOf(MirzaEnglishOffer.READY(true, true), MirzaEnglishOffer.READY(false, true), MirzaEnglishOffer.VOICE_REMOVED())
        for (text in all) {
            assertFalse(text, 'ٔ' in text || 'ۀ' in text)
            assertFalse("no Latin letter in a Persian line: $text", text.any { it in 'a'..'z' || it in 'A'..'Z' })
        }
    }

    // ---- The keyboard: where the chip shows --------------------------------------------------------------------

    private fun prefs() = context.getSharedPreferences("mirza_english_offer", Context.MODE_PRIVATE)

    /** This phone typed a lot of English this week. */
    private fun typedEnglish() {
        val d = MirzaEnglishOffer.dayOf(System.currentTimeMillis())
        prefs().edit().putString("days", MirzaEnglishOffer.encode(listOf(MirzaEnglishOffer.Day(d, 5_000, 4_000, 800)))).commit()
    }

    /** A new start of the app: a new store on the same files. */
    private fun store(): MirzaPackStore {
        MirzaPacks.resetForTests()
        val s = MirzaPackStore(root, MirzaPacks::valid, MirzaPacks::report, { 100L * 24 * 60 * 60 * 1000 }, MirzaPacks::switchedOff, TestRemote.KEYS, { TestRemote.WHO })
        MirzaPacks.useForTests(context, s)
        s.boot() // this start's packs are fixed now; the word tables are not read, so the other tests find them as they expect
        return s
    }

    private fun sync(s: MirzaPackStore) = MirzaPackSync(MirzaPackConfig.build(true, "stable", site.base), s, OkHttpClient(), 19, MirzaPacks::report) {}.syncPacks()

    private fun publish(language: MirzaLmLanguage = en) {
        site.publish(language.model, 1, fakeModel)
        site.publish(language.pieces, 1, fakePieces)
    }

    /** The site names the English pack and this phone knows it; the keyboard is up in a text field. */
    private fun keyboard(listed: Boolean = true): MirzaPackStore {
        if (listed) publish()
        val s = store()
        sync(s)
        started = true
        kb.start()
        runCatching { kb.tap(kb.voiceView, app.getmirza.qalam.tr("صفحه‌کلید", "Keyboard")) } // the first open is voice
        MirzaOccasions.close(context, MirzaIranianTexts.today()) // a day's own chip (Yalda) would hold the bar
        return s
    }

    private fun row(): View? = kb.topBar.view.findViewWithTag<View>(MirzaEnglishOfferBar.ROW_TAG)?.takeIf { kb.shown(it, kb.topBar.view) }
    private fun texts(): List<String> = row()?.let { r -> kb.views(r).filterIsInstance<TextView>().map { it.text.toString() } }.orEmpty()

    /** The keyboard opens in [field]; the packs thread and the main thread have their say. */
    private fun open(field: EditorInfo = kb.textField()) {
        kb.service.onFinishInputView(true)
        kb.service.onStartInputView(field, false)
        waitForPacks()
    }

    private fun waitForPacks() {
        val done = java.util.concurrent.CountDownLatch(1)
        MirzaPacks.post { done.countDown() }
        done.await(10, java.util.concurrent.TimeUnit.SECONDS)
        kb.settle()
    }

    private fun tap(name: String) {
        kb.views(row()!!).first { (it as? TextView)?.text?.toString() == name }.performClick()
        kb.settle()
    }

    /** The last look was [days] ago. */
    private fun later(days: Int) {
        prefs().edit().putLong("last_shown", prefs().getLong("last_shown", 0L) - days * day).commit()
    }

    @Test
    fun `the chip shows at a keyboard open with its two buttons, leaves at the first key, and waits fourteen days`() {
        typedEnglish()
        keyboard()
        open()
        assertEquals(listOf(MirzaEnglishOffer.TEXT(), "دانلود", "فعلاً نه"), texts())
        assertEquals(1, MirzaEnglishOffer.asked(context).shown)
        kb.type("h")
        assertNull("never over a word being typed", row())
        kb.space()
        assertNull(row())
        open()
        assertNull("not twice in fourteen days", row())
        later(13)
        open()
        assertNull(row())
        later(1)
        open()
        assertNotNull(row())
        assertEquals(2, MirzaEnglishOffer.asked(context).shown)
        later(14)
        open()
        assertNotNull("the third and last look", row())
        later(14)
        open()
        assertNull("three looks, then never", row())
        assertTrue("nothing was downloaded", downloads.isEmpty())
    }

    @Test
    fun `the bar says whether the offer is in sight, so a look behind another chip is not counted`() {
        typedEnglish()
        keyboard()
        open()
        assertNotNull(row())
        // A chip before it in the bar's order (the day's occasion) holds the bar: the offer's row is not the one seen.
        kb.topBar.setOccasionRow(View(context))
        kb.topBar.showOccasion(true)
        assertFalse(kb.topBar.showOffer(true))
        assertNull(row())
        kb.topBar.showOccasion(false)
        assertTrue(kb.topBar.showOffer(true))
        assertFalse(kb.topBar.showOffer(false))
    }

    @Test
    fun `no chip for a person who types little English, or before the site has the pack`() {
        keyboard()
        open()
        assertNull("little English", row())
        kb.stop(); started = false
        typedEnglish()
        root.deleteRecursively()
        site.close(); site = PackTestServer()
        keyboard(listed = false)
        open()
        assertNull("the site has no pack", row())
        assertEquals(0, MirzaEnglishOffer.asked(context).shown)
    }

    @Test
    fun `never in a password field, a private keyboard or a number field, and nothing is counted there`() {
        typedEnglish()
        keyboard()
        open(kb.textField().apply { inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD })
        assertNull("password", row())
        open(kb.textField().apply { inputType = EditorInfo.TYPE_CLASS_NUMBER })
        assertNull("a code or number", row())
        kb.service.privateMode(true)
        open()
        assertNull("private", row())
        val before = MirzaEnglishOffer.days(context)
        kb.press(KeyCodes.MODE_ALPHABET)
        kb.type("secret"); kb.space()
        kb.service.onFinishInputView(true)
        assertEquals("private typing is not counted", before, MirzaEnglishOffer.days(context))
        assertEquals(0, MirzaEnglishOffer.asked(context).shown)
        kb.service.privateMode(false)
        open()
        assertNotNull("an ordinary field again", row())
        kb.service.privateMode(true)
        kb.settle()
        assertNull("private mode takes it away", row())
    }

    @Test
    fun `typing in an ordinary field is counted on the phone`() {
        keyboard()
        open()
        kb.press(KeyCodes.MODE_ALPHABET)
        kb.type("hello"); kb.space()
        kb.service.onFinishInputView(true)
        val d = MirzaEnglishOffer.days(context).single()
        assertEquals(listOf(5, 5, 1), listOf(d.letters, d.english, d.words))
    }

    @Test
    fun `the second not-now ends the offer for good`() {
        typedEnglish()
        keyboard()
        open()
        tap("فعلاً نه")
        assertNull(row())
        assertEquals(1, MirzaEnglishOffer.asked(context).notNow)
        later(14)
        open()
        tap("فعلاً نه")
        later(14)
        open()
        assertNull("after two answers, never", row())
        assertEquals(2, MirzaEnglishOffer.asked(context).shown)
        assertTrue(downloads.isEmpty())
    }

    @Test
    fun `download on Wi-Fi starts at once, says one line, and ends the offer`() {
        typedEnglish()
        keyboard()
        open()
        tap("دانلود")
        assertEquals("now, on this line", listOf(false), downloads)
        assertNull(row())
        assertTrue(kb.views(kb.topBar.view).any { (it as? TextView)?.text?.toString() == MirzaEnglishOffer.STARTED() && kb.shown(it, kb.topBar.view) })
        assertTrue(MirzaEnglishOffer.asked(context).done)
        later(99)
        open()
        assertNull("never again after a download", row())
    }

    @Test
    fun `on mobile data the chip asks first, and «با وای‌فای» leaves the download to Wi-Fi`() {
        typedEnglish()
        metered = true
        keyboard()
        open()
        tap("دانلود")
        assertTrue("nothing yet", downloads.isEmpty())
        assertEquals(listOf(MirzaEnglishOffer.METERED_TEXT(), "دانلود", "با وای‌فای"), texts())
        tap("با وای‌فای")
        assertEquals("only on Wi-Fi", listOf(true), downloads)
        assertTrue(MirzaEnglishOffer.asked(context).done)
        assertNull(row())
        // The other answer: yes, on this line.
        MirzaEnglishOffer.clearForTests(context)
        typedEnglish()
        downloads.clear()
        open()
        tap("دانلود"); tap("دانلود")
        assertEquals(listOf(false), downloads)
    }

    @Test
    fun `with both models missing one chip says the whole size, and one download starts both`() {
        typedEnglish()
        voiceMb = 55
        keyboard()
        open()
        val both = MirzaEnglishOffer.Parts(words = true, voiceMb = 55)
        assertEquals(listOf("کلمه‌ی بعدی و دیکته‌ی انگلیسی را هم دانلود کنم؟ ۶۸ مگابایت", "دانلود", "فعلاً نه"), texts())
        tap("دانلود")
        assertEquals("the next-word model, now", listOf(false), downloads)
        assertEquals("the speech model, now", listOf(false), voiceDownloads)
        assertNull(row())
        assertTrue(kb.views(kb.topBar.view).any { (it as? TextView)?.text?.toString() == MirzaEnglishOffer.STARTED(both) && kb.shown(it, kb.topBar.view) })
        assertTrue(MirzaEnglishOffer.asked(context).done)
        later(99)
        open()
        assertNull("never again after a download", row())
    }

    @Test
    fun `on mobile data the chip asks once for both with the whole size, and «با وای‌فای» leaves both to Wi-Fi`() {
        typedEnglish()
        voiceMb = 55
        metered = true
        keyboard()
        open()
        tap("دانلود")
        assertTrue("nothing yet", downloads.isEmpty() && voiceDownloads.isEmpty())
        assertEquals(listOf("وای‌فای وصل نیست. ۶۸ مگابایت با اینترنت همراه دانلود شود؟", "دانلود", "با وای‌فای"), texts())
        tap("با وای‌فای")
        assertEquals(listOf(listOf(true), listOf(true)), listOf(downloads, voiceDownloads))
        val both = MirzaEnglishOffer.Parts(words = true, voiceMb = 55)
        assertTrue(kb.views(kb.topBar.view).any { (it as? TextView)?.text?.toString() == MirzaEnglishOffer.WAITS_WIFI(both) && kb.shown(it, kb.topBar.view) })
        // The other answer: yes, on this line; one more tap, not one for each model.
        MirzaEnglishOffer.clearForTests(context)
        typedEnglish()
        downloads.clear(); voiceDownloads.clear()
        open()
        tap("دانلود"); tap("دانلود")
        assertEquals(listOf(listOf(false), listOf(false)), listOf(downloads, voiceDownloads))
    }

    @Test
    fun `with one model on the phone or not on the site, only the other is offered`() {
        typedEnglish()
        voiceMb = 46
        keyboard(listed = false) // no next-word pack to offer: only the speech model
        open()
        assertEquals(listOf("دیکته‌ی انگلیسی بدون اینترنت را هم دانلود کنم؟ ۴۶ مگابایت", "دانلود", "فعلاً نه"), texts())
        tap("دانلود")
        assertEquals(listOf(false), voiceDownloads)
        assertTrue("the next-word model is not asked for", downloads.isEmpty())
        // The other way round (the speech model on the phone) is the chip of the tests above: the next-word model alone.
    }

    // ---- After the download, and after the model is taken off --------------------------------------------------

    @Test
    fun `the model asked for is downloaded and read without a restart, and taking it off brings the old behaviour back`() {
        publish()
        publish(MirzaLmLanguage.PERSIAN)
        val s = store()
        s.markUsed("persian")
        sync(s)
        assertEquals("not before the person asked", 0, s.have(en.model))
        assertFalse(MirzaPacks.modelWanted(en))
        s.markUsed(en.useMark) // «دانلود»: MirzaPacks.downloadModelNow and downloadModelOnWifi write this mark
        assertTrue(MirzaPacks.modelWanted(en))
        sync(s)
        var told: MirzaLmLanguage? = null
        MirzaPacks.onModelInstalled = { told = it }
        // As the packs worker does after a download ([MirzaPacks.work]).
        assertTrue(s.activateFirstModel(en))
        assertTrue(s.activateFirstModel())
        MirzaNextWordLm.english.load(context)
        MirzaNextWordLm.load(context)
        assertTrue(MirzaPacks.modelReady(en))
        assertEquals(listOf("world"), MirzaNextWordLm.english.words!!.words(listOf("hello"), ""))
        s.shown()
        val files = File(root, en.model.id).listFiles().orEmpty().size + File(root, en.pieces.id).listFiles().orEmpty().size
        assertEquals(2, files)

        assertTrue(MirzaPacks.removeModel(en))
        assertFalse(MirzaPacks.modelReady(en))
        assertNull("the keys ask no English model", MirzaNextWordLm.english.words)
        assertFalse(MirzaPacks.modelWanted(en))
        assertEquals("its files left the phone", 0, File(root, en.model.id).listFiles().orEmpty().size + File(root, en.pieces.id).listFiles().orEmpty().size)
        assertEquals("nothing is refused: it can come back", emptyList<String>(), s.refused(en.model))
        assertTrue("the site still has it: the models page offers it again", MirzaPacks.modelListed(en))
        assertNotNull("the Persian model is untouched", MirzaPacks.modelInUse())
        assertNotNull(MirzaNextWordLm.words)
        sync(s)
        assertEquals("not downloaded again by itself", 0, s.have(en.model))
        assertNull("the next start has none either", store().let { MirzaPacks.modelInUse(en) })

        // Asked for again in the same run: downloaded and read again.
        val again = MirzaPacks.let { store() }
        again.markUsed(en.useMark)
        sync(again)
        assertTrue(again.activateFirstModel(en))
        MirzaNextWordLm.english.load(context)
        assertNotNull(MirzaNextWordLm.english.words)
        MirzaPacks.onModelInstalled = null
        assertNull("the callback is the worker's, not the store's", told)
    }

    @Test
    fun `taken off and asked for again in one run, the model is read again without a restart`() {
        publish()
        val s = store()
        s.markUsed(en.useMark)
        sync(s)
        assertTrue(s.activateFirstModel(en))
        MirzaNextWordLm.english.load(context)
        s.shown()
        assertTrue(MirzaPacks.removeModel(en))
        s.markUsed(en.useMark)
        sync(s)
        assertEquals(1, s.have(en.model))
        assertTrue("the same process reads the new download", s.activateFirstModel(en))
        MirzaNextWordLm.english.load(context)
        assertNotNull(MirzaNextWordLm.english.words)
        assertNotNull(MirzaPacks.modelInUse(en))
    }
}
