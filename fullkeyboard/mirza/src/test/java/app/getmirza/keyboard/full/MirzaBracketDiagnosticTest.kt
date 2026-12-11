package app.getmirza.keyboard.full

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
    }

    private fun sent() = events.filter { it.startsWith(MirzaBracketDiagnostic.EVENT) }

    @Test
    fun `a closing bracket left after two spaces sends one event with no text in it`() {
        kb.type("سلام"); kb.space()
        kb.press(')'.code)
        assertEquals("a joined bracket sends nothing: $events", 0, sent().size)

        kb.field.appReplace("سلام  "); kb.idle()
        kb.press(')'.code)
        assertEquals("the bracket is not joined", "سلام  )", kb.field.value)
        val event = sent().single()
        assertTrue(event, "letter-space-space" in event)
        assertTrue(event, "before_len=3" in event)
        assertFalse("no character of the text: $event", event.any { it.code > 0x7F })

        kb.field.appReplace("سلام  "); kb.idle()
        kb.press(')'.code)
        assertEquals("at most one event in 10 s", 1, sent().size)
    }

    @Test
    fun `the character classes name no character`() {
        assertEquals(
            listOf("letter", "space", "rlm", "lrm", "bracket", "bracket", "digit", "digit", "other"),
            "م \u200F\u200E)»3۴،".map(MirzaBracketDiagnostic::charClass),
        )
    }
}
