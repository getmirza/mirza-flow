package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** The «میرزا» row as an over-the-air document (owner, 20 Dec 2026). */
@RunWith(RobolectricTestRunner::class)
class MirzaAiRowTest {
    private val builtIn = File("src/main/assets/${MirzaAiRow.ASSET}").readText()

    private fun doc(edit: (String) -> String) = edit(builtIn)

    @Test
    fun `the built-in document is the default row`() {
        val row = MirzaAiRow.parse(builtIn)
        assertNotNull(row)
        assertEquals(MirzaAiRow.DEFAULT.signature(), row!!.signature())
        assertEquals(listOf("formal", "friendly", "shorter", "register"), row.tones.map { it.wire })
        assertEquals("own", row.own?.wire)
    }

    @Test
    fun `a pack with a new label, a new style and a shorter tone list is read`() {
        val row = MirzaAiRow.parse(
            doc { it.replace("\"ویراستاری\"", "\"ویرایش\"") }.replace(
                "\"chips\": [",
                "\"chips\": [{\"kind\":\"style\",\"id\":\"explain\",\"wire\":\"explain\",\"fa\":\"توضیح\",\"en\":\"Explain\",\"icon\":\"chat\"},",
            ),
        )!!
        assertEquals("ویرایش", row.chips.last().fa)
        assertEquals("explain", row.chips.first().rewrite?.wire)
        assertEquals(4, row.chips.size)
    }

    @Test
    fun `a document with anything wrong is refused as a whole`() {
        assertNull(MirzaAiRow.parse("not json"))
        assertNull(MirzaAiRow.parse(doc { it.replace("\"version\": 1", "\"version\": 2") }))
        assertNull("unknown icon", MirzaAiRow.parse(doc { it.replace("\"globe\"", "\"skull\"") }))
        assertNull("reserved wire", MirzaAiRow.parse(doc { it.replace("\"wire\": \"shorter\"", "\"wire\": \"own\"") }))
        assertNull("bad wire", MirzaAiRow.parse(doc { it.replace("\"wire\": \"shorter\"", "\"wire\": \"Short er\"") }))
        assertNull("long label", MirzaAiRow.parse(doc { it.replace("\"رسمی\"", "\"" + "ا".repeat(MirzaAiRow.MAX_LABEL + 1) + "\"") }))
        assertNull("tone chip without tones", MirzaAiRow.parse(doc { it.replace(Regex("\"tones\": \\[.*?\\n \\],", RegexOption.DOT_MATCHES_ALL), "\"tones\": [],") }))
        assertNull("duplicate tone", MirzaAiRow.parse(doc { it.replace("\"id\": \"friendly\"", "\"id\": \"formal\"") }))
        assertNull("too many chips", MirzaAiRow.parse(doc { it.replace("\"chips\": [", "\"chips\": [" + "{\"kind\":\"style\",\"id\":\"a\",\"wire\":\"a\",\"fa\":\"الف\",\"en\":\"A\",\"icon\":\"text\"},{\"kind\":\"style\",\"id\":\"b\",\"wire\":\"b\",\"fa\":\"ب\",\"en\":\"B\",\"icon\":\"text\"},") }))
    }

    @Test
    fun `a document in a pack fits only when it parses`() {
        assertTrue(MirzaPackPolicy.fits(MirzaPackKind.AI_ROW, builtIn))
        assertFalse(MirzaPackPolicy.fits(MirzaPackKind.AI_ROW, "{}"))
        assertFalse(MirzaPackPolicy.fits(MirzaPackKind.AI_ROW, builtIn + " ".repeat(MirzaPackKind.AI_ROW.maxBytes.toInt())))
    }

    @Test
    fun `the languages of a document replace the built-in ones`() {
        val row = MirzaAiRow.parse(doc { it.replace("\"own\":", "\"languages\": [{\"code\":\"ja\",\"fa\":\"ژاپنی\",\"en\":\"Japanese\"},{\"code\":\"en\",\"fa\":\"انگلیسی\",\"en\":\"English\"}],\n \"own\":") })!!
        assertEquals(listOf("ja", "en"), row.languages?.map { it.code })
    }
}
