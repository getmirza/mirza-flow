package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechPartsTest {
    @Test
    fun `a short text is one part`() {
        assertEquals(listOf("سلام. خوبی؟"), SpeechParts.split("سلام. خوبی؟", 100))
    }

    @Test
    fun `parts stay under the limit, cut at sentence ends, and keep every word`() {
        val text = (1..40).joinToString(" ") { "جملهٔ شمارهٔ $it تمام شد." } + "\n\nبند دوم."
        val parts = SpeechParts.split(text, 120)
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.length <= 120 })
        assertTrue(parts.all { it.endsWith(".") })
        assertEquals(text.split(Regex("\\s+")).filter { it.isNotEmpty() }, parts.joinToString(" ").split(Regex("\\s+")))
    }

    @Test
    fun `a sentence longer than the limit is cut between words`() {
        val long = List(50) { "کلمه" }.joinToString(" ")
        val parts = SpeechParts.split(long, 30)
        assertTrue(parts.all { it.length <= 30 })
        assertEquals(50, parts.sumOf { it.split(' ').size })
    }

    @Test
    fun `the ID3 tag at the start is dropped, audio frames are kept`() {
        val frames = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 1, 2, 3)
        val tag = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 4, 0, 0, 0, 0, 1, 2) + ByteArray(130)
        assertEquals(frames.toList(), SpeechParts.withoutId3(tag + frames).toList())
        assertEquals(frames.toList(), SpeechParts.withoutId3(frames).toList())
        val broken = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 4, 0, 0, 0x7F, 0x7F, 0x7F, 0x7F)
        assertEquals(broken.toList(), SpeechParts.withoutId3(broken).toList())
    }
}
