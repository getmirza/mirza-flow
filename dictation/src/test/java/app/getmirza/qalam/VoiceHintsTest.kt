package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.json.JSONObject
import org.junit.Test

/** Spec ص۸: typed words go to the recogniser as hints, never so many that the server refuses the dictation. */
class VoiceHintsTest {
    @Test
    fun `hints are cleaned, without repeats, most useful first`() {
        assertEquals(listOf("سارا", "Mirza", "نیم‌فاصله"), VoiceHints.pick(listOf(" سارا ", "سارا", "Mirza", "a", "۱۲۳", "نیم‌فاصله"), 0))
        assertTrue(VoiceHints.pick(listOf("x".repeat(33)), 0).isEmpty())
    }

    @Test
    fun `never more than the room the saved vocabulary leaves, and none when its size is unknown`() {
        val words = (1..100).map { "واژه$it" }
        assertEquals(VoiceHints.MAX_HINTS, VoiceHints.pick(words, 0).size)
        assertEquals(5, VoiceHints.pick(words, 195).size)
        assertTrue(VoiceHints.pick(words, 200).isEmpty())
        assertTrue(VoiceHints.pick(words, null).isEmpty())
    }

    @Test
    fun `the realtime config carries the hints as context terms, and nothing when there are none`() {
        val json = JSONObject(realtimeConfigJson(16_000, terms = listOf("سارا", "Mirza")))
        assertEquals(listOf("سارا", "Mirza"), json.getJSONObject("context").getJSONArray("terms").let { a -> (0 until a.length()).map(a::getString) })
        assertTrue(!JSONObject(realtimeConfigJson(16_000)).has("context"))
    }
}
