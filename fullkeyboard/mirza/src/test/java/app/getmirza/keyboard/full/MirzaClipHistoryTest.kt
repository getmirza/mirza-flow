package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec ک۱: the clipboard history's rules: newest first, no duplicates, pin, delete, expiry, caps. */
class MirzaClipHistoryTest {
    private val h = MirzaClipHistory
    private val minute = 60_000L

    private fun texts(items: List<ClipItem>) = items.map { it.text }

    @Test
    fun `newest first and no duplicates`() {
        var items = emptyList<ClipItem>()
        items = h.add(items, "الف", now = 1_000)
        items = h.add(items, "ب", now = 2_000)
        items = h.add(items, "الف", now = 3_000)
        assertEquals(listOf("الف", "ب"), texts(items))
        assertEquals(3_000, items[0].copiedAt)
        // The same text with other spaces around it is the same item; the newest copy is kept exactly (C5).
        items = h.add(items, "  ب \n", now = 4_000)
        assertEquals(listOf("  ب \n", "الف"), texts(items))
        // Empty text is not kept.
        assertEquals(items, h.add(items, "  ", now = 5_000))
    }

    @Test
    fun `items get their kind and a new id`() {
        val items = h.add(h.add(emptyList(), "09121234567", now = 1), "سلام", now = 2)
        assertEquals(listOf(ClipKind.TEXT, ClipKind.PHONE), items.map { it.kind })
        assertTrue(items[0].id != items[1].id)
    }

    @Test
    fun `pin keeps an item past the expiry and a re-copy keeps the pin`() {
        var items = h.add(emptyList(), "سنجاق", now = 0)
        items = h.add(items, "گذرا", now = 0)
        items = h.pin(items, items.first { it.text == "سنجاق" }.id, true)
        val later = h.prune(items, now = MirzaClipHistory.EXPIRY_MS + 1)
        assertEquals(listOf("سنجاق"), texts(later))
        val again = h.add(later, "سنجاق", now = MirzaClipHistory.EXPIRY_MS + 2)
        assertTrue(again.single().pinned)
        assertFalse(h.pin(again, again[0].id, false)[0].pinned)
    }

    // Owner's phone, 1 Dec (alpha52 events): open with 1 item, pin, unpin, and 2 minutes later 0 items. An item older
    // than the expiry, kept only by its pin, went at once after the unpin. An unpin starts its life again from now.
    @Test
    fun `an unpinned item starts its life again at the unpin, it does not vanish at once`() {
        var items = h.add(emptyList(), "قدیمی", now = 0)
        items = h.pin(items, items.single().id, true)
        val unpinAt = MirzaClipHistory.EXPIRY_MS + 10 * minute
        items = h.pin(items, items.single().id, false, now = unpinAt)
        assertFalse(items.single().pinned)
        assertEquals(unpinAt, items.single().copiedAt)
        assertEquals("two minutes after the unpin", listOf("قدیمی"), texts(h.prune(items, now = unpinAt + 2 * minute)))
        assertEquals(0, h.prune(items, now = unpinAt + MirzaClipHistory.EXPIRY_MS).size)
    }

    // Owner, 1 Dec: after each new install the history looked empty, and an hour was too short a life. A day now.
    @Test
    fun `unpinned items expire after a day`() {
        val hour = 60 * minute
        assertEquals(24 * hour, MirzaClipHistory.EXPIRY_MS)
        val items = h.add(emptyList(), "x", now = 0)
        assertEquals(1, h.prune(items, now = 2 * hour).size)
        assertEquals(1, h.prune(items, now = 24 * hour - minute).size)
        assertEquals(0, h.prune(items, now = 24 * hour).size)
        // A clock set back does not keep an item forever, and does not drop it at once either.
        assertEquals(1, h.prune(items, now = -5 * minute).size)
    }

    @Test
    fun `delete one, delete all but pinned, clear everything`() {
        var items = emptyList<ClipItem>()
        for (t in listOf("a", "b", "c")) items = h.add(items, t, now = 0)
        items = h.pin(items, items.first { it.text == "a" }.id, true)
        assertEquals(listOf("c", "a"), texts(h.delete(items, items.first { it.text == "b" }.id)))
        assertEquals(listOf("a"), texts(h.deleteUnpinned(items)))
    }

    @Test
    fun `caps on count, pinned count, item size and total size`() {
        var items = emptyList<ClipItem>()
        for (i in 1..MirzaClipHistory.MAX_ITEMS + 5) items = h.add(items, "t$i", now = i.toLong())
        assertEquals(MirzaClipHistory.MAX_ITEMS, items.size)
        assertEquals("t${MirzaClipHistory.MAX_ITEMS + 5}", items[0].text)

        // A pin past the pinned cap is refused (the list stays as it was).
        var pinned = emptyList<ClipItem>()
        for (i in 1..MirzaClipHistory.MAX_PINNED + 1) pinned = h.add(pinned, "p$i", now = i.toLong())
        for (item in pinned.take(MirzaClipHistory.MAX_PINNED)) pinned = h.pin(pinned, item.id, true)
        val last = pinned.last()
        assertEquals(pinned, h.pin(pinned, last.id, true))
        assertFalse(h.canPin(pinned))

        // One very long text is not kept.
        val long = "x".repeat(MirzaClipHistory.MAX_ITEM_CHARS + 1)
        assertTrue(h.add(emptyList(), long, now = 0).isEmpty())

        // The total size is capped: the oldest unpinned items go first.
        var big = emptyList<ClipItem>()
        val chunk = MirzaClipHistory.MAX_ITEM_CHARS
        for (i in 1..(MirzaClipHistory.MAX_TOTAL_CHARS / chunk) + 2) big = h.add(big, "$i".padEnd(chunk, 'y'), now = i.toLong())
        assertTrue(big.sumOf { it.text.length } <= MirzaClipHistory.MAX_TOTAL_CHARS)
        assertTrue(big[0].text.startsWith("${(MirzaClipHistory.MAX_TOTAL_CHARS / chunk) + 2}"))
    }

    @Test
    fun `saved file reads back the same, and a broken file reads as empty`() {
        var items = h.add(emptyList(), "خط اول\nخط دوم\tبا تب", now = 10, formatted = true)
        items = h.add(items, "6037991123456786", now = 20)
        items = h.pin(items, items[1].id, true)
        val read = MirzaClipCodec.decode(MirzaClipCodec.encode(items))
        assertEquals(items, read)
        assertEquals(emptyList<ClipItem>(), MirzaClipCodec.decode("garbage\nmore"))
        assertEquals(emptyList<ClipItem>(), MirzaClipCodec.decode(""))
        // An unknown kind from a newer version (e.g. an image) is skipped, not a crash.
        assertEquals(items.size, MirzaClipCodec.decode(MirzaClipCodec.encode(items) + "\n9\t1\t0\tFUTURE\t0\t\t").size)
    }

    @Test
    fun `filter by kind`() {
        var items = emptyList<ClipItem>()
        for (t in listOf("12345", "سلام", "09121234567")) items = h.add(items, t, now = 0)
        assertEquals(listOf("09121234567"), texts(h.filter(items, ClipKind.PHONE)))
        assertEquals(3, h.filter(items, null).size)
        assertEquals(listOf(ClipKind.CODE, ClipKind.PHONE), h.kindsPresent(items).filter { it != ClipKind.TEXT })
    }

    /** Owner, 26 Nov: pinned clips come first; the rest keep their newest-first order. */
    @Test
    fun `pinned items come first, the rest keep their order`() {
        val items = listOf(
            ClipItem(3, "newest", ClipKind.TEXT, 30),
            ClipItem(2, "pinned old", ClipKind.TEXT, 20, pinned = true),
            ClipItem(1, "oldest", ClipKind.TEXT, 10),
        )
        assertEquals(listOf("pinned old", "newest", "oldest"), MirzaClipHistory.pinnedFirst(items).map { it.text })
        assertEquals(listOf("newest", "oldest", "pinned old"), MirzaClipHistory.pinnedLast(items).map { it.text })
    }
}
