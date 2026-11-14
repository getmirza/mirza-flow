package app.getmirza.keyboard

import app.getmirza.qalam.DictationItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WritingsPagerTest {
    private fun item(n: Int) = DictationItem(uid = "u$n", text = "متن $n", rawText = "", createdAt = "2026-11-14T10:00:00Z")

    /** A server holding [total] dictations, newest first, that answers `limit` like the real one. */
    private fun server(total: Int, asked: MutableList<Pair<String, Int>> = mutableListOf()): (String, Int) -> List<DictationItem> =
        { query, limit -> asked.add(query to limit); (1..minOf(limit, total)).map(::item) }

    @Test
    fun `the first page is one step and says there is more when it came back full`() {
        val pager = WritingsPager(server(total = 100), step = 30)
        pager.first("")
        assertEquals(30, pager.items.size)
        assertTrue(pager.hasMore)
    }

    @Test
    fun `more grows the list until the whole history is shown`() {
        val pager = WritingsPager(server(total = 70), step = 30)
        pager.first("")
        pager.more("")
        assertEquals(60, pager.items.size)
        assertTrue(pager.hasMore)
        pager.more("")
        assertEquals(70, pager.items.size)
        assertFalse(pager.hasMore)
    }

    @Test
    fun `a short history has no more button`() {
        val pager = WritingsPager(server(total = 5), step = 30)
        pager.first("")
        assertEquals(5, pager.items.size)
        assertFalse(pager.hasMore)
    }

    @Test
    fun `a page that adds nothing ends the list even when it came back full`() {
        // 30 asked, 30 back, but blank ones were dropped on the way so asking for 60 gives the same 30.
        val pager = WritingsPager({ _, _ -> (1..30).map(::item) }, step = 30)
        pager.first("")
        assertTrue(pager.hasMore)
        pager.more("")
        assertFalse(pager.hasMore)
        assertEquals(30, pager.items.size)
    }

    @Test
    fun `an item the server sends twice is shown once`() {
        val pager = WritingsPager({ _, _ -> listOf(item(1), item(1), item(2)) }, step = 30)
        pager.first("")
        assertEquals(listOf("u1", "u2"), pager.items.map { it.uid })
    }

    @Test
    fun `a new search starts again from one step`() {
        val asked = mutableListOf<Pair<String, Int>>()
        val pager = WritingsPager(server(total = 100, asked), step = 30)
        pager.first("")
        pager.more("")
        pager.first("سلام")
        assertEquals(listOf("" to 30, "" to 60, "سلام" to 30), asked)
    }
}
