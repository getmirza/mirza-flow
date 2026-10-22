package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MeetingLogicTest {
    @Test
    fun `elapsed formats as mm_ss then h_mm_ss`() {
        assertEquals("00:00", formatElapsed(0))
        assertEquals("01:05", formatElapsed(65_900))
        assertEquals("1:01:01", formatElapsed(3_661_000))
    }

    @Test
    fun `template keys match the backend contract`() {
        assertEquals(listOf("minutes", "pamphlet", "summary"), MeetingTemplate.entries.map { it.key })
    }

    @Test
    fun `join skips blank segments and separates with a space`() {
        assertEquals("الف ب", joinTranscript(listOf("الف", " ", "ب ")))
        assertEquals("", joinTranscript(emptyList()))
    }

    @Test
    fun `markdown headings bullets and paragraphs become blocks`() {
        val blocks = parseMarkdownBlocks("# عنوان\n\nمتن ساده\n- یک\n* دو\n1. سه\n## زیر")
        assertEquals(
            listOf(
                MdBlock(MdKind.HEADING1, "عنوان"),
                MdBlock(MdKind.PARAGRAPH, "متن ساده"),
                MdBlock(MdKind.BULLET, "یک"),
                MdBlock(MdKind.BULLET, "دو"),
                MdBlock(MdKind.BULLET, "سه"),
                MdBlock(MdKind.HEADING2, "زیر"),
            ),
            blocks,
        )
    }

    @Test
    fun `table rows keep cells and drop the separator row`() {
        val blocks = parseMarkdownBlocks("| وظیفه | مسئول |\n|---|---|\n| الف | علی |")
        assertEquals(
            listOf(MdBlock(MdKind.TABLE_HEADER, "وظیفه │ مسئول"), MdBlock(MdKind.TABLE_ROW, "الف │ علی")),
            blocks,
        )
    }

    @Test
    fun `inline bold markers are stripped from block text`() {
        assertEquals("مهم است", parseMarkdownBlocks("**مهم** است").single().text)
    }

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
    fun `rms level is zero for silence and near one for full scale`() {
        assertEquals(0f, pcmLevel(ByteArray(320), 320), 0.0001f)
        val loud = ByteArray(320)
        for (i in loud.indices step 2) { loud[i] = 0xFF.toByte(); loud[i + 1] = 0x7F }
        assertTrue(pcmLevel(loud, 320) > 0.95f)
    }
}
