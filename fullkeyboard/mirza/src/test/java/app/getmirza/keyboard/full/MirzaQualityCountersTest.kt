package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import app.getmirza.qalam.QualityClock
import app.getmirza.qalam.QualityConfig
import app.getmirza.qalam.QualityHub
import app.getmirza.qalam.QualityJson
import app.getmirza.qalam.QualityStore
import app.getmirza.qalam.QualityTelemetry
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.rx.TestRxSchedulers
import com.anysoftkeyboard.ime.AnySoftKeyboardSuggestions
import com.anysoftkeyboard.keyboards.AnyKeyboard
import com.anysoftkeyboard.keyboards.Keyboard
import android.os.SystemClock
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.Executor

/**
 * The full keyboard's quality counters (keyboard/QUALITY_TELEMETRY.md) on the real service: what is counted for typing,
 * deleting and swiping, what a sensitive field, consent or the build flag keeps out, and what leaves the phone.
 * Counts are read from the JSON handed to the sender, with a synchronous worker and a fixed clock.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaQualityCountersTest {
    private class Memory : QualityStore {
        var text: String? = null
        override fun read(): String? = text
        override fun write(text: String) {
            this.text = text
        }
        override fun delete() {
            text = null
        }
    }

    private val kb = KeyboardHarness()
    private val sent = mutableListOf<String>()
    private var flag = true
    private var consent = true

    @Before
    fun setUp() {
        sent.clear()
        flag = true
        consent = true
        QualityHub.telemetry = QualityTelemetry(
            flagEnabled = { flag },
            consent = { consent },
            signedIn = { true },
            keyboard = QualityConfig.KEYBOARD_FULL,
            appVersion = "1.0.37-alpha80",
            clock = object : QualityClock {
                override fun nowMs(): Long = 0L // a fixed clock: no gaps, no swipe window ends by time
            },
            store = Memory(),
            send = { sent += it; true },
            worker = Executor { it.run() },
        )
        AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter = null
        kb.start()
    }

    @After
    fun tearDown() {
        kb.stop()
        QualityHub.telemetry = null
    }

    private fun typingItems(): List<JSONObject> = sent.flatMap { body ->
        val items = JSONObject(body).getJSONArray("items")
        (0 until items.length()).map { items.getJSONObject(it) }
    }.filter { it.getString("kind") == "typing" }

    private fun passwordField() = EditorInfo().apply {
        packageName = "com.example.bank"
        inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD
    }

    @Test
    fun `typing then two backspaces is one summary with those counts`() {
        kb.type("سلام")
        kb.backspace()
        kb.backspace()
        kb.closeAndOpen()
        val items = typingItems()
        assertEquals("one typing summary: $sent", 1, items.size)
        val s = items.single()
        assertEquals(4, s.getInt("typed_chars"))
        assertEquals(2, s.getInt("deleted_chars"))
        assertEquals("full", s.getString("keyboard"))
        assertEquals(true, s.getBoolean("swipe_supported"))
    }

    @Test
    fun `a swiped word that the first backspace removes is counted as swipe deleted`() {
        kb.swipeReady()
        kb.swipe("سلام")
        kb.backspace()
        kb.closeAndOpen()
        val s = typingItems().single()
        assertEquals(1, s.getInt("swipe_inserted"))
        assertEquals(1, s.getInt("swipe_attempts"))
        assertEquals(1, s.getInt("swipe_deleted"))
        assertEquals(0, s.getInt("swipe_accepted"))
        assertEquals(4, s.getInt("swipe_chars"))
    }

    @Test
    fun `a swipe confirmed by the next swipe is not a suggestion pick and the delete is blamed on the swipe`() {
        kb.swipeReady()
        kb.swipe("سلام")
        kb.swipe("دنیا")
        kb.backspace()
        kb.closeAndOpen()
        val s = typingItems().single()
        assertEquals(0, s.optInt("suggest_picked", 0))
        assertEquals(1, s.optInt("del_after_swipe", 0))
        assertEquals(0, s.optInt("del_after_suggest", 0))
    }

    @Test
    fun `a tap on a letter is not a swipe attempt`() {
        kb.swipeReady()
        val key = kb.service.keys().keys.first { it.primaryCode == 'س'.code }
        kb.service.onPress(key.primaryCode)
        // Gesture typing starts on every key down (PointerTracker); no finger movement means a tap, not a swipe.
        kb.service.onGestureTypingInputStart(Keyboard.Key.getCenterX(key), Keyboard.Key.getCenterY(key), key as AnyKeyboard.AnyKey, SystemClock.uptimeMillis())
        kb.service.onGestureTypingInputDone()
        kb.service.onRelease(key.primaryCode)
        kb.closeAndOpen()
        assertEquals(0, typingItems().firstOrNull()?.optInt("swipe_attempts", 0) ?: 0)
    }

    @Test
    fun `a swiped word kept through three more keys is accepted`() {
        kb.swipeReady()
        kb.swipe("سلام")
        kb.type("خوب")
        kb.closeAndOpen()
        val s = typingItems().single()
        assertEquals(1, s.getInt("swipe_inserted"))
        assertEquals(1, s.getInt("swipe_accepted"))
        assertEquals(0, s.getInt("swipe_corrected"))
        assertEquals(3, s.getInt("typed_chars"))
    }

    @Test
    fun `picking another candidate for a swiped word is a correction`() {
        kb.swipeReady()
        kb.type("من")
        kb.swipe("سلام")
        kb.pick("سال")
        kb.closeAndOpen()
        val s = typingItems().single()
        assertEquals(1, s.getInt("swipe_inserted"))
        assertEquals(1, s.getInt("swipe_corrected"))
        assertEquals(0, s.getInt("swipe_accepted"))
        assertEquals(2, s.getInt("typed_chars"))
    }

    @Test
    fun `a password field counts nothing and what was typed before it is still sent`() {
        kb.type("سلام")
        kb.open(passwordField())
        kb.type("abc")
        kb.closeAndOpen()
        val items = typingItems()
        assertEquals("only the normal field's summary: $sent", 1, items.size)
        assertEquals(4, items.single().getInt("typed_chars"))
        assertTrue("nothing of the password field in $sent", sent.none { it.contains("abc") })
    }

    @Test
    fun `consent off sends nothing`() {
        consent = false
        kb.type("سلام")
        kb.backspace()
        kb.closeAndOpen()
        assertTrue("no send without consent: $sent", sent.isEmpty())
    }

    @Test
    fun `the build flag off sends nothing even with consent on`() {
        flag = false
        kb.type("سلام")
        kb.closeAndOpen()
        assertTrue("no send with the flag off: $sent", sent.isEmpty())
    }

    @Test
    fun `what is sent has only schema keys and no typed or swiped text`() {
        kb.type("من")
        kb.swipeReady()
        kb.swipe("سلام")
        kb.backspace()
        kb.type("qz")
        kb.closeAndOpen()
        assertTrue("something was sent: $sent", sent.isNotEmpty())
        for (body in sent) {
            val items = JSONObject(body).getJSONArray("items")
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                val keys = item.keys().asSequence().toList()
                assertTrue("keys outside the schema: $keys", QualityJson.ALLOWED_KEYS.containsAll(keys))
            }
            assertTrue("no typed or swiped text in $body", !body.contains("سلام") && !body.contains("من") && !body.contains("qz"))
        }
    }
}
