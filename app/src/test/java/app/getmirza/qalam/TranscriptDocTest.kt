package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TranscriptDocTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `title is the opening sentence cut to a few words`() {
        assertEquals("امروز درباره بودجه سال آینده صحبت می‌کنیم", TranscriptDoc.suggestTitle("امروز درباره بودجه سال آینده صحبت می‌کنیم. بعد می‌رویم سراغ تیم."))
        assertEquals("یک دو سه چهار پنج شش هفت", TranscriptDoc.suggestTitle("یک دو سه چهار پنج شش هفت هشت نه ده"))
    }

    @Test fun `title skips empty openings and is never empty or unsafe`() {
        assertEquals("سلام", TranscriptDoc.suggestTitle("... سلام"))
        assertNull(TranscriptDoc.suggestTitle("   "))
        assertNull(TranscriptDoc.suggestTitle("؟؟؟"))
        assertEquals("a b c", TranscriptDoc.suggestTitle("a/b:c"))
    }

    @Test fun `only the recorder's own name counts as default`() {
        assertTrue(TranscriptDoc.hasDefaultName("ضبط 2026-10-28 18.32"))
        assertTrue(TranscriptDoc.hasDefaultName("ضبط 2026-10-28 18.32 (1)"))
        assertFalse(TranscriptDoc.hasDefaultName("جلسه بودجه"))
    }

    @Test fun `a new text goes into the file under the same title lines`() {
        val md = TranscriptDoc.markdown("جلسه", "متن قدیمی", "2026-10-28 18:32", "۰۵:۰۰")
        val edited = TranscriptDoc.withBody(md, "  متن تازه\nخط دوم  ")
        assertEquals("# جلسه\n\n> ضبط: 2026-10-28 18:32 · مدت: ۰۵:۰۰\n\nمتن تازه\nخط دوم\n", edited)
        assertEquals("متن تازه\nخط دوم", TranscriptDoc.body(edited))
    }

    @Test fun `a quoted line typed in the text is kept`() {
        val md = "# عنوان\n\n> ضبط: 2026\n\nسلام\n> نقل قول\nپایان\n"
        assertEquals("سلام\n> نقل قول\nپایان", TranscriptDoc.body(md))
    }

    @Test fun `a file without a header just gets the new text`() {
        assertEquals("فقط متن\n", TranscriptDoc.withBody("متن قدیمی", "فقط متن"))
    }

    @Test fun `markdown has title, header line and the text`() {
        val md = TranscriptDoc.markdown("جلسه", " سلام دنیا ", "2026-10-28 18:32", "۰۵:۰۰")
        assertEquals("# جلسه\n\n> ضبط: 2026-10-28 18:32 · مدت: ۰۵:۰۰\n\nسلام دنیا\n", md)
    }

    @Test fun `job survives a round trip and unfinished ones are listed`() {
        val store = TextJobStore(tmp.newFolder("jobs"))
        store.save(1, TextJob(mediaUrl = "u", taskUid = "t", attempts = 2))
        store.save(2, TextJob(mdUri = "content://x", mdName = "a.md"))
        assertEquals(TextJob(mediaUrl = "u", taskUid = "t", attempts = 2), store.load(1))
        assertTrue(store.load(2).done)
        assertEquals(listOf(1L), store.unfinished())
        assertEquals(TextJob(), store.load(99))
    }
}
