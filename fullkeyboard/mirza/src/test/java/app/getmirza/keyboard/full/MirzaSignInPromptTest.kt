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
 * Hamidi, 2 Dec (alpha53): the dictation keyboard said «برای دیکته وارد حساب میرزا شو: دکمه‌ی تنظیمات را بزن.» next to
 * a gear, and he did not know what to do. Signed out, the keyboard now says one short line and shows one button,
 * «ورود», that opens the sign-in itself.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaSignInPromptTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val startName = tr("شروع دیکته", "Start dictation")
    private val buttons get() = kb.buttons(kb.voiceView).map(kb::name)
    private val texts get() = kb.views(kb.voiceView).filterIsInstance<android.widget.TextView>()
        .filter { kb.shown(it, kb.voiceView) }.map { it.text.toString() }

    @Before
    fun setUp() {
        kb.start()
        kb.attachWindow()
        val prefs = Prefs(context)
        prefs.accessToken = ""
        prefs.refreshToken = ""
        prefs.useOfflineModel = false
        shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
    }

    @After
    fun tearDown() = kb.stop()

    @Test
    fun `signed out - one «ورود» button that opens the sign-in, and no «go to settings»`() {
        kb.tap(kb.voiceView, startName)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(buttons.toString(), "ورود" in buttons)
        assertFalse(texts.toString(), texts.any { it.contains("تنظیمات") })
        assertTrue(texts.toString(), texts.any { it == "برای دیکته وارد حساب میرزا شوید." })
        kb.tap(kb.voiceView, "ورود")
        val intent = shadowOf(context as android.app.Application).nextStartedActivity
        assertEquals(VoicePanel.ACTION_SETTINGS, intent.action)
        assertTrue(intent.getBooleanExtra(VoicePanel.EXTRA_SIGN_IN, false))
    }
}
