package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The language model's words in the real keyboard's strip ([MirzaNextWordLm]), with a stand-in for the model: they
 * come after a word and space and while a word is typed, on the strip they were asked for only; space writes what it
 * wrote without the model; a private or password field asks nothing.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaNextWordLmServiceTest {
    private val kb = KeyboardHarness()
    private val asked = mutableListOf<Pair<List<String>, String>>()
    /** The worker's waiting jobs: a test runs them when the "model" answers. */
    private val waiting = ArrayDeque<Runnable>()
    private val oldWorker = MirzaNextWordLm.worker

    @After
    fun tearDown() {
        MirzaNextWordLm.words = null
        MirzaNextWordLm.worker = oldWorker
        kb.stop()
    }

    private fun start(model: (List<String>, String) -> List<String>) {
        MirzaNextWordLm.worker = java.util.concurrent.Executor { waiting += it }
        MirzaNextWordLm.words = MirzaNextWordLm.Words { context, prefix -> asked += context to prefix; model(context, prefix) }
        kb.start()
        runCatching { kb.tap(kb.voiceView, app.getmirza.qalam.tr("صفحه‌کلید", "Keyboard")) } // the first open is voice
        kb.reopen()
    }

    private fun answer() {
        while (waiting.isNotEmpty()) waiting.removeFirst().run()
        kb.idle()
    }

    // Hamidi, 2 Dec: "sometimes a word appears on the keyboard, what is it?". The first time the model's word shows on
    // this phone, a small bubble above the strip says what it is, for 3 s, once (coordinator, 2 Dec: it never replaces
    // the suggestions; they stay visible and tappable under it; a tap anywhere closes it).
    @Test
    fun `the first next-word suggestion on the phone is explained once, in a bubble above the strip`() {
        MirzaNextWordHint.resetForTests(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        start { _, _ -> listOf("خوبی", "دوست", "عزیزم") }
        kb.attachWindow() // a bubble needs the keyboard's window on the screen, as on a phone
        kb.type("سلام")
        kb.space()
        answer()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        fun bubble() = org.robolectric.Shadows.shadowOf(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()).latestPopupWindow?.takeIf { it.isShowing }
        val shown = bubble()
        assertTrue("a bubble is showing", shown != null)
        assertTrue(kb.views(shown!!.contentView).filterIsInstance<android.widget.TextView>().any { it.text.toString() == MirzaNextWordHint.TEXT })
        assertFalse("never a touch trap", shown.isFocusable)
        assertTrue("a tap outside closes it", shown.isOutsideTouchable)
        assertEquals("the suggestions stay", listOf("خوبی", "دوست", "عزیزم"), kb.service.strip())
        fun bar() = kb.views(kb.topBar.view).filterIsInstance<android.widget.TextView>().filter { it.visibility == android.view.View.VISIBLE }.map { it.text.toString() }
        assertFalse("not on the bar in the suggestions' place", bar().contains(MirzaNextWordHint.TEXT))
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(MirzaNextWordHint.SHOW_MS + 500))
        assertFalse("gone after 3 s", shown.isShowing)
        kb.type("من")
        kb.space()
        answer()
        assertTrue("once", bubble() == null)
    }

    // Field data (9 Dec 2026): picks_from_model was always 0 (picks_total about 450, shown_from_model about 43,000). A
    // word that only the model gave, picked from the strip, is one pick from the model.
    @Test
    fun `a picked word that only the model gave counts as a pick from the model`() {
        MirzaTypingDaily.resetForTests()
        try {
            start { _, _ -> listOf("زمردین", "دوست") }
            kb.type("سلام")
            kb.space()
            answer()
            assertTrue("the model's word is on the strip: ${kb.service.strip()}", "زمردین" in kb.service.strip())
            kb.pick("زمردین")
            val counts = MirzaTypingDaily.get(androidx.test.core.app.ApplicationProvider.getApplicationContext()).props()
            assertEquals(counts.toString(), 1L, counts["picks_total"])
            assertEquals(counts.toString(), 1L, counts["picks_from_model"])
            assertEquals(counts.toString(), 0L, counts["picks_from_tables"])
        } finally {
            MirzaTypingDaily.resetForTests()
        }
    }

    @Test
    fun `after a word and space the model's words take the first places`() {
        start { _, _ -> listOf("خوبی", "دوست", "عزیزم") }
        kb.type("سلام")
        kb.space()
        val before = kb.service.strip()
        answer()
        assertEquals(listOf("سلام") to "", asked.last())
        assertEquals("the strip before the answer was the tables' ($before)", listOf("خوبی", "دوست", "عزیزم"), kb.service.strip())
    }

    @Test
    fun `while a word is typed the typed word stays first and space writes what it wrote without the model`() {
        start { _, prefix -> listOf("خوبی", "خواب").filter { it.startsWith(prefix) } }
        kb.type("سلام")
        kb.space()
        answer()
        kb.type("خو")
        answer()
        assertEquals(listOf("سلام") to "خو", asked.last())
        val strip = kb.service.strip()
        assertEquals("خو", strip.first())
        assertTrue("the model's word is offered: $strip", "خوبی" in strip)
        kb.space()
        answer()
        val withModel = kb.field.value

        MirzaNextWordLm.words = null
        kb.start()
        runCatching { kb.tap(kb.voiceView, app.getmirza.qalam.tr("صفحه‌کلید", "Keyboard")) }
        kb.reopen()
        kb.type("سلام"); kb.space(); kb.type("خو"); kb.space()
        assertEquals(kb.field.value, withModel)
    }

    @Test
    fun `an answer for an older strip is dropped and only the last strip is asked`() {
        start { _, prefix -> listOf(prefix + "ب") }
        kb.type("سلام")
        kb.space()
        answer()
        asked.clear()
        kb.type("خ")
        val late = waiting.toList()
        waiting.clear()
        kb.type("و")
        late.forEach { it.run() } // the first letter's question, after the second letter
        kb.idle()
        assertTrue("an old question does not reach the model: $asked", asked.isEmpty())
        assertTrue("nothing of it is shown: ${kb.service.strip()}", "خب" !in kb.service.strip())
        answer()
        assertEquals(listOf(listOf("سلام") to "خو"), asked)
        assertTrue("the last strip gets its answer: ${kb.service.strip()}", "خوب" in kb.service.strip())
    }

    @Test
    fun `an answer asked before the model was switched off is not shown`() {
        start { _, _ -> listOf("خوبی") }
        kb.type("سلام")
        kb.space()
        MirzaNextWordLm.unload() // the switch-off comes while the question waits on the worker
        val askedBefore = asked.size
        answer()
        assertEquals("the switched-off model is not asked", askedBefore, asked.size)
        assertTrue("nothing of it is shown: ${kb.service.strip()}", "خوبی" !in kb.service.strip())
    }

    @Test
    fun `a private field and a password field ask the model nothing`() {
        start { _, _ -> listOf("خوبی") }
        kb.service.privateMode(true)
        kb.type("سلام"); kb.space(); kb.type("خ")
        answer()
        kb.service.privateMode(false)
        kb.open(kb.textField().apply { inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD })
        kb.type("سلام"); kb.space(); kb.type("خ")
        answer()
        assertTrue("asked: $asked", asked.isEmpty())
        assertTrue("shown: ${kb.service.strip()}", "خوبی" !in kb.service.strip())
    }

    @Test
    fun `English keys ask the model nothing`() {
        start { _, _ -> listOf("خوبی") }
        kb.press(com.anysoftkeyboard.api.KeyCodes.MODE_ALPHABET)
        kb.type("hello"); kb.space(); kb.type("w")
        answer()
        assertTrue("asked: $asked", asked.isEmpty())
    }
}
