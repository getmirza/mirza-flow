package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationSubscriptionTest {
    @Test fun `the free week is read from the shop's trial flag`() {
        val sub = DictationSubscription.parse("""{"active":true,"seconds_left":2829,"expires_at":null,"active_sessions":0,"max_sessions":2,"trial":true}""")
        assertTrue(sub.trial)
        assertEquals(2829L, sub.secondsLeft)
    }

    @Test fun `without the flag it is not a trial`() {
        val sub = DictationSubscription.parse("""{"active":true,"seconds_left":60,"expires_at":null,"active_sessions":0,"max_sessions":null}""")
        assertFalse(sub.trial)
    }

    // Owner, 16 Dec 2026: the card is worded by the server, so it changes without an app update.
    @Test fun `the package size, the period end and the server's card are read and kept`() {
        val raw = """{"active":false,"seconds_left":0,"expires_at":null,"active_sessions":0,"max_sessions":2,"trial":false,
            "total_seconds":3600,"period_ends_at":"2027-01-03T11:19:56",
            "card":{"kind":"ended","warn":true,"title":{"fa":"بسته تمام شد","en":"Your package is used up"},
            "body":{"fa":"بسته بخرید.","en":"Buy one."},"action":"buy","button":{"fa":"خرید بسته","en":"Buy a package"}}}"""
        val sub = DictationSubscription.parse(raw)
        assertEquals(3600L, sub.totalSeconds)
        assertEquals("2027-01-03T11:19:56", sub.periodEndsAt)
        val card = sub.card!!
        assertEquals("ended", card.kind)
        assertEquals("buy", card.action)
        assertTrue(card.warn)
        val again = DictationSubscription.parse(sub.toJson())
        assertEquals("kept in the cache", card.title, again.card!!.title)
        assertEquals(3600L, again.totalSeconds)
    }

    @Test fun `an older server's answer has none of them`() {
        val sub = DictationSubscription.parse("""{"active":true,"seconds_left":60,"expires_at":null,"active_sessions":0,"max_sessions":2}""")
        assertNull(sub.totalSeconds)
        assertNull(sub.periodEndsAt)
        assertNull(sub.card)
        assertNull("a card without a title is not shown", DictationSubscription.parse("""{"card":{"kind":"ended"}}""").card)
    }
}
