package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.DictationEngines
import app.getmirza.qalam.DictationPorts
import app.getmirza.qalam.OfflineModels
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * WP A4 (spec ب۲): a dictation result of the offline engine skips the server cleanup, so the real keyboard service
 * tidies it with [PersianTidy] before it reaches the field. The result goes in through the voice panel's own
 * dictation port, the call the dictation controller makes with the final text.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaOfflineVoiceTidyTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val z = "‌"
    private val spoken = "می روم خانه ام ?"

    @Before
    fun setUp() {
        kb.start(emptyMap())
        kb.attachWindow() // the first open is the voice screen, where a dictation result comes in
    }

    @After
    fun tearDown() {
        setOffline(false)
        kb.stop()
    }

    private fun setOffline(offline: Boolean) {
        DictationEngines::class.java.getDeclaredField("lastWasOffline").apply { isAccessible = true }.setBoolean(null, offline)
    }

    /** The voice panel's dictation port, as the dictation controller calls it with the final text. */
    private fun deliver(text: String) {
        val panel = MirzaFullKeyboardService::class.java.getDeclaredField("voicePanel").apply { isAccessible = true }.get(kb.service)
        val controller = panel.javaClass.getDeclaredField("controller").apply { isAccessible = true }.get(panel)
        val ports = controller.javaClass.getDeclaredField("ports").apply { isAccessible = true }.get(controller) as DictationPorts
        ports.commit(text)
        kb.idle()
    }

    @Test
    fun `offline persian voice text is tidied before it reaches the field`() {
        OfflineModels.setLanguage(context, "fa")
        setOffline(true)
        deliver(spoken)
        assertEquals("می${z}روم خانه${z}ام؟", kb.field.value)
    }

    @Test
    fun `server voice text is written as the server sent it`() {
        OfflineModels.setLanguage(context, "fa")
        setOffline(false)
        deliver(spoken)
        assertEquals(spoken, kb.field.value)
    }

    @Test
    fun `offline english voice text is not touched by the persian rules`() {
        OfflineModels.setLanguage(context, "en")
        setOffline(true)
        deliver("I am going home, ok?")
        assertEquals("I am going home, ok?", kb.field.value)
    }
}
