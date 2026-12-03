package app.getmirza.qalam

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The keyboard subscription on the wire: `purpose` out, the `session` message in (ai-toolkit dictation_sub). */
class SubscriptionSessionTest {
    @Test
    fun `a dictation says its purpose, other live text does not`() {
        val dictation = JSONObject(realtimeConfigJson(16_000, attemptId = "op-1", purpose = PURPOSE_DICTATION))
        assertEquals("dictation", dictation.getString("purpose"))
        val meeting = JSONObject(realtimeConfigJson(16_000, attemptId = "op-2", attemptMode = ATTEMPT_SEGMENTS))
        assertFalse(meeting.has("purpose"))
    }

    @Test
    fun `parses the session message`() {
        assertEquals(
            ServerMessage.Session("subscription", null, 3599),
            parseServerMessage("""{"type":"session","billing":"subscription","seconds_left":3599}"""),
        )
        assertEquals(
            ServerMessage.Session("coin", "session_limit", null),
            parseServerMessage("""{"type":"session","billing":"coin","reason":"session_limit"}"""),
        )
        assertEquals(
            ServerMessage.Session("coin", null, null),
            parseServerMessage("""{"type":"session","billing":"coin","reason":null}"""),
        )
    }

    @Test
    fun `the session limit is always told`() {
        val limit = ServerMessage.Session("coin", "session_limit", null)
        assertNotNull(sessionNotice(limit, lastPaidFrom = null))
        assertNotNull(sessionNotice(limit, lastPaidFrom = "coin"))
    }

    @Test
    fun `where a dictation is paid from is told on the first one and when it changes`() {
        val coins = ServerMessage.Session("coin", "no_seconds", null)
        val hours = ServerMessage.Session("subscription", null, 3540)
        assertEquals(
            "بسته‌ی دیکته‌ی فعالی ندارید؛ دیکته‌ی آنلاین از سکه‌های شما کم می‌شود.",
            sessionNotice(coins, lastPaidFrom = null),
        )
        assertNull(sessionNotice(coins, lastPaidFrom = "coin"))
        assertEquals("این دیکته از بسته‌ی دیکته‌ی شما کم می‌شود؛ ۵۹ دقیقه مانده.", sessionNotice(hours, lastPaidFrom = "coin"))
        assertNull(sessionNotice(hours, lastPaidFrom = "subscription"))
        assertNotNull(sessionNotice(coins, lastPaidFrom = "subscription"))
        // Under a minute left: no «۰ دقیقه».
        assertEquals("این دیکته از بسته‌ی دیکته‌ی شما کم می‌شود.", sessionNotice(ServerMessage.Session("subscription", null, 30), null))
    }

    @Test
    fun `a coin session for another reason says nothing`() {
        // The server could not ask the finance service, or an earlier link of the same dictation was on coins.
        assertNull(sessionNotice(ServerMessage.Session("coin", "unavailable", null), lastPaidFrom = null))
        assertNull(sessionNotice(ServerMessage.Session("coin", null, null), lastPaidFrom = null))
    }
}
