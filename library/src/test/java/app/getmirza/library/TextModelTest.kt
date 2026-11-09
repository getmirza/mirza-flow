package app.getmirza.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextModelTest {
    /** The account's real shape for a recording (`SourceText` in ai-toolkit apps/library/schemas.py). */
    private val recording = """{"id":"s1","kind":"recording","title":"t","state":"text_ready","duration_ms":42000,"language":"fa",
        "text_state":"ready","failure_reason":null,"job":{"kind":"transcribe","uid":"j1"},"mode":"segments",
        "segments":[
          {"start":0.0,"end":3.9,"speaker":1,"text":"سلام"},
          {"start":4.0,"end":8.5,"speaker":1,"text":"بودجه را نهایی کنیم."},
          {"start":9.0,"end":12.0,"speaker":2,"text":"موافقم."}],
        "speakers":[{"id":1,"label":"علی","seconds":8.5},{"id":2,"label":"گوینده 2","seconds":3.0}],
        "text":null,"total":3,"offset":0,"next_offset":null}"""

    @Test fun `a recording with speakers and times is read`() {
        val t = TextParser.parse(recording)!!
        assertEquals(TextState.READY, t.state)
        assertEquals("fa", t.language)
        assertEquals(3, t.segments.size)
        assertEquals(4000L, t.segments[1].startMs)
        assertEquals(listOf("علی", "گوینده 2"), t.speakers)
        assertTrue(t.timed)
    }

    @Test fun `a text in text mode becomes untimed paragraphs`() {
        val t = TextParser.parse("""{"text_state":"ready","mode":"text","text":"یک\n\nدو","total":6,"offset":0,"next_offset":null}""")!!
        assertEquals(listOf("یک", "دو"), t.segments.map { it.text })
        assertFalse(t.timed)
        assertNull(t.segments[0].speaker)
    }

    @Test fun `text pages are joined before they are split into paragraphs`() {
        val a = TextParser.parsePage("""{"text_state":"ready","mode":"text","text":"سلام دنی","total":14,"offset":0,"next_offset":8}""")!!
        val b = TextParser.parsePage("""{"text_state":"ready","mode":"text","text":"ا\nدوم","total":14,"offset":8,"next_offset":null}""")!!
        assertEquals(8, a.next)
        assertNull(b.next)
        assertEquals(listOf("سلام دنیا", "دوم"), TextParser.assemble(listOf(a, b))!!.segments.map { it.text })
    }

    @Test fun `segment pages are joined in order`() {
        val a = TextParser.parsePage("""{"text_state":"ready","mode":"segments","segments":[{"start":0,"end":1,"speaker":1,"text":"الف"}],"speakers":[],"total":2,"offset":0,"next_offset":1}""")!!
        val b = TextParser.parsePage("""{"text_state":"ready","mode":"segments","segments":[{"start":1,"end":2,"speaker":1,"text":"ب"}],"speakers":[],"total":2,"offset":1,"next_offset":null}""")!!
        assertEquals(listOf("الف", "ب"), TextParser.assemble(listOf(a, b))!!.segments.map { it.text })
    }

    @Test fun `json nulls are not the word null`() {
        val t = TextParser.parse("""{"text_state":"ready","language":null,"segments":[{"start":null,"speaker":null,"text":"x"}],"next_offset":null}""")!!
        assertNull(t.language)
        assertNull(t.segments[0].startMs)
        assertNull(t.segments[0].speaker)
    }

    @Test fun `the four states of the account are told apart`() {
        assertEquals(TextState.PENDING, TextParser.parse("""{"text_state":"pending"}""")!!.state)
        assertEquals(TextState.EMPTY, TextParser.parse("""{"text_state":"missing"}""")!!.state)
        val failed = TextParser.parse("""{"text_state":"failed","failure_reason":"no speech"}""")!!
        assertEquals(TextState.FAILED, failed.state)
        assertEquals("no speech", failed.reason)
        // Ready but nothing in it: an empty text, not a ready one.
        assertEquals(TextState.EMPTY, TextParser.parse("""{"text_state":"ready","mode":"segments","segments":[]}""")!!.state)
    }

    @Test fun `garbage is not a text`() {
        assertNull(TextParser.parse("not json"))
    }

    @Test fun `the copy kept on the phone reads back the same`() {
        val t = TextParser.parse(recording)!!
        val back = TextCopy.fromJson(TextCopy.toJson(t))!!
        assertEquals(t.segments, back.segments)
        assertEquals("fa", back.language)
        assertNull(TextCopy.fromJson("{}"))
        assertNull(TextCopy.fromJson("nope"))
    }

    @Test fun `the sentence being spoken is the last one that started`() {
        val s = TextParser.parse(recording)!!.segments
        assertEquals(-1, TextLogic.activeIndex(s, -1))
        assertEquals(0, TextLogic.activeIndex(s, 0))
        assertEquals(0, TextLogic.activeIndex(s, 3999))
        assertEquals(1, TextLogic.activeIndex(s, 4000))
        assertEquals(2, TextLogic.activeIndex(s, 999_999))
    }

    @Test fun `an untimed text has no active sentence`() {
        assertEquals(-1, TextLogic.activeIndex(TextLogic.fromPlain("a\nb"), 5000))
    }

    @Test fun `a generic speaker label becomes a numbered voice and a real name stays`() {
        val order = listOf("S2", "S1")
        assertEquals("گوینده ۱", TextLogic.speakerName("S2", order))
        assertEquals("گوینده ۲", TextLogic.speakerName("S1", order))
        assertEquals("سارا", TextLogic.speakerName("سارا", order))
        assertEquals("گوینده ۱", TextLogic.speakerName("0", listOf("0")))
    }

    @Test fun `a speaker is named at the first sentence and at each change of voice, and only when there are several`() {
        val s = TextParser.parse(recording)!!.segments
        assertTrue(TextLogic.showsSpeaker(s, 0, multiple = true))
        assertFalse(TextLogic.showsSpeaker(s, 1, multiple = true))
        assertTrue(TextLogic.showsSpeaker(s, 2, multiple = true))
        // One voice: naming it on every line says nothing.
        assertFalse(TextLogic.showsSpeaker(s, 0, multiple = false))
        assertFalse(TextLogic.showsSpeaker(TextLogic.fromPlain("a"), 0, multiple = true))
    }

    @Test fun `plain text joins the sentences one per line`() {
        assertEquals("سلام\nبودجه را نهایی کنیم.\nموافقم.", TextParser.parse(recording)!!.plain)
    }
}
