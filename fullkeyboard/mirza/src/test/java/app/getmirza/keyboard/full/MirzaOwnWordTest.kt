package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.ime.AnySoftKeyboardSuggestions
import com.anysoftkeyboard.rx.TestRxSchedulers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * My own word on the cursor (spec پ۴الف; owner, 25 Nov 2026: "When I type a new word and the keyboard keeps changing
 * it, then when I put the cursor on it, show my own word as a suggestion"). The real full keyboard service on a fake
 * field: a word is corrected on space, the person goes on writing, puts the cursor on the corrected word, and their
 * own word must be one of the 3 suggestions; a tap puts it back in place of that word only.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaOwnWordTest {
    private val kb = KeyboardHarness()
    private val field get() = kb.field

    /** Typed word -> the word the keyboard writes on space. */
    private val corrections = mapOf(
        "تهارن" to "تهران",
        "سلم" to "سلام",
        "میروم" to "می‌روم",
        "teh" to "the",
        "السلم" to "السلام",
    )

    @Before
    fun setUp() {
        kb.start(corrections)
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) // the first open is voice
        kb.putOnScreen()
    }

    @After
    fun tearDown() = kb.stop()

    /** The person puts the cursor at [offset] (a tap in the text), and the keyboard restarts its suggestions there. */
    private fun cursorAt(offset: Int) {
        field.setSelection(offset, offset)
        kb.idle(500)
    }

    private fun offered(word: String): Boolean {
        val strip = kb.service.strip()
        return strip.size <= 3 && strip.indexOf(word) in 0..1
    }

    private fun write(vararg words: String) = words.forEach { kb.type(it); kb.space() }

    @Test
    fun `the typed word is offered when the cursor is on the word the keyboard changed`() {
        write("تهارن", "را", "دیدم")
        assertEquals("تهران را دیدم ", field.value)
        cursorAt(2)
        assertTrue("strip ${kb.service.strip()}", offered("تهارن"))
        cursorAt(field.value.length)
        assertFalse("not on the word any more: ${kb.service.strip()}", kb.service.strip().contains("تهارن"))
        cursorAt(5) // right after the word
        assertTrue("strip ${kb.service.strip()}", offered("تهارن"))
    }

    /** V2b: in a 3,600-character field, letters typed later at the end keep an earlier correction restorable. */
    @Test
    fun `V2b in a long field, typing on at the end keeps the earlier correction`() {
        val before = "سلام ".repeat(700)
        field.appReplace(before)
        kb.idle()
        write("تهارن")
        kb.type("سلامم")
        assertEquals(before + "تهران سلامم", field.value)
        cursorAt(before.length + 2)
        assertTrue("strip ${kb.service.strip()}", offered("تهارن"))
        kb.pick("تهارن")
        assertEquals(before + "تهارن سلامم", field.value)
    }

    @Test
    fun `a tap on the typed word restores only that word and leaves the rest`() {
        write("تهارن", "را", "دیدم")
        cursorAt(2)
        kb.pick("تهارن")
        assertEquals("تهارن را دیدم ", field.value)
        assertEquals("cursor after the restored word", 5, field.cursor)
    }

    @Test
    fun `a restore from the bar counts as a restore - twice and the word is never corrected again, and it is learned`() {
        repeat(2) { round ->
            field.appReplace("")
            kb.idle()
            write("تهارن", "را")
            assertEquals("round $round", "تهران را ", field.value)
            cursorAt(2)
            kb.pick("تهارن")
            assertEquals("round $round", "تهارن را ", field.value)
        }
        field.appReplace("")
        kb.idle()
        write("تهارن")
        assertEquals("تهارن ", field.value)
        TestRxSchedulers.drainAllTasks()
        kb.idle()
        assertTrue("learned", kb.service.knows("تهارن"))
    }

    @Test
    fun `a backspace later in the sentence keeps the typed word of an earlier correction`() {
        write("تهارن")
        kb.type("رو")
        kb.backspace()
        kb.type("ا")
        kb.space()
        assertEquals("تهران را ", field.value)
        cursorAt(2)
        assertTrue("strip ${kb.service.strip()}", offered("تهارن"))
        kb.pick("تهارن")
        assertEquals("تهارن را ", field.value)
    }

    @Test
    fun `text changed by the app in between - nothing is offered`() {
        write("تهارن", "را", "دیدم")
        field.appReplace("سلام تهران را دیدم ", cursor = 7) // the word moved
        kb.idle(500)
        assertFalse(kb.service.strip().contains("تهارن"))
        field.appReplace("تهرانی را دیدم ", cursor = 2) // a letter joined to the word
        kb.idle(500)
        assertFalse(kb.service.strip().contains("تهارن"))
        // Wave 2b review O-1: an edit the keyboard did not make drops the record, also one that leaves the same word at
        // the same place (it may be another occurrence of the word): nothing is offered, nothing changes.
        field.appReplace("تهران", cursor = 3)
        kb.idle(500)
        assertFalse("strip ${kb.service.strip()}", kb.service.strip().contains("تهارن"))
        field.holdReports = true
        field.appReplace("تهرون", cursor = 2)
        field.releaseReports()
        kb.idle(500)
        assertFalse("strip ${kb.service.strip()}", kb.service.strip().contains("تهارن"))
        assertEquals("تهرون", field.value)
    }

    /** Review R2: the stale-tap check of the test above, as its own scenario: offered, the app changes the text
     * without telling the keyboard yet, then the tap: nothing is replaced. */
    @Test
    fun `an offer made stale by an unreported app change - the tap changes nothing`() {
        write("تهارن", "را", "دیدم")
        cursorAt(2)
        assertTrue("strip ${kb.service.strip()}", offered("تهارن"))
        field.holdReports = true
        field.appReplace("تهرون را دیدم ", cursor = 2)
        kb.pick("تهارن")
        assertEquals("تهرون را دیدم ", field.value)
        field.releaseReports()
        kb.idle()
        assertEquals("تهرون را دیدم ", field.value)
    }

    @Test
    fun `deleting the corrected word drops its own word, so a word typed as it is never gets it`() {
        write("تهارن", "تهران")
        assertEquals("the second word was typed as it is", "تهران تهران ", field.value)
        cursorAt(6)
        repeat(6) { kb.backspace() }
        assertEquals("تهران ", field.value)
        cursorAt(field.value.length)
        cursorAt(2)
        assertFalse("strip ${kb.service.strip()}", kb.service.strip().contains("تهارن"))
    }

    @Test
    fun `two corrected words in one sentence each offer and restore their own word`() {
        write("سلم", "من", "میروم")
        assertEquals("سلام من می‌روم ", field.value)
        cursorAt(1)
        assertTrue("strip ${kb.service.strip()}", offered("سلم"))
        kb.pick("سلم")
        assertEquals("سلم من می‌روم ", field.value)
        cursorAt(9) // inside «می‌روم», after the half-space; the word moved one letter back with the restore
        assertTrue("strip ${kb.service.strip()}", offered("میروم"))
        kb.pick("میروم")
        assertEquals("سلم من میروم ", field.value)
    }

    @Test
    fun `the half-space word restores to the typed word`() {
        write("من", "میروم", "خانه")
        assertEquals("من می‌روم خانه ", field.value)
        cursorAt(5)
        assertTrue("strip ${kb.service.strip()}", offered("میروم"))
        kb.pick("میروم")
        assertEquals("من میروم خانه ", field.value)
    }

    @Test
    fun `english and arabic corrections offer the typed word`() {
        write("teh", "السلم", "hello")
        assertEquals("the السلام hello ", field.value)
        cursorAt(1)
        assertTrue("strip ${kb.service.strip()}", offered("teh"))
        kb.pick("teh")
        assertEquals("teh السلام hello ", field.value)
        cursorAt(7)
        assertTrue("strip ${kb.service.strip()}", offered("السلم"))
        kb.pick("السلم")
        assertEquals("teh السلم hello ", field.value)
    }

    @Test
    fun `no reply from the app or a refused edit - the tap changes nothing`() {
        write("تهارن", "را")
        cursorAt(2)
        assertTrue(offered("تهارن"))
        field.nullReplies = true
        kb.pick("تهارن")
        field.nullReplies = false
        assertEquals("تهران را ", field.value)
        cursorAt(field.value.length)
        cursorAt(2)
        assertTrue(offered("تهارن"))
        field.failReplace = true
        kb.pick("تهارن")
        assertEquals("تهران را ", field.value)
    }

    @Test
    fun `nothing is recorded in private mode`() {
        kb.service.privateMode(true)
        write("تهارن", "را")
        assertEquals("تهران را ", field.value)
        cursorAt(2)
        assertFalse("strip ${kb.service.strip()}", kb.service.strip().contains("تهارن"))
    }

    @Test
    fun `nothing is recorded in a password field`() {
        kb.im.restartInput(field, kb.textField().apply { inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD })
        kb.idle()
        write("تهارن", "را")
        cursorAt(2)
        assertFalse("strip ${kb.service.strip()}", kb.service.strip().contains("تهارن"))
        kb.im.restartInput(field, kb.textField())
        kb.idle()
        // As a plain field again, the word under the cursor is offered as itself; no correction was made to take back.
        assertFalse("strip ${kb.service.strip()}", kb.service.strip().contains("تهران"))
        assertEquals("تهارن را ", field.value)
    }

    @Test
    fun `another field clears the typed words`() {
        write("تهارن", "را")
        kb.im.restartInput(field, kb.textField())
        kb.idle()
        cursorAt(2)
        assertFalse("strip ${kb.service.strip()}", kb.service.strip().contains("تهارن"))
        field.appReplace("")
        kb.idle()
        write("تهارن")
        assertEquals("تهران ", field.value)
        kb.service.onFinishInputView(true)
        kb.service.onStartInputView(kb.textField(), false)
        kb.settle()
        cursorAt(2)
        assertFalse("strip ${kb.service.strip()}", kb.service.strip().contains("تهارن"))
    }

    /** The emulator case with the real typo fixer and half-space table (as the app ships them). */
    @Test
    fun `with the real typo fixer the typed word is offered and restored`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter = null
        MirzaTypoFix.install(context)
        MirzaHalfSpace.install(context)
        kb.waitFor("dictionaries") { MirzaTypoFix.fixer != null && AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter != null }
        kb.reopen()
        write("تهارن", "را", "دیدم")
        assertEquals("تهران را دیدم ", field.value)
        cursorAt(2)
        assertTrue("strip ${kb.service.strip()}", offered("تهارن"))
        kb.pick("تهارن")
        assertEquals("تهارن را دیدم ", field.value)
    }

    // ---- The pure rules, on their own ----

    @Test
    fun `the record keeps the newest 20 changes and finds a word only where it stands alone`() {
        val words = MirzaOwnWords()
        repeat(25) { words.record("w$it", "W$it", it * 10, 1) }
        fun at(text: String, cursor: Int, offset: Int = 0, end: Boolean = true) =
            words.at(MirzaOwnWords.Field(text, offset, cursor, cursor, end), 1)
        assertEquals(null, at(" ".repeat(40) + "W4", 41))
        assertEquals("w5", at(" ".repeat(50) + "W5 ", 51)?.typed)
        assertEquals(null, at(" ".repeat(50) + "W5x", 51))
        assertEquals("the read does not reach the field's end", null, at(" ".repeat(50) + "W5", 51, end = false))
        assertEquals("the read does not start at the field's start", null, at("W5 ", 51, offset = 50))
        assertEquals("another session", null, words.at(MirzaOwnWords.Field(" ".repeat(50) + "W5 ", 0, 51, 51, true), 2))
        words.editAt(200)
        assertEquals("an edit before the word's end drops it", null, at(" ".repeat(240) + "W24 ", 241))
        assertEquals("w19", at(" ".repeat(190) + "W19 ", 191)?.typed)
        val (list, highlighted) = MirzaOwnWords.offer("تهارن", listOf("تهران", "تهارن", "تهرانی", "تهرون"), 2)
        assertEquals(listOf("تهران", "تهارن", "تهرانی", "تهرون"), list.map { it.toString() })
        assertEquals(2, highlighted)
        assertEquals(listOf<CharSequence>("تهارن") to -1, MirzaOwnWords.offer("تهارن", emptyList(), -1))
        assertEquals(-1, MirzaOwnWords.offer("تهارن", listOf("تهارن", "تهران"), 0).second)
    }
}
