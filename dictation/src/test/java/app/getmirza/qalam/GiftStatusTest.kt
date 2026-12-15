package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.OffsetDateTime

/** The card at the top of the keyboard app's settings (owner, 1 Dec): how much of the online time is left. */
class GiftStatusTest {
    private val now = OffsetDateTime.parse("2026-12-01T10:00:00Z").toInstant().toEpochMilli()

    private fun sub(seconds: Long, expires: String? = "2026-12-08T10:00:00Z", active: Boolean = true) =
        DictationSubscription(active = active, secondsLeft = seconds, expiresAt = expires, activeSessions = 0, maxSessions = 2, trial = true)

    @Test fun `nothing to show without a subscription`() {
        assertEquals(GiftLevel.NONE, GiftStatus.level(null, now))
        assertEquals(GiftLevel.NONE, GiftStatus.level(sub(3000, active = false), now))
        assertEquals(GiftLevel.NONE, GiftStatus.level(sub(0), now))
    }

    @Test fun `plenty left is a calm card`() {
        assertEquals(GiftLevel.OK, GiftStatus.level(sub(3480), now))
    }

    @Test fun `ten minutes or less is low`() {
        assertEquals(GiftLevel.LOW, GiftStatus.level(sub(600), now))
        assertEquals(GiftLevel.OK, GiftStatus.level(sub(601), now))
    }

    @Test fun `a day or less before the end is low`() {
        assertEquals(GiftLevel.LOW, GiftStatus.level(sub(3000, expires = "2026-12-02T10:00:00Z"), now))
        assertEquals(GiftLevel.OK, GiftStatus.level(sub(3000, expires = "2026-12-02T10:01:00Z"), now))
    }

    @Test fun `an end date without a zone still counts`() {
        assertEquals(GiftLevel.LOW, GiftStatus.level(sub(3000, expires = "2026-12-01T20:00:00"), now))
    }

    private fun plan(seconds: Long, expires: String?) =
        DictationSubscription(active = true, secondsLeft = seconds, expiresAt = expires, activeSessions = 0, maxSessions = 2, trial = false)

    @Test fun `a plan warns in its last three days and in its last ten minutes`() {
        // Owner, 15 Dec 2026: «این لوگوی هشدار را فقط ۳ روز آخر بسته نشان بده», then «چرا بهم هشدار نداد؟».
        assertEquals(GiftLevel.LOW, GiftStatus.level(plan(300, "2026-12-08T10:00:00Z"), now))
        assertEquals(GiftLevel.OK, GiftStatus.level(plan(601, "2026-12-08T10:00:00Z"), now))
        assertEquals(GiftLevel.OK, GiftStatus.level(plan(30_000, "2026-12-04T10:01:00Z"), now))
        assertEquals(GiftLevel.LOW, GiftStatus.level(plan(30_000, "2026-12-04T10:00:00Z"), now))
        assertEquals(GiftLevel.LOW, GiftStatus.level(plan(300, null), now))
    }
}
