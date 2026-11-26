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
        for (line in listOf("کلیپ‌بورد: داخل گوشی", "«مرتب کن»: با سرور", "گفتن با میکروفون بدون اینترنت: داخل گوشی", "گزارش استفاده: با سرور", "واژه‌ها برای بهتر شدن کیبرد: با سرور")) {
            assertTrue("$line in $lines", line in lines)
        }
        val texts = kb.views(page).filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue("private mode explained", MirzaPrivacy.PRIVATE_NOTE in texts)
        assertTrue(lines.containsAll(listOf(MirzaPrivacyPage.USAGE, MirzaPrivacyPage.WORDS, MirzaPrivacyPage.DELETE)))
        // The licences stay the last page (MirzaLicencesTest).
        val sections = MirzaKeysSettings.sections(Robolectric.buildActivity(Activity::class.java).setup().get())
        assertEquals(MirzaPrivacyPage.TITLE, sections[sections.size - 2].title)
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
        assertFalse("off until «موافقم»", MirzaWordReports.isOn(context))
        switch.performClick()
        assertTrue(MirzaWordReports.isOn(context))
        kb.views(page).first { it.contentDescription == MirzaPrivacyPage.DELETE }.performClick()
        assertFalse("the delete request turns sending off", MirzaWordReports.isOn(context))
        assertFalse(switch.isChecked)
    }

    @Test
    fun `C2b the first-run screen asks once, «موافقم» turns reports on and «نه، ممنون» leaves them off`() {
        val home = Robolectric.buildActivity(Activity::class.java).setup().get()
        MirzaWordReports.askOnce(home)
        assertEquals(MirzaWordsConsentActivity::class.java.name, shadowOf(home).nextStartedActivity?.component?.className)

        val screen = Robolectric.buildActivity(MirzaWordsConsentActivity::class.java).setup().get()
        val views = kb.views(screen.window.decorView)
        val texts = views.filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue("says the words go to the server for analysis and evaluation", texts.any { it.contains("برای تحلیل و ارزیابی به سرور") })
        views.first { it.contentDescription == MirzaWordReports.AGREE }.performClick()
        assertTrue(MirzaWordReports.isOn(context))
        assertTrue(screen.isFinishing)
        MirzaWordReports.askOnce(home)
        assertNull("asked once", shadowOf(home).nextStartedActivity)

        val again = Robolectric.buildActivity(MirzaWordsConsentActivity::class.java).setup().get()
        kb.views(again.window.decorView).first { it.contentDescription == MirzaWordReports.DECLINE }.performClick()
        assertFalse(MirzaWordReports.isOn(context))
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
        MirzaPrivacy.installUsageGate()
        Monitoring.usage = UsageSender("https://usage.example.test", "site", "anon", "1", "fa", "test") { _, body, _ ->
            val json = org.json.JSONObject(body)
            usage.names += json.optString("event_name", json.optString("pathname"))
        }
        return usage
    }
}
