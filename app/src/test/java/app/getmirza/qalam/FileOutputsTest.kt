package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Minutes, booklet and translations live under the spoken text in the same file, without touching it (step ۲ج). */
class FileOutputsTest {
    private val spoken = "سلام. امروز دربارهٔ بودجه حرف زدیم.\n\n## تیتری که کاربر خودش نوشته\nادامه."
    private val file = TranscriptDoc.markdown("جلسه بودجه", spoken, "۷ آبان ۱۴۰۵، ۱۵:۱۰", "۴۸ دقیقه")
    private val minutes = "| کار | مسئول |\n|---|---|\n| گزارش | سارا |\n\n## تصمیم‌ها\n- سقف هزینه"

    @Test
    fun `a file without outputs has none`() {
        assertTrue(TranscriptDoc.outputs(file).isEmpty())
    }

    @Test
    fun `an output comes back as it was written, its own headings included`() {
        val doc = TranscriptDoc.withOutput(file, "minutes", "صورت‌جلسه", minutes)
        assertEquals(listOf(TranscriptDoc.Output("minutes", "صورت‌جلسه", minutes)), TranscriptDoc.outputs(doc))
    }

    @Test
    fun `outputs are not part of the spoken text`() {
        val doc = TranscriptDoc.withOutput(file, "minutes", "صورت‌جلسه", minutes)
        assertEquals(TranscriptDoc.body(file), TranscriptDoc.body(doc))
        assertFalse(TranscriptDoc.body(doc).contains("سارا"))
    }

    @Test
    fun `editing the text keeps the outputs and the summary`() {
        val doc = TranscriptDoc.withOutput(TranscriptDoc.withSummary(file, "خلاصه کوتاه"), "minutes", "صورت‌جلسه", minutes)
        val edited = TranscriptDoc.withBody(doc, "متن تازه.")
        assertEquals("متن تازه.", TranscriptDoc.body(edited))
        assertEquals("خلاصه کوتاه", TranscriptDoc.summary(edited))
        assertEquals(minutes, TranscriptDoc.outputs(edited).single().markdown)
    }

    @Test
    fun `a summary and a title added later keep the outputs`() {
        val doc = TranscriptDoc.withOutput(file, "booklet", "جزوه", "## بخش یک\nمتن")
        val later = TranscriptDoc.withTitle(TranscriptDoc.withSummary(doc, "خلاصه"), "عنوان تازه")
        assertEquals("## بخش یک\nمتن", TranscriptDoc.outputs(later).single().markdown)
        assertEquals(TranscriptDoc.body(file), TranscriptDoc.body(later))
    }

    @Test
    fun `a new version replaces the old one in its place, others stay in order`() {
        var doc = TranscriptDoc.withOutput(file, "minutes", "صورت‌جلسه", "قدیمی")
        doc = TranscriptDoc.withOutput(doc, "translate-en", "ترجمه به انگلیسی", "Hello")
        doc = TranscriptDoc.withOutput(doc, "minutes", "صورت‌جلسه", "تازه")
        val out = TranscriptDoc.outputs(doc)
        assertEquals(listOf("minutes", "translate-en"), out.map { it.key })
        assertEquals("تازه", out[0].markdown)
        assertFalse(doc.contains("قدیمی"))
    }

    @Test
    fun `deleting an output removes only it`() {
        var doc = TranscriptDoc.withOutput(file, "minutes", "صورت‌جلسه", minutes)
        doc = TranscriptDoc.withOutput(doc, "booklet", "جزوه", "جزوه")
        doc = TranscriptDoc.withoutOutput(doc, "minutes")
        assertEquals(listOf("booklet"), TranscriptDoc.outputs(doc).map { it.key })
        assertEquals(TranscriptDoc.body(file), TranscriptDoc.body(doc))
        assertEquals(TranscriptDoc.body(file), TranscriptDoc.body(TranscriptDoc.withoutOutput(doc, "booklet")))
    }

    @Test
    fun `keys name each output and read back`() {
        val translation = OutputRequest(OutputKind.TRANSLATE, TargetLanguage.ENGLISH)
        assertEquals("translate-en", translation.key)
        assertEquals("ترجمه به انگلیسی", translation.label)
        assertEquals(translation, OutputRequest.fromKey("translate-en"))
        assertEquals(OutputRequest(OutputKind.MINUTES), OutputRequest.fromKey("minutes"))
        assertNull(OutputRequest.fromKey("translate-xx"))
        assertNull(OutputRequest.fromKey("minutes-en"))
        assertNull(OutputRequest.fromKey("poem"))
    }

    @Test
    fun `translation offers the other languages, the likely one first`() {
        val fromPersian = TargetLanguage.offeredFor("سلام، امروز دربارهٔ بودجه حرف زدیم")
        assertEquals(TargetLanguage.ENGLISH, fromPersian.first())
        assertFalse(TargetLanguage.PERSIAN in fromPersian)
        val fromEnglish = TargetLanguage.offeredFor("Today we talked about the budget")
        assertEquals(TargetLanguage.PERSIAN, fromEnglish.first())
        assertFalse(TargetLanguage.ENGLISH in fromEnglish)
    }

    @Test
    fun `the user's marks, sections and voice notes go along in time order`() {
        val review = Review()
            .addMark(125_000, "بودجه مهم است")
            .addSection(60_000, "معرفی")
            .addNote(200_000, 20_000, "n.m4a")
            .addMark(10_000)
        assertEquals(
            "00:10 — نشانه\n01:00 — بخش تازه: معرفی\n02:05 — نشانه: بودجه مهم است\n03:20 — یادداشت صوتی (00:20)",
            ProcessNotes.format(review),
        )
        assertNull(ProcessNotes.format(Review()))
    }

    @Test
    fun `notes stay under the server's limit`() {
        var review = Review()
        repeat(400) { review = review.addMark(it * 1000L, "یادداشتی نسبتاً بلند برای این‌که اندازه بالا برود") }
        assertTrue(ProcessNotes.format(review)!!.length <= ProcessNotes.MAX_CHARS)
    }

    @Test
    fun `the server's list adds a processing without a new app, keeping the names already in files`() {
        assertTrue(ProcessCatalog.load("""[{"id":"meeting_minutes","label_fa":"صورت‌جلسه"},{"id":"action_items","label_fa":"کارها","uses_notes":false},{"id":"bad-id","label_fa":"x"}]"""))
        assertEquals(listOf("minutes", "action_items"), OutputKind.actions.map { it.id })
        assertEquals("action_items", OutputRequest.fromKey("action_items")!!.kind.template)
        assertEquals(OutputRequest(OutputKind.BOOKLET), OutputRequest.fromKey("booklet"))
        // an answer with nothing usable changes nothing
        assertFalse(ProcessCatalog.load("[]"))
        assertFalse(ProcessCatalog.load("not json"))
        assertEquals(2, OutputKind.actions.size)
    }
}
