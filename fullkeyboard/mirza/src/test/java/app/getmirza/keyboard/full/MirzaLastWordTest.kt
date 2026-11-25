package app.getmirza.keyboard.full

import app.getmirza.keyboard.full.MirzaLastWord.Origin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure logic of the first backspace after a word the keyboard wrote (spec پ۴, پ۴ب); the service test drives it for real. */
class MirzaLastWordTest {
    private val word = MirzaLastWord()

    @Test
    fun `a swipe at the field start deletes just the word`() {
        word.swiped("سلام", null, "سلام")
        assertEquals(4, word.backspace("سلام", false))
        assertEquals("one whole-word delete only", 0, word.backspace("سلام", false))
    }

    @Test
    fun `a swipe after a letter takes the space it added`() {
        word.swiped("سلام", 'ن', "من سلام")
        assertEquals(5, word.backspace("من سلام", false))
    }

    @Test
    fun `a swipe after a space the person typed leaves that space`() {
        word.swiped("سلام", ' ', "من سلام")
        assertEquals(4, word.backspace("من سلام", false))
    }

    @Test
    fun `a pick takes its automatic space, and a pick over a swipe also the swipe's space`() {
        word.picked("سلام", "من سلام ")
        assertEquals("سلام ", word.written)
        word.swiped("سلم", 'ن', "من سلم")
        word.picked("سلام", "من سلام ")
        assertEquals(" سلام ", word.written)
        assertEquals(6, word.backspace("من سلام ", false))
    }

    @Test
    fun `a pick without a space takes just the word`() {
        word.picked("hello", "say hello")
        assertEquals(5, word.backspace("say hello", false))
    }

    @Test
    fun `text that no longer ends with the word, or a selection, falls back to the normal backspace`() {
        word.picked("سلام", "سلام ")
        assertEquals(0, word.backspace("سلام ب", false))
        word.picked("سلام", "سلام ")
        assertEquals(0, word.backspace("سلام ", true))
        word.picked("سلام", "something else")
        assertEquals(Origin.NONE, word.origin)
    }

    @Test
    fun `moving the cursor away ends it, an expected report at the word keeps it`() {
        word.picked("سلام", "سلام ")
        word.onSelection(false) { "سلام " }
        assertEquals(Origin.PICKED, word.origin)
        word.onSelection(false) { "سل" }
        assertEquals(Origin.NONE, word.origin)
        word.picked("سلام", "سلام ")
        word.onSelection(true) { "سلام " }
        assertEquals(Origin.NONE, word.origin)
    }

    @Test
    fun `a correction keeps the typed word and is left to the engine's revert`() {
        word.corrected("میروم", "می‌روم")
        assertEquals(Origin.CORRECTED, word.origin)
        assertEquals("میروم", word.typed)
        assertEquals(0, word.backspace("می‌روم ", false))
        word.corrected("سلام", "سلام")
        assertEquals("a word space did not change is not a correction", Origin.NONE, word.origin)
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
}
