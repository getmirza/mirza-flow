package app.getmirza.qalam

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** An account-only entry gets a text file that outputs can be written into, and keeps them when its text changes. */
class RemoteDocsTest {
    @Test fun keepsOutputsAcrossNewText() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val id = RemoteDocs.id("test-entry")
        RemoteDocs.delete(app, id)
        assertNull(FileOutputs.get(app).textUri(id))
        RemoteDocs.keep(app, id, "عنوان", "متن اول")
        val uri = FileOutputs.get(app).textUri(id)!!
        TextFiles.update(app, uri) { TranscriptDoc.withSummary(it, "خلاصه‌ی من") }
        TextFiles.update(app, uri) { TranscriptDoc.withOutput(it, "meeting_minutes", "صورت‌جلسه", "تصمیم‌ها") }
        RemoteDocs.keep(app, id, "عنوان", "متن دوم")
        val doc = RemoteDocs.read(app, id)!!
        assertEquals("متن دوم", TranscriptDoc.body(doc))
        assertEquals("خلاصه‌ی من", TranscriptDoc.summary(doc))
        assertEquals(1, TranscriptDoc.outputs(doc).size)
        assertEquals("عنوان", RemoteDocs.title(app, id))
        // Text that opens with a quote stays text, and keeping it again changes nothing.
        RemoteDocs.keep(app, id, "عنوان", "> نقل قول\nادامه")
        val once = RemoteDocs.read(app, id)
        RemoteDocs.keep(app, id, "عنوان", "> نقل قول\nادامه")
        assertEquals(once, RemoteDocs.read(app, id))
        RemoteDocs.delete(app, id)
    }
}
