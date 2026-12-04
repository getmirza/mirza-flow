package app.getmirza.keyboard.full

import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** full_typing_daily through the real keyboard: a private field, or private mode, adds nothing (owner, 2 Dec). */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi", shadows = [ShadowTestWordList::class])
class MirzaTypingDailyFieldTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before fun setUp() { MirzaTypingDaily.resetForTests(); kb.start() }
    @After fun tearDown() { kb.stop(); MirzaTypingDaily.resetForTests() }

    private fun typed() = MirzaTypingDaily.get(context).props()["chars_typed"] as Long

    @Test
    fun `letters in an ordinary field are counted, a password field and private mode add nothing`() {
        kb.type("سلام")
        assertEquals(4L, typed())
        kb.open(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD })
        kb.type("abc")
        assertEquals("password field", 4L, typed())
        kb.open(kb.textField())
        kb.service.privateMode(true)
        kb.type("سلام")
        assertEquals("private mode", 4L, typed())
        assertTrue(MirzaTypingDaily.get(context).props().keys.none { it.contains("text") })
    }

    // Review of alpha61, finding 1: with the usage switch off nothing is counted.
    @Test
    fun `with the usage switch off nothing is counted`() {
        app.getmirza.qalam.Monitoring.usageAllowed = { false }
        try {
            kb.type("سلام")
            assertEquals(0L, typed())
        } finally {
            app.getmirza.qalam.Monitoring.usageAllowed = { true }
        }
    }

    // The first-run funnel's first typed word: not from a password field or private mode, and once.
    @Test
    fun `the first typed word is sent once, never from a password field or private mode`() {
        val events = ArrayList<String>()
        app.getmirza.qalam.Monitoring.errors = object : app.getmirza.qalam.Monitoring.ErrorSink {
            override fun setUser(id: String?) {}
            override fun setTag(key: String, value: String) {}
            override fun breadcrumb(category: String, message: String) { if (category == "action") events += message }
        }
        // A server that takes every event (alpha74: a step counts as sent only once the server took it).
        val usageBefore = app.getmirza.qalam.Monitoring.usage
        app.getmirza.qalam.Monitoring.usage = app.getmirza.qalam.UsageSender("https://usage.example.test", "6", "a", "1", "fa", "test") { _, _, _ -> }
        try {
            kb.open(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD })
            kb.type("abc"); kb.space()
            kb.open(kb.textField())
            kb.service.privateMode(true)
            kb.type("سلام"); kb.space()
            assertTrue(events.toString(), events.none { it.startsWith("first_run_step") })
            kb.service.privateMode(false)
            kb.type("سلام"); kb.space()
            kb.type("سلام"); kb.space()
            assertEquals(events.toString(), 1, events.count { it.startsWith("first_run_step") && "first_typed_word" in it })
            assertTrue(events.filter { it.startsWith("first_run_step") }.none { "سلام" in it })
        } finally {
            app.getmirza.qalam.Monitoring.errors = null
            app.getmirza.qalam.Monitoring.usage = usageBefore
        }
    }
}
