package app.getmirza.keyboard.full

import android.os.Looper
import android.text.InputType
import android.view.inputmethod.EditorInfo
import app.getmirza.qalam.VoicePanel
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * Spec ص۷ and ص۸ (plan V5) on the real full keyboard: dictated text goes through the panel's dictation insert path
 * ([VoicePanel.insertDictation], what a finished dictation calls), on a fake field.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaVoiceCommandTest {
    private val kb = KeyboardHarness()
    private val field get() = kb.field
    private val panel: VoicePanel
        get() = MirzaFullKeyboardService::class.java.getDeclaredField("voicePanel").apply { isAccessible = true }.get(kb.service) as VoicePanel

    @Before
    fun setUp() = kb.start()

    @After
    fun tearDown() = kb.stop()

    private fun dictate(text: String) {
        panel.insertDictation(text)
        kb.idle()
    }

    private fun pass(seconds: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))
        kb.idle()
    }

    private val undoName = tr("برگرداندن فرمان", "Undo the command")

    @Test
    fun `a dictated command runs in the dictation insert path, and the panel's button takes it back`() {
        dictate("سلام خوبی ")
        dictate("علامت سؤال")
        assertEquals("سلام خوبی؟ ", field.value)
        kb.tap(kb.voiceView, undoName)
        assertEquals("سلام خوبی ", field.value)
        dictate("خط بعد.")
        assertEquals("سلام خوبی\n", field.value)
        dictate("فردا میام ")
        dictate("جملهٔ آخر را پاک کن")
        assertEquals("سلام خوبی\n", field.value)
        dictate("برگردون")
        assertEquals("سلام خوبی\nفردا میام ", field.value)
    }

    @Test
    fun `a sentence that uses a command word is written as said`() {
        dictate("نقطهٔ ضعفش همینه ")
        dictate("عکس رو بفرست")
        assertEquals("نقطهٔ ضعفش همینه عکس رو بفرست", field.value)
        assertTrue(field.editorActions.isEmpty())
    }

    @Test
    fun `send goes after three seconds, and the button in that time stops it`() {
        kb.open(kb.textField().apply { imeOptions = EditorInfo.IME_ACTION_SEND })
        dictate("سلام ")
        dictate("بفرست")
        assertTrue("not at once", field.editorActions.isEmpty())
        kb.tap(kb.voiceView, undoName)
        pass(4)
        assertTrue("stopped", field.editorActions.isEmpty())
        dictate("بفرست")
        pass(4)
        assertEquals(listOf(EditorInfo.IME_ACTION_SEND), field.editorActions)
        assertFalse("the button is the microphone again", kb.buttons(kb.voiceView).any { kb.name(it) == undoName })
    }

    @Test
    fun `typed words become hints, but none in private mode or a password field`() {
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.putOnScreen()
        repeat(4) { kb.type("میرزاگرام"); kb.space() }
        com.anysoftkeyboard.rx.TestRxSchedulers.drainAllTasks()
        kb.idle()
        assertTrue("the keyboard learned the word", kb.service.knows("میرزاگرام"))
        com.anysoftkeyboard.rx.TestRxSchedulers.drainAllTasks()
        val words = typedWords(kb.service)
        assertTrue("learned word in $words", "میرزاگرام" in words)

        val hints = VoicePanel::class.java.getDeclaredField("hints").apply { isAccessible = true }
        hints.set(panel, listOf("میرزاگرام"))
        val terms = VoicePanel::class.java.getDeclaredMethod("hintTerms").apply { isAccessible = true }
        assertEquals(listOf("میرزاگرام"), terms.invoke(panel))
        kb.service.privateMode(true)
        assertEquals("private mode", emptyList<String>(), terms.invoke(panel))
        kb.service.privateMode(false)
        kb.open(kb.textField().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD })
        assertEquals("password field", emptyList<String>(), terms.invoke(panel))
    }
}
