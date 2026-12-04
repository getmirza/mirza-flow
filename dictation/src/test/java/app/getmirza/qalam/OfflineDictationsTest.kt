package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner, 4 Dec: «سابقه‌ی دیکته» lists the dictations made on the phone too; they are kept here, on the phone only. */
class OfflineDictationsTest {
    private val at = 1_764_844_200_000L // 2025-12-04T10:30:00Z

    @Test fun `newest first, blank ignored, at most MAX, the newest kept`() {
        var list = emptyList<OfflineDictations.Item>()
        list = OfflineDictations.push(list, OfflineDictations.Item(" اول ", null, at))
        list = OfflineDictations.push(list, OfflineDictations.Item("  ", null, at + 1))
        list = OfflineDictations.push(list, OfflineDictations.Item("دوم", "دوم خام", at + 2))
        assertEquals(listOf("دوم", "اول"), list.map { it.text })
        assertEquals("دوم خام", list.first().raw)
        repeat(OfflineDictations.MAX + 20) { list = OfflineDictations.push(list, OfflineDictations.Item("متن $it", null, at + 10 + it)) }
        assertEquals(OfflineDictations.MAX, list.size)
        assertEquals("متن ${OfflineDictations.MAX + 19}", list.first().text)
    }

    @Test fun `a raw text equal to the written text is not kept twice`() {
        val list = OfflineDictations.push(emptyList(), OfflineDictations.Item("سلام", "سلام", at))
        assertEquals(null, list.single().raw)
    }

    @Test fun `saved and read back keeps text, raw text and time`() {
        val list = listOf(OfflineDictations.Item("دوم", "دوم خام", at + 1), OfflineDictations.Item("اول", null, at))
        assertEquals(list, OfflineDictations.decode(OfflineDictations.encode(list)))
        assertEquals(emptyList<OfflineDictations.Item>(), OfflineDictations.decode("not json"))
    }

    @Test fun `as a history row it has its time, an offline mark, and the raw text`() {
        val row = OfflineDictations.asHistory(OfflineDictations.Item("سلام", "سلام خام", at))
        assertEquals("2025-12-04T10:30:00Z", row.createdAt)
        assertEquals("2025-12-04 10:30", formatTimestamp(row.createdAt))
        assertEquals("سلام خام", row.rawText)
        assertTrue(OfflineDictations.isOffline(row))
        assertFalse(OfflineDictations.isOffline(DictationItem("u1", "x", "", "2025-12-04T10:30:00Z")))
    }

    @Test fun `search finds the written text and the raw words, blank finds all`() {
        val item = OfflineDictations.Item("فردا جلسه داریم", "فردا جلسه داریم خام", at)
        assertTrue(OfflineDictations.matches(item, ""))
        assertTrue(OfflineDictations.matches(item, "جلسه"))
        assertTrue(OfflineDictations.matches(item, "خام"))
        assertFalse(OfflineDictations.matches(item, "سفر"))
    }
}
