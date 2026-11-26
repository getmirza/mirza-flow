package app.getmirza.keyboard.full

import android.os.Looper
import android.text.InputType
import android.view.inputmethod.EditorInfo
import app.getmirza.qalam.VoiceCommand
import app.getmirza.qalam.VoiceCommands
import app.getmirza.qalam.VoicePanel
import app.getmirza.qalam.realtimeConfigJson
import org.json.JSONObject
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

    /**
     * One finished dictation, as [app.getmirza.qalam.DictationController] hands it over: a completed raw result that is
     * a command phrase runs the command; anything else goes through the dictation insert path.
     */
    private fun dictate(text: String) {
        val command = VoiceCommands.match(text)
        if (command == null) panel.insertDictation(text)
        else VoicePanel::class.java.getDeclaredMethod("runVoiceCommand", VoiceCommand::class.java).apply { isAccessible = true }.invoke(panel, command)
        kb.idle()
    }

    private fun <T> panelField(name: String): java.lang.reflect.Field =
        VoicePanel::class.java.getDeclaredField(name).apply { isAccessible = true }

    @Suppress("UNCHECKED_CAST")
    private fun hintTerms(): List<String> =
        VoicePanel::class.java.getDeclaredMethod("hintTerms").apply { isAccessible = true }.invoke(panel) as List<String>

    /** The keyboard moves to another editor (another chat): a new input connection, not a restart. */
    private fun switchEditor(info: EditorInfo = kb.textField()) {
        kb.field = FakeField(kb.service)
        kb.im.startInput(kb.field, info)
        kb.idle()
    }

    private val sendName = tr("فرستادن پیام", "Send the message")
    private fun sendChipShown() = kb.buttons(kb.voiceView).any { kb.name(it) == sendName }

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

    // Review 1, finding 1 (26 Nov; decision 1): «بفرست» only offers a chip; the tap sends.
    @Test
    fun `send waits for the tap on its chip, never for a timer`() {
        kb.open(kb.textField().apply { imeOptions = EditorInfo.IME_ACTION_SEND })
        dictate("سلام ")
        dictate("بفرست")
        pass(10)
        assertTrue("no timer sends", field.editorActions.isEmpty())
        assertTrue(sendChipShown())
        kb.tap(kb.voiceView, sendName)
        assertEquals(listOf(EditorInfo.IME_ACTION_SEND), field.acceptedActions)
        assertFalse("the chip goes", sendChipShown())
    }

    @Test
    fun `send offered in chat A sends nothing after a switch to chat B`() {
        kb.open(kb.textField().apply { imeOptions = EditorInfo.IME_ACTION_SEND })
        dictate("سلام علی ")
        dictate("بفرست")
        val chatA = field
        switchEditor(kb.textField().apply { imeOptions = EditorInfo.IME_ACTION_SEND })
        field.appReplace("پیش‌نویس دیگر ")
        kb.idle()
        pass(10)
        assertFalse("the chip went with the editor", sendChipShown())
        assertTrue(chatA.editorActions.isEmpty())
        assertTrue(field.editorActions.isEmpty())
    }

    @Test
    fun `send offered, then the keyboard hidden, sends nothing`() {
        kb.open(kb.textField().apply { imeOptions = EditorInfo.IME_ACTION_SEND })
        dictate("سلام ")
        dictate("بفرست")
        kb.closeAndOpen()
        pass(10)
        assertFalse(sendChipShown())
        assertTrue(field.editorActions.isEmpty())
    }

    @Test
    fun `send offered, then the draft changed, sends nothing`() {
        kb.open(kb.textField().apply { imeOptions = EditorInfo.IME_ACTION_SEND })
        dictate("سلام ")
        dictate("بفرست")
        field.appReplace("سلام علی ")
        pass(0) // the app's cursor report reaches the keyboard
        assertFalse("the chip goes when the draft changes", sendChipShown())
        assertTrue(field.editorActions.isEmpty())
    }

    @Test
    fun `an editor that refuses send gets a short message`() {
        kb.open(kb.textField().apply { imeOptions = EditorInfo.IME_ACTION_SEND })
        field.refuseActions = true
        dictate("سلام ")
        dictate("بفرست")
        kb.tap(kb.voiceView, sendName)
        assertTrue(field.acceptedActions.isEmpty())
        val message = tr("پیام فرستاده نشد", "The message was not sent")
        assertTrue("status says it", kb.views(kb.voiceView).any { (it as? android.widget.TextView)?.text?.toString() == message })
    }

    // Review 1, finding 2 (26 Nov; decision 2): the insert path (partial text, cleanup output) writes text only.
    @Test
    fun `text that reaches the insert path is written, even when it reads as a command`() {
        kb.open(kb.textField().apply { imeOptions = EditorInfo.IME_ACTION_SEND })
        panel.insertDictation("بفرست")
        kb.idle()
        assertEquals("بفرست", field.value)
        assertTrue(field.editorActions.isEmpty())
        assertFalse(sendChipShown())
    }

    // Review 1, finding 3 (26 Nov; decision 4).
    @Test
    fun `undo of a delete never writes into another field`() {
        dictate("سلام. فردا میام ")
        dictate("جملهٔ آخر را پاک کن")
        assertEquals("سلام. ", field.value)
        switchEditor()
        field.appReplace("فیلد دیگر ")
        kb.idle()
        dictate("برگردون")
        assertEquals("فیلد دیگر ", field.value)
    }

    @Test
    fun `undo of a delete does nothing after the cursor moved`() {
        dictate("سلام. فردا میام ")
        dictate("جملهٔ آخر را پاک کن")
        field.setSelection(1, 1)
        kb.idle()
        dictate("برگردون")
        assertEquals("سلام. ", field.value)
    }

    // Review 1, finding 4 (26 Nov; decision 5).
    @Test
    fun `a command with selected text does nothing and the selection stays`() {
        dictate("سلام دنیا")
        field.setSelection(5, 9)
        kb.idle()
        dictate("خط بعد")
        assertEquals("سلام دنیا", field.value)
        assertEquals(5 to 9, field.selection)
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

    // Review 1, finding 5 (26 Nov; decision 6): one rule for private fields, the plain-text one-time code included.
    @Test
    fun `a plain-text verification code field is private, with no learning, no hints and no vocabulary read`() {
        var reads = 0
        panel.savedVocabulary = { reads++; emptyList() }
        panel.background = { it.run() }
        panelField<Long>("savedReadAt").setLong(panel, 0L)
        switchEditor(kb.textField().apply { hintText = "Verification code" })
        assertTrue("private as the full keyboard decides it", kb.service.isPrivateNow())
        assertEquals("no vocabulary read in a private field", 0, reads)
        panelField<List<String>>("hints").set(panel, listOf("میرزاگرام"))
        assertEquals(emptyList<String>(), hintTerms())
        assertEquals("no hints in the outgoing config", false, JSONObject(realtimeConfigJson(16_000, terms = hintTerms())).has("context"))
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.putOnScreen()
        repeat(4) { kb.type("کدیکبار"); kb.space() }
        com.anysoftkeyboard.rx.TestRxSchedulers.drainAllTasks()
        assertFalse("nothing learned in a code field", kb.service.knows("کدیکبار"))
    }

    // Review 1, finding 6 (26 Nov; decision 7).
    @Test
    fun `a failed vocabulary read sends no hints`() {
        panel.background = { it.run() }
        panel.savedVocabulary = { throw java.io.IOException("offline") }
        panelField<Long>("savedReadAt").setLong(panel, 0L)
        switchEditor()
        panel.wordLearned("میرزاگرام")
        assertEquals(emptyList<String>(), hintTerms())
        assertFalse(JSONObject(realtimeConfigJson(16_000, terms = hintTerms())).has("context"))

        panel.savedVocabulary = { emptyList() }
        panelField<Long>("savedReadAt").setLong(panel, 0L)
        switchEditor()
        assertEquals("known vocabulary: the hint goes", listOf("میرزاگرام"), hintTerms())
        assertTrue(JSONObject(realtimeConfigJson(16_000, terms = hintTerms())).has("context"))
    }

    // Review 1, finding 7 (26 Nov; decision 8).
    @Test
    fun `a word the keyboard just learned is a hint for the next dictation`() {
        panel.background = { it.run() }
        panel.savedVocabulary = { emptyList() }
        panelField<Long>("savedReadAt").setLong(panel, 0L)
        switchEditor()
        assertFalse("میرزانو" in hintTerms())
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.putOnScreen()
        repeat(4) { kb.type("میرزانو"); kb.space() }
        com.anysoftkeyboard.rx.TestRxSchedulers.drainAllTasks()
        kb.idle()
        assertTrue("the keyboard learned the word", kb.service.knows("میرزانو"))
        assertTrue("no reopening, no 10-minute wait", "میرزانو" in hintTerms())
    }
}
