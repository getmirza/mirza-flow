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
 * Flow screen 10 (owner, 1 Dec): the gift or the package is used up. The keyboard says so and offers two buttons in
 * the panel itself: «دیدن اشتراک‌ها» and «دیکته‌ی آفلاین رایگان». The keyboard never goes offline by itself (owner:
 * "the user suddenly sees the quality drop"); only the person's tap turns it on, and only when the engine is on the
 * phone. Without the engine, the tap opens the page that downloads it.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaNoCreditTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val panel: VoicePanel
        get() = MirzaFullKeyboardService::class.java.getDeclaredField("voicePanel").apply { isAccessible = true }.get(kb.service) as VoicePanel
    private lateinit var prefs: Prefs
    private var link: RealtimeListener? = null
    private lateinit var audio: java.io.File
    private var engineOnPhone = false

    private val startName = tr("شروع دیکته", "Start dictation")
    private val plans = tr("دیدن اشتراک‌ها", "See subscriptions")
    private val offline = tr("دیکته‌ی آفلاین رایگان", "Free offline dictation")
    private val buttons get() = kb.buttons(kb.voiceView).map(kb::name)
    private val texts get() = kb.views(kb.voiceView).filterIsInstance<android.widget.TextView>()
        .filter { kb.shown(it, kb.voiceView) }.map { it.text.toString() }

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
        panel.openLink = { listener, _, _, _ -> link = listener; Link() }
        panel.offlineReady = { engineOnPhone }
        audio = java.io.File.createTempFile("mic", ".pcm").apply { writeBytes(ByteArray(3_200)) }
        MicRecorder.testInput = audio
        DictationEngines::class.java.getDeclaredField("lastWasOffline").apply { isAccessible = true }.setBoolean(null, false)
    }

    @After
    fun tearDown() {
        // A dictation a test left running ends here: its microphone thread must not live into the next test.
        kb.service.onFinishInputView(true)
        kb.waitFor("the microphone stopped") { Thread.getAllStackTraces().keys.none { it.name == "mirza-mic-test" && it.isAlive } }
        MicRecorder.testInput = null
        audio.delete()
        prefs.useOfflineModel = false
        kb.stop()
    }

    private class Link : RealtimeSession() {
        override fun sendAudio(buffer: ByteArray, length: Int) = Unit
        override fun queuedBytes(): Long = 0
        override fun end() = Unit
        override fun cancel() = Unit
    }

    private fun settle() {
        shadowOf(android.os.Looper.getMainLooper()).idle()
        kb.idle()
    }

    /** The person taps the microphone; the server answers that nothing pays for online dictation. */
    private fun giftUsedUp(code: String = "insufficient_quota") {
        kb.tap(kb.voiceView, startName)
        link!!.onOpen()
        settle()
        link!!.onMessage(ServerMessage.Error("no credit", code = code))
        settle()
    }

    private fun started() = shadowOf(context as android.app.Application).nextStartedActivity

    @Test
    fun `the gift used up - the keyboard says so and shows both buttons, and stays online`() {
        giftUsedUp()
        assertTrue(buttons.toString(), plans in buttons)
        assertTrue(buttons.toString(), offline in buttons)
        assertTrue(texts.any { it.contains(tr("زمان دیکته‌ی آنلاین شما تمام شد", "Your online dictation time is used up")) })
        assertFalse("never offline by itself", prefs.useOfflineModel)
    }

    @Test
    fun `a package used up shows the same buttons`() {
        giftUsedUp("subscription_exhausted")
        assertTrue(buttons.toString(), plans in buttons && offline in buttons)
    }

    @Test
    fun `«دیدن اشتراک‌ها» opens the subscriptions page`() {
        giftUsedUp()
        kb.tap(kb.voiceView, plans)
        val intent = started()
        assertEquals(VoicePanel.ACTION_SUBSCRIPTIONS, intent.action)
        assertFalse(intent.getBooleanExtra(VoicePanel.EXTRA_OFFLINE, false))
        assertFalse(prefs.useOfflineModel)
    }

    @Test
    fun `offline with the engine on the phone - turned on at once, no page, the buttons go`() {
        engineOnPhone = true
        giftUsedUp()
        kb.tap(kb.voiceView, offline)
        settle()
        assertTrue(prefs.useOfflineModel)
        assertNull("no page opens", started())
        assertFalse(buttons.toString(), plans in buttons || offline in buttons)
        assertTrue(texts.any { it.contains(tr("دیکته‌ی آفلاین روشن شد", "Offline dictation is on")) })
    }

    /** Draws the panel again from the controller's state, as a day/night switch or a rebuilt panel does. */
    private fun redraw() {
        val state = panel.javaClass.getDeclaredField("controller").apply { isAccessible = true }.get(panel)
            .let { it.javaClass.getMethod("getState").invoke(it) as app.getmirza.qalam.DictationState }
        panel.javaClass.getDeclaredMethod("render", app.getmirza.qalam.DictationState::class.java).apply { isAccessible = true }.invoke(panel, state)
        settle()
    }

    // Review of the first-run branch (1 Dec, finding 3): after the person chose offline, a redraw of the panel must
    // not bring «زمان… تمام شد» and both buttons back.
    @Test
    fun `offline chosen - a redraw does not bring the buttons back`() {
        engineOnPhone = true
        giftUsedUp()
        kb.tap(kb.voiceView, offline)
        settle()
        redraw()
        assertFalse(buttons.toString(), plans in buttons || offline in buttons)
        assertFalse(texts.toString(), texts.any { it.contains(tr("زمان دیکته‌ی آنلاین شما تمام شد", "Your online dictation time is used up")) })
    }

    @Test
    fun `offline already on - no-credit never shows the buttons`() {
        giftUsedUp()
        prefs.useOfflineModel = true
        redraw()
        assertFalse(buttons.toString(), plans in buttons || offline in buttons)
    }

    @Test
    fun `offline without the engine - opens the page that downloads it and changes nothing`() {
        engineOnPhone = false
        giftUsedUp()
        kb.tap(kb.voiceView, offline)
        val intent = started()
        assertEquals(VoicePanel.ACTION_SUBSCRIPTIONS, intent.action)
        assertTrue(intent.getBooleanExtra(VoicePanel.EXTRA_OFFLINE, false))
        assertFalse(prefs.useOfflineModel)
    }

    @Test
    fun `another error shows no buttons`() {
        kb.tap(kb.voiceView, startName)
        link!!.onOpen()
        settle()
        link!!.onMessage(ServerMessage.Error("broken"))
        settle()
        assertFalse(buttons.toString(), plans in buttons || offline in buttons)
    }

    @Test
    fun `the next dictation takes the buttons away`() {
        giftUsedUp()
        kb.tap(kb.voiceView, startName)
        settle()
        assertFalse(buttons.toString(), plans in buttons || offline in buttons)
    }
}
