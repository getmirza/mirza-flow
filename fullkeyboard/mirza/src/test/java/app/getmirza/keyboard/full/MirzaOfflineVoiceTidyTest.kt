package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.DictationPorts
import app.getmirza.qalam.OfflineModelInfo
import app.getmirza.qalam.OfflineModels
import app.getmirza.qalam.TextOrigin
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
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
    private val spoken = "علي می میرد ?"
    private val tidied get() = "علی می${z}میرد ?"
    private val fa = TextOrigin(onDevice = true, model = OfflineModelInfo("test-fa", "fa"))
    private val en = TextOrigin(onDevice = true, model = OfflineModelInfo("test-en", "en"))

    @Before
    fun setUp() {
        kb.start(emptyMap())
        kb.attachWindow() // the first open is the voice screen, where a dictation result comes in
        val until = System.currentTimeMillis() + 20_000
        while (PersianTidy.Words.installed == null && System.currentTimeMillis() < until) Thread.sleep(20)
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

    @Test
    fun `text of the phone's persian model is tidied before it reaches the field, the original is kept`() {
        deliver(spoken, fa)
        assertEquals(tidied, kb.field.value)
        val record = service.lastOfflineTidy!!
        assertEquals(spoken, record.original)
        assertEquals(tidied, record.text)
        // One record per changed word, in the shape of the word-level restore (V2, PR #81).
        assertEquals(
            listOf(MirzaOwnWords.Change("علي", "علی", 0, tidy = true), MirzaOwnWords.Change("می میرد", "می${z}میرد", 4, tidy = true)),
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
}
