package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.json.JSONObject
import org.junit.Test

/** Spec ص۸: typed words go to the recogniser as hints, never so many that the server refuses the dictation. */
class VoiceHintsTest {
    @Test
    fun `hints are cleaned, without repeats, most useful first`() {
        assertEquals(listOf("سارا", "Mirza", "نیم‌فاصله"), VoiceHints.pick(listOf(" سارا ", "سارا", "Mirza", "a", "۱۲۳", "نیم‌فاصله"), emptyList()))
        assertTrue(VoiceHints.pick(listOf("x".repeat(33)), emptyList()).isEmpty())
    }

    @Test
    fun `never more than the room the saved vocabulary leaves, and none when its size is unknown`() {
        val words = (1..100).map { "واژه$it" }
        fun saved(n: Int) = (1..n).map { "ذخیره$it" }
        assertEquals(VoiceHints.MAX_HINTS, VoiceHints.pick(words, saved(0)).size)
        assertEquals(5, VoiceHints.pick(words, saved(195)).size)
        assertTrue(VoiceHints.pick(words, saved(200)).isEmpty())
        assertTrue(VoiceHints.pick(words, null).isEmpty())
    }

    // Review 1, finding 6 (26 Nov; decision 7): count the saved words as the server does, and trust only a real list.
    @Test
    fun `saved words are counted as the server counts them, and a hint already saved takes no room`() {
        val saved = (1..195).map { "ذخیره$it" } + listOf(" ذخیره1 ", "ذخیره2\u00a0", "ذخیره3")
        val words = listOf("ذخیره5") + (1..10).map { "واژه$it" }
        val picked = VoiceHints.pick(words, saved)
        assertEquals("room is 200 - 195 distinct", 5, picked.size)
        assertTrue("a saved word is not sent again", "ذخیره5" !in picked)
        assertTrue("a saved word over 64 characters: the server refuses anyway, so no hints", VoiceHints.pick(words, listOf("x".repeat(65))).isEmpty())
    }

    @Test
    fun `a vocabulary answer with no list, or not a list of words, is unknown`() {
        assertEquals(listOf("سارا"), VoiceHints.serverTerms("""{"terms": ["سارا"]}"""))
        assertEquals(emptyList<String>(), VoiceHints.serverTerms("""{"terms": []}"""))
        assertEquals(null, VoiceHints.serverTerms("""{}"""))
        assertEquals(null, VoiceHints.serverTerms("""{"terms": "سارا"}"""))
        assertEquals(null, VoiceHints.serverTerms("""{"terms": [1, {"a": 2}]}"""))
        assertEquals(null, VoiceHints.serverTerms("not json"))
    }

    @Test
    fun `the realtime config carries the hints as context terms, and nothing when there are none`() {
        val json = JSONObject(realtimeConfigJson(16_000, terms = listOf("سارا", "Mirza")))
        assertEquals(listOf("سارا", "Mirza"), json.getJSONObject("context").getJSONArray("terms").let { a -> (0 until a.length()).map(a::getString) })
        assertTrue(!JSONObject(realtimeConfigJson(16_000)).has("context"))
    }
}
