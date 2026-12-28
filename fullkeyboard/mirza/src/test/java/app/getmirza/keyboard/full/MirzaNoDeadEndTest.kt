package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.AppIdentity
import app.getmirza.qalam.DictationEngines
import app.getmirza.qalam.MicRecorder
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.RealtimeListener
import app.getmirza.qalam.RealtimeSession
import app.getmirza.qalam.ServerMessage
import app.getmirza.qalam.VoicePanel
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Coordinator, 2 Dec (alpha61 walk, 14-after-dictation.png): a failed dictation said «کار انجام نشد؛ … از «تنظیمات ›
 * گزارش مشکل» بنویسید», a dead end. Every failure in the keyboard now has a direct way on: «دوباره» and a small
 * «گزارش» that opens the report form with the error's code; the engine not on the phone has «دانلود»; the microphone
 * not allowed has «اجازه». No message says to go to Settings.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi", shadows = [ShadowTestWordList::class])
class MirzaNoDeadEndTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val panel: VoicePanel
        get() = MirzaFullKeyboardService::class.java.getDeclaredField("voicePanel").apply { isAccessible = true }.get(kb.service) as VoicePanel
    private lateinit var prefs: Prefs
    private val links = ArrayList<RealtimeListener>()
    private lateinit var audio: java.io.File
    private val startName = tr("شروع دیکته", "Start dictation")
    private val buttons get() = kb.buttons(kb.voiceView).map(kb::name)
    private val texts get() = kb.views(kb.voiceView).filterIsInstance<android.widget.TextView>()
        .filter { kb.shown(it, kb.voiceView) }.map { it.text.toString() }

    private val sent = java.util.concurrent.atomic.AtomicLong()
    private fun audioTaken() = sent.get() > 0

    private inner class Link : RealtimeSession() {
        override fun sendAudio(buffer: ByteArray, length: Int) { sent.addAndGet(length.toLong()) }
        override fun queuedBytes(): Long = 0
        override fun end() = Unit
        override fun cancel() = Unit
    }

    @Before
    fun setUp() {
        kb.start()
        kb.attachWindow()
        prefs = Prefs(context)
        fun b64(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        prefs.accessToken = b64("""{"alg":"none"}""") + "." + b64("""{"sub":"u","exp":${System.currentTimeMillis() / 1000 + 3600}}""") + ".sig"
        prefs.useOfflineModel = false
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        panel.openLink = { listener, _, _, _ -> links += listener; Link() }
        audio = java.io.File.createTempFile("mic", ".pcm").apply { writeBytes(ByteArray(3_200)) }
        MicRecorder.testInput = audio
        DictationEngines::class.java.getDeclaredField("lastWasOffline").apply { isAccessible = true }.setBoolean(null, false)
    }

    @After
    fun tearDown() {
        kb.service.onFinishInputView(true)
        kb.waitFor("the microphone stopped") { Thread.getAllStackTraces().keys.none { it.name == "mirza-mic-test" && it.isAlive } }
        MicRecorder.testInput = null
        audio.delete()
        prefs.useOfflineModel = false
        kb.stop()
    }

    private fun settle() {
        shadowOf(android.os.Looper.getMainLooper()).idle()
        kb.idle()
    }

    private fun started() = shadowOf(context as android.app.Application).nextStartedActivity

    @Test
    fun `a failed dictation offers «دوباره» and «گزارش» with its code, and never Settings`() {
        // The recording cannot be kept on the phone (kept audio becomes text by itself, so it has no «دوباره»).
        val spool = java.io.File(context.filesDir, "dictation-spool").apply { deleteRecursively(); writeText("") }
        kb.tap(kb.voiceView, startName)
        links.last().onOpen()
        settle()
        // While the person speaks the server's error ends nothing: the recording goes on over a new link (owner, 28 Dec 2026).
        kb.waitFor("sound was recorded") { settle(); audioTaken() }
        links.last().onMessage(ServerMessage.Error("boom", code = "internal_error"))
        kb.waitFor("a new link") { settle(); links.size == 2 }
        assertFalse(buttons.toString(), "دوباره" in buttons)
        links.last().onOpen()
        settle()
        kb.tap(kb.voiceView, tr("پایان دیکته", "Stop dictation"))
        settle()
        // After the person's stop there is nothing to go on with.
        links.last().onMessage(ServerMessage.Error("boom", code = "internal_error"))
        // The failure reaches the screen through other threads: a loaded machine needs more than one pass.
        kb.waitFor("«دوباره» is offered") { settle(); "دوباره" in buttons }
        assertTrue(buttons.toString(), "دوباره" in buttons)
        assertTrue(buttons.toString(), "گزارش" in buttons)
        assertFalse(texts.toString(), texts.any { it.contains("تنظیمات") })
        kb.tap(kb.voiceView, "گزارش")
        val report = started()
        assertEquals(VoicePanel.ACTION_SETTINGS, report.action)
        assertTrue(report.getStringExtra(VoicePanel.EXTRA_REPORT).orEmpty().isNotBlank())
        val before = links.size
        kb.tap(kb.voiceView, "دوباره")
        settle()
        assertEquals("«دوباره» starts the dictation again", before + 1, links.size)
        spool.delete()
    }

    @Test
    fun `offline chosen with no engine on the phone offers «دانلود» that opens its download`() {
        prefs.useOfflineModel = true
        kb.tap(kb.voiceView, startName)
        settle()
        assertTrue(buttons.toString(), "دانلود" in buttons)
        assertFalse(texts.toString(), texts.any { it.contains("تنظیمات") })
        kb.tap(kb.voiceView, "دانلود")
        val intent = started()
        assertEquals(VoicePanel.ACTION_SUBSCRIPTIONS, intent.action)
        assertTrue(intent.getBooleanExtra(VoicePanel.EXTRA_OFFLINE, false))
    }

    @Test
    fun `the microphone not allowed offers «اجازه» that asks for it`() {
        shadowOf(context as android.app.Application).denyPermissions(android.Manifest.permission.RECORD_AUDIO)
        kb.tap(kb.voiceView, startName)
        settle()
        assertTrue(buttons.toString(), "اجازه" in buttons)
        assertFalse(texts.toString(), texts.any { it.contains("تنظیمات") })
        kb.tap(kb.voiceView, "اجازه")
        val intent = started()
        assertEquals(VoicePanel.ACTION_SETTINGS, intent.action)
        assertTrue(intent.getBooleanExtra(VoicePanel.EXTRA_ASK_MIC, false))
    }

    @Test
    fun `no user error text sends the person to Settings`() {
        for (t in listOf(app.getmirza.qalam.UserErrors.UNKNOWN, app.getmirza.qalam.UserErrors.NOT_ALLOWED)) assertFalse(t, t.contains("تنظیمات"))
    }
}
