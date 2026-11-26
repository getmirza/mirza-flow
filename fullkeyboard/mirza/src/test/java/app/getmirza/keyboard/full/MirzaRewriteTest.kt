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
    /** The bodies the stand-in server received. */
    private val sent = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
    private lateinit var prefs: app.getmirza.qalam.Prefs

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/dictation/cleanup") { ex ->
            val got = JSONObject(ex.requestBody.readBytes().toString(Charsets.UTF_8))
            sent += got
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
    private val englishAction = tr("انگلیسی", "English")
    private val bullets = tr("فهرست", "Bullets")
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
        assertEquals("style english sent", "english", sent.last().getString("style"))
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
        ask(bullets, "• سلام\n• فردا میام")
        assertEquals("bullets", sent.last().getString("style"))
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
    private fun dictate(transcript: String) {
        val panel = kb.service.voicePanel
        panel.javaClass.getDeclaredMethod("markRecordStart").apply { isAccessible = true }.invoke(panel)
        val controller = panel.javaClass.getDeclaredField("controller").apply { isAccessible = true }.get(panel)
        val ports = controller.javaClass.getDeclaredField("ports").apply { isAccessible = true }.get(controller) as DictationPorts
        ports.commit(transcript, TextOrigin.SERVER)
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
        assertEquals("english", sent.single().getString("style"))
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
        assertEquals("متن$persian", field.value)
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

    private fun statusText(): String = kb.views(bar).filter { kb.shown(it, bar) }
        .mapNotNull { (it as? android.widget.TextView)?.text?.toString() }.joinToString(" | ")
}
