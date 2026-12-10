package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Owner, 2 Dec ("you must measure user behaviour"): one daily event, full_typing_daily, says whether the next-word model
 * made the suggestions better: letters typed, keys saved, picks by source and place, picks undone within 3 keys, and
 * what was shown from each source. Counts only, never any text.
 */
class MirzaTypingDailyTest {
    private val day = 24 * 60 * 60 * 1000L

    @Test
    fun `the counts and the ratio`() {
        val d = MirzaTypingDaily.Counter()
        repeat(80) { d.typedLetter() }
        d.shown(model = 2, tables = 3)
        d.shown(model = 1, tables = 2)
        d.picked(position = 0, fromModel = true, savedKeys = 4)
        d.picked(position = 1, fromModel = false, savedKeys = 6)
        d.picked(position = 2, fromModel = false, savedKeys = 0)
        d.swiped(savedKeys = 10)
        d.lmActive(true)
        val p = d.props()
        assertEquals(80L, p["chars_typed"])
        assertEquals(10L, p["keys_saved_suggestion"])
        assertEquals(10L, p["keys_saved_swipe"])
        assertEquals(3L, p["picks_total"])
        assertEquals(1L, p["picks_from_model"])
        assertEquals(2L, p["picks_from_tables"])
        assertEquals(3L, p["shown_from_model"])
        assertEquals(5L, p["shown_from_tables"])
        assertEquals(1L, p["pick_position_1"])
        assertEquals(1L, p["pick_position_2"])
        assertEquals(1L, p["pick_position_3"])
        assertEquals(true, p["lm_active"])
        // 100 × 20 / (80 + 20)
        assertEquals(20L, p["keys_saved_ratio_x100"])
    }

    @Test
    fun `next-word picks are counted by source - the person's learned pairs, the general table, the model`() {
        val d = MirzaTypingDaily.Counter()
        d.picked(0, fromModel = false, savedKeys = 4, pairs = MirzaTypingDaily.Pairs.LEARNED)
        d.picked(1, fromModel = false, savedKeys = 4, pairs = MirzaTypingDaily.Pairs.TABLE)
        d.picked(1, fromModel = false, savedKeys = 4, pairs = MirzaTypingDaily.Pairs.TABLE)
        d.picked(0, fromModel = true, savedKeys = 4)
        d.picked(2, fromModel = false, savedKeys = 2) // a completion of a typed word: the word tables
        val p = d.props()
        assertEquals(1L, p["picks_from_learned_pairs"])
        assertEquals(2L, p["picks_from_pairs_table"])
        assertEquals(1L, p["picks_from_model"])
        assertEquals("every pick not from the model is from the tables, as before", 4L, p["picks_from_tables"])
        assertEquals(5L, p["picks_total"])
    }

    @Test
    fun `a model pick that the personal layer brought in is also counted as a pick from the personal layer`() {
        val d = MirzaTypingDaily.Counter()
        d.picked(0, fromModel = true, savedKeys = 4, personal = true)
        d.picked(1, fromModel = true, savedKeys = 4)
        val p = d.props()
        assertEquals(1L, p["picks_from_personal"])
        assertEquals(2L, p["picks_from_model"])
        assertEquals(MirzaTypingDaily.Counter.decode(d.encode()).props(), p)
    }

    @Test
    fun `the share of swipe and completion questions the model answered too late`() {
        val d = MirzaTypingDaily.Counter()
        repeat(3) { d.lmAsked(swipe = true, late = false) }
        d.lmAsked(swipe = true, late = true)
        repeat(9) { d.lmAsked(swipe = false, late = false) }
        d.lmAsked(swipe = false, late = true)
        val p = d.props()
        assertEquals(4L, p["swipe_lm_asked"])
        assertEquals(1L, p["swipe_lm_late"])
        assertEquals(25L, p["swipe_lm_late_x100"])
        assertEquals(10L, p["completion_lm_asked"])
        assertEquals(1L, p["completion_lm_late"])
        assertEquals(10L, p["completion_lm_late_x100"])
        // Nothing asked: a share of 0, not a division by zero.
        assertEquals(0L, MirzaTypingDaily.Counter().props()["swipe_lm_late_x100"])
    }

    @Test
    fun `counts saved by the version before the new fields are read, not dropped`() {
        // 12 counts, the model flag and the day: what 1.0.41 wrote.
        val old = (1L..12L).joinToString(",") + ",1,20000"
        val d = MirzaTypingDaily.Counter.decode(old)
        assertEquals(1L, d.props()["chars_typed"])
        assertEquals(12L, d.props()["pick_position_3"])
        assertEquals(0L, d.props()["swipe_lm_asked"])
        assertEquals(true, d.props()["lm_active"])
        // And the new format is read back as written.
        d.lmAsked(swipe = true, late = true)
        assertEquals(1L, MirzaTypingDaily.Counter.decode(d.encode()).props()["swipe_lm_late"])
    }

    @Test
    fun `counts saved with 18 fields, before the personal layer's count, are read`() {
        val line = (1L..18L).joinToString(",") + ",0,20000"
        val d = MirzaTypingDaily.Counter.decode(line)
        assertEquals(1L, d.props()["chars_typed"])
        assertEquals(18L, d.props()["completion_lm_late"])
        assertEquals(0L, d.props()["picks_from_personal"])
    }

    @Test
    fun `a pick deleted or changed within the next 3 keys counts once, a later delete does not`() {
        val d = MirzaTypingDaily.Counter()
        d.picked(0, fromModel = true, savedKeys = 3)
        d.keyAfterPick(delete = false)
        d.keyAfterPick(delete = true)
        d.keyAfterPick(delete = true)
        assertEquals(1L, d.props()["picks_then_deleted"])
        d.picked(0, fromModel = true, savedKeys = 3)
        repeat(3) { d.keyAfterPick(delete = false) }
        d.keyAfterPick(delete = true)
        assertEquals(1L, d.props()["picks_then_deleted"])
    }

    @Test
    fun `sent at most once a day, then counting starts again`() {
        val d = MirzaTypingDaily.Counter()
        val sent = ArrayList<Map<String, Any?>>()
        d.typedLetter()
        d.sendIfDue(now = 10 * day + 1_000) { sent += it }
        assertEquals("the first day is not over", 0, sent.size)
        d.typedLetter()
        d.sendIfDue(now = 11 * day + 5) { sent += it }
        assertEquals(1, sent.size)
        assertEquals(2L, sent.single()["chars_typed"])
        d.sendIfDue(now = 11 * day + 60_000) { sent += it }
        assertEquals("once a day", 1, sent.size)
        assertEquals(0L, d.props()["chars_typed"])
    }

    @Test
    fun `a day with nothing typed sends nothing`() {
        val d = MirzaTypingDaily.Counter()
        val sent = ArrayList<Map<String, Any?>>()
        d.sendIfDue(now = 1_000) { sent += it }
        d.sendIfDue(now = 3 * day) { sent += it }
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `saved and read back keeps the counts`() {
        val d = MirzaTypingDaily.Counter()
        repeat(5) { d.typedLetter() }
        d.picked(1, fromModel = true, savedKeys = 2)
        val back = MirzaTypingDaily.Counter.decode(d.encode())
        assertEquals(d.props(), back.props())
    }

    // alpha74 (owner: "these events must work"; no full_typing_daily ever reached analytics): the day's counts were
    // reset when the event was handed over, even when it was dropped (usage gate, private field at close, no network,
    // the update installing as the keyboard closed). A finished day now waits in the outbox until the server took it.
    @Test
    fun `a finished day that did not reach the server waits and is sent at the next close`() {
        val d = MirzaTypingDaily.Counter()
        repeat(7) { d.typedLetter() }
        d.closeDayIfDue(now = 10 * day + 1)
        d.closeDayIfDue(now = 11 * day + 1)
        assertEquals(0L, d.props()["chars_typed"])
        assertEquals(1, d.outbox.size)
        val tries = ArrayList<Map<String, Any?>>()
        d.drain { props, done -> tries += props; done(false) }
        assertEquals("kept after a failed send", 1, d.outbox.size)
        d.drain { props, done -> tries += props; done(true) }
        assertEquals(0, d.outbox.size)
        assertEquals(2, tries.size)
        assertEquals(7L, tries.last()["chars_typed"])
    }

    @Test
    fun `a day on its way is not sent twice, and the outbox survives a restart`() {
        val d = MirzaTypingDaily.Counter()
        d.typedLetter()
        d.closeDayIfDue(now = 1)
        d.closeDayIfDue(now = day + 1)
        val back = MirzaTypingDaily.Counter.decode(d.encode(), d.encodeOutbox())
        assertEquals(1, back.outbox.size)
        val pending = ArrayList<(Boolean) -> Unit>()
        back.drain { _, done -> pending += done }
        back.drain { _, done -> pending += done }
        assertEquals(1, pending.size)
        pending.single()(true)
        assertEquals(0, back.outbox.size)
    }

    @Test
    fun `the outbox keeps at most a week of days`() {
        val d = MirzaTypingDaily.Counter()
        for (k in 0..10) { d.typedLetter(); d.closeDayIfDue(now = k * day + 1) }
        d.typedLetter(); d.closeDayIfDue(now = 12 * day)
        assertTrue(d.outbox.size <= 7)
    }

    // Review of alpha74, finding 3: a send that throws before it answers must not leave the day stuck for good.
    @Test
    fun `a send that throws leaves the day waiting, and the next close sends it`() {
        val d = MirzaTypingDaily.Counter()
        d.typedLetter(); d.closeDayIfDue(now = 1); d.closeDayIfDue(now = day + 1)
        d.drain { _, _ -> throw IllegalStateException("no sender") }
        assertEquals(1, d.outbox.size)
        var sent = 0
        d.drain { _, done -> sent++; done(true) }
        assertEquals(1, sent)
        assertEquals(0, d.outbox.size)
    }
}
