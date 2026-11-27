package app.getmirza.keyboard.full

import android.os.SystemClock
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethod
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.rx.TestRxSchedulers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * A held backspace (owner, 15 Nov and 26 Nov 2026: "with a hold, after some characters or words it should delete
 * faster or word by word", like Gboard and Samsung; audit F01). Drives the real full keyboard service on a fake field
 * as the keys view does it: the press, the key at once, the key again every 50 ms after the long-press delay, the
 * release. The clock is the test's own (Robolectric's main looper).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaHeldBackspaceTest {
    private lateinit var service: MirzaBackspaceTest.Service
    private lateinit var field: FakeField
    private lateinit var im: android.inputmethodservice.AbstractInputMethodService.AbstractInputMethodImpl

    @Before
    fun setUp() {
        MirzaClipStore.resetForTests()
        MirzaRestoredWordsStore.resetForTests()
        service = Robolectric.buildService(MirzaBackspaceTest.Service::class.java).create().get()
        im = service.onCreateInputMethodInterface()
        im.createSession { session -> session.toggleSoftInput(InputMethod.SHOW_EXPLICIT, 0) }
        im.showSoftInput(InputMethod.SHOW_EXPLICIT, null)
        field = FakeField(service)
        im.startInput(field, textField())
        TestRxSchedulers.drainAllTasks()
        runCatching { service.showWindow(true) }
        TestRxSchedulers.drainAllTasks()
    }

    private fun textField() = EditorInfo().apply {
        packageName = "com.example.notes"
        inputType = EditorInfo.TYPE_CLASS_TEXT
    }

    private fun idle(ms: Long = 200) = TestRxSchedulers.foregroundAdvanceBy(ms)

    /** The app has [text] in its field, with the cursor at [cursor]. */
    private fun fieldHas(text: String, cursor: Int = text.length) {
        field.appReplace(text, cursor)
        idle()
    }

    private fun key() = service.onKey(
        KeyCodes.DELETE, service.keys().keys.firstOrNull { it.primaryCode == KeyCodes.DELETE }, 0, intArrayOf(KeyCodes.DELETE), true,
    )

    /** One change of the field during a hold: when (ms after the press) and the text after it. */
    private data class Change(val at: Long, val text: String)

    /**
     * Holds the delete key for [ms]: the view's own rhythm (first key at once, then every [TICK] ms after [DELAY]).
     * Returns every change of the field. With [release] off the finger stays down.
     */
    private fun hold(ms: Long, release: Boolean = true): List<Change> {
        val changes = mutableListOf<Change>()
        val start = SystemClock.uptimeMillis()
        var last = field.value
        fun note() {
            if (field.value != last) { last = field.value; changes += Change(SystemClock.uptimeMillis() - start, last) }
        }
        service.onPress(KeyCodes.DELETE)
        key(); note()
        idle(DELAY)
        while (SystemClock.uptimeMillis() - start <= ms) {
            key(); note()
            idle(TICK)
            note()
        }
        if (release) { service.onRelease(KeyCodes.DELETE); idle() }
        return changes
    }

    private fun tap() {
        service.onPress(KeyCodes.DELETE)
        key()
        service.onRelease(KeyCodes.DELETE)
        idle()
    }

    /** Characters each change removed, in order. */
    private fun removed(from: String, changes: List<Change>): List<String> {
        var before = from
        return changes.map { c ->
            assertTrue("«${c.text}» is the start of «$before»", before.startsWith(c.text))
            before.substring(c.text.length).also { before = c.text }
        }
    }

    // ---- 1. The hold starts with letters, gets faster, and then goes word by word ----

    @Test
    fun `the clock of the test moves with the looper`() {
        val t = SystemClock.uptimeMillis()
        idle(50)
        assertEquals(50, SystemClock.uptimeMillis() - t)
    }

    @Test
    fun `a held backspace deletes the first letter at once and the next after the long-press delay`() {
        fieldHas(LETTERS)
        val changes = hold(DELAY)
        assertEquals("first letter with the press", 0, changes[0].at)
        assertEquals("nothing more before the delay", DELAY, changes[1].at)
        assertEquals(listOf("j", "i"), removed(LETTERS, changes))
    }

    @Test
    fun `the repeat of a held backspace gets faster`() {
        fieldHas("$WORDS $LETTERS")
        val changes = hold(5_000)
        val steps = removed("$WORDS $LETTERS", changes)
        val letters = steps.takeWhile { it.length == 1 }
        assertEquals("letters before the words: $steps", 8, letters.size)
        // Gaps between the repeats (the first gap is the long-press delay, not a repeat gap).
        val gaps = (2 until letters.size).map { changes[it].at - changes[it - 1].at }
        assertTrue("never slower again: $gaps", gaps.zipWithNext().all { (a, b) -> b <= a })
        assertTrue("faster at the end than at the start: $gaps", gaps.last() < gaps.first())
        assertTrue("the slow start can be stopped in time: $gaps", gaps.first() >= 100)
        assertTrue("the fast end is at least 15 letters a second: $gaps", gaps.last() <= 66)
    }

    @Test
    fun `after eight letters a held backspace deletes whole words, each with its space`() {
        fieldHas("$WORDS $LETTERS")
        val changes = hold(5_000)
        val steps = removed("$WORDS $LETTERS", changes)
        assertEquals(listOf("j", "i", "h", "g", "f", "e", "d", "c"), steps.take(8))
        // «ab» is what is left of the last word; then one word with the space after it, each time.
        assertEquals(listOf("ab", "world ", "hello ", "دنیا ", "سلام "), steps.drop(8))
        assertEquals("", field.value)
        // A word step is slower than a letter step, so the person can stop on the word they want.
        val wordGaps = (9 until changes.size).map { changes[it].at - changes[it - 1].at }
        assertTrue("word steps are 100 ms apart or more: $wordGaps", wordGaps.all { it >= 100 })
        assertTrue("and 4 words a second or more: $wordGaps", wordGaps.all { it <= 250 })
    }

    @Test
    fun `a persian word with half-spaces goes as one word`() {
        val text = "من کتاب‌هایم را نمی‌خواهم $LETTERS"
        fieldHas(text)
        val steps = removed(text, hold(5_000))
        assertEquals(listOf("ab", "نمی‌خواهم ", "را ", "کتاب‌هایم ", "من "), steps.drop(8))
    }

    @Test
    fun `a word with vowel marks and an english word next to persian go whole`() {
        val text = "مُحَمَّد PDF رو $LETTERS"
        fieldHas(text)
        assertEquals(listOf("ab", "رو ", "PDF ", "مُحَمَّد "), removed(text, hold(5_000)).drop(8))
    }

    @Test
    fun `an emoji goes whole and never in halves, in the letter steps and in the word steps`() {
        val family = "👨‍👩‍👧" // man, woman, girl joined
        val thumb = "👍🏽" // thumbs up with a skin tone
        val flag = "🇮🇷" // the flag of Iran
        val smiles = "😀".repeat(8)
        val text = "سلام $flag$thumb $family $smiles"
        fieldHas(text)
        val changes = hold(6_000)
        changes.forEach { c ->
            assertTrue("no half of an emoji is left in «${c.text}»", c.text.isEmpty() || !Character.isHighSurrogate(c.text.last()))
        }
        val steps = removed(text, changes)
        assertEquals("letter steps take one emoji each", List(8) { "😀" }, steps.take(8))
        assertEquals(listOf("$family ", "$thumb ", flag, "سلام "), steps.drop(8))
    }

    // ---- 2. Release, the start of the field, a selection ----

    @Test
    fun `lifting the finger stops the deleting at once, and the next tap deletes one letter`() {
        val text = "$WORDS $WORDS $LETTERS"
        fieldHas(text)
        hold(1_400)
        val left = field.value
        assertTrue("some words are gone: «$left»", left.length < "$WORDS $WORDS".length)
        assertTrue("and some are left", left.isNotEmpty())
        idle(2_000)
        assertEquals("nothing goes after the release", left, field.value)
        tap()
        assertEquals("a tap after a hold is one letter again", left.dropLast(1), field.value)
        tap()
        assertEquals(left.dropLast(2), field.value)
    }

    @Test
    fun `quick separate taps stay letter by letter, however many`() {
        val text = "$WORDS $WORDS"
        fieldHas(text)
        repeat(12) {
            service.onPress(KeyCodes.DELETE); key(); service.onRelease(KeyCodes.DELETE)
            idle(30)
        }
        idle()
        assertEquals(text.dropLast(12), field.value)
    }

    @Test
    fun `a held backspace never deletes past the start of the field or what is after the cursor`() {
        val text = "سلام دنیا خداحافظ"
        fieldHas(text, cursor = "سلام دنیا".length)
        hold(4_000)
        assertEquals(" خداحافظ", field.value)
        assertEquals(0, field.cursor)
    }

    @Test
    fun `with a selection the press deletes the selection only, then the hold goes on from there`() {
        val text = "$WORDS $LETTERS و بقیه"
        fieldHas(text)
        val from = text.indexOf(LETTERS) + LETTERS.length
        field.setSelection(from, from + " و".length)
        idle()
        val changes = hold(5_000)
        assertEquals("the press took the selection and nothing else", "$WORDS $LETTERS بقیه", changes[0].text)
        assertEquals("then one letter", "$WORDS ${LETTERS.dropLast(1)} بقیه", changes[1].text)
        assertEquals("the hold ends at the start; the text after the cursor stays", " بقیه", field.value)
    }

    // ---- 3. پ۴ب stays; password fields ----

    @Test
    fun `a picked word still goes whole with the press, then the hold deletes letters`() {
        fun type(text: String) = text.forEach { c ->
            service.onPress(c.code)
            service.onKey(c.code, service.keys().keys.firstOrNull { it.primaryCode == c.code }, 0, intArrayOf(c.code), true)
            service.onRelease(c.code)
            idle()
        }
        type("من ")
        service.pickSuggestionManually(0, "سلام")
        idle()
        assertEquals("من سلام ", field.value)
        val changes = hold(DELAY + 100)
        assertEquals("the picked word and its space with the press", "من ", changes[0].text)
        assertEquals("then a letter (the space)", "من", changes[1].text)
        assertEquals("م", changes[2].text)
    }

    @Test
    fun `in a password field a held backspace deletes letter by letter only`() {
        im.restartInput(field, textField().apply { inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD })
        idle()
        val text = "correct horse battery staple and more words"
        fieldHas(text)
        val changes = hold(1_500)
        val steps = removed(text, changes)
        assertTrue("more than the eight letters went: ${steps.size}", steps.size > 12)
        assertTrue("one character each: $steps", steps.all { it.length == 1 })
    }

    // ---- 5. Fields that answer badly, and a release that never came (review 1) ----

    @Test
    fun `in a field that gives no text a held backspace keeps the letter speed`() {
        val text = "$WORDS $WORDS $LETTERS"
        fieldHas(text)
        field.nullReplies = true
        val changes = hold(2_000)
        val steps = removed(text, changes)
        assertTrue("more than the eight letters went: ${steps.size}", steps.size > 20)
        assertTrue("one character each: $steps", steps.all { it.length == 1 })
        // One word step is tried and fails; from then on the hold is as fast as its letters were.
        val gaps = (10 until changes.size).map { changes[it].at - changes[it - 1].at }
        assertTrue("letter speed after the failed word step: $gaps", gaps.all { it <= 66 })
    }

    @Test
    fun `in a field that refuses the word delete a held backspace keeps the letter speed`() {
        val text = "$WORDS $WORDS $LETTERS"
        fieldHas(text)
        field.failDeletes = true // the delete key itself still works (a key event)
        val changes = hold(2_000)
        val steps = removed(text, changes)
        assertTrue("one character each: $steps", steps.all { it.length == 1 })
        val gaps = (10 until changes.size).map { changes[it].at - changes[it - 1].at }
        assertTrue("letter speed after the failed word step: $gaps", gaps.all { it <= 66 })
    }

    @Test
    fun `a field without the android 12 read gets word steps from a short read, never the whole field`() {
        val text = "$WORDS ".repeat(40) + LETTERS
        fieldHas(text)
        field.noSurroundingText = true
        val whole = field.extractedReads
        val steps = removed(text, hold(1_500))
        assertEquals(listOf("ab", "world ", "hello "), steps.drop(8).take(3))
        assertEquals("the whole field was not read", whole, field.extractedReads)
        assertTrue("each word step read the look-behind only", (field.beforeReads[MirzaHeldDelete.LOOK_BEHIND] ?: 0) >= 3)
    }

    @Test
    fun `a press whose release never came does not turn later delete keys into a hold`() {
        val text = "$WORDS $WORDS"
        fieldHas(text)
        service.onPress(KeyCodes.DELETE)
        key()
        idle(1_500) // the touch was cancelled: no repeat, no release
        // A screen reader's or a hardware keyboard's delete: the key alone, with no press.
        repeat(12) { key(); idle(30) }
        idle()
        assertEquals(text.dropLast(13), field.value)
    }

    @Test
    fun `another input session ends a hold whose release never came`() {
        val text = "$WORDS $WORDS"
        fieldHas(text)
        service.onPress(KeyCodes.DELETE)
        key()
        im.restartInput(field, textField())
        fieldHas(text)
        repeat(12) { key(); idle(30) }
        idle()
        assertEquals(text.dropLast(12), field.value)
    }

    // ---- 4. What one word step takes (the rule itself, on text) ----

    @Test
    fun `a word step takes the spaces before the cursor and one word, mark or emoji`() {
        fun step(text: String) = text.dropLast(MirzaHeldDelete.wordLength(text))
        assertEquals("سلام ", step("سلام دنیا"))
        assertEquals("سلام ", step("سلام دنیا   "))
        assertEquals("من ", step("من می‌روم "))
        assertEquals("فایل ", step("فایل PDF"))
        assertEquals("قیمت ", step("قیمت ۱۲۳۴"))
        assertEquals("سلام", step("سلام!"))
        assertEquals("سلام", step("سلام\n"))
        assertEquals("", step("   "))
        assertEquals("", step(""))
        assertEquals("a ", step("a 👨‍👩‍👧"))
        assertEquals("a ", step("a ❤️"))
        assertEquals("🇮🇷", step("🇮🇷🇮🇷"))
        // The read of the field is cut: a pair cut in half at its start stays whole in the field.
        assertEquals(2, MirzaHeldDelete.wordLength("\uDE00ab"))
    }

    @Test
    fun `a word step leaves no invisible direction mark behind`() {
        fun step(text: String) = text.dropLast(MirzaHeldDelete.wordLength(text))
        // keyboard/PARENTHESES.md rule 4: the mark before a parenthesis goes with it (U+200F, U+200E, U+061C).
        assertEquals("سلام\n", step("سلام\n\u200F( "))
        assertEquals("سلام ", step("سلام \u200F("))
        assertEquals("a ", step("a \u200E(  "))
        assertEquals("a ", step("a \u061C!"))
        // A mark left alone before the cursor, or in front of a word, goes with the word: no step that shows nothing.
        assertEquals("", step("سلام \u200F"))
        assertEquals("سلام ", step("سلام \u200Fhello "))
        assertEquals("سلام\n\u200F(", step("سلام\n\u200F(abc"))
    }

    @Test
    fun `an apostrophe or a hyphen inside a latin word is part of the word`() {
        fun step(text: String) = text.dropLast(MirzaHeldDelete.wordLength(text))
        assertEquals("say ", step("say don't "))
        assertEquals("", step("it’s"))
        assertEquals("a ", step("a well-known"))
        // Only between two Latin letters: at an end of a word, or in Persian, the mark is a step of its own.
        assertEquals("end", step("end'"))
        assertEquals("a -", step("a -b"))
        assertEquals("a '", step("a 'quoted"))
        assertEquals("سلام-", step("سلام-دنیا"))
        assertEquals("۱۲-", step("۱۲-۳۴"))
    }

    private companion object {
        /** The engine's default long-press delay, which is also the delay before the first repeat. */
        const val DELAY = 350L
        /** The keys view repeats a held key every 50 ms (AnyKeyboardViewBase). */
        const val TICK = 50L
        /** Ten letters with no meaning: no dictionary word, no correction. */
        const val LETTERS = "abcdefghij"
        const val WORDS = "سلام دنیا hello world"
    }
}
