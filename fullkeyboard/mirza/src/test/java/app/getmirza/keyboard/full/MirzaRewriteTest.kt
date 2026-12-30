package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.DictationPorts
import app.getmirza.qalam.TextOrigin
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * V4 (spec ص۵, ص۶, م۶, م۱۰; principle 2: the tone belongs to the person; principle 3: everything restorable). The
 * «میرزا» row offers «لحن» (four choices), «انگلیسی» and «فهرست». The server's text is a proposal: a page shows it
 * beside the person's text, and it goes in only after «بگذار»; «برگردان» gives the person's text back. The voice mode
 * «فارسی بگو، انگلیسی بنویس» sends the transcript with style english and shows the Persian for comparison.
 * The real service on a fake field; a local stand-in server answers (no real sign-in, no real text).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaRewriteTest {
    private val kb = KeyboardHarness()
    private val field get() = kb.field
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var server: HttpServer
    /** What the stand-in server answers for the next request. */
    @Volatile private var answer = ""
    @Volatile private var echoStyle = true
    /** While set, the stand-in server holds its answer until the test opens it (a request that is still running). */
    @Volatile private var hold: java.util.concurrent.CountDownLatch? = null
    /** The bodies the stand-in server received. */
    private val sent = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
    private lateinit var prefs: app.getmirza.qalam.Prefs

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/dictation/cleanup") { ex ->
            val got = JSONObject(ex.requestBody.readBytes().toString(Charsets.UTF_8))
            sent += got
            hold?.await(20, java.util.concurrent.TimeUnit.SECONDS)
            val body = JSONObject().put("text", answer).put("uid", "t1").put("raw_text", got.getString("text"))
                .apply { if (echoStyle) put("style", got.opt("style")) }.toString().toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        kb.start()
        kb.attachWindow()
        prefs = app.getmirza.qalam.Prefs(context)
        prefs.apiBase = "http://127.0.0.1:${server.address.port}"
        signIn()
        online(true)
    }

    @After
    fun tearDown() {
        hold?.countDown()
        kb.stop()
        server.stop(0)
    }

    private fun signIn() {
        fun b64(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        prefs.accessToken = b64("""{"alg":"none"}""") + "." + b64("""{"sub":"u","exp":${System.currentTimeMillis() / 1000 + 3600}}""") + ".sig"
    }

    private fun online(on: Boolean) {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
        if (on) {
            shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
            shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
    }

    private val bar get() = kb.topBar.view
    private val names get() = kb.buttons(bar).map(kb::name)
    private val page get() = kb.rewritePanel

    private val tone = tr("لحن", "Tone")
    private val englishAction = tr("ترجمه", "Translate")
    private val bullets = tr("ویراستاری", "Proofread")
    private val use = tr("بگذار", "Use it")
    private val no = tr("نه", "No")
    private val undo = tr("برگردان", "Undo")
    private val ai = tr("هوش مصنوعی میرزا", "Mirza AI")

    private fun toKeys() {
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.putOnScreen()
        kb.idle(500)
    }

    /** The person's text is in the field; the «میرزا» row is open. */
    private fun openRow(text: String, selStart: Int = 0, selEnd: Int = selStart) {
        toKeys()
        field.appReplace(text, cursor = 0)
        kb.idle()
        if (selStart != selEnd || selStart != 0) field.setSelection(selStart, selEnd)
        kb.idle(500)
        kb.tap(bar, ai)
    }

    /** Taps [action] and waits for the proposal. */
    private fun ask(action: String, server: String) {
        answer = server
        kb.tap(bar, action)
        // «ترجمه» opens the languages first; the Persian text offers English as its first choice.
        if (action == englishAction) kb.tap(bar, tr("انگلیسی", "English"))
        kb.waitFor("the proposal") { shadowOf(android.os.Looper.getMainLooper()).idle(); use in names }
    }

    /** The texts the proposal page shows now (empty when it is closed). */
    private fun pageTexts(): List<String> = if (!page.isShowing) emptyList() else
        kb.views(page.view).filter { kb.shown(it, page.view) }.mapNotNull { (it as? android.widget.TextView)?.text?.toString() }

    private val persian = "سلام می‌خوام فردا بیام"
    private val english = "Hi, I want to come tomorrow."

    @Test
    fun `V4-1 the row offers tidy, tone, English and bullets, and tone opens its four choices`() {
        openRow(persian)
        for (label in listOf(tr("مرتب کن", "Tidy"), tone, englishAction, bullets)) {
            assertTrue("«$label» in $names", label in names)
        }
        kb.tap(bar, tone)
        for (t in MirzaRewrite.TONES) assertTrue("«${t.label}» in $names", t.label in names)
        assertFalse("the tone choices stand in place of the actions: $names", englishAction in names)
        kb.tap(bar, tr("بستن", "Close"))
        assertTrue("close from the tones goes back to the actions: $names", englishAction in names)
        assertTrue("nothing was sent", sent.isEmpty())
    }

    @Test
    fun `V4-2 English is a proposal beside the Persian - nothing changes until «بگذار», then «برگردان» gives the Persian back`() {
        openRow(persian)
        ask(englishAction, english)
        assertEquals("the translation style sent", "translate", sent.last().getString("style"))
        assertEquals("into English", "en", sent.last().getString("target_language"))
        assertEquals("the whole field sent", persian, sent.last().getString("text"))
        assertEquals("nothing replaced without a tap", persian, field.value)
        val shown = pageTexts()
        assertTrue("the page shows the English: $shown", english in shown)
        assertTrue("the page shows the person's text beside it: $shown", persian in shown)
        kb.tap(bar, use)
        kb.idle(500)
        assertEquals(english, field.value)
        assertFalse("the page closed", page.isShowing)
        kb.tap(bar, undo)
        kb.idle(500)
        assertEquals(persian, field.value)
    }

    @Test
    fun `V4-3 «نه» keeps the person's text and writes nothing`() {
        openRow(persian)
        ask(bullets, "سلام، فردا میام")
        assertEquals("proofread", sent.last().getString("style"))
        kb.tap(bar, no)
        kb.idle(500)
        assertEquals(persian, field.value)
        assertFalse(use in names)
        assertFalse("the page closed", page.isShowing)
        assertTrue("the actions are back: $names", tone in names)
    }

    @Test
    fun `V4-4 a tone on a selection rewrites only the selection, and a changed word restores alone`() {
        val text = "سلام. می‌خوام فردا بیام"
        openRow(text, 6, text.length)
        kb.tap(bar, tone)
        ask(MirzaRewrite.FORMAL.label, "می‌خواهم فردا بیایم")
        assertEquals("formal", sent.last().getString("style"))
        assertEquals("می‌خوام فردا بیام", sent.last().getString("text"))
        kb.tap(bar, use)
        kb.idle(500)
        assertEquals("سلام. می‌خواهم فردا بیایم", field.value)
        field.setSelection(8, 8) // on «می‌خواهم»
        kb.idle(500)
        assertTrue("strip: ${kb.service.strip()}", "می‌خوام" in kb.service.strip())
        kb.pick("می‌خوام")
        assertEquals("سلام. می‌خوام فردا بیایم", field.value)
    }

    @Test
    fun `V4-5 text changed while the proposal shows - «بگذار» writes nothing`() {
        openRow(persian)
        ask(englishAction, english)
        field.appReplace("$persian باشه", cursor = 0)
        kb.idle(500)
        if (use in names) kb.tap(bar, use)
        kb.idle(500)
        assertEquals("$persian باشه", field.value)
    }

    @Test
    fun `V4-6 signed out offers «ورود», offline says it needs internet, and nothing is sent`() {
        prefs.accessToken = ""
        openRow(persian)
        assertTrue("«ورود» offered: $names", ServerActionState.Button.SIGN_IN.label in names)
        assertFalse("no rewrite without an account: $names", englishAction in names)
        kb.tap(bar, tr("بستن", "Close"))
        signIn()
        online(false)
        kb.tap(bar, ai)
        kb.tap(bar, bullets)
        assertTrue("offline message: ${statusText()}", "این کار اینترنت می‌خواهد" in statusText())
        assertTrue("nothing sent", sent.isEmpty())
        assertEquals(persian, field.value)
    }

    @Test
    fun `V4-7 private mode does not offer the rewrites and sends nothing`() {
        toKeys()
        field.appReplace(persian, cursor = 0)
        kb.service.privateMode(true)
        kb.idle(500)
        kb.tap(bar, tr("ابزارها", "Tools"))
        kb.tap(bar, ai)
        for (label in listOf(tone, englishAction, bullets)) {
            assertFalse("«$label» not offered in private mode: $names", label in names)
        }
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `V4-11 private mode switched on while the proposal shows drops it and writes nothing`() {
        openRow(persian)
        ask(englishAction, english)
        kb.service.privateMode(true)
        kb.idle(500)
        assertFalse("no «بگذار»: $names", use in names)
        assertFalse("the page closed", page.isShowing)
        assertEquals(persian, field.value)
    }

    @Test
    fun `V4-12 closing the row while the proposal shows is «نه»`() {
        openRow(persian)
        ask(tone.let { kb.tap(bar, it); MirzaRewrite.SHORTER.label }, "فردا میام")
        assertEquals("shorter", sent.last().getString("style"))
        kb.tap(bar, tr("بستن", "Close"))
        kb.idle(500)
        assertFalse("the page closed", page.isShowing)
        assertEquals(persian, field.value)
        kb.tap(bar, ai)
        assertFalse("no proposal left: $names", use in names)
    }

    // ---- ص۶: «فارسی بگو، انگلیسی بنویس» on the voice screen ----

    /** Feed a recognized transcript through the same final-result port as the dictation controller. */
    private fun dictate(transcript: String, origin: TextOrigin = TextOrigin.SERVER) {
        val panel = kb.service.voicePanel
        panel.javaClass.getDeclaredMethod("markRecordStart").apply { isAccessible = true }.invoke(panel)
        val controller = panel.javaClass.getDeclaredField("controller").apply { isAccessible = true }.get(panel)
        val ports = controller.javaClass.getDeclaredField("ports").apply { isAccessible = true }.get(controller) as DictationPorts
        ports.commit(transcript, origin)
        kb.idle(500)
    }

    private val englishTool = tr("فارسی بگو، انگلیسی بنویس", "Speak Persian, write English")
    private val moreTools = tr("ابزارهای بیشتر", "More tools")

    private fun enableVoiceEnglish() {
        kb.tap(kb.voiceView, moreTools)
        kb.tap(kb.voiceView, englishTool)
    }

    @Test
    fun `V4-8 voice English shows both texts before writing and can restore the Persian`() {
        field.appReplace("متن", cursor = 3)
        kb.idle(500)
        enableVoiceEnglish()
        answer = english
        dictate(persian)
        kb.waitFor("the voice proposal") { use in names }
        assertEquals("english", sent.single().getString("style")) // the voice review keeps the plain English style
        assertEquals(persian, sent.single().getString("text"))
        assertEquals("متن", field.value)
        assertTrue("both texts show: ${pageTexts()}", pageTexts().containsAll(listOf(persian, english)))
        kb.tap(bar, use)
        kb.idle(500)
        assertEquals("متن$english", field.value)
        toKeys()
        field.setSelection(0, 0)
        kb.idle(500)
        assertTrue("the Mirza row offers restore: $names", undo in names)
        kb.tap(bar, undo)
        kb.idle(500)
        // Review 1, finding 3: «برگردان» gives back what the field held before, not the transcript.
        assertEquals("متن", field.value)
        assertEquals("the Persian stays in «دیکته‌های اخیر»", listOf(persian), recent())
    }

    @Test
    fun `V4-9 voice English mode ends with the field`() {
        enableVoiceEnglish()
        kb.closeAndOpen()
        kb.idle(500)
        dictate(persian)
        assertEquals(persian, field.value)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `V4-10 private mode hides voice English mode and turns it off`() {
        enableVoiceEnglish()
        kb.service.privateMode(true)
        kb.idle()
        assertFalse(kb.buttons(kb.voiceView).any { kb.name(it) == englishTool })
        kb.service.privateMode(false)
        kb.idle()
        dictate(persian)
        assertEquals(persian, field.value)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `V4-13 the person can choose the Persian transcript instead of the English`() {
        enableVoiceEnglish()
        answer = english
        dictate(persian)
        kb.waitFor("the voice proposal") { use in names }
        kb.tap(bar, tr("متن فارسی", "Use Persian"))
        kb.idle(500)
        assertEquals(persian, field.value)
        assertFalse(page.isShowing)
    }

    @Test
    fun `V4-14 an older cleanup server leaves the voice transcript available as Persian only`() {
        enableVoiceEnglish()
        answer = "نسخهٔ پاک‌نویس شده"
        echoStyle = false
        dictate(persian)
        val usePersian = tr("متن فارسی", "Use Persian")
        kb.waitFor("the Persian fallback") { usePersian in names }
        assertEquals("", field.value)
        assertEquals(listOf(persian), pageTexts().filter { it == persian || it == answer })
        assertFalse(use in names)
        kb.tap(bar, usePersian)
        kb.idle(500)
        assertEquals(persian, field.value)
    }

    // ---- Review 1: a dictation is never lost (spec principle 3) ----

    private fun recent() = app.getmirza.qalam.RecentDictations.list(context)
    private val usePersian = tr("متن فارسی", "Use Persian")
    private val close = tr("بستن", "Close")
    private fun voiceShown() = kb.voiceView.visibility == android.view.View.VISIBLE

    /** The Persian went in as a normal dictation: in the field, once in «دیکته‌های اخیر», and the voice screen is back. */
    private fun assertWrittenAsDictation(expected: String) {
        assertEquals(expected, field.value)
        assertEquals("kept once in «دیکته‌های اخیر»", listOf(persian), recent())
        assertFalse("no proposal left: $names", use in names || usePersian in names)
        assertFalse("the page closed", page.isShowing)
        assertTrue("the voice screen is back", voiceShown())
    }

    @Test
    fun `V4-15 voice English while «مرتب کن» is running writes the Persian as a normal dictation`() {
        enableVoiceEnglish()
        toKeys()
        field.appReplace("متن ", cursor = 4)
        kb.idle(500)
        kb.tap(bar, ai)
        hold = java.util.concurrent.CountDownLatch(1)
        kb.tap(bar, tr("مرتب کن", "Tidy"))
        kb.waitFor("the tidy request") { sent.size == 1 }
        dictate(persian)
        assertEquals("متن $persian", field.value)
        assertEquals(listOf(persian), recent())
        assertEquals("only the tidy was sent", 1, sent.size)
        assertFalse(page.isShowing)
    }

    @Test
    fun `V4-16 voice English in an app that does not share its text writes the Persian and the voice screen stays`() {
        field.appReplace("متن ", cursor = 4)
        kb.idle(500)
        enableVoiceEnglish()
        field.extractedFrom = 1
        dictate(persian)
        assertTrue("nothing sent", sent.isEmpty())
        assertWrittenAsDictation("متن $persian")
    }

    @Test
    fun `V4-17 the row closed while the English is being made writes the Persian`() {
        enableVoiceEnglish()
        hold = java.util.concurrent.CountDownLatch(1)
        dictate(persian)
        kb.waitFor("the English request") { sent.size == 1 }
        assertEquals("kept before the review", listOf(persian), recent())
        assertEquals("", field.value)
        kb.tap(bar, close)
        kb.idle(500)
        assertWrittenAsDictation(persian)
        hold?.countDown()
        kb.idle(500)
        assertEquals("the late answer writes nothing more", persian, field.value)
    }

    @Test
    fun `V4-18 the field changed while the English is being made writes the Persian`() {
        enableVoiceEnglish()
        answer = english
        hold = java.util.concurrent.CountDownLatch(1)
        dictate(persian)
        kb.waitFor("the English request") { sent.size == 1 }
        field.appReplace("تازه ", cursor = 5)
        kb.idle(500)
        hold?.countDown()
        kb.waitFor("the Persian in the field") { shadowOf(android.os.Looper.getMainLooper()).idle(); persian in field.value }
        assertWrittenAsDictation("تازه $persian")
    }

    @Test
    fun `V4-19 closing the comparison writes the Persian`() {
        enableVoiceEnglish()
        answer = english
        dictate(persian)
        kb.waitFor("the voice proposal") { use in names }
        kb.tap(bar, close)
        kb.idle(500)
        assertWrittenAsDictation(persian)
    }

    @Test
    fun `V4-20 private mode switched on during the comparison writes the Persian and sends nothing more`() {
        enableVoiceEnglish()
        answer = english
        dictate(persian)
        kb.waitFor("the voice proposal") { use in names }
        kb.service.privateMode(true)
        kb.idle(500)
        assertEquals(persian, field.value)
        assertFalse(page.isShowing)
        assertFalse("no proposal left: $names", use in names || usePersian in names)
        assertEquals(1, sent.size)
    }

    @Test
    fun `V4-21 the text changed before «بگذار» - the Persian is written as a normal dictation`() {
        enableVoiceEnglish()
        answer = english
        dictate(persian)
        kb.waitFor("the voice proposal") { use in names }
        field.appReplace("تازه ", cursor = 5)
        kb.idle(500)
        if (use in names) kb.tap(bar, use)
        kb.idle(500)
        assertWrittenAsDictation("تازه $persian")
    }

    @Test
    fun `V4-22 the accepted English replaces a selection and «برگردان» restores the field exactly`() {
        field.appReplace("متن قدیمی", cursor = 0)
        kb.idle()
        field.setSelection(4, 9)
        kb.idle(500)
        enableVoiceEnglish()
        answer = english
        dictate(persian)
        kb.waitFor("the voice proposal") { use in names }
        kb.tap(bar, use)
        kb.idle(500)
        assertEquals("متن $english", field.value)
        assertEquals(listOf(persian), recent())
        toKeys()
        kb.tap(bar, undo)
        kb.idle(500)
        assertEquals("متن قدیمی", field.value)
    }

    @Test
    fun `V4-23 voice English signed out offers the Persian and sends nothing`() {
        enableVoiceEnglish()
        prefs.accessToken = ""
        dictate(persian)
        kb.waitFor("the Persian offered") { usePersian in names }
        assertTrue("nothing sent", sent.isEmpty())
        assertFalse("no English to accept: $names", use in names)
        assertTrue("the row says why: ${statusText()}", "برای این کار وارد حساب شوید" in statusText())
        assertEquals(listOf(persian), pageTexts().filter { it == persian })
        kb.tap(bar, usePersian)
        kb.idle(500)
        assertEquals(persian, field.value)
        assertEquals(listOf(persian), recent())
    }

    @Test
    fun `V4-24 voice English offline offers the Persian and sends nothing`() {
        enableVoiceEnglish()
        online(false)
        dictate(persian)
        kb.waitFor("the Persian offered") { usePersian in names }
        assertTrue("nothing sent", sent.isEmpty())
        assertFalse("no English to accept: $names", use in names)
        assertTrue("the row says why: ${statusText()}", "این کار اینترنت می‌خواهد" in statusText())
        kb.tap(bar, usePersian)
        kb.idle(500)
        assertEquals(persian, field.value)
    }

    @Test
    fun `V4-25 the voice English button does not switch on signed out or offline, and the dictation is written`() {
        prefs.accessToken = ""
        enableVoiceEnglish()
        signIn()
        online(false)
        kb.buttons(kb.voiceView).firstOrNull { kb.name(it) == englishTool }?.performClick()
        kb.idle()
        dictate(persian)
        assertEquals(persian, field.value)
        assertTrue("nothing sent", sent.isEmpty())
    }

    @Test
    fun `V4-26 a sensitive field has no rewrite chips and no voice English, and nothing is sent`() {
        enableVoiceEnglish()
        fun info(type: Int, hint: String? = null) = kb.textField().apply { inputType = type; hintText = hint }
        val text = android.view.inputmethod.EditorInfo.TYPE_CLASS_TEXT
        val fields = mapOf(
            "password" to info(text or android.view.inputmethod.EditorInfo.TYPE_TEXT_VARIATION_PASSWORD),
            "code" to info(text, "کد تأیید"),
            "card" to info(text, "شماره کارت مقصد"),
            "phone" to info(android.view.inputmethod.EditorInfo.TYPE_CLASS_PHONE),
            "e-mail" to info(text or android.view.inputmethod.EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS),
        )
        for ((kind, editor) in fields) {
            kb.open(editor)
            field.appReplace("", cursor = 0)
            kb.idle(500)
            assertTrue("$kind: keeps nothing", kb.service.voicePanel.keepsNothing())
            val shownInBar = kb.views(bar).filter { kb.shown(it, bar) }.map(kb::name)
            for (label in listOf(ai, tone, englishAction, bullets) + MirzaRewrite.TONES.map { it.label }) {
                assertFalse("$kind: «$label» in the bar: $shownInBar", label in shownInBar)
            }
            val voice = kb.views(kb.voiceView).filter { kb.name(it) == englishTool }
            assertTrue("$kind: voice English offered", voice.none { it.visibility == android.view.View.VISIBLE })
            voice.forEach { it.performClick() }
            dictate(persian)
            assertEquals("$kind: written as said", persian, field.value)
            assertFalse("$kind: no proposal", page.isShowing)
        }
        assertTrue("nothing sent", sent.isEmpty())
        assertEquals("nothing kept", emptyList<String>(), recent())
    }

    @Test
    fun `V4-27 offline speech in voice English goes through the offline Persian rules first`() {
        val fa = TextOrigin(onDevice = true, model = app.getmirza.qalam.OfflineModelInfo("test-fa", "fa"))
        enableVoiceEnglish()
        answer = english
        dictate("علي می ميرد ?", fa)
        kb.waitFor("the voice proposal") { use in names }
        assertEquals("the tidied Persian is sent", "علی می میرد ?", sent.single().getString("text"))
        assertEquals(listOf("علی می میرد ?"), recent())
        kb.tap(bar, usePersian)
        kb.idle(500)
        assertEquals("علی می میرد ?", field.value)
    }

    @Test
    fun `V4-28 offline speech whose review cannot show is written with its own words restorable`() {
        val fa = TextOrigin(onDevice = true, model = app.getmirza.qalam.OfflineModelInfo("test-fa", "fa"))
        enableVoiceEnglish()
        toKeys()
        field.appReplace("متن ", cursor = 4)
        kb.idle(500)
        kb.tap(bar, ai)
        hold = java.util.concurrent.CountDownLatch(1)
        kb.tap(bar, tr("مرتب کن", "Tidy")) // a request is running: the review cannot start
        kb.waitFor("the tidy request") { sent.size == 1 }
        dictate("علي", fa)
        assertEquals("متن علی", field.value)
        assertEquals("only the tidy was sent", 1, sent.size)
        field.setSelection(5, 5)
        kb.idle(500)
        assertTrue("strip: ${kb.service.strip()}", "علي" in kb.service.strip())
    }

    @Test
    fun `V4-29 the privacy page says what the rewrites and voice English send to the server`() {
        val line = MirzaPrivacy.lines(false).single { "لحن" in it.what }
        assertEquals(MirzaPrivacy.Where.SERVER, line.where)
        for (word in listOf("مرتب کن", "ترجمه", "ویراستاری")) assertTrue("«$word» named: ${line.what}", word in line.what)
        for (said in listOf("فقط وقتی خودتان دکمه را بزنید", "«فارسی بگو، انگلیسی بنویس»", "«بگذار»", "در حالت خصوصی و در کادرهای حساس")) {
            assertTrue("«$said» in the note", said in line.note)
        }
        val draft = java.io.File("../../keyboard/PRIVACY_WORDS_DRAFT.md").readText()
        assertTrue("the draft policy has the same words", line.note in draft)
    }

    private fun statusText(): String = kb.views(bar).filter { kb.shown(it, bar) }
        .mapNotNull { (it as? android.widget.TextView)?.text?.toString() }.joinToString(" | ")
}
