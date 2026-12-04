package app.getmirza.keyboard.full

import android.content.Context
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.DictationPorts
import app.getmirza.qalam.OfflineDictations
import app.getmirza.qalam.OfflineModelInfo
import app.getmirza.qalam.TextOrigin
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 4 Dec (spec ن۳۲): «سابقه‌ی دیکته» lists the dictations decoded on the phone too. The full keyboard's voice
 * panel writes them through the same dictation port as the voice keyboard; each one is kept on the phone with its time,
 * under the same privacy gate as Recent Dictations.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaOfflineHistoryTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val fa = TextOrigin(onDevice = true, model = OfflineModelInfo("test-fa", "fa"))

    @Before
    fun setUp() {
        kb.start(emptyMap())
        kb.attachWindow()
    }

    @After
    fun tearDown() {
        kb.stop()
    }

    /** The voice panel's dictation port, as the dictation controller calls it with the final text. */
    private fun deliver(text: String, origin: TextOrigin) {
        val panel = MirzaFullKeyboardService::class.java.getDeclaredField("voicePanel").apply { isAccessible = true }.get(kb.service)
        val controller = panel.javaClass.getDeclaredField("controller").apply { isAccessible = true }.get(panel)
        val ports = controller.javaClass.getDeclaredField("ports").apply { isAccessible = true }.get(controller) as DictationPorts
        ports.commit(text, origin)
        kb.idle()
    }

    private fun listed() = OfflineDictations.list(context)

    @Test
    fun `a dictation decoded on the phone is listed with its time, one from the server is not`() {
        val before = System.currentTimeMillis()
        deliver("علي رفت", fa)
        deliver("از سرور", TextOrigin.SERVER)
        val after = System.currentTimeMillis()
        val item = listed().single()
        assertEquals("علی رفت", item.text) // what was written, after the Persian rules
        assertEquals("علي رفت", item.raw) // the model's own words
        assertTrue("time ${item.at} in [$before, $after]", item.at in before..after)
    }

    @Test
    fun `a dictation into a password field or in private mode is not listed`() {
        kb.open(EditorInfo().apply {
            packageName = "com.example.notes"
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD
        })
        kb.idle()
        deliver("رمز من", fa)
        assertEquals(emptyList<OfflineDictations.Item>(), listed())
        kb.open(kb.textField())
        kb.idle()
        kb.service.privateMode(true)
        kb.idle()
        deliver("حالت خصوصی", fa)
        assertEquals(emptyList<OfflineDictations.Item>(), listed())
        // The same panel in an ordinary field keeps it: the two checks above are real ones.
        kb.service.privateMode(false)
        kb.idle()
        deliver("عادی", fa)
        assertEquals(listOf("عادی"), listed().map { it.text })
    }
}
