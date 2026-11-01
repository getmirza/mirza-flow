package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The summary and the server's title live in the text file without touching the spoken text (step 2b). */
class TranscriptSummaryTest {
    private val spoken = "سلام. امروز دربارهٔ بودجه حرف زدیم.\n\n> این خط را خود کاربر نقل کرده."
    private val file = TranscriptDoc.markdown("جلسه بودجه", spoken, "۷ آبان ۱۴۰۵، ۱۵:۱۰", "۴۸ دقیقه")
    private val summary = "## در چند جمله\nبودجه بررسی شد.\n\n## نکته‌های اصلی\n- سقف هزینه تصویب شد\n- گزارش هفتهٔ بعد"

    @Test
    fun `a file without a summary has none`() {
        assertNull(TranscriptDoc.summary(file))
    }

    @Test
    fun `the summary comes back as it was written, blank lines included`() {
        val withSummary = TranscriptDoc.withSummary(file, summary)
        assertEquals(summary, TranscriptDoc.summary(withSummary))
    }

    @Test
    fun `the summary is not part of the spoken text, and a quote the user typed stays in it`() {
        val withSummary = TranscriptDoc.withSummary(file, summary)
        assertEquals(TranscriptDoc.body(file), TranscriptDoc.body(withSummary))
        assertTrue(TranscriptDoc.body(withSummary).endsWith("> این خط را خود کاربر نقل کرده."))
        assertFalse(TranscriptDoc.body(withSummary).contains("بودجه بررسی شد"))
    }

    @Test
    fun `deleting the summary keeps the spoken text and the outputs`() {
        val doc = TranscriptDoc.withOutput(TranscriptDoc.withSummary(file, summary), "minutes", "صورت‌جلسه", "- تصمیم")
        val without = TranscriptDoc.withoutSummary(doc)
        assertNull(TranscriptDoc.summary(without))
        assertEquals(TranscriptDoc.body(file), TranscriptDoc.body(without))
        assertEquals(TranscriptDoc.outputs(doc), TranscriptDoc.outputs(without))
        assertTrue(without.startsWith("# جلسه بودجه"))
        assertEquals(file.trim(), TranscriptDoc.withoutSummary(file).trim())
    }

    @Test
    fun `an edited summary is kept as the user wrote it`() {
        val edited = TranscriptDoc.withSummary(TranscriptDoc.withSummary(file, summary), "بودجه تصویب شد.\n\n- با یک بند تازه")
        assertEquals("بودجه تصویب شد.\n\n- با یک بند تازه", TranscriptDoc.summary(edited))
        assertEquals(TranscriptDoc.body(file), TranscriptDoc.body(edited))
    }

    @Test
    fun `a new summary replaces the old one`() {
        val twice = TranscriptDoc.withSummary(TranscriptDoc.withSummary(file, "قدیمی"), "تازه")
        assertEquals("تازه", TranscriptDoc.summary(twice))
        assertEquals(1, twice.lines().count { it == TranscriptDoc.SUMMARY_LABEL })
        assertFalse(twice.contains("قدیمی"))
    }

    @Test
    fun `editing the text keeps the title, the recorded-at line and the summary`() {
        val edited = TranscriptDoc.withBody(TranscriptDoc.withSummary(file, summary), "متن تازه.")
        assertEquals("متن تازه.", TranscriptDoc.body(edited))
        assertEquals(summary, TranscriptDoc.summary(edited))
        assertTrue(edited.startsWith("# جلسه بودجه\n"))
        assertTrue(edited.contains("> ضبط: ۷ آبان ۱۴۰۵، ۱۵:۱۰ · مدت: ۴۸ دقیقه"))
    }

    @Test
    fun `a new title replaces only the title line`() {
        val withSummary = TranscriptDoc.withSummary(file, summary)
        val retitled = TranscriptDoc.withTitle(withSummary, "سقف هزینهٔ سال بعد")
        assertTrue(retitled.startsWith("# سقف هزینهٔ سال بعد\n"))
        assertEquals(TranscriptDoc.body(withSummary), TranscriptDoc.body(retitled))
        assertEquals(summary, TranscriptDoc.summary(retitled))
    }

    @Test
    fun `the pending title and summary survive a restart`() {
        val job = TextJob(mdUri = "content://x", extrasPending = true)
        assertEquals(job, TextJob.fromJson(job.toJson()))
        assertFalse(TextJob.fromJson(TextJob(mdUri = "content://x").toJson()).extrasPending)
    }
}
