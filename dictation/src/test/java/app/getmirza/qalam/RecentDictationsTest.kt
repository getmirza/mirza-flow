package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Test

class RecentDictationsTest {
    @Test fun `newest first, no blanks, a repeat moves to the top, at most ten`() {
        var list = emptyList<String>()
        list = RecentDictations.push(list, " سلام ")
        list = RecentDictations.push(list, "   ")
        list = RecentDictations.push(list, "دوم")
        list = RecentDictations.push(list, "سلام")
        assertEquals(listOf("سلام", "دوم"), list)
        repeat(15) { list = RecentDictations.push(list, "متن $it") }
        assertEquals(RecentDictations.MAX, list.size)
        assertEquals("متن 14", list.first())
    }
}
