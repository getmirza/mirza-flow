package app.getmirza.keyboard.full

import android.content.Context
import android.content.Intent
import android.os.UserManager
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.mirza.MirzaSpeed
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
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
 * KS-1 to KS-3: a page tap must not cancel a running rewrite, private mode must report the outcome of a running
 * rewrite, and a voice dictation must not be lost when its write ends unsure.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaRunningRewriteStateTest {
    private val kb = KeyboardHarness()
    private val field get() = kb.field
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var server: HttpServer
    @Volatile private var answer = ""
    @Volatile private var hold: CountDownLatch? = null
    private val sent = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
    private lateinit var prefs: Prefs
    private val crumbs = mutableListOf<String>()

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/dictation/cleanup") { ex ->
            val got = JSONObject(ex.requestBody.readBytes().toString(Charsets.UTF_8))
            sent += got
            hold?.await(20, java.util.concurrent.TimeUnit.SECONDS)
            val body = JSONObject().put("text", answer).put("uid", "t1").put("raw_text", got.getString("text"))
                .put("style", got.opt("style")).toString().toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        kb.start()
        kb.attachWindow()
        prefs = Prefs(context)
        prefs.apiBase = "http://127.0.0.1:${server.address.port}"
        fun b64(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        prefs.accessToken = b64("""{"alg":"none"}""") + "." + b64("""{"sub":"u","exp":${System.currentTimeMillis() / 1000 + 3600}}""") + ".sig"
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        Monitoring.errors = object : Monitoring.ErrorSink {
            override fun setUser(id: String?) = Unit
            override fun setTag(key: String, value: String) = Unit
            override fun breadcrumb(category: String, message: String) { crumbs += message }
        }
    }

    @After
    fun tearDown() {
        hold?.countDown()
        Monitoring.errors = null
        shadowOf(context.getSystemService(UserManager::class.java)).setUserUnlocked(true)
        MirzaUpdates.keyboardPrivate = false
        kb.stop()
        server.stop(0)
    }

    private val bar get() = kb.topBar.view
    private val names get() = kb.buttons(bar).map(kb::name)
    private val tidy = tr("مرتب کن", "Tidy")
    private val ai = tr("هوش مصنوعی میرزا", "Mirza AI")
    private val cancel = app.getmirza.keyboard.full.ServerActionState.Button.CANCEL.label
    private val use = tr("بگذار", "Use it")
    private val persian = "سلام می‌خوام فردا بیام"

    private fun openRow(text: String) {
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.putOnScreen()
        kb.idle(500)
        field.appReplace(text, cursor = 0)
        kb.idle(500)
        kb.tap(bar, ai)
    }

    private fun texts(): List<String> = kb.views(bar).mapNotNull { (it as? TextView)?.text?.toString() }

    private val englishAction = tr("انگلیسی", "English")

    /**
     * Starts the English rewrite (a styled rewrite: the one that keeps a request «rewriteRunning») and waits until the
     * request is on its way. The stand-in server holds it until the test opens it.
     */
    private fun startEnglish() {
        hold = CountDownLatch(1)
        kb.tap(bar, englishAction)
        kb.waitFor("the English request") { sent.size == 1 }
    }

    // ---- KS-1: a page tap does not cancel a running request ------------------------------------------------------

    @Test
    fun `KS-1 a page opened while the English rewrite runs does not cancel it`() {
        openRow(persian)
        answer = english
        startEnglish()
        invokeTogglePage(ToolbarAction.EMOJI)
        kb.idle(300)
        assertTrue("the row still offers to cancel the running request: $names", cancel in names)
        hold!!.countDown()
        kb.waitFor("the English proposal after the page tap") { use in names }
    }

    private fun invokeTogglePage(action: ToolbarAction) {
        MirzaFullKeyboardService::class.java.getDeclaredMethod("togglePage", ToolbarAction::class.java)
            .apply { isAccessible = true }.invoke(kb.service, action)
    }

    // ---- KS-2: private mode during a running request reports its outcome ----------------------------------------

    @Test
    fun `KS-2 private mode switched on during the English rewrite shows the private-mode outcome and records its event`() {
        openRow(persian)
        answer = english
        startEnglish()
        kb.service.privateMode(true)
        kb.idle(300)
        val message = app.getmirza.keyboard.full.ServerActionState.messageOf(ServerActionState.Outcome.PRIVATE_MODE)
        assertTrue("the row says why it stopped: $names", message in texts())
        assertTrue("the outcome is recorded: $crumbs", crumbs.any { it.startsWith("keyboard_ai") && it.contains("outcome=private_mode") })
    }

    // ---- KS-3: a dictation whose write ends unsure is kept ------------------------------------------------------

    @Test
    fun `KS-3 the field changed while the accepted English is written keeps the Persian dictation`() {
        enableVoiceEnglish()
        answer = english
        field.ignoreReplaceText = true // the app takes the write and shows nothing: it stays pending until judged
        dictate(persian)
        kb.waitFor("the voice proposal") { use in names }
        kb.tap(bar, use)
        field.appReplace("تازه ", cursor = 5)
        // The pending write is judged when its wait ends (a delayed task of the main looper).
        kb.waitFor("the dictation written after the unsure write") {
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
            persian in field.value
        }
        assertEquals("the dictation at the cursor of the changed field", "تازه $persian", field.value)
    }

    private val englishTool = tr("فارسی بگو، انگلیسی بنویس", "Speak Persian, write English")
    private val moreTools = tr("ابزارهای بیشتر", "More tools")
    private val english = "Hi, I want to come tomorrow."

    private fun enableVoiceEnglish() {
        kb.tap(kb.voiceView, moreTools)
        kb.tap(kb.voiceView, englishTool)
    }

    private fun dictate(transcript: String) {
        val panel = kb.service.voicePanel
        panel.javaClass.getDeclaredMethod("markRecordStart").apply { isAccessible = true }.invoke(panel)
        val controller = panel.javaClass.getDeclaredField("controller").apply { isAccessible = true }.get(panel)
        val ports = controller.javaClass.getDeclaredField("ports").apply { isAccessible = true }.get(controller) as app.getmirza.qalam.DictationPorts
        ports.commit(transcript, app.getmirza.qalam.TextOrigin.SERVER)
        kb.idle(500)
    }

}
