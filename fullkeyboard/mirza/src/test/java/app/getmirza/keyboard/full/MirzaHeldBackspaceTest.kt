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
        MirzaDeleteSpeed.set(service, MirzaDeleteSpeed.MIDDLE)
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

    /** Owner, 14 Dec 2026: the letters at one steady pace (before, a burst and then pauses felt jumpy). */
    @Test
    fun `a held backspace deletes ten letters at one steady pace`() {
        fieldHas("$WORDS $LETTERS")
        val changes = hold(5_000)
        val steps = removed("$WORDS $LETTERS", changes)
        val letters = steps.takeWhile { it.length == 1 }
        assertEquals("letters before the words: $steps", MirzaHeldDelete.LETTERS, letters.size)
        // Gaps between the repeats (the first gap is the long-press delay, not a repeat gap).
        val gaps = (2 until letters.size).map { changes[it].at - changes[it - 1].at }
        assertEquals("one pace: $gaps", setOf(MirzaHeldDelete.LETTER_MS), gaps.toSet())
    }

    @Test
    fun `after ten letters a held backspace deletes whole words, each with its space, with no pause between`() {
        fieldHas("$WORDS $LETTERS")
        val changes = hold(5_000)
        val steps = removed("$WORDS $LETTERS", changes)
        assertEquals(LETTERS.reversed().map { it.toString() }, steps.take(10))
        assertEquals(listOf("world ", "hello ", "دنیا ", "سلام "), steps.drop(10))
        assertEquals("", field.value)
        val switchGap = changes[10].at - changes[9].at
        assertTrue("no pause where the words start: $switchGap", switchGap <= MirzaHeldDelete.WORD_MS)
        val wordGaps = (11 until changes.size).map { changes[it].at - changes[it - 1].at }
        assertTrue("the first word steps can be stopped on a word: $wordGaps", wordGaps.all { it == MirzaHeldDelete.WORD_MS })
    }

    /** Owner, 14 Dec 2026: over a long hold Mirza was the slowest of four keyboards; after a few words it speeds up. */
    @Test
    fun `after the first words a long hold goes faster, ten words a second`() {
        val text = "$WORDS ".repeat(4) + LETTERS
        fieldHas(text)
        val changes = hold(5_000)
        val steps = removed(text, changes)
        assertTrue("all deleted: «${field.value}»", field.value.isEmpty())
        val gaps = (11 until changes.size).map { changes[it].at - changes[it - 1].at }
        assertEquals("the first words: $gaps", List(MirzaHeldDelete.FIRST_WORDS - 1) { MirzaHeldDelete.WORD_MS }, gaps.take(MirzaHeldDelete.FIRST_WORDS - 1))
        assertEquals("then faster: $gaps", setOf(MirzaHeldDelete.WORD_FAST_MS), gaps.drop(MirzaHeldDelete.FIRST_WORDS).toSet())
        assertTrue(steps.size > 20)
    }

    // ---- The «سرعت پاک کردن» slider (owner, 15 Dec 2026) ----

    /** Characters an 8-second hold deletes at slider [stop], from a long text. */
    private fun deletedIn8s(stop: Int): Int {
        MirzaDeleteSpeed.set(service, stop)
        val text = "$WORDS ".repeat(300) + LETTERS
        fieldHas(text)
        hold(8_000)
        return text.length - field.value.length
    }

    @Test
    fun `the slider middle keeps the measured pace, its left end deletes less and its right end more`() {
        val slow = deletedIn8s(0)
        val middle = deletedIn8s(MirzaDeleteSpeed.MIDDLE)
        val fast = deletedIn8s(MirzaDeleteSpeed.STOPS - 1)
        assertTrue("slow $slow < middle $middle < fast $fast", slow < middle && middle < fast)
        // Each stop faster deletes more, none the same as the stop before.
        val all = (0 until MirzaDeleteSpeed.STOPS).map(::deletedIn8s)
        assertTrue("every stop faster than the one before: $all", all.zipWithNext().all { (a, b) -> a < b })
        assertEquals(middle, all[MirzaDeleteSpeed.MIDDLE])
    }

    @Test
    fun `the middle of the slider is the pace of the tests above, unchanged`() {
        assertEquals(1f, MirzaDeleteSpeed.speedOf(MirzaDeleteSpeed.MIDDLE))
        assertEquals(0.5f, MirzaDeleteSpeed.speedOf(0))
        assertEquals(2f, MirzaDeleteSpeed.speedOf(MirzaDeleteSpeed.STOPS - 1))
    }

    @Test
    fun `a pace between two repeats of the view comes out right on average`() {
        val stop = MirzaDeleteSpeed.MIDDLE + 2 // 1.41 times the middle: a fast word step every 71 ms on 50 ms repeats
        MirzaDeleteSpeed.set(service, stop)
        val text = "$WORDS ".repeat(40) + LETTERS
        fieldHas(text)
        val changes = hold(5_000)
        val words = changes.drop(MirzaHeldDelete.LETTERS + MirzaHeldDelete.FIRST_WORDS)
        val average = (words.last().at - words.first().at).toDouble() / (words.size - 1)
        val want = MirzaHeldDelete.WORD_FAST_MS / MirzaDeleteSpeed.speedOf(stop)
        assertTrue("average gap $average, wanted about $want", kotlin.math.abs(average - want) < 5)
    }

    @Test
    fun `the slider position is kept and read back when the keyboard starts again`() {
        MirzaDeleteSpeed.set(service, 7)
        com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences.create(service).edit().putInt("mirza_delete_speed", 2).commit()
        MirzaDeleteSpeed.load(service)
        assertEquals(2, MirzaDeleteSpeed.stop)
        com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences.create(service).edit().remove("mirza_delete_speed").commit()
        MirzaDeleteSpeed.load(service)
        assertEquals("no choice yet: the middle", MirzaDeleteSpeed.MIDDLE, MirzaDeleteSpeed.stop)
    }

    @Test
    fun `a persian word with half-spaces goes as one word`() {
        val text = "من کتاب‌هایم را نمی‌خواهم $LETTERS"
        fieldHas(text)
        val steps = removed(text, hold(5_000))
        assertEquals(listOf("نمی‌خواهم ", "را ", "کتاب‌هایم ", "من "), steps.drop(MirzaHeldDelete.LETTERS))
    }

    @Test
    fun `a word with vowel marks and an english word next to persian go whole`() {
        val text = "مُحَمَّد PDF رو $LETTERS"
        fieldHas(text)
        assertEquals(listOf("رو ", "PDF ", "مُحَمَّد "), removed(text, hold(5_000)).drop(MirzaHeldDelete.LETTERS))
    }

    @Test
    fun `an emoji goes whole and never in halves, in the letter steps and in the word steps`() {
        val family = "👨‍👩‍👧" // man, woman, girl joined
        val thumb = "👍🏽" // thumbs up with a skin tone
        val flag = "🇮🇷" // the flag of Iran
        val smiles = "😀".repeat(MirzaHeldDelete.LETTERS)
        val text = "سلام $flag$thumb $family $smiles"
        fieldHas(text)
        val changes = hold(6_000)
        changes.forEach { c ->
            assertTrue("no half of an emoji is left in «${c.text}»", c.text.isEmpty() || !Character.isHighSurrogate(c.text.last()))
        }
        val steps = removed(text, changes)
        assertEquals("letter steps take one emoji each", List(MirzaHeldDelete.LETTERS) { "😀" }, steps.take(MirzaHeldDelete.LETTERS))
        assertEquals(listOf("$family ", "$thumb ", flag, "سلام "), steps.drop(MirzaHeldDelete.LETTERS))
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
    fun `a picked suggestion deletes one character on press, then the hold deletes letters`() {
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
        assertEquals("first press drops only the space after a picked suggestion", "من سلام", changes[0].text)
        assertEquals("then the next letter", "من سلا", changes[1].text)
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
        assertTrue("more than the first letters went: ${steps.size}", steps.size > 20)
        assertTrue("one character each: $steps", steps.all { it.length == 1 })
        // One word step is tried and fails; from then on the hold is as fast as its letters were.
        val gaps = (12 until changes.size).map { changes[it].at - changes[it - 1].at }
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
        val gaps = (12 until changes.size).map { changes[it].at - changes[it - 1].at }
        assertTrue("letter speed after the failed word step: $gaps", gaps.all { it <= 66 })
    }

    @Test
    fun `a field without the android 12 read gets word steps from a short read, never the whole field`() {
        val text = "$WORDS ".repeat(40) + LETTERS
        fieldHas(text)
        field.noSurroundingText = true
        val whole = field.extractedReads
        val steps = removed(text, hold(2_000))
        assertEquals(listOf("world ", "hello "), steps.drop(MirzaHeldDelete.LETTERS).take(2))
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
