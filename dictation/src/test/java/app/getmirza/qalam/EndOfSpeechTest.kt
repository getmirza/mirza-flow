package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Card 141: the end of speech is told from the silence. Made-up sound only: a square wave is speech, zeros are silence. */
class EndOfSpeechTest {
    private fun sound(ms: Int, level: Int): ByteArray {
        val out = ByteArray(ms * 32)
        for (i in 0 until ms * 16) {
            val s = if (i % 2 == 0) level else -level
            out[2 * i] = (s and 0xFF).toByte()
            out[2 * i + 1] = (s shr 8).toByte()
        }
        return out
    }

    private fun speech(ms: Int) = sound(ms, 3_000)
    private fun silence(ms: Int) = sound(ms, 0)
    private fun EndOfSpeech.hear(pcm: ByteArray) = feed(pcm, pcm.size)

    /** Feeds silence in 20 ms steps; the ms of silence at which the end was told, or null when it was not within [upTo]. */
    private fun EndOfSpeech.endsAfter(upTo: Int): Int? {
        for (ms in 20..upTo step 20) if (hear(silence(20))) return ms
        return null
    }

    @Test
    fun `a long silence after speech is the end, at the default wait`() {
        val ear = EndOfSpeech()
        assertFalse(ear.hear(speech(2_000)))
        assertEquals(2_500, ear.endsAfter(10_000))
        assertTrue("it stays the end while the silence goes on", ear.hear(silence(20)))
    }

    @Test
    fun `a thinking pause under the lower bound is never the end, and the speech after it goes on`() {
        val ear = EndOfSpeech()
        ear.hear(speech(2_000))
        assertEquals(null, ear.endsAfter(EndOfSpeech.MIN_END_MS - 20))
        assertFalse(ear.hear(speech(1_000)))
        assertTrue("the silence after the last words is still found", ear.endsAfter(10_000) != null)
    }

    @Test
    fun `silence or noise with no speech is never the end`() {
        val quiet = EndOfSpeech()
        assertEquals(null, quiet.endsAfter(60_000))
        val noisy = EndOfSpeech()
        repeat(3_000) { assertFalse(noisy.hear(sound(20, 120))) }
        val click = EndOfSpeech()
        click.hear(speech(100)) // shorter than any word
        assertEquals(null, click.endsAfter(60_000))
    }

    @Test
    fun `speech that goes on is never the end`() {
        val ear = EndOfSpeech()
        repeat(3_000) { assertFalse(ear.hear(speech(20))) }
    }

    @Test
    fun `a speaker with short pauses is ended at the lower bound, never before`() {
        val ear = EndOfSpeech()
        repeat(4) { ear.hear(speech(1_500)); assertFalse(ear.hear(silence(240))) }
        ear.hear(speech(1_500))
        assertEquals(EndOfSpeech.MIN_END_MS, ear.endsAfter(10_000))
    }

    @Test
    fun `a speaker with long pauses gets a longer wait, never past the upper bound`() {
        val ear = EndOfSpeech()
        ear.hear(speech(1_500))
        assertFalse(ear.hear(silence(1_200)))
        ear.hear(speech(1_500))
        assertFalse("a 3 s pause would end a speaker with no long pauses", ear.hear(silence(3_000)))
        ear.hear(speech(1_500))
        assertEquals(EndOfSpeech.MAX_END_MS, ear.endsAfter(20_000))
    }

    @Test
    fun `only the recent pauses count`() {
        val ear = EndOfSpeech()
        ear.hear(speech(1_500))
        ear.hear(silence(1_200))
        repeat(EndOfSpeech.RECENT_PAUSES) { ear.hear(speech(1_500)); ear.hear(silence(240)) }
        ear.hear(speech(1_500))
        assertEquals(EndOfSpeech.MIN_END_MS, ear.endsAfter(10_000))
    }

    @Test
    fun `a short burst before the silence waits longer than a full phrase`() {
        val phrase = EndOfSpeech()
        phrase.hear(speech(2_000)); phrase.hear(silence(400)); phrase.hear(speech(2_000))
        val burst = EndOfSpeech()
        burst.hear(speech(2_000)); burst.hear(silence(400)); burst.hear(speech(200))
        assertEquals(2_300, phrase.endsAfter(10_000))
        assertEquals(3_460, burst.endsAfter(10_000))
    }

    @Test
    fun `the same sound gives the same end, however it is cut into pieces`() {
        val whole = speech(1_700) + silence(300) + speech(900) + silence(6_000)
        fun endAt(piece: Int): Int? {
            val ear = EndOfSpeech()
            var at = 0
            while (at < whole.size) {
                val n = minOf(piece, whole.size - at)
                if (ear.feed(whole.copyOfRange(at, at + n), n)) return at + n
                at += n
            }
            return null
        }
        val first = endAt(640)!!
        assertEquals(first, endAt(640))
        // 1700 + 300 + 900 ms of sound, then 1500 + 2 x 300 ms of silence.
        assertEquals((2_900 + 2_100) * 32, first)
        assertTrue("odd pieces: the end is told in the piece that holds it", endAt(1_000)!! in first until first + 1_000)
    }

    @Test
    fun `a closed sentence ends sooner and an open one waits longer`() {
        fun wait(ending: EndOfSpeech.Ending): Int? {
            val ear = EndOfSpeech()
            ear.hear(speech(2_000))
            ear.ending = ending
            return ear.endsAfter(40_000)
        }
        assertEquals(1_880, wait(EndOfSpeech.Ending.CLOSED))
        assertEquals(10_000, wait(EndOfSpeech.Ending.UNFINISHED))
        assertEquals(30_000, wait(EndOfSpeech.Ending.OPEN))
    }

    @Test
    fun `how the words stop is read from the last mark or word`() {
        assertEquals(EndOfSpeech.Ending.CLOSED, EndOfSpeech.endingOf("فردا می‌آیم. "))
        assertEquals(EndOfSpeech.Ending.CLOSED, EndOfSpeech.endingOf("می‌آیی؟"))
        assertEquals(EndOfSpeech.Ending.OPEN, EndOfSpeech.endingOf("فکر می‌کنم که"))
        assertEquals(EndOfSpeech.Ending.OPEN, EndOfSpeech.endingOf("اول،"))
        assertEquals(EndOfSpeech.Ending.UNFINISHED, EndOfSpeech.endingOf("سلام دنیا"))
        assertEquals(EndOfSpeech.Ending.OPEN, EndOfSpeech.endingOf("فردا می‌رم خونه رو"))
        assertEquals(EndOfSpeech.Ending.UNKNOWN, EndOfSpeech.endingOf(" "))
    }

    @Test
    fun `a loud room is learned and no longer counts as speech`() {
        val ear = EndOfSpeech()
        ear.hear(sound(4_000, 800))
        ear.hear(speech(2_000))
        var ended = false
        for (i in 0 until 500) if (ear.hear(sound(20, 800))) { ended = true; break }
        assertTrue(ended)
    }
}
