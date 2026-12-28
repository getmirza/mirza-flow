package app.getmirza.keyboard.full

import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The cursor moved onto an earlier word (محمدعلی, 23 Dec 2026): the strip also offers the model's words that fit the
 * words before it, and a tap replaces the whole word without a second space.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaCursorWordOffersTest {
    private val kb = KeyboardHarness()
    private val asked = mutableListOf<Pair<List<String>, String>>()
    private val waiting = ArrayDeque<Runnable>()
    private val oldWorker = MirzaNextWordLm.worker

    @After
    fun tearDown() {
        MirzaNextWordLm.words = null
        MirzaNextWordLm.worker = oldWorker
        kb.stop()
    }

    private fun start() {
        MirzaNextWordLm.worker = java.util.concurrent.Executor { waiting += it }
        MirzaNextWordLm.words = MirzaNextWordLm.Words { context, prefix ->
            asked += context to prefix
            listOf("خوبی", "دوست").filter { it.startsWith(prefix) }
        }
        kb.start()
        runCatching { kb.tap(kb.voiceView, app.getmirza.qalam.tr("صفحه‌کلید", "Keyboard")) } // the first open is voice
        kb.reopen()
        kb.attachWindow() // the engine restarts on a word only while its view is on the screen
    }

    private fun answer() {
        while (waiting.isNotEmpty()) waiting.removeFirst().run()
        kb.idle()
    }

    /** The engine restarts on the word at the cursor a moment after the app reports the tap. */
    private fun restart() {
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        kb.idle()
    }

    /** «من سلام خوبم », then a tap at [at]. */
    private fun tapAt(at: Int) {
        start()
        for (word in listOf("من", "سلام", "خوبم")) { kb.type(word); kb.space(); answer() }
        assertEquals("من سلام خوبم ", kb.field.value)
        asked.clear()
        restart() // the app's reports of the typing are over
        kb.field.setSelection(at, at)
        restart()
        answer()
    }

    @Test
    fun `a cursor at the end of an earlier word offers words that fit the words before it`() {
        tapAt(7) // the end of «سلام»
        assertEquals(listOf("من") to "", asked.last())
        assertEquals("سلام", kb.service.strip().first())
        assertTrue("strip: ${kb.service.strip()}", "دوست" in kb.service.strip())
    }

    @Test
    fun `a cursor in the middle of an earlier word offers them too`() {
        tapAt(5) // «سل|ام»
        assertEquals(listOf("من") to "", asked.last())
        assertTrue("strip: ${kb.service.strip()}", "دوست" in kb.service.strip())
    }

    @Test
    fun `a picked word replaces the whole word and adds no second space`() {
        tapAt(5)
        kb.pick("دوست")
        assertEquals("من دوست خوبم ", kb.field.value)
    }

    @Test
    fun `typing on a word the cursor moved onto asks for completions as before`() {
        tapAt(7)
        asked.clear()
        kb.type("ی")
        answer()
        assertTrue("asked: $asked", asked.none { it.second.isEmpty() })
    }

    // Owner, 24 Dec 2026: a word edited in the middle of a sentence, then a suggestion, gave two spaces.
    @Test
    fun `a pick after a letter was deleted from an earlier word adds no second space`() {
        tapAt(7)
        kb.backspace()
        answer()
        kb.pick("دوست")
        assertEquals("من دوست خوبم ", kb.field.value)
    }

    @Test
    fun `a pick after letters were typed into an earlier word adds no second space`() {
        tapAt(7)
        kb.type("ی")
        answer()
        kb.pick("سلامی")
        assertEquals("من سلامی خوبم ", kb.field.value)
    }

    @Test
    fun `a pick after an earlier word was deleted whole adds no second space`() {
        tapAt(7)
        repeat(4) { kb.backspace() }
        answer()
        kb.pick("دوست")
        assertEquals("من دوست خوبم ", kb.field.value)
    }

    @Test
    fun `private mode offers nothing`() {
        start()
        kb.service.privateMode(true)
        kb.type("من"); kb.space(); kb.type("سلام"); kb.space()
        restart() // the app's reports of the typing are over
        kb.field.setSelection(5, 5)
        restart()
        answer()
        assertTrue("asked: $asked", asked.isEmpty())
        assertFalse("strip: ${kb.service.strip()}", "دوست" in kb.service.strip())
    }
}
