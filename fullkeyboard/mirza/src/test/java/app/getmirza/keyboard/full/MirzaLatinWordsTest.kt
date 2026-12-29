package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** [MirzaLatinWords]: whole plain Persian words of the list become English words; everything else stays as said. */
class MirzaLatinWordsTest {
    private val z = "‌"
    private val list = MirzaLatinWords.parse("ددلاین\tdeadline\nپروفیشنال\tprofessional\nکامپتیبیلیتی\tcompatibility\nپرزنتیشن\tpresentation\n")

    private fun conv(s: String) = MirzaLatinWords.convert(s, list)

    @Test fun `a listed word becomes the English word`() {
        assertEquals("deadline", conv("ددلاین").text)
        assertEquals(1, conv("ددلاین").count)
    }

    @Test fun `in a sentence, with marks after the word`() {
        assertEquals("تا deadline. برسیم", conv("تا ددلاین. برسیم").text)
        assertEquals("deadline؟", conv("ددلاین؟").text)
        assertEquals("a deadline, b professional", conv("a ددلاین, b پروفیشنال").text)
    }

    @Test fun `Arabic letters and half-spaces in the spoken word still find it`() {
        val l = MirzaLatinWords.parse("كامپتيبيليتي\tcompatibility\n")
        assertEquals("compatibility", MirzaLatinWords.convert("کامپتیبیلیتی", l).text)
        assertEquals("compatibility", MirzaLatinWords.convert("كامپتي${z}بيليتي", l).text)
    }

    @Test fun `two words and the count`() {
        val r = conv("پروفیشنال و ددلاین")
        assertEquals("professional و deadline", r.text)
        assertEquals(2, r.count)
    }

    @Test fun `quoted text stays as said`() {
        assertEquals("«ددلاین» و deadline", conv("«ددلاین» و ددلاین").text)
        assertEquals("\"ددلاین\" x", conv("\"ددلاین\" x").text)
    }

    @Test fun `a run with a Latin letter, a digit, an address or an attached sign stays`() {
        for (s in listOf("ددلاینx", "ددلاین2", "ددلاین/کتاب", "a@ددلاین.com", "ددلاین.ایران", "xددلاین", "(ددلاین)")) assertEquals(s, conv(s).text)
    }

    @Test fun `a prefixed or joined form is a different word and stays`() {
        assertEquals("ددلاینها", conv("ددلاینها").text)
        assertEquals("ددلاین${z}ها", conv("ددلاین${z}ها").text)
    }

    @Test fun `unknown words and empty text are unchanged`() {
        assertEquals("سلام دنیا", conv("سلام دنیا").text)
        assertEquals("", conv("").text)
        assertEquals(0, MirzaLatinWords.convert("ددلاین", emptyMap()).count)
    }

    @Test fun `a second pass changes nothing`() {
        val once = conv("ددلاین پروفیشنال و سلام").text
        assertEquals(once, conv(once).text)
        assertEquals(0, conv(once).count)
    }

    @Test fun `new lines and spaces are kept`() {
        assertEquals("deadline\n  professional", conv("ددلاین\n  پروفیشنال").text)
    }

    @Test fun `the shipped list is well-formed and has only whole Persian-letter spellings`() {
        val file = listOf("src/main/assets/${MirzaLatinWords.ASSET}", "mirza/src/main/assets/${MirzaLatinWords.ASSET}").map(::File).first { it.exists() }
        val lines = file.readLines().filter { it.isNotBlank() }
        assertTrue(lines.size > 200)
        val keys = HashSet<String>()
        for (l in lines) {
            val p = l.split('\t')
            assertEquals("«$l»", 2, p.size)
            assertTrue("«$l» english", p[1].all { it in 'a'..'z' } && p[1].length >= 5)
            assertTrue("«$l» spelling", p[0].all { it in '؀'..'ۿ' && Character.isLetter(it) })
            assertTrue("duplicate «${p[0]}»", keys.add(p[0]))
        }
    }
}
