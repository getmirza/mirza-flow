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
    fun `only the session limit is told to the user`() {
        assertNotNull(sessionNotice(ServerMessage.Session("coin", "session_limit", null)))
        assertNull(sessionNotice(ServerMessage.Session("coin", "no_seconds", null)))
        assertNull(sessionNotice(ServerMessage.Session("coin", null, null)))
        assertNull(sessionNotice(ServerMessage.Session("subscription", null, 60)))
    }
}
