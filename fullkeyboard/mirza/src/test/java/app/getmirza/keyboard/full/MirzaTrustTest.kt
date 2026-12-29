package app.getmirza.keyboard.full

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.ToggleRow
import app.getmirza.qalam.UsageSender
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Trust (spec ا۱, ا۲, ا۳, ا۶, ب۷; WP C2, C2b) on the real keyboard: the real service on a fake field, its real settings
 * page and first-run screen, the real usage-event gate. The word reporter is a real [WordReporter] whose network is a
 * list; its own exclusions are in WordReporterTest.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaTrustTest {
    private val kb = KeyboardHarness()
    private val field get() = kb.field
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    /** Bodies the word reporter sent. */
    private val sent = mutableListOf<String>()
    private val tasks = ArrayDeque<Runnable>()

    @Before
    fun setUp() {
        MirzaWordReports.reporter = WordReporter("https://words.example.test", { tasks.addLast(it) }, { _, body -> sent += body; true }, batch = 1).apply {
            consented = true
            reportId = "test"
        }
        kb.start(mapOf("تهارن" to "تهران", "سلم" to "سلام"))
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) // the first open is voice
        kb.putOnScreen()
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaWordReports.reporter = null
        Monitoring.usage = null
        Monitoring.usageAllowed = { true }
        MirzaPrivacy.setUsage(context, true)
        MirzaUpdates.keyboardPrivate = false
    }

    private fun words(): List<String> {
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        return sent.toList()
    }

    private fun open(info: EditorInfo.() -> Unit) {
        kb.im.restartInput(field, kb.textField().apply(info))
        kb.idle()
    }

    private fun typeCorrection() {
        kb.type("تهارن")
        kb.space()
    }

    // ---- ا۱: private mode, by the switch or by the field ----

    /** C2 (spec ا۱): a one-time-code field is private, whatever the person's switch says, and learns nothing. */
    @Test
    fun `C2 a one-time-code field is private and the switch cannot turn it off`() {
        open { inputType = EditorInfo.TYPE_CLASS_NUMBER; hintText = "کد تایید" }
        assertTrue(kb.service.isPrivateNow())
        kb.service.privateMode(false)
        assertTrue("the field keeps it on", kb.service.isPrivateNow())
        open { inputType = EditorInfo.TYPE_CLASS_TEXT; hintText = "کد پیامکی" }
        assertTrue("a text field named as a code", kb.service.isPrivateNow())
        open { }
        assertFalse("an ordinary field again", kb.service.isPrivateNow())
    }

    /** C2 (spec ا۱): an incognito browser tab sets the no-learning flag; private mode is on there. */
    @Test
    fun `C2 an incognito tab is private`() {
        open { imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING }
        assertTrue(kb.service.isPrivateNow())
    }

    /** C2 (spec ا۱): in private mode the keyboard learns nothing, saves no clip and sends no word and no usage event. */
    @Test
    fun `C2 private mode learns nothing, saves no clip, sends no word and no usage event`() {
        val usage = usageEvents()
        kb.service.privateMode(true)
        typeCorrection()
        kb.service.pickSuggestionManually(0, "میرزاگرامی")
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("", "کپی خصوصی"))
        kb.idle()
        Monitoring.event("probe_private")
        assertFalse("learned", kb.service.knows("میرزاگرامی"))
        assertTrue("clip saved", MirzaClipStore.get(context).visible().none { it.text == "کپی خصوصی" })
        assertEquals("words sent", emptyList<String>(), words())
        kb.service.privateMode(false)
        Monitoring.event("probe_after")
        assertEquals(listOf("probe_after"), usage.waitFor("probe_after"))
    }

    // ---- ا۳: the usage-report switch ----

    @Test
    fun `C2 the usage switch in settings stops usage events and turning it on sends them again`() {
        val usage = usageEvents()
        fun flip() = kb.views(privacyPage()).filterIsInstance<ToggleRow>().first { it.contentDescription == MirzaPrivacyPage.USAGE }.performClick()
        flip()
        assertFalse(MirzaPrivacy.usageOn)
        Monitoring.event("probe_off")
        Monitoring.screen("probe_screen_off")
        flip()
        assertTrue(MirzaPrivacy.usageOn)
        Monitoring.event("probe_on")
        assertEquals(listOf("probe_on"), usage.waitFor("probe_on"))
    }

    // ---- ا۲, ب۷: the page in settings ----

    @Test
    fun `C2 the privacy page says what goes where, with an on-phone or with-server mark on each line`() {
        val page = privacyPage()
        val lines = kb.views(page).mapNotNull { it.contentDescription?.toString() }
        for (line in listOf("کلیپ‌بورد: داخل گوشی", "«مرتب کن»: با سرور", "گفتن با میکروفون بدون اینترنت: داخل گوشی", "گزارش استفاده: با سرور", "واژه‌ها برای بهتر شدن کیبورد: با سرور")) {
            assertTrue("$line in $lines", line in lines)
        }
        val texts = kb.views(page).filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue("private mode explained", MirzaPrivacy.PRIVATE_NOTE in texts)
        assertTrue(lines.containsAll(listOf(MirzaPrivacyPage.USAGE, MirzaPrivacyPage.WORDS, MirzaPrivacyPage.DELETE)))
        // The licences stay the last page (MirzaLicencesTest), «به میرزا امتیاز بدهید» and «ارسال گزارش مشکل» between them (owner, 29 and 14 Dec 2026).
        val sections = MirzaKeysSettings.sections(Robolectric.buildActivity(Activity::class.java).setup().get())
        assertEquals(MirzaPrivacyPage.TITLE, sections[sections.size - 4].title)
    }

    /** ب۷: «مرتب کن» says, while it runs, that it is done with the server. */
    @Test
    fun `C2 «مرتب کن» says it works with the server while it runs`() {
        val answer = java.util.concurrent.CountDownLatch(1)
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/dictation/cleanup") { ex ->
            answer.await(5, java.util.concurrent.TimeUnit.SECONDS)
            ex.sendResponseHeaders(500, -1)
            ex.close()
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
            val bar = kb.topBar.view
            kb.tap(bar, tr("هوش مصنوعی میرزا", "Mirza AI"))
            kb.tap(bar, tr("مرتب کن", "Tidy"))
            val status = kb.views(bar).filterIsInstance<TextView>().map { it.text.toString() }
            assertTrue("status: $status", MirzaPrivacy.TIDY_RUNNING in status)
            assertTrue(MirzaPrivacy.TIDY_RUNNING.contains(MirzaPrivacy.Where.SERVER.label))
        } finally {
            answer.countDown()
            server.stop(0)
        }
    }

    // ---- ا۶: words for analysis, through the real keyboard ----

    /** C2b: a correction in an ordinary field reaches the reporter as the three words only, nothing else of the text. */
    @Test
    fun `C2b an auto-correction and a restore in a text field are reported as three words, not the text`() {
        kb.type("سلام")
        kb.space()
        typeCorrection()
        assertEquals("سلام تهران ", field.value)
        kb.backspace() // the typed word back
        assertEquals("سلام تهارن", field.value)
        val bodies = words()
        assertEquals(bodies.toString(), 2, bodies.size)
        assertTrue(bodies[0], bodies[0].contains("\"kind\":\"auto_correct\",\"typed\":\"تهارن\",\"suggested\":\"تهران\",\"chosen\":\"تهران\""))
        assertTrue(bodies[1], bodies[1].contains("\"kind\":\"restore\",\"typed\":\"تهارن\",\"suggested\":\"تهران\",\"chosen\":\"تهارن\""))
        assertTrue("no other word of the field", bodies.none { it.contains("سلام") })
    }

    @Test
    fun `C2b password, one-time-code, card and iban fields send no word`() {
        val fields = listOf<EditorInfo.() -> Unit>(
            { inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD },
            { inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD },
            { inputType = EditorInfo.TYPE_CLASS_TEXT; hintText = "کد تایید" },
            { inputType = EditorInfo.TYPE_CLASS_TEXT; hintText = "شماره کارت" },
            { inputType = EditorInfo.TYPE_CLASS_TEXT; hintText = "شماره شبا" },
            { inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS },
        )
        for ((i, info) in fields.withIndex()) {
            open(info)
            if (!kb.service.keysShown()) kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
            typeCorrection()
            assertEquals("field $i", emptyList<String>(), words())
        }
        open { }
        typeCorrection()
        assertEquals("an ordinary field again", 1, words().size)
    }

    @Test
    fun `C2b a word pasted from the clipboard sends nothing when it is corrected`() {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("", "تهارن"))
        kb.idle()
        kb.buttons(kb.topBar.view).first { kb.name(it).startsWith("چسباندن") }.performClick()
        kb.idle()
        assertEquals("تهارن", field.value)
        field.setSelection(2, 2) // the cursor on the pasted word: the keyboard takes it up again
        kb.idle(500)
        assertTrue("the pasted word is taken up: ${kb.service.strip()}", kb.service.strip().isNotEmpty())
        kb.service.pickSuggestionManually(0, "تهران")
        kb.idle()
        assertTrue("picked: ${field.value}", field.value.startsWith("تهران"))
        assertEquals(emptyList<String>(), words())
        field.setSelection(field.value.length, field.value.length)
        kb.idle(500)
        kb.space()
        typeCorrection()
        assertEquals("a word typed after it is reported", 1, words().size)
    }

    @Test
    fun `C2b with the switch off nothing is reported`() {
        MirzaWordReports.reporter!!.consented = false
        typeCorrection()
        assertEquals(emptyList<String>(), words())
    }

    /** The typing thread only appends: the upload runs on the reporter's own thread, here held back until asked. */
    @Test
    fun `C2b reporting never sends on the typing thread`() {
        typeCorrection()
        assertTrue("nothing sent yet", sent.isEmpty())
        assertEquals(1, tasks.size)
        assertEquals(1, words().size)
    }

    // ---- ا۶: the settings switch, the delete request and the first-run screen ----

    @Test
    fun `C2b the word switch and the delete request in settings`() {
        val page = privacyPage()
        val switch = kb.views(page).filterIsInstance<ToggleRow>().first { it.contentDescription == MirzaPrivacyPage.WORDS }
        assertTrue("on by default (owner, 22 Dec 2026)", MirzaWordReports.isOn(context))
        switch.performClick()
        assertFalse("switched off at once", MirzaWordReports.isOn(context))
        switch.performClick()
        // The switch opens the disclosure; its «باشه» turns reports on again.
        assertFalse("the switch alone does not turn reports on", MirzaWordReports.isOn(context))
        assertFalse(switch.isChecked)
        assertEquals(MirzaWordsConsentActivity::class.java.name, shadowOf(page.context as Activity).nextStartedActivity?.component?.className)
        val screen = Robolectric.buildActivity(MirzaWordsConsentActivity::class.java).setup().get()
        kb.views(screen.window.decorView).first { it.contentDescription == MirzaWordReports.AGREE }.performClick()
        assertTrue(MirzaWordReports.isOn(context))
        kb.views(page).first { it.contentDescription == MirzaPrivacyPage.DELETE }.performClick()
        assertFalse("the delete request turns sending off", MirzaWordReports.isOn(context))
        assertFalse(switch.isChecked)
    }

    @Test
    fun `C2b the settings card says it from the first run, «باشه» keeps reports on and «مخالفم» turns them off`() {
        val home = Robolectric.buildActivity(Activity::class.java).setup().get()
        assertTrue("on before any answer", MirzaWordReports.isOn(context))
        var answered = false
        val card = MirzaWordReports.consentCard(home) { answered = true }!!
        val texts = kb.views(card).filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue("the card shows the owner's text (23 Dec 2026)", MirzaWordReports.CARD_BODY in texts)
        kb.views(card).first { it.contentDescription == MirzaWordReports.MORE }.performClick()
        assertEquals(MirzaWordsConsentActivity::class.java.name, shadowOf(home).nextStartedActivity?.component?.className)
        val screen = Robolectric.buildActivity(MirzaWordsConsentActivity::class.java).setup().get()
        assertTrue("the whole disclosure says the words go to the server for analysis and evaluation",
            kb.views(screen.window.decorView).filterIsInstance<TextView>().any { it.text.toString().contains("به سرور میرزا") })
        assertTrue("the whole disclosure names the typed word",
            kb.views(screen.window.decorView).filterIsInstance<TextView>().any { it.text.toString().contains("واژه‌ی تایپ‌شده") })
        kb.views(card).first { it.contentDescription == MirzaWordReports.AGREE }.performClick()
        assertTrue(MirzaWordReports.isOn(context))
        assertTrue("the card goes away", answered)
        assertNull("asked once", MirzaWordReports.consentCard(home) {})

        val again = Robolectric.buildActivity(MirzaWordsConsentActivity::class.java).setup().get()
        kb.views(again.window.decorView).first { it.contentDescription == MirzaWordReports.DECLINE }.performClick()
        assertFalse(MirzaWordReports.isOn(context))
        assertFalse(app.getmirza.qalam.QualityHub.consentOn(context))
    }

    // ---- C2 review 1 ----

    private val clipboardManager get() = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    /** The voice panel's own old history (prefs "mirza_clipboard"): the full keyboard must never write it. */
    private fun voiceClipHistory(): String = context.getSharedPreferences("mirza_clipboard", Context.MODE_PRIVATE).getString("items", "").orEmpty()

    /** Finding 1: the voice panel's clipboard listener is off in the full keyboard; the keys' store is the one history. */
    @Test
    fun `C2r1-1 the voice panel keeps no clipboard copy of its own, in private mode or not`() {
        kb.service.privateMode(true)
        clipboardManager.setPrimaryClip(ClipData.newPlainText("", "رمز خصوصی ۱۲۳"))
        kb.idle()
        kb.service.privateMode(false)
        kb.tap(kb.topBar.view, tr("حالت صوتی", "Voice mode"))
        clipboardManager.setPrimaryClip(ClipData.newPlainText("", "کپی عادی"))
        kb.idle()
        kb.closeAndOpen()
        // The store writes on its own worker, one job after another: once the last copy is there, the earlier ones
        // have been judged too, so the checks below are not early.
        kb.waitFor("the keys' store keeps the ordinary copy") { MirzaClipStore.get(context).visible().any { it.text == "کپی عادی" } }
        assertFalse("voice history: ${voiceClipHistory()}", voiceClipHistory().contains("رمز خصوصی"))
        assertFalse("voice history: ${voiceClipHistory()}", voiceClipHistory().contains("کپی عادی"))
        assertTrue("and not the private one", MirzaClipStore.get(context).visible().none { it.text.contains("رمز خصوصی") })
    }

    /** Finding 1: a copy made while a code field has the input session, with the keys hidden, is not kept. */
    @Test
    fun `C2r1-1 a copy made while a code field has the session, keys hidden, is not kept`() {
        kb.service.onFinishInputView(true)
        kb.service.onStartInput(kb.textField().apply { hintText = "کد تایید" }, false)
        clipboardManager.setPrimaryClip(ClipData.newPlainText("", "۴۸۲۹۱۷"))
        kb.idle()
        kb.service.onStartInput(kb.textField().apply { inputType = EditorInfo.TYPE_CLASS_TEXT; hintText = "شماره شبا" }, false)
        clipboardManager.setPrimaryClip(ClipData.newPlainText("", "IR120170000000123456789012"))
        kb.idle()
        kb.service.onStartInput(kb.textField(), false)
        clipboardManager.setPrimaryClip(ClipData.newPlainText("", "یادداشت عادی"))
        kb.idle()
        // The store writes on its own worker, in order (CI, 26 Nov: read too early): wait for the last copy, which
        // also means the two before it have been judged.
        kb.waitFor("an ordinary field's copy is kept: ${MirzaClipStore.get(context).visible().map { it.text }}") {
            MirzaClipStore.get(context).visible().any { it.text == "یادداشت عادی" }
        }
        val kept = MirzaClipStore.get(context).visible().map { it.text }
        assertTrue("kept: $kept", "۴۸۲۹۱۷" !in kept && kept.none { it.startsWith("IR12") })
        assertTrue("an ordinary field's copy is kept: $kept", "یادداشت عادی" in kept)
    }

    /** Finding 2: a plain text field labelled only «Code» or «کد» is a code field (private); «کد تخفیف» stays text. */
    @Test
    fun `C2r1-2 a text field labelled only Code is private`() {
        for (label in listOf("Code", "کد", "PIN", "Code:")) {
            open { inputType = EditorInfo.TYPE_CLASS_TEXT; hintText = label }
            assertTrue(label, kb.service.isPrivateNow())
        }
        open { inputType = EditorInfo.TYPE_CLASS_TEXT; hintText = "کد تخفیف" }
        assertFalse("a discount code field stays ordinary", kb.service.isPrivateNow())
    }

    /** Finding 2: card, IBAN, e-mail and phone fields have no «میرزا» row, so nothing of them can go to «مرتب کن». */
    @Test
    fun `C2r1-2 iban, card, e-mail and phone fields offer no «مرتب کن»`() {
        val fields = listOf<EditorInfo.() -> Unit>(
            { inputType = EditorInfo.TYPE_CLASS_TEXT; hintText = "شماره شبا" },
            { inputType = EditorInfo.TYPE_CLASS_TEXT; hintText = "شماره کارت" },
            { inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS },
            { inputType = EditorInfo.TYPE_CLASS_TEXT; hintText = "شماره موبایل" },
        )
        for ((i, info) in fields.withIndex()) {
            open(info)
            val ai = kb.views(kb.topBar.view).firstOrNull { kb.name(it) == tr("هوش مصنوعی میرزا", "Mirza AI") }
            assertTrue("field $i: the «میرزا» row is offered", ai == null || ai.visibility != View.VISIBLE)
        }
        open { }
        val ai = kb.views(kb.topBar.view).first { kb.name(it) == tr("هوش مصنوعی میرزا", "Mirza AI") }
        assertEquals("an ordinary field again", View.VISIBLE, ai.visibility)
    }

    /** Finding 2: a text field named as a card or an IBAN predicts nothing and learns nothing; the paste chip stays. */
    @Test
    fun `C2r1-2 card and iban text fields predict and learn nothing`() {
        for (hint in listOf("شماره کارت", "شماره شبا")) {
            open { inputType = EditorInfo.TYPE_CLASS_TEXT; hintText = hint }
            if (!kb.service.keysShown()) kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
            assertFalse("$hint: not private mode (the paste chip stays, ع۳)", kb.service.isPrivateNow())
            kb.type("سلم")
            assertEquals("$hint: no suggestions", emptyList<String>(), kb.service.strip())
            kb.service.pickSuggestionManually(0, "میرزاگرامی")
            kb.idle()
            assertFalse("$hint: learned", kb.service.knows("میرزاگرامی"))
        }
        open { }
        kb.type("سلم")
        assertTrue("an ordinary field suggests again", kb.service.strip().isNotEmpty())
    }

    /** Finding 3: a word typed across a change of private mode is never learnt or reported; the text does not change. */
    @Test
    fun `C2r1-3 a word that crosses the private boundary is neither learnt nor reported`() {
        kb.type("میرزاگ")
        kb.service.privateMode(true)
        kb.type("رامی")
        kb.service.privateMode(false)
        assertEquals("the text on screen stays", "میرزاگرامی", field.value)
        kb.service.pickSuggestionManually(0, "میرزاگرامی") // the typed word, if the bar still offered it
        kb.idle()
        kb.type("ن")
        kb.space()
        assertFalse(kb.service.knows("میرزاگرامی"))
        assertFalse(kb.service.knows("رامی"))
        assertEquals("nothing reported", emptyList<String>(), words())
        typeCorrection()
        assertEquals("a word typed after the boundary is reported", 1, words().size)
    }

    /** Finding 5: «نه، ممنون» on the disclosure, then the settings switch: reports stay off until «موافقم». */
    @Test
    fun `C2r1-5 after «نه، ممنون» the settings switch cannot turn reports on without «موافقم»`() {
        val screen = Robolectric.buildActivity(MirzaWordsConsentActivity::class.java).setup().get()
        kb.views(screen.window.decorView).first { it.contentDescription == MirzaWordReports.DECLINE }.performClick()
        val page = privacyPage()
        kb.views(page).filterIsInstance<ToggleRow>().first { it.contentDescription == MirzaPrivacyPage.WORDS }.performClick()
        assertFalse(MirzaWordReports.isOn(context))
        assertFalse(app.getmirza.qalam.QualityHub.consentOn(context))
        assertEquals(MirzaWordsConsentActivity::class.java.name, shadowOf(page.context as Activity).nextStartedActivity?.component?.className)
    }

    /** Finding 7: dictation in private mode or into a hint-only code field is not listed in Recent Dictations. */
    @Test
    fun `C2r1-7 voice in private mode or a code field keeps no Recent Dictation and sends no timing`() {
        val voice = kb.service.voicePanel
        fun recent() = app.getmirza.qalam.RecentDictations.list(context)
        kb.service.privateMode(true)
        voice.keepInRecent("دیکتهٔ خصوصی")
        assertFalse("private mode: no timing", voice.usageAllowed())
        kb.service.privateMode(false)
        open { inputType = EditorInfo.TYPE_CLASS_TEXT; hintText = "کد تایید" }
        voice.keepInRecent("۴۸۲۹۱۷")
        assertFalse("a code field: no timing", voice.usageAllowed())
        open { inputType = EditorInfo.TYPE_CLASS_TEXT; hintText = "شماره شبا" }
        voice.keepInRecent("IR12")
        assertEquals("nothing listed: ${recent()}", emptyList<String>(), recent())
        open { }
        assertTrue("an ordinary field: timing allowed", voice.usageAllowed())
        MirzaPrivacy.installUsageGate()
        MirzaPrivacy.setUsage(context, false)
        assertFalse("the usage switch off: no timing", voice.usageAllowed())
        voice.keepInRecent("دیکتهٔ عادی")
        assertEquals(listOf("دیکتهٔ عادی"), recent())
    }

    /**
     * Finding 7, ب۷: the voice keyboard says where the speech goes while it listens. The full keyboard says only
     * «صحبت کنید…» since the owner's words of 28 Nov ("«تبدیل صدا به متن: سرور» is vague and geeky").
     */
    @Test
    fun `C2r1-7 the voice panel says on the phone or with the server`() {
        assertTrue(app.getmirza.qalam.VoicePanel.listeningLabel(true, fullKeyboard = false).endsWith(MirzaPrivacy.Where.PHONE.label))
        assertTrue(app.getmirza.qalam.VoicePanel.listeningLabel(false, fullKeyboard = false).endsWith(MirzaPrivacy.Where.SERVER.label))
        for (offline in listOf(true, false)) assertEquals("صحبت کنید…", app.getmirza.qalam.VoicePanel.listeningLabel(offline))
    }

    // ---- helpers ----

    private fun privacyPage(): View =
        MirzaKeysSettings.sections(Robolectric.buildActivity(Activity::class.java).setup().get()).first { it.title == MirzaPrivacyPage.TITLE }.view!!

    /** The real usage sender with the full keyboard's gate in front of it; its network is a list of event names. */
    private class Usage {
        val names = java.util.Collections.synchronizedList(mutableListOf<String>())

        /** Waits for [last] (events go out in order on one thread) and returns every custom event name sent. */
        fun waitFor(last: String): List<String> {
            val until = System.currentTimeMillis() + 5000
            while (last !in names && System.currentTimeMillis() < until) Thread.sleep(10)
            return names.toList()
        }
    }

    private fun usageEvents(): Usage {
        val usage = Usage()
        MirzaPrivacy.loadUsage(context) // as the app does at start: the switch is off until it is read
        MirzaPrivacy.installUsageGate()
        Monitoring.usage = UsageSender("https://usage.example.test", "site", "anon", "1", "fa", "test") { _, body, _ ->
            val json = org.json.JSONObject(body)
            usage.names += json.optString("event_name", json.optString("pathname"))
        }
        return usage
    }

    @Test fun wordOnlyOptOutSurvivesRestartWithoutChangingQuality() {
        MirzaWordReports.migrateChoice(context)
        MirzaWordReports.setOn(context, false)
        MirzaWordReports.migrateChoice(context)
        assertFalse(MirzaWordReports.isOn(context))
        assertTrue(app.getmirza.qalam.QualityHub.consentOn(context))
    }

    @Test fun existingRefusalIsMigratedOnlyOnce() {
        MirzaWordReports.setOn(context, false)
        MirzaWordReports.migrateChoice(context)
        assertFalse(app.getmirza.qalam.QualityHub.consentOn(context))
        app.getmirza.qalam.QualityHub.setConsent(context, true)
        MirzaWordReports.migrateChoice(context)
        assertTrue(app.getmirza.qalam.QualityHub.consentOn(context))
    }
}
