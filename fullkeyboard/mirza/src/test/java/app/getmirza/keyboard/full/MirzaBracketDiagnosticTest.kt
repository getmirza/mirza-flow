package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import app.getmirza.qalam.Monitoring
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** [MirzaBracketDiagnostic]: a closing bracket left after a space reports why, and reports no text. */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaBracketDiagnosticTest {
    private val kb = KeyboardHarness()
    private val events = mutableListOf<String>()

    @Before
    fun setUp() {
        Monitoring.errors = object : Monitoring.ErrorSink {
            override fun setUser(id: String?) {}
            override fun setTag(key: String, value: String) {}
            override fun breadcrumb(category: String, message: String) { if (category == "action") events += message }
        }
        kb.start()
        repeat(4) { if (kb.service.keys().defaultDictionaryLocale.orEmpty().take(2) != "fa") kb.press(KeyCodes.MODE_ALPHABET) }
    }

    @After
    fun tearDown() {
        kb.stop()
        Monitoring.errors = null
        MirzaCodeModeStore.resetForTests()
    }

    private fun sent() = events.filter { it.startsWith(MirzaBracketDiagnostic.EVENT) }

    /**
     * «(سلام », a letter typed and deleted, then «)» while the engine wrongly believes a word is being typed: the
     * bracket is not joined. (Right after the space key it joins whatever the engine believes.)
     */
    private fun leaveBracketAfterSpace() {
        kb.field.appReplace("("); kb.idle()
        kb.type("سلام"); kb.space(); kb.type("م"); kb.backspace()
        kb.service.forcePredicting = true
        kb.press('('.code) // the closing glyph after a Persian word (glyph rule, 12 Dec 2026; was the key «)»)
        kb.service.forcePredicting = false
        assertEquals("the bracket is not joined", "(سلام )", kb.field.value)
    }

    @Test
    fun `a closing bracket left after a word and a space sends one event with no text in it`() {
        kb.field.appReplace("("); kb.idle()
        kb.type("سلام"); kb.space()
        kb.press('('.code) // glyph rule, 12 Dec 2026: the closing glyph after a Persian word
        assertEquals("(سلام) ", kb.field.value)
        assertEquals("a joined bracket sends nothing: $events", 0, sent().size)

        leaveBracketAfterSpace()
        val event = sent().single()
        assertTrue(event, "was_predicting=true" in event)
        assertTrue(event, "letter-letter-space" in event)
        assertTrue(event, "before_len=3" in event)
        assertFalse("no character of the text: $event", event.any { it.code > 0x7F })
    }

    @Test
    fun `at most one event in ten seconds, and one again after that`() {
        leaveBracketAfterSpace()
        leaveBracketAfterSpace()
        assertEquals(1, sent().size)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(MirzaBracketDiagnostic.MIN_GAP_MS))
        leaveBracketAfterSpace()
        assertEquals(2, sent().size)
    }

    @Test
    fun `private mode sends no event`() {
        kb.service.privateMode(true)
        leaveBracketAfterSpace()
        assertEquals(events.toString(), 0, sent().size)
    }

    @Test
    fun `a bracket that is not expected to join sends no event`() {
        // two spaces: the person put the bracket apart
        kb.field.appReplace("(سلام  "); kb.idle()
        kb.press('('.code) // glyph rule, 12 Dec 2026
        assertEquals("(سلام  )", kb.field.value)
        // an empty pair
        kb.field.appReplace(""); kb.idle()
        kb.press(')'.code); kb.space(); kb.press(')'.code) // owner, 22 Dec 2026: at a line's start the key «)» opens, the key «(» does not
        assertEquals("( )", kb.field.value)
        // code mode: every separator stays where it is typed
        kb.open(EditorInfo().apply { packageName = "com.example.chat"; inputType = EditorInfo.TYPE_CLASS_TEXT })
        kb.field.appReplace(""); kb.idle()
        kb.press(MirzaCodeKeys.CODE_PAGE)
        kb.tap(kb.topBar.view, MirzaCodeChipView.name(false))
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        "foo(".forEach { kb.press(it.code) }; kb.space(); kb.press('a'.code); kb.space(); kb.press('b'.code); kb.backspace()
        kb.service.forcePredicting = true
        kb.press(')'.code)
        kb.service.forcePredicting = false
        assertEquals("foo( a )", kb.field.value)
        assertEquals(events.toString(), 0, sent().size)
    }

    @Test
    fun `the character classes name no character`() {
        assertEquals(
            listOf("letter", "space", "rlm", "lrm", "bracket", "bracket", "digit", "digit", "other"),
            "م \u200F\u200E)»3۴،".map(MirzaBracketDiagnostic::charClass),
        )
    }
}
