package app.getmirza.keyboard

import app.getmirza.qalam.DictationSubscription
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner, 22 Nov: "I don't understand how I'm being charged right now." The card says what pays a dictation now. */
class SubscriptionCardTextTest {
    private fun sub(active: Boolean, running: Int = 0) =
        DictationSubscription(active, secondsLeft = 2829, expiresAt = "2026-11-25T10:09:33", activeSessions = running, maxSessions = 2)

    @Test fun `with an active subscription a dictation now comes out of it`() {
        val now = nowLine(sub(active = true))
        assertTrue(now, now.contains("اشتراک") || now.contains("subscription"))
        assertTrue(leftLine(sub(active = true))!!.isNotBlank())
    }

    @Test fun `with both slots taken a new dictation is paid with coins`() {
        val now = nowLine(sub(active = true, running = 2))
        assertTrue(now, now.contains("سکه") || now.contains("coins"))
    }

    @Test fun `the free week is named only while it runs`() {
        assertTrue(trialLine(sub(active = true).copy(trial = true))!!.contains("آزمایشی"))
        assertNull(trialLine(sub(active = true)))
        assertNull(trialLine(sub(active = false).copy(trial = true)))
    }

    @Test fun `without a subscription it says coins and shows no time left`() {
        val now = nowLine(sub(active = false))
        assertTrue(now, now.contains("سکه") || now.contains("coins"))
        assertNull(leftLine(sub(active = false)))
    }
}
