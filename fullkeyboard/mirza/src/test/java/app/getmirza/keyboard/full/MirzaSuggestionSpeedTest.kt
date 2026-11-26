package app.getmirza.keyboard.full

import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Spec س۳ (WP F2): the suggestion update after a letter never waits for the app. A5 read the text before the word
 * inside it; on the emulator that read took up to 120 ms and suggestions p95 went from 8 ms to about 60 ms. Here the
 * field answers every read slowly ([FakeField.readDelayMs]); any read inside a suggestion update breaks the budget.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, shadows = [ShadowTestWordList::class])
class MirzaSuggestionSpeedTest {
    private val kb = KeyboardHarness()

    /** Per suggestion update, in ms. A read of the field here takes [SLOW_READ_MS], far above it. */
    private val budgetMs = 40L
    private val SLOW_READ_MS = 150L

    private val corrections = mapOf("سلم" to "سلام", "teh" to "the")

    @After fun tearDown() {
        kb.stop()
        KeyboardHarness.beforeWordReader = null
    }

    private fun english() { kb.press(KeyCodes.MODE_ALPHABET); assertTrue(kb.service.keys().defaultDictionaryLocale.orEmpty().startsWith("en")) }
    private fun words(vararg w: String) = w.forEach { kb.type(it); kb.space() }

    @Test
    fun `س۳ no suggestion update waits for a slow app, and the mixed-script rule still holds`() {
        kb.start(corrections)
        words("سلم") // warm-up: the engine's first update loads its word lists
        kb.field.readDelayMs = SLOW_READ_MS
        kb.service.suggestionMs.clear()
        kb.service.suggestionReads.clear()
        words("سلام")
        english()
        words("teh", "hello")
        assertTrue("updates measured: ${kb.service.suggestionMs}", kb.service.suggestionMs.size >= 8)
        // Deterministic: no suggestion update reads the field (the separator's own update may, only before an answer).
        assertEquals("field reads inside suggestion updates: ${kb.service.suggestionReads}", 0, kb.service.suggestionReads.sum())
        // Second check: the time each update took.
        assertTrue("every suggestion update within $budgetMs ms: ${kb.service.suggestionMs}", kb.service.suggestionMs.all { it <= budgetMs })
        // Spec پ۷ unchanged: the Latin word in Persian text is written as typed.
        assertEquals("سلام سلام teh hello ", kb.field.value)
    }

    @Test
    fun `س۳ in english text the read answers in time and space still corrects`() {
        kb.start(corrections)
        english()
        kb.field.readDelayMs = SLOW_READ_MS
        words("hello", "teh")
        assertEquals("hello the ", kb.field.value)
    }

    @Test
    fun `پ۷ space before the read answers still keeps a latin word in persian text`() {
        val held = mutableListOf<Runnable>()
        KeyboardHarness.beforeWordReader = java.util.concurrent.Executor { held += it } // the worker never answers
        kb.start(corrections)
        words("سلام")
        english()
        words("teh")
        assertTrue("reads were started off the main thread", held.isNotEmpty())
        assertEquals("سلام teh ", kb.field.value)
    }

    @Test
    fun `پ۷ a digit before the read answers ends the word like space and keeps a latin word in persian text`() {
        val held = mutableListOf<Runnable>()
        KeyboardHarness.beforeWordReader = java.util.concurrent.Executor { held += it } // the worker never answers
        kb.start(corrections)
        words("سلام")
        english()
        kb.type("teh")
        kb.press('1'.code)
        assertTrue("reads were started off the main thread", held.isNotEmpty())
        assertTrue("the latin word is kept: ${kb.field.value}", kb.field.value.startsWith("سلام teh"))
    }

    @Test
    fun `a backspace while the read is on its way drops its answer and the word is read again`() {
        val held = mutableListOf<Runnable>()
        KeyboardHarness.beforeWordReader = java.util.concurrent.Executor { held += it }
        kb.start(corrections)
        words("سلام")
        held.clear() // «سلام» was decided by the read at space
        english()
        kb.type("te")
        assertEquals("one read, started with the word", 1, held.size)
        held.removeAt(0).run() // the worker reads now: «سلام te»; its answer waits for the main thread
        kb.press(KeyCodes.DELETE, waitForApp = false)
        kb.press('x'.code, waitForApp = false)
        kb.idle() // the answer arrives after the word changed under it
        assertEquals("the word is read again: $held", 1, held.size)
        held.removeAt(0).run()
        kb.idle()
        kb.space()
        assertEquals("سلام tx ", kb.field.value)
    }

    @Test
    fun `the text before the word is found whatever part of the word reached the field first`() {
        val f = MirzaBeforeWord.Companion
        assertEquals("سلام ", f.beforeWord("سلام ", "teh", 0).toString())
        assertEquals("سلام ", f.beforeWord("سلام t", "teh", 0).toString())
        assertEquals("سلام ", f.beforeWord("سلام te", "teh", 0).toString())
        // Taken up at the cursor (a restart): at least [from] letters are already in the field.
        assertEquals("a ", f.beforeWord("a te", "teh", 2).toString())
        // Taken up at the cursor and changed under the read: no answer, read again (needs from > 0).
        assertNull(f.beforeWord("سلام x", "teh", 1))
        // From the word's start the empty beginning always matches (a backspace is caught by wordEdited instead).
        assertEquals("سلام x", f.beforeWord("سلام x", "teh", 0).toString())
        // Only the last LOOK_BEHIND characters, as A5 read them.
        val long = "x".repeat(100) + " "
        assertEquals(MirzaMixedScript.LOOK_BEHIND, f.beforeWord(long + "te", "teh", 0)!!.length)
    }
}
