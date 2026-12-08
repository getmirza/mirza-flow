package app.getmirza.keyboard.full

import android.Manifest
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.AccountActivity
import app.getmirza.qalam.AppLanguage
import app.getmirza.qalam.DictationEngines
import app.getmirza.qalam.KeyboardSettingsExtras
import app.getmirza.qalam.Lang
import app.getmirza.qalam.MicRecorder
import app.getmirza.qalam.OfflineFallbackDownloads
import app.getmirza.qalam.OfflineModels
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.RealtimeListener
import app.getmirza.qalam.RealtimeSession
import app.getmirza.qalam.VoicePanel
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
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
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import org.robolectric.util.ReflectionHelpers

@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaOfflineFallbackTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val app get() = shadowOf(context as android.app.Application)
    private lateinit var prefs: Prefs
    private lateinit var prevAbis: Array<String>
    private var prevLang = Lang.FA
    private val scheduledCalls = mutableListOf<Boolean>()
    private var cancelledCount = 0
    private var requestId = ""

    @Before
    fun setUp() {
        prevAbis = Build.SUPPORTED_ABIS
        prevLang = AppLanguage.current
        AppLanguage.current = Lang.FA
        ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", arrayOf("arm64-v8a"))
        KeyboardSettingsExtras.sections = MirzaKeysSettings::sections
        Settings.Secure.putString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, "${context.packageName}/.Mirza")
        app.grantPermissions(Manifest.permission.RECORD_AUDIO)

        prefs = Prefs(context)
        prefs.apiBase = "http://127.0.0.1:9/api"
        prefs.useOfflineModel = false
        prefs.firstDictationCounted = false
        prefs.onboardingCompleted = false
        OfflineModels.setLanguage(context, "fa")
        OfflineFallbackDownloads.resetForTest(context)
        scheduledCalls.clear()
        cancelledCount = 0
        OfflineFallbackDownloads.scheduleWork = { _, wifiOnly, id ->
            scheduledCalls += wifiOnly
            requestId = id
        }
        OfflineFallbackDownloads.cancelWork = { _ -> cancelledCount++ }
        OfflineFallbackDownloads.checkLiveWork = { _, _, done -> done(false) }
        setNetwork(online = true, metered = false)
    }

    @After
    fun tearDown() {
        OfflineFallbackDownloads.resetForTest(context)
        KeyboardSettingsExtras.sections = null
        prefs.accessToken = ""
        prefs.userDisplayName = ""
        prefs.userId = ""
        prefs.subscriptionCache = ""
        prefs.useOfflineModel = false
        prefs.firstDictationCounted = false
        prefs.onboardingCompleted = false
        prefs.apiBase = Prefs.DEFAULT_API_BASE
        ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", prevAbis)
        AppLanguage.current = prevLang
    }

    private fun signIn() {
        fun b64(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        prefs.accessToken = b64("""{"alg":"none"}""") + "." + b64("""{"sub":"u","exp":${System.currentTimeMillis() / 1000 + 3600}}""") + ".sig"
        prefs.userDisplayName = "مهدی"
        prefs.userId = "u"
    }

    private fun setNetwork(online: Boolean, metered: Boolean) {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        if (!online) {
            cm.activeNetwork?.let { net ->
                val caps = ShadowNetworkCapabilities.newInstance()
                shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                shadowOf(cm).setNetworkCapabilities(net, caps)
            }
            shadowOf(cm).setDefaultNetworkActive(false)
            shadowOf(cm).setActiveNetworkInfo(null)
            return
        }
        val netType = if (metered) ConnectivityManager.TYPE_MOBILE else ConnectivityManager.TYPE_WIFI
        shadowOf(cm).setDefaultNetworkActive(true)
        shadowOf(cm).setActiveNetworkInfo(
            ShadowNetworkInfo.newInstance(
                NetworkInfo.DetailedState.CONNECTED,
                netType,
                0,
                true,
                NetworkInfo.State.CONNECTED,
            ),
        )
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        if (!metered) {
            shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        } else {
            shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
        }
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
    }

    private fun views(v: View): List<View> =
        listOf(v) + if (v is ViewGroup && v.visibility == View.VISIBLE) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()

    private fun texts(v: View) = views(v).filter { it.visibility == View.VISIBLE }.mapNotNull { (it as? TextView)?.text?.toString() }
    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idle()

    @Test
    fun recoveryLeavesAnExistingWorkerAndItsRetriesAlone() {
        OfflineFallbackDownloads.enqueue(context, surface = "test")
        scheduledCalls.clear()
        OfflineFallbackDownloads.checkLiveWork = { _, _, done -> done(true) }
        OfflineFallbackDownloads.recoverQueued(context)
        assertTrue(scheduledCalls.isEmpty())
    }

    @Test
    fun queuedRequestIsRescheduledWithItsOriginalIdAndNetworkConstraint() {
        OfflineFallbackDownloads.enqueue(context, surface = "test")
        val originalId = requestId
        scheduledCalls.clear()

        OfflineFallbackDownloads.recoverQueued(context)

        assertEquals(listOf(true), scheduledCalls)
        assertEquals(originalId, requestId)
    }

    @Test
    fun replacementDownloadIgnoresFailureFromPreviousRequest() {
        OfflineFallbackDownloads.enqueue(context, surface = "test")
        val previous = requestId
        OfflineFallbackDownloads.enqueue(context, surface = "test")
        val current = requestId

        assertFalse(OfflineFallbackDownloads.recordFailure(context, previous, "old"))
        assertTrue(OfflineFallbackDownloads.isQueued(context))
        assertEquals(null, OfflineFallbackDownloads.savedError(context))

        assertTrue(OfflineFallbackDownloads.recordFailure(context, current, "current"))
        assertFalse(OfflineFallbackDownloads.isQueued(context))
        assertEquals("current", OfflineFallbackDownloads.savedError(context))
    }

    @Test
    fun `account screen hides fallback card before first dictation, when offline mode chosen, or when signed out`() {
        signIn()
        val beforeFirst = Robolectric.buildActivity(AccountActivity::class.java).setup().visible().get()
        idle()
        assertFalse(texts(beforeFirst.window.decorView).contains("وقتی اینترنت قطع شد هم بنویسد؟"))

        prefs.firstDictationCounted = true
        prefs.useOfflineModel = true
        val offlineChosen = Robolectric.buildActivity(AccountActivity::class.java).setup().visible().get()
        idle()
        assertFalse(texts(offlineChosen.window.decorView).contains("وقتی اینترنت قطع شد هم بنویسد؟"))

        prefs.useOfflineModel = false
        prefs.accessToken = ""
        val signedOut = Robolectric.buildActivity(AccountActivity::class.java).setup().visible().get()
        idle()
        assertFalse(texts(signedOut.window.decorView).contains("وقتی اینترنت قطع شد هم بنویسد؟"))
    }

    @Test
    fun `account screen shows fallback card for existing users who completed onboarding without firstDictationCounted`() {
        signIn()
        prefs.onboardingCompleted = true
        prefs.firstDictationCounted = false
        val activity = Robolectric.buildActivity(AccountActivity::class.java).setup().visible().get()
        idle()

        val shownTexts = texts(activity.window.decorView)
        assertTrue(shownTexts.toString(), shownTexts.contains("وقتی اینترنت قطع شد هم بنویسد؟"))
        assertTrue(shownTexts.toString(), shownTexts.any { it.startsWith("دانلود پشتیبان آفلاین") })
        assertFalse(prefs.useOfflineModel)
    }

    @Test
    fun `account screen shows fallback card after first dictation and dismiss persists`() {
        signIn()
        prefs.firstDictationCounted = true
        val activity = Robolectric.buildActivity(AccountActivity::class.java).setup().visible().get()
        idle()

        val shownTexts = texts(activity.window.decorView)
        assertTrue(shownTexts.toString(), shownTexts.contains("وقتی اینترنت قطع شد هم بنویسد؟"))
        val cta = views(activity.window.decorView).filterIsInstance<TextView>()
            .first { it.visibility == View.VISIBLE && it.text.toString().startsWith("دانلود پشتیبان آفلاین") }
        val d = context.resources.displayMetrics.density
        assertTrue("primary CTA height ${cta.height} must be >= 48dp", cta.height >= 48 * d)

        val dismiss = views(activity.window.decorView).filterIsInstance<TextView>()
            .first { it.visibility == View.VISIBLE && it.text.toString() == "فعلاً نه" }
        dismiss.performClick()
        idle()

        assertTrue(OfflineFallbackDownloads.isDismissed(context))
        assertFalse(texts(activity.window.decorView).contains("وقتی اینترنت قطع شد هم بنویسد؟"))
        assertFalse(prefs.useOfflineModel)
    }

    @Test
    fun `tapping fallback CTA queues wifiOnly=false on Wi-Fi and wifiOnly=true on metered without flipping useOfflineModel`() {
        signIn()
        prefs.firstDictationCounted = true

        // 1. Unmetered Wi-Fi: tapping CTA calls scheduleWork(wifiOnly = false)
        setNetwork(online = true, metered = false)
        val wifiActivity = Robolectric.buildActivity(AccountActivity::class.java).setup().visible().get()
        idle()
        val wifiCta = views(wifiActivity.window.decorView).filterIsInstance<TextView>()
            .first { it.visibility == View.VISIBLE && it.text.toString().startsWith("دانلود پشتیبان آفلاین") }
        wifiCta.performClick()
        idle()
        assertEquals(listOf(false), scheduledCalls)
        assertFalse("useOfflineModel must remain false", prefs.useOfflineModel)
        assertTrue(texts(wifiActivity.window.decorView).contains("پشتیبان آفلاین در صف دانلود است"))

        // 2. Reset queue and test metered mobile network: primary CTA queues wifiOnly = true
        OfflineFallbackDownloads.cancelQueue(context)
        scheduledCalls.clear()
        setNetwork(online = true, metered = true)
        val meteredActivity = Robolectric.buildActivity(AccountActivity::class.java).setup().visible().get()
        idle()
        val meteredCta = views(meteredActivity.window.decorView).filterIsInstance<TextView>()
            .first { it.visibility == View.VISIBLE && it.text.toString().startsWith("دانلود با وای‌فای بعدی") }
        meteredCta.performClick()
        idle()
        assertEquals(listOf(true), scheduledCalls)
        assertFalse("useOfflineModel must remain false", prefs.useOfflineModel)
        assertTrue(OfflineFallbackDownloads.isWifiOnly(context))
    }

    @Test
    fun `voice panel no_internet failure offers Wi-Fi queue without Settings dead end and keeps useOfflineModel false`() {
        val kb = KeyboardHarness()
        kb.start()
        kb.attachWindow()
        signIn()
        val panel = MirzaFullKeyboardService::class.java.getDeclaredField("voicePanel").apply { isAccessible = true }.get(kb.service) as VoicePanel
        val links = ArrayList<RealtimeListener>()
        panel.openLink = { listener, _, _, _ ->
            links += listener
            object : RealtimeSession() {
                override fun sendAudio(buffer: ByteArray, length: Int) = Unit
                override fun queuedBytes(): Long = 0
                override fun end() = Unit
                override fun cancel() = Unit
            }
        }
        panel.offlineReady = { false }
        val audio = File.createTempFile("mic", ".pcm").apply { writeBytes(ByteArray(3_200)) }
        MicRecorder.testInput = audio
        DictationEngines::class.java.getDeclaredField("lastWasOffline").apply { isAccessible = true }.setBoolean(null, false)
        setNetwork(online = false, metered = false)

        try {
            val startName = tr("شروع دیکته", "Start dictation")
            kb.tap(kb.voiceView, startName)
            links.last().onFailure(RuntimeException("no route"))
            idle()
            kb.idle()

            val panelTexts = kb.views(kb.voiceView).filterIsInstance<TextView>()
                .filter { kb.shown(it, kb.voiceView) }.map { it.text.toString() }
            val panelButtons = kb.buttons(kb.voiceView).map(kb::name)
            assertFalse("must never send user to Settings: $panelTexts", panelTexts.any { it.contains("تنظیمات") })
            val queueBtnLabel = panelButtons.firstOrNull { it.startsWith("دانلود با وای‌فای") }
            assertTrue("expected Wi-Fi queue button in $panelButtons", queueBtnLabel != null)

            kb.tap(kb.voiceView, queueBtnLabel!!)
            idle()
            kb.idle()

            assertEquals(listOf(true), scheduledCalls)
            assertFalse("useOfflineModel must stay false", prefs.useOfflineModel)
            val afterTexts = kb.views(kb.voiceView).filterIsInstance<TextView>()
                .filter { kb.shown(it, kb.voiceView) }.map { it.text.toString() }
            assertTrue("expected confirmation line in $afterTexts", afterTexts.contains("با وصل شدن به وای‌فای دانلود می‌شود."))
        } finally {
            kb.service.onFinishInputView(true)
            kb.waitFor("the microphone stopped") { Thread.getAllStackTraces().keys.none { it.name == "mirza-mic-test" && it.isAlive } }
            MicRecorder.testInput = null
            audio.delete()
            kb.stop()
        }
    }

    @Test
    fun `voice panel hides no-internet recovery row when sign-in prompt takes over`() {
        val kb = KeyboardHarness()
        kb.start()
        kb.attachWindow()
        signIn()
        val panel = MirzaFullKeyboardService::class.java.getDeclaredField("voicePanel").apply { isAccessible = true }.get(kb.service) as VoicePanel
        val links = ArrayList<RealtimeListener>()
        panel.openLink = { listener, _, _, _ ->
            links += listener
            object : RealtimeSession() {
                override fun sendAudio(buffer: ByteArray, length: Int) = Unit
                override fun queuedBytes(): Long = 0
                override fun end() = Unit
                override fun cancel() = Unit
            }
        }
        panel.offlineReady = { false }
        val audio = File.createTempFile("mic", ".pcm").apply { writeBytes(ByteArray(3_200)) }
        MicRecorder.testInput = audio
        DictationEngines::class.java.getDeclaredField("lastWasOffline").apply { isAccessible = true }.setBoolean(null, false)
        setNetwork(online = false, metered = false)

        try {
            val startName = tr("شروع دیکته", "Start dictation")
            kb.tap(kb.voiceView, startName)
            links.last().onFailure(RuntimeException("no route"))
            idle()
            kb.idle()

            assertTrue(kb.buttons(kb.voiceView).map(kb::name).any { it.startsWith("دانلود با وای‌فای") })

            prefs.accessToken = ""
            kb.tap(kb.voiceView, startName)
            idle()
            kb.idle()

            val panelButtons = kb.buttons(kb.voiceView).map(kb::name)
            assertFalse("noInternetRow must hide behind signInRow: $panelButtons", panelButtons.any { it.startsWith("دانلود با وای‌فای") })
            assertTrue("expected sign-in button in $panelButtons", panelButtons.contains("ورود"))
        } finally {
            kb.service.onFinishInputView(true)
            kb.waitFor("the microphone stopped") { Thread.getAllStackTraces().keys.none { it.name == "mirza-mic-test" && it.isAlive } }
            MicRecorder.testInput = null
            audio.delete()
            kb.stop()
        }
    }
}
