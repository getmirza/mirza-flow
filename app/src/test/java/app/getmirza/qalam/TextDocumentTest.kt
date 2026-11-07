package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TextDocumentTest {
    @Test fun `kind comes from the extension, then the mime type`() {
        assertEquals(DocKind.MARKDOWN, TextDocs.kindOf("جلسه.MD", null))
        assertEquals(DocKind.MARKDOWN, TextDocs.kindOf("note", "text/markdown"))
        assertEquals(DocKind.JSON, TextDocs.kindOf("a.json", "text/plain"))
        assertEquals(DocKind.SRT, TextDocs.kindOf("film.srt", null))
        assertEquals(DocKind.HTML, TextDocs.kindOf("page.htm", null))
        assertEquals(DocKind.TEXT, TextDocs.kindOf("readme", "text/plain"))
        assertEquals(DocKind.TEXT, TextDocs.kindOf(null, null))
    }

    @Test fun `json is indented and bad json is left alone`() {
        // Single-key objects stay on one line in the JVM org.json, so use two keys.
        val pretty = TextDocs.prettyJson("{\"a\":1,\"b\":[2]}")!!
        assertEquals(true, pretty.lines().size > 1 && pretty.contains("  \"a\": 1"))
        assertNull(TextDocs.prettyJson("{not json"))
        assertNull(TextDocs.prettyJson("42"))
    }

    @Test fun `copy name keeps the base and fixes the extension`() {
        assertEquals("جلسه.md", TextDocs.saveAsName("جلسه.txt", DocKind.MARKDOWN))
        assertEquals("میرزا قلم.txt", TextDocs.saveAsName(null, DocKind.TEXT))
        assertEquals("a.b.srt", TextDocs.saveAsName("a.b.srt", DocKind.SRT))
    }
}
