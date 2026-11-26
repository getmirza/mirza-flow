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
        dictate("نقطه")
        assertEquals("سلام خوبی\nفردا میام. ", field.value)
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

    // Review 1, finding 2 (26 Nov; decision 2): the insert path (partial text, cleanup output) writes text only.
    @Test
    fun `text that reaches the insert path is written, even when it reads as a command`() {
        panel.insertDictation("خط بعد")
        kb.idle()
        assertEquals("خط بعد", field.value)
    }

    // Review 2 (26 Nov, orchestrator): no send and no delete in this release; the phrases are written as said.
    @Test
    fun `send and delete phrases are dictated as text and press nothing`() {
        kb.open(kb.textField().apply { imeOptions = EditorInfo.IME_ACTION_SEND })
        dictate("سلام. ")
        dictate("بفرست")
        dictate(" پاک کن")
        assertEquals("سلام. بفرست پاک کن", field.value)
        assertTrue("nothing sent", field.editorActions.isEmpty())
        assertFalse("no send button on the panel", kb.buttons(kb.voiceView).any { kb.name(it) == tr("فرستادن پیام", "Send the message") })
    }

    // Review 1, finding 3 (26 Nov; decision 4).
    @Test
    fun `undo of a command never writes into another field`() {
        dictate("سلام ")
        dictate("نقطه")
        assertEquals("سلام. ", field.value)
        switchEditor()
        field.appReplace("فیلد دیگر ")
        kb.idle()
        dictate("برگردون")
        assertEquals("فیلد دیگر ", field.value)
    }

    @Test
    fun `undo of a command does nothing after the cursor moved`() {
        dictate("سلام ")
        dictate("نقطه")
        field.setSelection(1, 1)
        kb.idle()
        dictate("برگردون")
        assertEquals("سلام. ", field.value)
    }

    // Review 2, finding 2 (26 Nov): a chat app reuses its text box for another chat and restarts the input on it.
    @Test
    fun `composer reuse, an input restart on the same box with the same text ends the undo`() {
        dictate("سلام ")
        dictate("نقطه")
        assertEquals("سلام. ", field.value)
        kb.reopen() // same FakeField, same text: only the input restarts (onStartInput)
        dictate("برگردون")
        assertEquals("the undo did not cross the restart", "سلام. ", field.value)
        assertFalse(kb.buttons(kb.voiceView).any { kb.name(it) == undoName })
    }

    // Review 2, finding 3 (26 Nov): a slow editor that does not say where its selection is may have one.
    @Test
    fun `slow editor with no selection answer keeps live text in the panel and runs no command`() {
        val showLive = VoicePanel::class.java.getDeclaredMethod("showLiveInField", app.getmirza.qalam.DictationState::class.java).apply { isAccessible = true }
        val before = app.getmirza.qalam.AppIdentity.liveTextInField
        app.getmirza.qalam.AppIdentity.liveTextInField = true
        try {
            field.appReplace("سلام دنیا")
            field.setSelection(5, 9)
            kb.idle()
            field.nullSelection = true
            showLive.invoke(panel, app.getmirza.qalam.DictationState.Recording("خط بعد"))
            kb.idle()
            assertEquals("no live text over a possible selection", "سلام دنیا", field.value)
            assertEquals("", field.composingText)
            dictate("خط بعد")
            assertEquals("سلام دنیا", field.value)
            assertEquals(5 to 9, field.selection)

            // The same editor answering with a plain cursor: the live text goes in the field again.
            field.nullSelection = false
            field.setSelection(9, 9)
            kb.idle()
            showLive.invoke(panel, app.getmirza.qalam.DictationState.Recording("سلام"))
            assertEquals("سلام", field.composingText)
        } finally {
            app.getmirza.qalam.AppIdentity.liveTextInField = before
        }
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

    // Review 2, finding 5 (26 Nov): a read of storage that started before a word was learned or forgotten does not
    // publish its older list over that change.
    @Test
    fun `hint refresh race, a read that started earlier keeps a newly learnt word and a forgotten one away`() {
        val queued = mutableListOf<Runnable>()
        panel.background = { queued += it }
        panel.savedVocabulary = { emptyList() }
        panel.typedWords = { listOf("قدیمی", "فراموشی") } // storage as it was when the read started
        panelField<Boolean>("localWordsRead").setBoolean(panel, false)
        panelField<Long>("savedReadAt").setLong(panel, 0L)
        switchEditor()
        assertEquals("one read started", 1, queued.size)
        panel.wordLearned("میرزاتازه") // learned while the read runs
        panel.wordForgotten("فراموشی") // forgotten while the read runs
        queued.removeAt(0).run() // the older read publishes now
        val terms = hintTerms()
        assertTrue("learned word kept: $terms", "میرزاتازه" in terms)
        assertTrue("read word published: $terms", "قدیمی" in terms)
        assertFalse("forgotten word stays out: $terms", "فراموشی" in terms)
    }
}
