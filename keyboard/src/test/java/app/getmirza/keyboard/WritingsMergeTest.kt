package app.getmirza.keyboard

import app.getmirza.qalam.DictationItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner, 4 Dec: the phone's own (offline) dictations show in «سابقه‌ی دیکته» among the server's, by time. */
class WritingsMergeTest {
    /** A dictation at minute [minute] of 4 Dec; the server's start with «s», the phone's with «offline:». */
    private fun at(minute: Int) = "2026-12-04T10:%02d:00Z".format(minute)
    private fun server(minute: Int) = DictationItem(uid = "s$minute", text = "سرور $minute", rawText = "", createdAt = at(minute))
    private fun local(minute: Int, text: String = "آفلاین $minute") =
        DictationItem(uid = "offline:$minute", text = text, rawText = "", createdAt = at(minute), type = "offline")

    /** The server holds minutes 58, 56, … 2 (newest first) and answers `limit` like the real one. */
    private val serverAll = (58 downTo 2 step 2).map(::server)
    private val fetch: (String, Int) -> List<DictationItem> = { _, limit -> serverAll.take(limit) }

    @Test
    fun `local items interleave with the server's by time, and an older one waits for its page`() {
        val phone = listOf(local(59), local(51), local(31), local(1))
        val pager = WritingsPager(fetch, local = { phone }, step = 10)
        pager.first("")
        // Page one: server 58..40. The phone's 59 and 51 belong here; 31 and 1 are older than this page.
        assertEquals(listOf("offline:59", "s58", "s56", "s54", "s52", "offline:51", "s50", "s48", "s46", "s44", "s42", "s40"), pager.items.map { it.uid })
        assertTrue(pager.hasMore)
        pager.more("")
        assertEquals("offline:31 comes after s32 and before s30", listOf("s32", "offline:31", "s30"), pager.items.map { it.uid }.let { it.subList(it.indexOf("s32"), it.indexOf("s32") + 3) })
        assertFalse("1 is older than every loaded server item", pager.items.any { it.uid == "offline:1" })
        pager.more("")
        assertFalse(pager.hasMore)
        assertEquals("the end shows the oldest local one last", "offline:1", pager.items.last().uid)
        assertEquals(serverAll.size + phone.size, pager.items.size)
        val times = pager.items.map { it.createdAt }
        assertEquals(times.sortedDescending(), times)
    }

    @Test
    fun `search filters the local items too`() {
        val phone = listOf(local(59, "قرار فردا"), local(57, "خرید نان"))
        val pager = WritingsPager({ _, _ -> emptyList() }, local = { q -> phone.filter { q.isBlank() || q in it.text } }, step = 10)
        pager.first("فردا")
        assertEquals(listOf("قرار فردا"), pager.items.map { it.text })
    }

    @Test
    fun `server times with fractions or an offset sort with the phone's`() {
        val s = listOf(
            DictationItem("a", "a", "", "2026-12-04T10:20:00.500Z"),
            DictationItem("b", "b", "", "2026-12-04T13:40:00+03:30"), // 10:10 UTC
        )
        val pager = WritingsPager({ _, _ -> s }, local = { listOf(local(15)) }, step = 10)
        pager.first("")
        assertEquals(listOf("a", "offline:15", "b"), pager.items.map { it.uid })
    }

    @Test
    fun `signed out, the phone's items show alone and nothing is asked of the server`() {
        var asked = 0
        val pager = WritingsPager({ _, _ -> asked++; emptyList() }, local = { listOf(local(3), local(5)) }, step = 10)
        pager.first("", signedIn = false)
        assertEquals(0, asked)
        assertEquals(listOf("offline:5", "offline:3"), pager.items.map { it.uid })
        assertFalse(pager.hasMore)
    }
}
