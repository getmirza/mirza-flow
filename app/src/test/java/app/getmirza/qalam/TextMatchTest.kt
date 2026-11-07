package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.TimeZone

class TextMatchTest {
    private val tehran = TimeZone.getTimeZone("Asia/Tehran")
    // 2026-11-04 16:52 in Tehran.
    private val made = 1793798520L

    private fun server(uid: String, name: String?, seconds: Float? = null, at: String = "2026-11-04T13:30:00", text: String = "متن $uid") =
        TextMatch.ServerText(uid, name?.let { "https://getmirza.ir/api/media/v1/f/01a1/$it" }, seconds, at, text)

    @Test fun `the name it was uploaded under matches`() {
        val rec = TextMatch.Recording("ضبط 2026-11-04 16.52.ogg", 60_000, made)
        val texts = listOf(server("a", "other.ogg", 60f), server("b", "ضبط_2026-11-04_16.52.ogg", 12f))
        assertEquals("b", TextMatch.find(rec, texts, zone = tehran)?.uid)
    }

    @Test fun `a recording renamed after its text still matches by the name the recorder gave it`() {
        val rec = TextMatch.Recording("جلسهٔ بودجه.ogg", 0, made)
        val texts = listOf(server("b", "ضبط_2026-11-04_16.52.ogg"))
        assertEquals("b", TextMatch.find(rec, texts, zone = tehran)?.uid)
    }

    @Test fun `an address with escaped letters is read back`() {
        val rec = TextMatch.Recording("ضبط 2026-11-04 16.52.ogg", 0, made)
        val escaped = java.net.URLEncoder.encode("ضبط_2026-11-04_16.52.ogg", "UTF-8")
        assertEquals("b", TextMatch.find(rec, listOf(server("b", escaped)), zone = tehran)?.uid)
    }

    @Test fun `without a name the one text of the same length made after it matches`() {
        val rec = TextMatch.Recording("x.m4a", 125_400, made)
        val texts = listOf(server("a", "voice.ogg", 125.0f), server("b", "voice.ogg", 300f))
        assertEquals("a", TextMatch.find(rec, texts, zone = tehran)?.uid)
    }

    @Test fun `two texts of the same length are no match`() {
        val rec = TextMatch.Recording("x.m4a", 125_000, made)
        val texts = listOf(server("a", "voice.ogg", 125f), server("b", "voice.ogg", 125.5f))
        assertNull(TextMatch.find(rec, texts, zone = tehran))
    }

    @Test fun `a text made before the recording is no match`() {
        val rec = TextMatch.Recording("x.m4a", 125_000, made)
        assertNull(TextMatch.find(rec, listOf(server("a", "voice.ogg", 125f, at = "2026-11-01T10:00:00Z")), zone = tehran))
    }

    @Test fun `a text given to another recording is not given twice`() {
        val rec = TextMatch.Recording("ضبط 2026-11-04 16.52.ogg", 0, made)
        assertNull(TextMatch.find(rec, listOf(server("b", "ضبط_2026-11-04_16.52.ogg")), taken = setOf("b"), zone = tehran))
    }

    @Test fun `an empty text is never a match`() {
        val rec = TextMatch.Recording("ضبط 2026-11-04 16.52.ogg", 0, made)
        assertNull(TextMatch.find(rec, listOf(server("b", "ضبط_2026-11-04_16.52.ogg", text = " ")), zone = tehran))
    }

    @Test fun `server times with or without a zone are read as UTC`() {
        assertEquals(1793799000L, TextMatch.seconds("2026-11-04T13:30:00"))
        assertEquals(1793799000L, TextMatch.seconds("2026-11-04T13:30:00Z"))
        assertEquals(1793799000L, TextMatch.seconds("2026-11-04T13:30:00.000+00:00"))
        assertNull(TextMatch.seconds(""))
    }
}
