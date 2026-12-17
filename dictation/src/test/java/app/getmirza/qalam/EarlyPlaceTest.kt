package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Owner, 17 Dec 2026 (1.2.2-alpha1, a chat app): the tidied text was refused (why=text_changed) though the person had
 * changed nothing. The words written at release are found again in the text before the cursor past a space or
 * half-space the app added, and past another kind of space among them; any other difference is a change.
 */
class EarlyPlaceTest {
    private val old = "سلام می‌خوام برم خونه"
    private val zwnj = '\u200C'

    private fun find(before: String?, old: String = this.old) = EarlyPlace.find(old, before)

    /** The part of [before] the place names. */
    private fun part(before: String, old: String = this.old) = find(before, old).let { before.substring(it.start, it.start + it.length) }

    @Test
    fun `the words as written are found, with nothing let through`() {
        val p = find("قبل $old")
        assertTrue(p.found)
        assertEquals(4, p.start)
        assertEquals(old.length, p.length)
        assertEquals(0, p.trailing)
        assertFalse(p.normalised)
        assertFalse(p.tolerated)
    }

    @Test
    fun `a space or a half-space the app put after the words is not a change`() {
        for (added in listOf(" ", "$zwnj", "\u00A0", " $zwnj", "  ")) {
            val before = "قبل $old$added"
            val p = find(before)
            assertTrue("after «$added»", p.found)
            assertEquals(added.length, p.trailing)
            assertEquals("exactly the words are named", old, part(before))
            assertFalse(p.normalised)
            assertTrue(p.tolerated)
        }
    }

    @Test
    fun `more spaces after the words than an app adds is a change`() {
        assertTrue(find(old + " ".repeat(EarlyPlace.SLACK)).found)
        assertFalse(find(old + " ".repeat(EarlyPlace.SLACK + 1)).found)
    }

    @Test
    fun `another kind or count of space among the words is not a change, and the place is the words as the field has them`() {
        val inField = "سلام\u00A0می خوام  برم\u00A0خونه"
        val before = "قبل $inField "
        val p = find(before)
        assertTrue(p.found)
        assertTrue(p.normalised)
        assertEquals(1, p.trailing)
        assertEquals(inField, part(before))
    }

    @Test
    fun `the spaces before the words are the app's own and are not taken`() {
        val before = "قبل  " + old.replace(' ', '\u00A0')
        assertEquals(old.replace(' ', '\u00A0'), part(before))
    }

    @Test
    fun `a letter typed, deleted or changed is a change`() {
        for (before in listOf("$old و", old.dropLast(1), old.replace('خ', 'ح'), "$old.", old.replace("برم ", ""), "", "چیز دیگر", "$old\n", "$old \n", old.replace(' ', '\n'))) {
            assertFalse("«$before»", find(before).found)
        }
    }

    @Test
    fun `a space taken out of the words or put into a word is a change`() {
        assertFalse("two words joined", find(old.replace("برم خونه", "برمخونه")).found)
        assertFalse("the half-space taken out", find(old.replace("$zwnj", "")).found)
        assertFalse("a word split", find(old.replace("خونه", "خو نه")).found)
        assertFalse("a half-space put into a word", find(old.replace("خونه", "خو${zwnj}نه")).found)
    }

    @Test
    fun `a field that does not say its text, or shows less than the words, is no place`() {
        assertFalse(find(null).found)
        assertFalse(find(old.drop(3)).found)
        assertFalse(find(old.replace(' ', '\u00A0').drop(3)).found)
    }

    @Test
    fun `words that end with a space are matched only as they are`() {
        assertEquals("ab ", part("x ab ", "ab "))
        assertEquals("the app's added space is not taken", "ab ", part("x ab  ", "ab "))
        assertFalse(find("x ab\u00A0", "ab ").found)
    }

    @Test
    fun `the shape of a refusal has lengths and counts only`() {
        val shape = find("$old و ").shape(cursorDelta = 3)
        assertEquals(old.length, shape["old_length"])
        assertEquals(old.length + 3, shape["before_length"])
        assertEquals(1, shape["trailing_added"])
        assertEquals(false, shape["normalised"])
        assertEquals(0, shape["common_suffix"])
        assertEquals(false, shape["loose_match"])
        assertEquals(3, shape["cursor_delta"])
        assertTrue("no text in it: $shape", shape.values.all { it is Number || it is Boolean })

        assertEquals("a letter deleted at the start: the rest is the same", old.length - 1, find(old.drop(1)).shape(null)["common_suffix"])
        assertEquals("only the spaces differ", true, find(old.replace("$zwnj", "")).shape(null)["loose_match"])
        assertEquals("a field that says nothing", -1, find(null).shape(null)["before_length"])
    }
}
