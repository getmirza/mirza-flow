package app.getmirza.keyboard.full

import app.getmirza.keyboard.full.MirzaLastWord.Origin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure logic of the first backspace after a word the keyboard wrote (spec پ۴, پ۴ب); the service test drives it for real. */
class MirzaLastWordTest {
    private val word = MirzaLastWord()

    /** The field after an edit: [before] ends at the cursor, which is at the end of [before] in a field of that text. */
    private fun at(before: String, selEnd: Int = before.length, selStart: Int = selEnd) = MirzaLastWord.Snapshot(before, selStart, selEnd)
    private val s1 = 1

    @Test
    fun `a swipe at the field start deletes just the word`() {
        word.swiped("سلام", null, s1, at("سلام"))
        assertEquals(4, word.backspace(at("سلام"), s1))
        assertEquals("one whole-word delete only", 0, word.backspace(at("سلام"), s1))
    }

    @Test
    fun `a swipe after a letter takes the space it added`() {
        word.swiped("سلام", 'ن', s1, at("من سلام"))
        assertEquals(5, word.backspace(at("من سلام"), s1))
    }

    @Test
    fun `a swipe after a space the person typed leaves that space`() {
        word.swiped("سلام", ' ', s1, at("من سلام"))
        assertEquals(4, word.backspace(at("من سلام"), s1))
    }

    @Test
    fun `a pick takes its automatic space, and a pick over a swipe also the swipe's space`() {
        word.picked("سلام", s1, at("من سلام "))
        assertEquals("سلام ", word.text)
        word.swiped("سلم", 'ن', s1, at("من سلم"))
        word.picked("سلام", s1, at("من سلام "))
        assertEquals(" سلام ", word.text)
        assertEquals(6, word.backspace(at("من سلام "), s1))
    }

    @Test
    fun `a pick without a space takes just the word`() {
        word.picked("hello", s1, at("say hello"))
        assertEquals(5, word.backspace(at("say hello"), s1))
    }

    @Test
    fun `other text, a selection, another cursor, another session or no answer give the normal backspace`() {
        word.picked("سلام", s1, at("سلام "))
        assertEquals(0, word.backspace(at("سلام ب"), s1))
        word.picked("سلام", s1, at("سلام "))
        assertEquals(0, word.backspace(at("سلام ", selEnd = 5, selStart = 2), s1))
        word.picked("سلام", s1, at("something else"))
        assertEquals(Origin.NONE, word.origin)
        // B2: the same text before the cursor, but at another place in the field.
        word.picked("سلام", s1, at("سلام سلام "))
        assertEquals(0, word.backspace(at("سلام ", selEnd = 5), s1))
        word.picked("سلام", s1, at("سلام "))
        assertEquals(0, word.backspace(at("سلام "), session = 2))
        word.picked("سلام", s1, at("سلام "))
        assertEquals(0, word.backspace(null, s1))
        word.picked("سلام", s1, null)
        assertEquals(Origin.NONE, word.origin)
    }

    @Test
    fun `a report of the cursor at the word keeps it, any other report is checked against the field`() {
        word.picked("سلام", s1, at("سلام "))
        word.onSelection(5, 5, s1) { error("not read for the keyboard's own report") }
        assertEquals(Origin.PICKED, word.origin)
        // A late report of an earlier position, while the field is still as the keyboard left it: kept.
        word.onSelection(2, 2, s1) { at("سلام ") }
        assertEquals(Origin.PICKED, word.origin)
        // The cursor really moved: gone.
        word.onSelection(2, 2, s1) { at("سل", selEnd = 2) }
        assertEquals(Origin.NONE, word.origin)
        word.picked("سلام", s1, at("سلام "))
        word.onSelection(0, 5, s1) { at("", selEnd = 5, selStart = 0) }
        assertEquals(Origin.NONE, word.origin)
        word.picked("سلام", s1, at("سلام "))
        word.onSelection(5, 5, s1) { null }
        word.onSelection(3, 3, s1) { null }
        assertEquals("no answer: gone", Origin.NONE, word.origin)
    }

    @Test
    fun `a correction is bound to the exact text space wrote, with its separator`() {
        word.corrected("میروم", "می‌روم")
        assertEquals(Origin.CORRECTED, word.origin)
        assertEquals("میروم", word.typed)
        assertFalse("not bound yet", word.matches(at("می‌روم "), s1))
        word.bindCorrection(7, s1, at("من می‌روم "))
        assertEquals("می‌روم ", word.text)
        assertTrue(word.matches(at("من می‌روم "), s1))
        assertFalse(word.matches(at("من می‌روم ", selEnd = 20), s1))
        assertEquals("a correction is left to the engine's revert", 0, word.backspace(at("من می‌روم "), s1))
        word.corrected("سلام", "سلام")
        assertEquals("a word space did not change is not a correction", Origin.NONE, word.origin)
        word.corrected("سلم", "سلام")
        word.bindCorrection(5, s1, at("چیز دیگر"))
        assertEquals("other text at the cursor: dropped", Origin.NONE, word.origin)
        word.corrected("سلم", "سلام")
        word.bindCorrection(5, s1, null)
        assertEquals(Origin.NONE, word.origin)
    }

    @Test
    fun `restored twice blocks the correction, and the list survives saving`() {
        val words = MirzaRestoredWords()
        assertTrue(words.mayCorrect("سلم"))
        words.restored("سلم")
        assertTrue("once is not enough", words.mayCorrect("سلم"))
        words.restored("سلم")
        assertFalse(words.mayCorrect("سلم"))
        assertTrue(words.mayCorrect("teh"))

        val again = MirzaRestoredWords()
        again.restored("teh")
        again.load(words.serialize())
        assertFalse(again.mayCorrect("سلم"))
        again.restored("teh")
        assertFalse("a restore made before the saved list was read still counts", again.mayCorrect("teh"))
    }

    @Test
    fun `the list stays small and drops the oldest word`() {
        val words = MirzaRestoredWords()
        repeat(MirzaRestoredWords.MAX + 5) { words.restored("w$it"); words.restored("w$it") }
        assertTrue("oldest dropped", words.mayCorrect("w0"))
        assertFalse(words.mayCorrect("w${MirzaRestoredWords.MAX + 4}"))
        assertEquals(MirzaRestoredWords.MAX, words.serialize().lines().size)
        assertFalse("bad input is ignored", words.restored("a\tb"))
        val loaded = MirzaRestoredWords().apply { load("ok\t2\nbroken\n\tnull\nneg\t-1") }
        assertEquals("ok\t2", loaded.serialize())
    }

    /** B4: a saved count read after a restore in this run never lowers the count. */
    @Test
    fun `B4 counts only go up when the saved list is read late`() {
        val words = MirzaRestoredWords()
        words.restored("سلم")
        words.load("سلم\t2")
        assertFalse(words.mayCorrect("سلم"))
    }

    /** B4: a full list drops words that are not yet blocked before blocked ones. */
    @Test
    fun `B4 a full list keeps blocked words over words restored once`() {
        val words = MirzaRestoredWords()
        words.restored("بلاک")
        words.restored("بلاک")
        repeat(MirzaRestoredWords.MAX) { words.restored("w$it") }
        assertFalse("a blocked word stays blocked", words.mayCorrect("بلاک"))
        assertEquals(MirzaRestoredWords.MAX, words.serialize().lines().size)
    }

    /** B4: loading and every save run in order on one worker, so a later count is never overwritten by an earlier one. */
    @Test
    fun `B4 one worker writes the counts in order`() {
        val tasks = mutableListOf<Runnable>()
        val writes = mutableListOf<String>()
        val store = MirzaRestoredWordsStore(io = { tasks += it }, read = { "" }, write = { writes += it })
        store.load()
        store.restored("سلم")
        store.restored("سلم")
        tasks.forEach { it.run() }
        assertEquals("سلم\t2", writes.last())
        assertFalse(store.words.mayCorrect("سلم"))
    }

    /** C2 review 1, finding 4: the correction carries where its typed word came from, through binding, to the restore. */
    @Test
    fun `C2r1-4 a correction keeps the provenance of its typed word until it is restored`() {
        word.corrected("میروم", "می‌روم", fromKeys = true)
        word.bindCorrection(7, s1, at("من می‌روم "))
        assertTrue("from the keys, bound", word.typedFromKeys)
        word.clear()
        assertFalse(word.typedFromKeys)
        word.corrected("میروم", "می‌روم")
        word.bindCorrection(7, s1, at("من می‌روم "))
        assertEquals(Origin.CORRECTED, word.origin)
        assertFalse("not from the keys (a paste, a word the cursor took up): the restore may not be reported", word.typedFromKeys)
        word.corrected("میروم", "می‌روم", fromKeys = true)
        word.bindCorrection(7, s1, at("چیز دیگر"))
        assertFalse("dropped with the record", word.typedFromKeys)

        val text = "من می‌روم و تهران"
        val own = MirzaOwnWords()
        own.record("میروم", "می‌روم", text.indexOf("می‌روم"), s1, fromKeys = false)
        own.record("تهارن", "تهران", text.indexOf("تهران"), s1, fromKeys = true)
        own.measured(text)
        fun on(w: String) = own.at(MirzaOwnWords.Field(text, 0, text.indexOf(w) + 2, text.indexOf(w) + 2, true), s1)
        assertEquals(false, on("می‌روم")?.fromKeys)
        assertEquals(true, on("تهران")?.fromKeys)
    }
}
