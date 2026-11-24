package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
