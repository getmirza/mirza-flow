package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Test

class AudioTextTest {
    @Test
    fun `stereo 16k passes through downmixed to mono`() {
        val stereo = shortArrayOf(100, 300, -100, -300)
        assertEquals(listOf<Short>(200, -200), toMono16k(stereo, 2, 16_000).toList())
    }

    @Test
    fun `48k mono is resampled to a third of the samples`() {
        val src = ShortArray(4_800) { (it % 100).toShort() }
        assertEquals(1_600, toMono16k(src, 1, 48_000).size)
    }

    @Test
    fun `engine tags and a trailing end marker are removed from the text`() {
        assertEquals("سلام دنیا", cleanTranscript("<end> سلام دنیا end"))
        assertEquals("متن", cleanTranscript("[noise] متن"))
    }
}
