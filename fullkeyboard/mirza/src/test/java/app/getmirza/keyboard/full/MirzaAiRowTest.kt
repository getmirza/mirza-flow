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
    fun `a pack with a new label and a new style is read`() {
        val row = MirzaAiRow.parse(
            builtIn.replace("\"ویراستاری\"", "\"ویرایش\"").replace("\"id\": \"proofread\"", "\"id\": \"explain\"").replace("\"wire\": \"proofread\"", "\"wire\": \"explain\""),
        )!!
        val style = row.chips.single { it.kind == MirzaAiRow.Kind.STYLE }
        assertEquals("ویرایش", style.fa)
        assertEquals("explain", style.rewrite?.wire)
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

    @Test
    fun `the writer chip offers the server's text kinds and refuses any other`() {
        val row = MirzaAiRow.parse(builtIn)!!
        val writer = row.chips.single { it.kind == MirzaAiRow.Kind.WRITER }
        assertEquals(listOf("message", "email", "post", "reply", "quote"), writer.options.map { it.code })
        assertEquals("write", writer.rewrite?.wire)
        assertNull(MirzaAiRow.parse(builtIn.replace("\"email\"", "\"novel\"")))
    }
}
