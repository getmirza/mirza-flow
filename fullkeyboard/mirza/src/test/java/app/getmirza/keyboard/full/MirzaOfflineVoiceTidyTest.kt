package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.DictationPorts
import app.getmirza.qalam.OfflineModelInfo
import app.getmirza.qalam.OfflineModels
import app.getmirza.qalam.TextOrigin
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * WP A4 (spec ب۲): a dictation result decoded by the phone's Persian model skips the server cleanup, so the real
 * keyboard service tidies it with [PersianTidy] before it reaches the field. The result goes in through the voice
 * panel's own dictation port with its [TextOrigin], the call the dictation controller makes with the final text
 * (the controller's side, offline failure → server batch, is `DictationControllerTest`). Review A4-3: only the origin
 * carried by the result decides, never the current model choice.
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
    private val spoken = "علي می ميرد ?"
    private val tidied = "علی می میرد ?"
    private val fa = TextOrigin(onDevice = true, model = OfflineModelInfo("test-fa", "fa"))
    private val en = TextOrigin(onDevice = true, model = OfflineModelInfo("test-en", "en"))

    @Before
    fun setUp() {
        kb.start(emptyMap())
        kb.attachWindow() // the first open is the voice screen, where a dictation result comes in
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

    private val service get() = kb.service as MirzaFullKeyboardService

    /** The person goes from the voice screen to the keys, as with the «صفحه‌کلید» button. */
    private fun toKeys() {
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.putOnScreen()
        kb.idle(500)
    }

    private fun cursorAt(offset: Int) {
        kb.field.setSelection(offset, offset)
        kb.idle(500)
    }

    @Test
    fun `the cursor on a word the rules changed offers the model's word and one tap restores only that word`() {
        deliver("علي", fa)
        assertEquals("علی", kb.field.value)
        toKeys()
        cursorAt(1)
        assertTrue("strip: ${kb.service.strip()}", "علي" in kb.service.strip())
        kb.pick("علي")
        assertEquals("علي", kb.field.value)
        assertEquals("cursor after the restored word", 3, kb.field.cursor)
    }

    @Test
    fun `of two changed words one tap restores only the word under the cursor`() {
        deliver("علي كتاب", fa)
        assertEquals("علی کتاب", kb.field.value)
        toKeys()
        cursorAt(1)
        assertTrue("strip: ${kb.service.strip()}", "علي" in kb.service.strip())
        kb.pick("علي")
        assertEquals("علي کتاب", kb.field.value)
    }

    @Test
    fun `a changed word is restorable after text that was already in the field`() {
        kb.field.appReplace("سلام ", cursor = 5)
        kb.idle()
        deliver("علي كتاب", fa)
        assertEquals("سلام علی کتاب", kb.field.value)
        toKeys()
        cursorAt(11)
        assertTrue("strip: ${kb.service.strip()}", "كتاب" in kb.service.strip())
        kb.pick("كتاب")
        assertEquals("سلام علی كتاب", kb.field.value)
    }

    @Test
    fun `«برگردان» puts the model's whole text back, also after one word was restored`() {
        deliver("علي كتاب", fa)
        toKeys()
        cursorAt(1)
        kb.pick("علي")
        assertEquals("علي کتاب", kb.field.value)
        cursorAt(0) // off any word: the bar shows its buttons
        val bar = kb.topBar.view
        if (runCatching { kb.tap(bar, tr("برگردان", "Undo")) }.isFailure) {
            kb.tap(bar, tr("هوش مصنوعی میرزا", "Mirza AI"))
            kb.tap(bar, tr("برگردان", "Undo"))
        }
        kb.idle(500)
        assertEquals("علي كتاب", kb.field.value)
    }

    private fun state(name: String): Any? =
        MirzaFullKeyboardService::class.java.getDeclaredField(name).apply { isAccessible = true }.get(kb.service)

    /** Merge review of PR #78: one privacy rule for every sink; a sensitive field keeps nothing of the voice text. */
    @Test
    fun `offline voice text in an e-mail or an IBAN field leaves no own-word record and no whole restore`() {
        val email = android.view.inputmethod.EditorInfo().apply {
            packageName = "com.example.notes"
            inputType = android.view.inputmethod.EditorInfo.TYPE_CLASS_TEXT or android.view.inputmethod.EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        }
        val iban = android.view.inputmethod.EditorInfo().apply {
            packageName = "com.example.notes"
            inputType = android.view.inputmethod.EditorInfo.TYPE_CLASS_TEXT
            hintText = "شماره شبا"
        }
        for ((name, info) in listOf("e-mail" to email, "IBAN" to iban)) {
            kb.open(info)
            kb.field.appReplace("")
            kb.idle()
            assertFalse("$name: not private mode, only a sensitive field", kb.service.isPrivateNow())
            deliver("علي", fa)
            assertEquals("$name: the text is still written with the rule", "علی", kb.field.value)
            assertTrue("$name: no own-word record", (state("ownWords") as MirzaOwnWords).isEmpty)
            assertNull("$name: no «برگردان»", state("tidyUndo"))
        }
        // An ordinary field keeps both (the same dictation, so the check above is a real one).
        kb.open(kb.textField())
        kb.field.appReplace("")
        kb.idle()
        deliver("علي", fa)
        assertFalse("ordinary field: record kept", (state("ownWords") as MirzaOwnWords).isEmpty)
        assertTrue("ordinary field: «برگردان» kept", state("tidyUndo") != null)
    }

    @Test
    fun `server text and text of another model leave no word to restore`() {
        deliver("علي", TextOrigin.SERVER)
        deliver(" علي", en)
        assertEquals("علي علي", kb.field.value)
        toKeys()
        cursorAt(1)
        assertTrue("strip: ${kb.service.strip()}", "علی" !in kb.service.strip())
        assertEquals("علي علي", kb.field.value)
    }

    @Test
    fun `text of the phone's persian model is tidied before it reaches the field, the original is kept`() {
        deliver(spoken, fa)
        assertEquals(tidied, kb.field.value)
        val record = service.lastOfflineTidy!!
        assertEquals(spoken, record.original)
        assertEquals(tidied, record.text)
        // One record per changed word, in the shape of the word-level restore (V2, PR #81).
        assertEquals(
            listOf(MirzaOwnWords.Change("علي", "علی", 0, tidy = true), MirzaOwnWords.Change("ميرد", "میرد", 7, tidy = true)),
            record.changes,
        )
    }

    @Test
    fun `server text is written as the server sent it, even with the persian model chosen`() {
        OfflineModels.setLanguage(context, "fa")
        deliver(spoken, TextOrigin.SERVER)
        assertEquals(spoken, kb.field.value)
        assertNull(service.lastOfflineTidy)
    }

    @Test
    fun `text of the english model is not touched, even with the persian model chosen now`() {
        // Discriminating fixture: the Persian rules would change it («علي» → «علی»), so only the model's language keeps it.
        val english = "Ref AB١٢, علي ?"
        assertNotEquals(english, PersianTidy.tidy(english).text)
        OfflineModels.setLanguage(context, "fa")
        deliver(english, en)
        assertEquals(english, kb.field.value)
        assertNull(service.lastOfflineTidy)
    }

    @Test
    fun `text of the persian model is tidied, even with the english model chosen now`() {
        OfflineModels.setLanguage(context, "en")
        deliver(spoken, fa)
        assertEquals(tidied, kb.field.value)
    }

    @Test
    fun `text whose model is not known is written as said`() {
        // A session whose decodes ran on more than one model (a reload during the dictation) names no model.
        deliver(spoken, TextOrigin(onDevice = true, model = null))
        assertEquals(spoken, kb.field.value)
        assertNull(service.lastOfflineTidy)
    }

    @Test
    fun `literal text from the persian model is written as said`() {
        val literal = "https://example.com/راهنما?q=1 ٠٩١٢٣٤٥٦٧٨٩ //مثال.ايران/كتاب «علي گفت «سلام» و برگشت»"
        deliver(literal, fa)
        assertEquals(literal, kb.field.value)
    }

    // Setting «واژه‌های انگلیسی با حروف لاتین» (29 Dec 2026): English loanwords of the offline Persian model in Latin letters.
    private fun latin(on: Boolean) = MirzaLatinWords.set(context, on)

    @Test
    fun `the Latin words setting is off on a fresh install`() {
        assertFalse(MirzaLatinWords.isOn(context))
        deliver("تا ددلاین برسیم", fa)
        assertEquals("تا ددلاین برسیم", kb.field.value)
    }

    @Test
    fun `with the Latin words setting on an offline Persian result writes the English word in Latin letters`() {
        latin(true)
        deliver("تا ددلاین برسیم", fa)
        assertEquals("تا deadline برسیم", kb.field.value)
    }

    @Test
    fun `the Latin words setting leaves other languages alone`() {
        latin(true)
        deliver("ددلاین", en)
        assertEquals("ددلاین", kb.field.value)
    }

    @Test
    fun `the Latin words setting and the letter tidy work on the same text`() {
        latin(true)
        deliver("علي ددلاین", fa)
        assertEquals("علی deadline", kb.field.value)
    }

    @Test
    fun `a text with no listed word keeps its tidy undo with the Latin words setting on`() {
        latin(true)
        deliver("علي كتاب", fa)
        assertEquals("علی کتاب", kb.field.value)
        toKeys()
        cursorAt(1)
        assertTrue("strip: ${kb.service.strip()}", "علي" in kb.service.strip())
    }

    @Test
    fun `after a conversion the word restore is not offered`() {
        latin(true)
        deliver("علي ددلاین", fa)
        toKeys()
        cursorAt(1)
        assertFalse("strip: ${kb.service.strip()}", "علي" in kb.service.strip())
    }
}
